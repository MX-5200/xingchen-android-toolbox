package app.xingchen.toolbox.features

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** App-private SQLite storage, independent of activity lifetime and saved UI state. */
class NotebookStore private constructor(context: Context) : SQLiteOpenHelper(context, "notebook.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE entry (
            id TEXT PRIMARY KEY NOT NULL, kind TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL,
            done INTEGER NOT NULL DEFAULT 0, pinned INTEGER NOT NULL DEFAULT 0,
            archived INTEGER NOT NULL DEFAULT 0, due TEXT NOT NULL DEFAULT '', updated INTEGER NOT NULL
        )""")
        db.execSQL("CREATE INDEX entry_kind ON entry(kind, archived, pinned, updated)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    suspend fun entries(kind: String): List<LocalEntry> = withContext(Dispatchers.IO) {
        readableDatabase.query("entry", null, "kind=?", arrayOf(kind), null, null, "pinned DESC, updated DESC").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.entry()) }
        }
    }

    suspend fun save(entry: LocalEntry) = withContext(Dispatchers.IO) {
        NotebookCodec.validate(entry)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val count = android.database.DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM entry WHERE kind=? AND id<>?", arrayOf(entry.kind, entry.id))
            require(count < NotebookCodec.MAX_ENTRIES) { "本工具最多保存 500 条" }
            val bytes = android.database.DatabaseUtils.longForQuery(db,
                "SELECT COALESCE(SUM(length(CAST(title AS BLOB))+length(CAST(body AS BLOB))+length(CAST(due AS BLOB))),0) FROM entry WHERE kind=? AND id<>?",
                arrayOf(entry.kind, entry.id))
            require(bytes + NotebookCodec.contentBytes(entry) <= NotebookCodec.MAX_CONTENT_BYTES) { "本工具内容总量最多 1 MB，请先导出并整理记录" }
            check(db.insertWithOnConflict("entry", null, entry.copy(updated = System.currentTimeMillis()).values(), SQLiteDatabase.CONFLICT_REPLACE) != -1L) { "保存失败，请检查手机剩余空间" }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        Unit
    }

    suspend fun import(kind: String, text: String): Int = withContext(Dispatchers.IO) {
        val decoded = NotebookCodec.decode(text, kind)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val count = android.database.DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM entry WHERE kind=?", arrayOf(kind))
            require(count + decoded.size <= NotebookCodec.MAX_ENTRIES) { "本工具最多保存 500 条，先整理已有记录再导入" }
            val bytes = android.database.DatabaseUtils.longForQuery(db,
                "SELECT COALESCE(SUM(length(CAST(title AS BLOB))+length(CAST(body AS BLOB))+length(CAST(due AS BLOB))),0) FROM entry WHERE kind=?", arrayOf(kind))
            require(bytes + decoded.sumOf { NotebookCodec.contentBytes(it).toLong() } <= NotebookCodec.MAX_CONTENT_BYTES) { "导入后内容超过 1 MB，请先整理已有记录" }
            decoded.forEach { db.insertOrThrow("entry", null, it.values()) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        decoded.size
    }

    private fun LocalEntry.values() = ContentValues().apply {
        put("id", id); put("kind", kind); put("title", title); put("body", body)
        put("done", if (done) 1 else 0); put("pinned", if (pinned) 1 else 0)
        put("archived", if (archived) 1 else 0); put("due", due); put("updated", updated)
    }
    private fun Cursor.entry() = LocalEntry(
        id = getString(getColumnIndexOrThrow("id")), kind = getString(getColumnIndexOrThrow("kind")),
        title = getString(getColumnIndexOrThrow("title")), body = getString(getColumnIndexOrThrow("body")),
        done = getInt(getColumnIndexOrThrow("done")) != 0, pinned = getInt(getColumnIndexOrThrow("pinned")) != 0,
        archived = getInt(getColumnIndexOrThrow("archived")) != 0, due = getString(getColumnIndexOrThrow("due")),
        updated = getLong(getColumnIndexOrThrow("updated"))
    )
    companion object {
        @Volatile private var instance: NotebookStore? = null
        fun get(context: Context): NotebookStore = instance ?: synchronized(this) {
            instance ?: NotebookStore(context.applicationContext).also { instance = it }
        }
    }
}
