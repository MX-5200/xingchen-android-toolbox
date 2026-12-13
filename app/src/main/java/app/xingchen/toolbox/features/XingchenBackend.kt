package app.xingchen.toolbox.features

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import app.xingchen.toolbox.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class XingchenAccount(val id: String, val email: String, val role: String)
internal data class XingchenNotice(val id: Long, val title: String, val body: String, val pinned: Boolean, val updatedAt: String)
internal data class XingchenPrivacy(val version: String, val items: List<String>, val contact: String)
internal data class XingchenSession(val token: String, val user: XingchenAccount)
internal class BackendProblem(val status: Int, val code: String, message: String) : IllegalStateException(message)

/** HTTPS application backend. No server-side secret is embedded in the APK. */
internal object XingchenBackend {
    private const val BASE = "https://xcapp.xczy.cc.cd"
    private const val PREFS = "xingchen_backend_v1"
    private const val TOKEN_FILE = "xingchen-account-v1.enc"
    private const val KEY_ALIAS = "xingchen.backend.token.v1"
    private val aad = "xingchen/backend/token/v1".toByteArray(Charsets.UTF_8)
    @Volatile private var validatedAt = 0L
    @Volatile private var cachedUser: XingchenAccount? = null

    @Synchronized
    fun deviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = prefs.getString("install_id", null)?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }
            ?: UUID.randomUUID().toString().also { prefs.edit().putString("install_id", it).apply() }
        return current
    }

    suspend fun privacy(context: Context): XingchenPrivacy = withContext(Dispatchers.IO) {
        val root = request(context, "/api/v1/privacy", null, token = null)
        val items = root.optJSONArray("items") ?: JSONArray()
        XingchenPrivacy(root.optString("version"), (0 until items.length()).map { items.optString(it) }, root.optString("contact"))
    }

    suspend fun requestCode(context: Context, email: String, register: Boolean, privacyVersion: String) = withContext(Dispatchers.IO) {
        request(context, "/api/v1/auth/code/${if (register) "register" else "login"}",
            JSONObject().put("email", email.trim()).put("privacy_version", privacyVersion), token = null)
        Unit
    }

    suspend fun authenticate(context: Context, email: String, code: String, register: Boolean, privacyVersion: String): XingchenAccount = withContext(Dispatchers.IO) {
        val root = request(context, "/api/v1/auth/${if (register) "register" else "login"}",
            JSONObject().put("email", email.trim()).put("code", code.trim()).put("privacy_version", privacyVersion), token = null)
        val token = root.optString("token").takeIf { it.length >= 40 } ?: error("登录响应无效")
        val u = root.optJSONObject("user") ?: error("登录响应无效")
        val user = XingchenAccount(u.optString("id"), u.optString("email"), u.optString("role"))
        saveSession(context, XingchenSession(token, user))
        cachedUser = user; validatedAt = System.currentTimeMillis()
        user
    }

    suspend fun currentAccount(context: Context): XingchenAccount? = withContext(Dispatchers.IO) { readSession(context)?.user }

    suspend fun logout(context: Context) = withContext(Dispatchers.IO) {
        val session = readSession(context)
        try { if (session != null) request(context, "/api/v1/auth/logout", JSONObject(), session.token) } finally {
            AtomicFile(File(context.applicationContext.noBackupFilesDir, TOKEN_FILE)).delete()
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("validated_at").apply()
            cachedUser = null; validatedAt = 0L
        }
    }

    suspend fun announcements(context: Context): List<XingchenNotice> = withContext(Dispatchers.IO) {
        try {
            val arr = request(context, "/api/v1/notices", null, token = null).optJSONArray("announcements") ?: JSONArray()
            val items = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { n ->
                XingchenNotice(n.optLong("id"), n.optString("title"), n.optString("body"), n.optBoolean("pinned"), n.optString("updated_at"))
            } }
            cacheNotices(context, items)
            items
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
          catch (error: Exception) {
            cachedNotices(context).ifEmpty { throw error }
        }
    }

    suspend fun feedbackHistory(context: Context): List<String> = withContext(Dispatchers.IO) {
        val session = readSession(context) ?: error("请先登录")
        val items = request(context, "/api/v1/feedback", null, session.token).optJSONArray("feedback") ?: JSONArray()
        (0 until items.length()).map { index ->
            val item = items.getJSONObject(index)
            "${item.optString("created_at")} · ${item.optString("status")}\n${item.optString("message")}\n回复：${item.optString("admin_reply").takeUnless { it == "null" || it.isBlank() } ?: "暂无回复"}"
        }
    }

    suspend fun submitFeedback(context: Context, category: String, message: String) = withContext(Dispatchers.IO) {
        val session = readSession(context) ?: error("请先登录后提交反馈")
        request(context, "/api/v1/feedback", JSONObject().put("category", category).put("message", message), session.token)
        Unit
    }

    /** Fail closed for app network features; local tools do not call this gate. */
    suspend fun requireOnlineAllowed(context: Context) = withContext(Dispatchers.IO) {
        val session = readSession(context) ?: error("联网功能需要先登录：请在“我的 → 公告与账号”完成邮箱验证。离线工具仍可使用。")
        val now = System.currentTimeMillis()
        if (cachedUser != null && validatedAt > now - 60_000) return@withContext
        try {
            val root = request(context, "/api/v1/auth/me", null, session.token)
            val user = root.optJSONObject("user") ?: error("登录状态无效")
            cachedUser = XingchenAccount(user.optString("id"), user.optString("email"), user.optString("role"))
            validatedAt = now
        } catch (error: Exception) {
            cachedUser = null; validatedAt = 0L
            throw error
        }
    }

    suspend fun aiCall(context: Context, path: String, body: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        require(path.startsWith("/ai/"))
        val session = readSession(context) ?: error("请先登录后使用默认 AI 和额度功能")
        request(context, "/api/v1$path", body, session.token)
    }

    suspend fun event(context: Context, name: String) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("statistics_opt_in", false)) return@withContext
        val session = readSession(context) ?: return@withContext
        try { request(context, "/api/v1/events", JSONObject().put("event", name), session.token) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { /* Optional statistics must not affect the user's action. */ }
    }

    private suspend fun request(context: Context, path: String, body: JSONObject?, token: String?): JSONObject {
        return kotlinx.coroutines.suspendCancellableCoroutine { pending ->
        val worker = java.util.concurrent.atomic.AtomicReference<Thread?>()
        val active = java.util.concurrent.atomic.AtomicReference<HttpURLConnection?>()
        val thread = Thread {
        try {
            if (!pending.isActive) return@Thread
            val result = blockingRequest(context, path, body, token, active)
            if (pending.isActive) pending.resumeWith(Result.success(result))
        } catch (e: Exception) { if (pending.isActive) pending.resumeWith(Result.failure(e)) }
        }.apply { isDaemon = true; name = "xingchen-account-http" }
        worker.set(thread)
        pending.invokeOnCancellation { active.getAndSet(null)?.disconnect(); worker.get()?.interrupt() }
        thread.start()
        }
    }

    private fun blockingRequest(context: Context, path: String, body: JSONObject?, token: String?, active: java.util.concurrent.atomic.AtomicReference<HttpURLConnection?>): JSONObject {
        val connection = URL(BASE + path).openConnection() as HttpURLConnection
        active.set(connection)
        try {
            connection.connectTimeout = 12_000; connection.readTimeout = if (path.contains("/ai/")) 60_000 else 15_000
            connection.instanceFollowRedirects = false
            connection.requestMethod = if (body == null) "GET" else "POST"
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("X-Xingchen-Device", deviceId(context))
            connection.setRequestProperty("X-Xingchen-App-Version", BuildConfig.VERSION_NAME.take(40))
            connection.setRequestProperty("X-Xingchen-Android-API", Build.VERSION.SDK_INT.toString())
            token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                require(bytes.size <= 16 * 1024) { "请求内容过大" }
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(4096)
                while (true) { val count = input.read(buffer); if (count < 0) break; require(out.size() + count <= 2 * 1024 * 1024) { "服务响应过大" }; out.write(buffer, 0, count) }
                out.toByteArray()
            } ?: ByteArray(0)
            val result = runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }.getOrElse { JSONObject() }
            if (code !in 200..299 || !result.optBoolean("ok")) {
                val message = result.optString("message").takeIf { it.isNotBlank() } ?: "服务暂不可用（HTTP $code）"
                if (code == 401) { cachedUser = null; validatedAt = 0L }
                throw BackendProblem(code, result.optString("error"), message)
            }
            return result
        } finally { active.compareAndSet(connection, null); connection.disconnect() }
    }

    private fun saveSession(context: Context, session: XingchenSession) {
        val plain = JSONObject().put("token", session.token).put("id", session.user.id).put("email", session.user.email).put("role", session.user.role)
            .toString().toByteArray(Charsets.UTF_8)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(create = true)); cipher.updateAAD(aad)
            val encrypted = cipher.doFinal(plain)
            val payload = byteArrayOf(1, cipher.iv.size.toByte()) + cipher.iv + encrypted
            val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, TOKEN_FILE))
            val output = file.startWrite()
            try { output.write(payload); file.finishWrite(output) } catch (error: Exception) { file.failWrite(output); throw error }
        } finally { plain.fill(0) }
    }

    private fun readSession(context: Context): XingchenSession? = try {
        val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, TOKEN_FILE))
        val data = file.readFully()
        require(data.size in 32..8192 && data[0].toInt() == 1 && (data[1].toInt() and 0xff) == 12)
        val ivSize = data[1].toInt() and 0xff
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, data.copyOfRange(2, 2 + ivSize))); cipher.updateAAD(aad)
        val plain = cipher.doFinal(data.copyOfRange(2 + ivSize, data.size))
        try {
            val root = JSONObject(plain.toString(Charsets.UTF_8)); val token = root.getString("token")
            XingchenSession(token, XingchenAccount(root.getString("id"), root.getString("email"), root.getString("role")))
        } finally { plain.fill(0) }
    } catch (_: java.io.FileNotFoundException) { null }
      catch (_: Exception) { AtomicFile(File(context.applicationContext.noBackupFilesDir, TOKEN_FILE)).delete(); null }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "登录密钥不可用" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).setKeySize(256).build())
        }.generateKey()
    }

    private fun cacheNotices(context: Context, items: List<XingchenNotice>) {
        val array = JSONArray(); items.forEach { array.put(JSONObject().put("id",it.id).put("title",it.title).put("body",it.body).put("pinned",it.pinned).put("updated_at",it.updatedAt)) }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("notices", array.toString()).apply()
    }
    private fun cachedNotices(context: Context): List<XingchenNotice> = runCatching {
        val a=JSONArray(context.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getString("notices","[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { n -> XingchenNotice(n.getLong("id"),n.getString("title"),n.getString("body"),n.getBoolean("pinned"),n.optString("updated_at")) } }
    }.getOrDefault(emptyList())
}
