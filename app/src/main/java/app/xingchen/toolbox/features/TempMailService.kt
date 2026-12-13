package app.xingchen.toolbox.features

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** Errors contain fixed UI text only. Provider response bodies and request URLs are never logged. */
class TempMailServiceException(val kind: Kind, message: String) : IOException(message) {
    enum class Kind { NETWORK, CHALLENGE, RATE_LIMIT, EXPIRED, RESPONSE }
}

/** Independent HTTPS client. Cookies stay in memory and are scoped by host, never system-wide. */
class TempMailService {
    private val client = TempMailHttpClient()
    private val monitorMutex = Mutex()
    private var monitorSession: String? = null
    private var monitorAddresses: Set<String> = emptySet()

    suspend fun domains(provider: TempMailProvider): List<String> = safeRequest {
        when (provider) {
            TempMailProvider.ORIGINAL -> TempMailCodec.originalDomains(client.get("$ORIGINAL_API/v4/domains"))
            TempMailProvider.YM -> TempMailCodec.ymDomains(client.get("$YM/", html = true))
        }
    }

    suspend fun create(provider: TempMailProvider, prefix: String, domain: String): TempMailbox = safeRequest {
        val name = if (prefix.isBlank()) randomPrefix() else TempMailCodec.prefix(prefix)
        val normalized = TempMailCodec.address("$name@$domain")
        when (provider) {
            TempMailProvider.ORIGINAL -> {
                val body = JSONObject().put("name", name).put("domain", normalized.substringAfter('@'))
                    .put("min_name_length", 10).put("max_name_length", 12)
                val created = TempMailCodec.originalCreated(client.post("$ORIGINAL_API/v3/email/new", body))
                TempMailbox(UUID.randomUUID().toString(), provider, created.first, created.second)
            }
            TempMailProvider.YM -> {
                val body = JSONObject().put("prefix", name).put("domain", normalized.substringAfter('@'))
                val address = TempMailCodec.ymCreated(client.post("$YM/mailbox/create", body))
                TempMailbox(UUID.randomUUID().toString(), provider, address)
            }
        }
    }

    suspend fun openYm(address: String, mode: TempMailMode): Pair<TempMailbox, List<TempMailMessage>> {
        require(mode != TempMailMode.GENERATED) { "请使用生成按钮创建新邮箱" }
        val box = TempMailbox(UUID.randomUUID().toString(), TempMailProvider.YM, TempMailCodec.address(address), mode = mode)
        return box to inbox(box)
    }

    suspend fun inbox(box: TempMailbox): List<TempMailMessage> = safeRequest {
        val address = path(TempMailCodec.address(box.address))
        when (box.provider) {
            TempMailProvider.ORIGINAL -> {
                val originalAddress = address.replace("%40", "@")
                TempMailCodec.originalMessages(client.get("$ORIGINAL_API/v3/email/$originalAddress/messages"))
            }
            TempMailProvider.YM -> when (box.mode) {
                TempMailMode.GENERATED -> TempMailCodec.ymMessages(client.get("$YM/mailbox/$address/emails"), generatedInbox = true)
                TempMailMode.CUSTOM -> TempMailCodec.ymMessages(client.get("$YM/ym/emails/$address"))
                TempMailMode.EXISTING -> TempMailCodec.ymMessages(client.get("$YM/mail-1/emails/$address"))
            }
        }
    }

    suspend fun detail(box: TempMailbox, message: TempMailMessage): TempMailMessage = safeRequest {
        if (box.provider == TempMailProvider.ORIGINAL) return@safeRequest message
        val prefix = when (box.mode) {
            TempMailMode.GENERATED -> ""; TempMailMode.CUSTOM -> "/ym"; TempMailMode.EXISTING -> "/mail-1"
        }
        TempMailCodec.ymDetail(client.get("$YM$prefix/email/${path(message.id)}/json"))
    }

    /** Mirrors /mail-2 with a fresh session read from that page; no hardcoded or shared session IDs. */
    suspend fun monitorYm(boxes: List<TempMailbox>): List<TempMailMessage> = safeRequest {
        monitorMutex.withLock {
            val addresses = boxes.filter { it.provider == TempMailProvider.YM }.map { TempMailCodec.address(it.address) }.toSet()
            require(addresses.size <= TempMailCodec.MAX_WATCH) { "最多同时监控 ${TempMailCodec.MAX_WATCH} 个邮箱" }
            if (addresses.isEmpty()) return@withLock emptyList()
            var session = monitorSession
            if (session == null || monitorAddresses != addresses) {
                // Each configuration gets its own session; never mutate a session supplied by another user.
                session = TempMailCodec.ymMonitorSession(client.get("$YM/mail-2", html = true))
                val added = TempMailCodec.ymSuccess(client.post("$YM/mail-2/add-emails", JSONObject()
                    .put("sessionId", session).put("emailText", addresses.joinToString("\n"))))
                require((added.optJSONArray("invalidEmails")?.length() ?: 0) == 0) {
                    "云梦批量监控拒绝了部分地址，请核对域名和邮箱格式后重试"
                }
                monitorSession = session
                monitorAddresses = addresses
            }
            try {
                TempMailCodec.ymMessages(client.get("$YM/mail-2/emails?sessionId=${path(requireNotNull(session))}"))
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) {
                monitorSession = null
                monitorAddresses = emptySet()
                throw error
            }
        }
    }

    suspend fun monitorYmDetail(message: TempMailMessage): TempMailMessage = safeRequest {
        TempMailCodec.ymDetail(client.get("$YM/mail-2/email/${path(message.id)}/json"))
    }

    private suspend fun <T> safeRequest(block: suspend () -> T): T {
        try {
            XingchenBackend.requireOnlineAllowed(XingchenApplication.appContext())
            return block()
        }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (safe: TempMailServiceException) { throw safe }
        catch (invalid: IllegalArgumentException) { throw invalid }
        catch (_: Exception) { throw TempMailServiceException(TempMailServiceException.Kind.RESPONSE, "邮箱响应暂时无法读取，请稍后重试") }
    }

    private fun randomPrefix(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        val random = SecureRandom()
        return "xc" + (0 until 12).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }

    companion object {
        private const val ORIGINAL_API = "https://api.internal.temp-mail.io/api"
        private const val YM = "https://ym-mail.ymmynb.com"
        private fun path(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
    }
}

private class TempMailHttpClient {
    private val cookies = CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)
    private val cookieLock = Any()

    suspend fun get(url: String, html: Boolean = false): String = request(url, null, html)
    suspend fun post(url: String, body: JSONObject): String = request(url, body.toString().toByteArray(Charsets.UTF_8), false)

    private suspend fun request(url: String, body: ByteArray?, html: Boolean): String = suspendCancellableCoroutine { pending ->
        val active = AtomicReference<HttpURLConnection?>()
        val worker = workers.submit {
            try {
                var current = URI(url)
                val initial = current
                var result: String? = null
                for (redirect in 0..3) {
                    if (!pending.isActive || Thread.currentThread().isInterrupted) return@submit
                    checkOrigin(current)
                    val connection = current.toURL().openConnection() as HttpURLConnection
                    active.set(connection)
                    if (!pending.isActive) { connection.disconnect(); return@submit }
                    try {
                        connection.connectTimeout = 15_000
                        connection.readTimeout = 20_000
                        connection.instanceFollowRedirects = false
                        connection.useCaches = false
                        connection.setRequestProperty("Accept", if (html) "text/html" else "application/json")
                        connection.setRequestProperty("Accept-Encoding", "gzip")
                        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Xingchen/0.4 TempMail")
                        connection.setRequestProperty("Origin", if (current.host == "ym-mail.ymmynb.com") "https://ym-mail.ymmynb.com" else "https://temp-mail.io")
                        connection.setRequestProperty("Referer", if (current.host == "ym-mail.ymmynb.com") "https://ym-mail.ymmynb.com/" else "https://temp-mail.io/")
                        if (current.host == "api.internal.temp-mail.io") {
                            connection.setRequestProperty("Application-Name", "web")
                            connection.setRequestProperty("Application-Version", "4.0.0")
                        }
                        val cookieHeaders = synchronized(cookieLock) { cookies.get(current, emptyMap()) }
                        cookieHeaders.forEach { (name, values) -> connection.setRequestProperty(name, values.joinToString("; ")) }
                        if (body != null) {
                            connection.requestMethod = "POST"
                            connection.doOutput = true
                            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                            connection.setFixedLengthStreamingMode(body.size)
                            connection.outputStream.use { it.write(body) }
                        }
                        val status = connection.responseCode
                        synchronized(cookieLock) { cookies.put(current, connection.headerFields.filterKeys { it != null }) }
                        if (status in setOf(301, 302, 303, 307, 308)) {
                            if (body != null || redirect == 3) throw TempMailServiceException(TempMailServiceException.Kind.RESPONSE, "邮箱服务地址发生变化，请稍后重试")
                            val location = connection.getHeaderField("Location") ?: throw IOException()
                            val next = current.resolve(location)
                            if (next.host != initial.host) throw TempMailServiceException(TempMailServiceException.Kind.RESPONSE, "邮箱服务地址发生变化，请稍后重试")
                            current = next
                            continue
                        }
                        when (status) {
                            400, 422 -> throw TempMailServiceException(TempMailServiceException.Kind.RESPONSE, "邮箱服务不接受当前参数，请核对前缀与域名后重试")
                            401, 403 -> throw TempMailServiceException(TempMailServiceException.Kind.CHALLENGE, "服务要求站点验证或当前网络受限，请稍后重试或更换来源")
                            404, 410 -> throw TempMailServiceException(TempMailServiceException.Kind.EXPIRED, "邮箱或邮件不存在，可能已过期，请刷新或重新生成")
                            429 -> throw TempMailServiceException(TempMailServiceException.Kind.RATE_LIMIT, "邮箱服务限制了请求频率，请稍后手动重试")
                        }
                        if (status !in 200..299) throw TempMailServiceException(TempMailServiceException.Kind.RESPONSE, "邮箱服务暂时不可用（HTTP $status），请稍后重试")
                        if (connection.contentLengthLong > TempMailCodec.MAX_RESPONSE_BYTES) throw TempMailServiceException(TempMailServiceException.Kind.RESPONSE, "邮箱响应过大，请稍后重试")
                        val contentType = connection.contentType.orEmpty()
                        if (!html && !contentType.contains("json", ignoreCase = true)) throw TempMailServiceException(
                            TempMailServiceException.Kind.CHALLENGE, "服务返回了验证页面，请稍后重试或更换来源")
                        val buffer = ByteArray(8192)
                        val output = ByteArrayOutputStream()
                        val stream = if (connection.contentEncoding.equals("gzip", true)) GZIPInputStream(connection.inputStream) else connection.inputStream
                        stream.use { input ->
                            while (true) {
                                if (!pending.isActive || Thread.currentThread().isInterrupted) return@submit
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (output.size() + count > TempMailCodec.MAX_RESPONSE_BYTES) throw TempMailServiceException(
                                    TempMailServiceException.Kind.RESPONSE, "邮箱响应过大，请稍后重试")
                                output.write(buffer, 0, count)
                            }
                        }
                        result = output.toString(Charsets.UTF_8.name())
                        break
                    } finally {
                        active.compareAndSet(connection, null)
                        connection.disconnect()
                    }
                }
                if (pending.isActive) pending.resume(result ?: throw TempMailServiceException(TempMailServiceException.Kind.RESPONSE, "邮箱服务未返回内容"))
            } catch (safe: TempMailServiceException) {
                if (pending.isActive) pending.resumeWithException(safe)
            } catch (_: Exception) {
                if (pending.isActive) pending.resumeWithException(TempMailServiceException(TempMailServiceException.Kind.NETWORK, "连接邮箱服务失败，请检查网络后重试"))
            }
        }
        pending.invokeOnCancellation {
            active.getAndSet(null)?.disconnect()
            worker.cancel(true)
        }
    }

    companion object {
        private val workers = Executors.newFixedThreadPool(3) { work ->
            Thread(work, "xingchen-temp-mail-http").apply { isDaemon = true }
        }
    }

    private fun checkOrigin(uri: URI) {
        require(uri.scheme == "https" && uri.rawUserInfo == null && uri.port in setOf(-1, 443) && uri.host in setOf(
            "temp-mail.io", "api.internal.temp-mail.io", "ym-mail.ymmynb.com")) { "不支持的邮箱服务地址" }
    }
}
