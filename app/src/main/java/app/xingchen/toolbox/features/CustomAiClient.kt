package app.xingchen.toolbox.features

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class CustomAiConfig(val endpoint: String, val model: String, val protocol: AiProtocol, val key: String) {
    override fun toString() = "CustomAiConfig(protocol=$protocol, key=[redacted])"
}
internal object CustomAiClient {
    private const val ALIAS = "xingchen.custom.ai.v1"
    private val aad = "xingchen/custom-ai/v1".toByteArray()
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "custom-ai.enc"))
    suspend fun save(context: Context, config: CustomAiConfig) = withContext(Dispatchers.IO) {
        AiWire.endpoint(config.endpoint)
        require(config.key.length in 1..4096 && config.key.none { it <= ' ' || it == '\u007f' }) { "API 密钥格式无效" }
        require(config.model.length in 1..200)
        val bytes = JSONObject().put("endpoint", config.endpoint).put("model", config.model).put("protocol", config.protocol.name).put("key", config.key).toString().toByteArray()
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key(true)); cipher.updateAAD(aad)
            val encrypted = cipher.doFinal(bytes)
            val target = file(context); val out = target.startWrite()
            try { out.write(byteArrayOf(1) + cipher.iv + encrypted); target.finishWrite(out) }
            catch (e: Exception) { target.failWrite(out); throw e }
        } finally { bytes.fill(0) }
    }
    suspend fun load(context: Context): CustomAiConfig? = withContext(Dispatchers.IO) {
        val bytes = try { file(context).readFully() } catch (_: java.io.FileNotFoundException) { return@withContext null }
        require(bytes.size in 30..16384 && bytes[0].toInt() == 1) { "AI 配置格式异常，请重新设置" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes.copyOfRange(1,13))); cipher.updateAAD(aad)
        val plain = cipher.doFinal(bytes.copyOfRange(13, bytes.size))
        try { val j = JSONObject(plain.toString(Charsets.UTF_8)); CustomAiConfig(j.getString("endpoint"), j.getString("model"), AiProtocol.valueOf(j.getString("protocol")), j.getString("key")) }
        finally { plain.fill(0) }
    }
    suspend fun clear(context: Context) = withContext(Dispatchers.IO) { file(context).delete() }
    suspend fun generate(context: Context, config: CustomAiConfig, turns: List<AiTurn>): String {
        require(config.key.length in 1..4096 && config.key.none { it <= ' ' || it == '\u007f' }) { "API 密钥格式无效" }
        XingchenBackend.requireOnlineAllowed(context)
        val active = java.util.concurrent.atomic.AtomicReference<HttpURLConnection?>()
        return kotlinx.coroutines.coroutineScope {
        val task = async(Dispatchers.IO) {
        runInterruptible {
            val endpoint = AiWire.endpoint(config.endpoint)
            val host = URL(endpoint).host
            require(InetAddress.getAllByName(host).all { !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isSiteLocalAddress && !it.isLinkLocalAddress && !it.isMulticastAddress }) { "不支持本地或私网 AI 地址" }
            val conn = URL(endpoint).openConnection() as HttpURLConnection
            active.set(conn)
            try {
                conn.connectTimeout = 12000; conn.readTimeout = 60000; conn.instanceFollowRedirects = false
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                when (config.protocol) {
                    AiProtocol.ANTHROPIC -> { conn.setRequestProperty("x-api-key", config.key); conn.setRequestProperty("anthropic-version", "2023-06-01") }
                    AiProtocol.GEMINI -> conn.setRequestProperty("x-goog-api-key", config.key)
                    else -> conn.setRequestProperty("Authorization", "Bearer ${config.key}")
                }
                val body = AiWire.payload(config.protocol, config.model, turns).toString().toByteArray()
                require(body.size <= 64 * 1024) { "对话过长，请新建会话" }
                conn.outputStream.use { it.write(body) }
                require(conn.responseCode in 200..299) { "AI 服务请求失败（HTTP ${conn.responseCode}）；请核对协议、完整接口地址和模型" }
                val bytes = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
                    while (true) { if (Thread.currentThread().isInterrupted) throw InterruptedException(); val n=input.read(buffer); if (n<0) break; require(out.size()+n<=2*1024*1024) { "AI 响应过大" }; out.write(buffer,0,n) }; out.toByteArray()
                }
                AiWire.answer(config.protocol, JSONObject(bytes.toString(Charsets.UTF_8)))
            } finally { active.compareAndSet(conn, null); conn.disconnect() }
        }
        }
        try { task.await() }
        finally { if (!isActive) active.getAndSet(null)?.disconnect() }
        }
    }
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "AI 密钥不可用，请重新设置" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
}
