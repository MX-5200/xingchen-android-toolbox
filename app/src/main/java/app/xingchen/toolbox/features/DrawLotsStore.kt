package app.xingchen.toolbox.features

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Commits the candidate pool and bounded history together in an app-private SQLite transaction. */
class DrawLotsStore private constructor(context: Context) : SQLiteOpenHelper(context, "draw_lots.db", null, 1) {
    private val revision = MutableStateFlow(0L)
    // A replacement page reloads after a previous page's transaction finishes, even if its UI was cancelled.
    val changes = revision.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE draw_state (id INTEGER PRIMARY KEY CHECK (id=1), payload TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    suspend fun load(): DrawLotsState = withContext(Dispatchers.IO) { read(readableDatabase) }

    suspend fun saveCandidates(text: String): DrawLotsState = withContext(Dispatchers.IO) {
        val candidates = DrawLotsCodec.parseCandidates(text)
        update { current -> current.copy(candidates = candidates) }
    }

    suspend fun draw(text: String): DrawLotsState = withContext(Dispatchers.IO) {
        val candidates = DrawLotsCodec.parseCandidates(text)
        require(candidates.size >= 2) { "至少添加 2 个候选项再抽签" }
        update { current ->
            val record = DrawLotsRecord(
                id = UUID.randomUUID().toString(),
                candidate = DrawLotsEngine.choose(candidates),
                drawnAtMillis = System.currentTimeMillis()
            )
            DrawLotsEngine.prepend(current.copy(candidates = candidates), record)
        }
    }

    suspend fun clearHistory(): DrawLotsState = withContext(Dispatchers.IO) {
        update { current -> current.copy(history = emptyList()) }
    }

    suspend fun reset(): DrawLotsState = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("draw_state", "id=1", null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        revision.update { it + 1 }
        DrawLotsState()
    }

    private fun update(transform: (DrawLotsState) -> DrawLotsState): DrawLotsState {
        val db = writableDatabase
        val updated: DrawLotsState
        db.beginTransaction()
        try {
            updated = transform(read(db))
            val values = ContentValues().apply {
                put("id", 1)
                put("payload", DrawLotsCodec.encode(updated))
            }
            check(db.insertWithOnConflict("draw_state", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                "本机保存失败，请检查可用空间后重试"
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        revision.update { it + 1 }
        return updated
    }

    private fun read(db: SQLiteDatabase): DrawLotsState =
        db.query("draw_state", arrayOf("payload"), "id=1", null, null, null, null).use { cursor ->
            if (cursor.moveToFirst()) DrawLotsCodec.decode(cursor.getString(0)) else DrawLotsState()
        }

    companion object {
        @Volatile private var instance: DrawLotsStore? = null

        fun get(context: Context): DrawLotsStore = instance ?: synchronized(this) {
            instance ?: DrawLotsStore(context.applicationContext).also { instance = it }
        }
    }
}
