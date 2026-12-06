package app.xingchen.toolbox.features

import android.content.Context

internal class LedgerStore private constructor(context: Context) : TransactionalStateStore<LedgerState>(
    context, "ledger.db", ::LedgerState, LedgerCodec::decode, LedgerCodec::encode
) {
    suspend fun save(entry: LedgerEntry): LedgerState = update { LedgerEngine.save(it, entry) }

    suspend fun delete(id: String): LedgerState = update { LedgerEngine.delete(it, id) }

    companion object {
        @Volatile private var instance: LedgerStore? = null

        fun get(context: Context): LedgerStore = instance ?: synchronized(this) {
            instance ?: LedgerStore(context.applicationContext).also { instance = it }
        }
    }
}
