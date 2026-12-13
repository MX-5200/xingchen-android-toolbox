package app.xingchen.toolbox.features

import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

internal object VideoParserHttp {
    suspend fun get(input: String, headers: Map<String, String>, maxBytes: Int): Pair<String, String> = coroutineScope {
        XingchenBackend.requireOnlineAllowed(XingchenApplication.appContext())
        val active = AtomicReference<HttpURLConnection?>()
        val task = async(Dispatchers.IO) {
            var address = input
            repeat(6) {
                ensureActive()
                val checked = VideoParseCodec.checkedPublicUrl(address)
                val uri = URI(checked)
                require(InetAddress.getAllByName(uri.host).all { !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isSiteLocalAddress && !it.isMulticastAddress }) { "拒绝本地或私网目标" }
                val conn = URL(checked).openConnection() as HttpURLConnection
                active.set(conn)
                try {
                    ensureActive()
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = 12_000; conn.readTimeout = 15_000
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) Chrome/131.0 Mobile Safari/537.36")
                    headers.forEach(conn::setRequestProperty)
                    val status = conn.responseCode
                    if (status in setOf(301,302,303,307,308)) {
                        val next = uri.resolve(conn.getHeaderField("Location") ?: error("重定向缺少地址"))
                        require(!(uri.scheme == "https" && next.scheme != "https")) { "拒绝 HTTPS 降级重定向" }
                        address = next.toString(); return@repeat
                    }
                    require(conn.contentLengthLong <= maxBytes) { "响应超过大小限制" }
                    val output = ByteArrayOutputStream()
                    (if (status in 200..299) conn.inputStream else conn.errorStream)?.use { stream ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            ensureActive()
                            val n = stream.read(buffer)
                            if (n < 0) break
                            require(output.size() + n <= maxBytes) { "响应超过大小限制" }
                            if (n > 0) output.write(buffer, 0, n)
                        }
                    }
                    require(status in 200..299) { "来源返回 HTTP $status" }
                    return@async address to output.toString("UTF-8")
                } finally { active.compareAndSet(conn, null); conn.disconnect() }
            }
            error("重定向次数过多")
        }
        try { task.await() }
        finally { if (!isActive) withContext(NonCancellable + Dispatchers.IO) { active.getAndSet(null)?.disconnect() } }
    }
}
