package app.xingchen.toolbox.features

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** A bounded, validated snapshot is replaced atomically; notifications follow the actual commit. */
internal abstract class TransactionalStateStore<T>(
    context: Context,
    databaseName: String,
    private val emptyState: () -> T,
    private val decode: (String) -> T,
    private val encode: (T) -> String
) : SQLiteOpenHelper(context.applicationContext, databaseName, null, 1) {
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE snapshot (id INTEGER PRIMARY KEY CHECK (id=1), payload TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("当前版本无法升级此工具的数据，请保留原数据并更新应用")
    }

    suspend fun load(): T = withContext(Dispatchers.IO) { read(readableDatabase) }

    protected suspend fun update(transform: (T) -> T): T = withContext(Dispatchers.IO) {
        val updated = writableDatabase.transaction {
            val next = transform(read(this))
            val values = ContentValues().apply {
                put("id", 1)
                put("payload", encode(next))
            }
            check(insertWithOnConflict("snapshot", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                "本机保存失败，请检查可用空间后重试"
            }
            next
        }
        // A transaction can finish after its initiating page was cancelled. Its replacement still reloads.
        revision.update { it + 1 }
        updated
    }

    /** Recovery intentionally does not decode a corrupt or unsupported payload. */
    suspend fun reset(): T = withContext(Dispatchers.IO) {
        writableDatabase.transaction { delete("snapshot", "id=1", null) }
        revision.update { it + 1 }
        emptyState()
    }

    private fun read(db: SQLiteDatabase): T =
        db.query("snapshot", arrayOf("payload"), "id=1", null, null, null, null).use { cursor ->
            if (cursor.moveToFirst()) decode(cursor.getString(0)) else emptyState()
        }
}
