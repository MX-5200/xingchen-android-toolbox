package app.xingchen.toolbox.features

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Only mailbox access metadata is retained. Message bodies are session memory only. */
class TempMailHistoryStore private constructor(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "temp-mail-history-v1.enc"))
    private val mutex = Mutex()

    suspend fun load(): List<TempMailbox> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val data = try { file.readFully() } catch (missing: java.io.FileNotFoundException) { return@withLock emptyList() }
                require(data.size in 32..MAX_CIPHERTEXT) { "邮箱历史格式异常" }
                require(data[0].toInt() == 1) { "邮箱历史版本不支持" }
                val ivSize = data[1].toInt() and 0xff
                require(ivSize == 12 && data.size > ivSize + 18) { "邮箱历史格式异常" }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, data.copyOfRange(2, 2 + ivSize)))
                cipher.updateAAD(AAD)
                val plain = cipher.doFinal(data.copyOfRange(2 + ivSize, data.size))
                try { decode(plain.toString(Charsets.UTF_8)) } finally { plain.fill(0) }
            } catch (error: Exception) {
                // Never expose the caught exception: provider responses/keystore paths may carry secrets.
                throw IllegalStateException("无法解密本机邮箱历史。请重试；重装或密钥丢失后需重新添加邮箱。", error)
            }
        }
    }

    suspend fun save(mailboxes: List<TempMailbox>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(mailboxes.size <= TempMailCodec.MAX_HISTORY) { "最多保存 ${TempMailCodec.MAX_HISTORY} 个邮箱" }
            val plain = encode(mailboxes).toByteArray(Charsets.UTF_8)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
                cipher.updateAAD(AAD)
                val encrypted = cipher.doFinal(plain)
                val payload = byteArrayOf(1, cipher.iv.size.toByte()) + cipher.iv + encrypted
                require(payload.size <= MAX_CIPHERTEXT) { "邮箱历史超出本机保存上限" }
                val stream = file.startWrite()
                try { stream.write(payload); file.finishWrite(stream) }
                catch (error: Exception) { file.failWrite(stream); throw error }
            } catch (_: Exception) {
                throw IllegalStateException("本机邮箱历史未能加密保存，请重试。当前邮箱仍可在本页使用。")
            } finally { plain.fill(0) }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) { mutex.withLock { file.delete() } }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "Mailbox history key is unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(256)
                .build())
        }.generateKey()
    }

    private fun encode(boxes: List<TempMailbox>): String {
        val items = JSONArray()
        boxes.forEach { box ->
            val normalized = TempMailCodec.address(box.address)
            require(box.key.length in 1..120 && box.token.length <= 4096) { "邮箱凭据格式异常" }
            items.put(JSONObject().put("key", box.key).put("provider", box.provider.name).put("address", normalized)
                .put("token", box.token).put("mode", box.mode.name).put("createdAt", box.createdAt).put("watch", box.watch))
        }
        return JSONObject().put("version", 1).put("mailboxes", items).toString()
    }

    private fun decode(json: String): List<TempMailbox> {
        val root = TempMailCodec.objectJson(json)
        require(root.getInt("version") == 1) { "邮箱历史版本不支持" }
        val items = root.getJSONArray("mailboxes")
        require(items.length() <= TempMailCodec.MAX_HISTORY) { "邮箱历史超出上限" }
        return (0 until items.length()).map { index ->
            val obj = items.getJSONObject(index)
            val key = obj.getString("key")
            val token = obj.getString("token")
            require(key.length in 1..120 && token.length <= 4096) { "邮箱凭据格式异常" }
            TempMailbox(key, TempMailProvider.valueOf(obj.getString("provider")), TempMailCodec.address(obj.getString("address")), token,
                TempMailMode.valueOf(obj.getString("mode")), obj.getLong("createdAt"), obj.getBoolean("watch"))
        }.also { boxes -> require(boxes.map(TempMailbox::key).distinct().size == boxes.size) }
    }

    companion object {
        private const val ALIAS = "xingchen.temp-mail.history.v1"
        private const val MAX_CIPHERTEXT = 256 * 1024
        private val AAD = "xingchen/temp-mail/history/v1".toByteArray(Charsets.UTF_8)
        @Volatile private var instance: TempMailHistoryStore? = null
        fun get(context: Context): TempMailHistoryStore = instance ?: synchronized(this) {
            instance ?: TempMailHistoryStore(context).also { instance = it }
        }
    }
}
