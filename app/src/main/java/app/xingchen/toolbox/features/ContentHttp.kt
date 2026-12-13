package app.xingchen.toolbox.features

import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class ContentHttpResponse(val url: String, val bytes: ByteArray, val type: String) {
    fun text(): String {
        val encoding = Regex("charset=([^;\\s]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)?.trim('"', '\'')
        val charset = encoding?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        return String(bytes, charset)
    }
}

/** Bounded blocking HTTP with cancellation wired to the active connection and worker. */
internal object ContentHttp {
    private val workers = Executors.newFixedThreadPool(4) { work -> Thread(work, "xingchen-content-http").apply { isDaemon = true } }
    const val USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

    suspend fun get(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Int = 6 * 1024 * 1024,
                    urlGuard: ((String) -> Unit)? = null): ContentHttpResponse {
        XingchenBackend.requireOnlineAllowed(XingchenApplication.appContext())
        return suspendCancellableCoroutine { pending ->
        val active = AtomicReference<HttpURLConnection?>()
        val worker = workers.submit {
            try {
                var target = ContentCodec.webUrl(url)
                urlGuard?.invoke(target)
                var result: ContentHttpResponse? = null
                for (hop in 0..5) {
                    if (!pending.isActive) return@submit
                    val connection = URL(target).openConnection() as HttpURLConnection
                    active.set(connection)
                    if (!pending.isActive) { connection.disconnect(); return@submit }
                    try {
                        connection.connectTimeout = 12000
                        connection.readTimeout = 18000
                        connection.instanceFollowRedirects = false
                        connection.setRequestProperty("User-Agent", USER_AGENT)
                        connection.setRequestProperty("Accept", "application/json,text/html,text/plain,*/*")
                        connection.setRequestProperty("Accept-Encoding", "gzip")
                        headers.forEach { (name, value) ->
                            require(name.isNotBlank() && name.none { it <= ' ' || it == ':' } && value.none { it == '\r' || it == '\n' }) { "请求头无效" }
                            connection.setRequestProperty(name, value)
                        }
                        val status = connection.responseCode
                        if (status in setOf(301, 302, 303, 307, 308)) {
                            require(hop < 5) { "来源重定向次数过多" }
                            val location = connection.getHeaderField("Location") ?: error("来源缺少跳转地址")
                            target = ContentCodec.webUrl(URL(URL(target), location).toString())
                            urlGuard?.invoke(target)
                            continue
                        }
                        if (status !in 200..299) throw IOException("来源请求失败（HTTP $status），请重试或切换来源")
                        require(connection.contentLengthLong <= maxBytes) { "来源返回内容过大" }
                        val stream = if (connection.contentEncoding.equals("gzip", true)) GZIPInputStream(connection.inputStream) else connection.inputStream
                        val bytes = stream.use { input ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(16384)
                            while (true) {
                                if (!pending.isActive || Thread.currentThread().isInterrupted) return@submit
                                val count = input.read(buffer)
                                if (count < 0) break
                                require(output.size() + count <= maxBytes) { "来源返回内容超过大小限制" }
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        }
                        result = ContentHttpResponse(target, bytes, connection.contentType.orEmpty())
                        break
                    } finally {
                        active.compareAndSet(connection, null)
                        connection.disconnect()
                    }
                }
                if (pending.isActive) pending.resume(result ?: error("来源没有返回内容"))
            } catch (error: Exception) {
                if (pending.isActive) pending.resumeWithException(error)
            }
        }
        pending.invokeOnCancellation { active.getAndSet(null)?.disconnect(); worker.cancel(true) }
        }
    }

    suspend fun text(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Int = 6 * 1024 * 1024,
                     urlGuard: ((String) -> Unit)? = null): String = get(url, headers, maxBytes, urlGuard).text()
}
