package app.xingchen.toolbox.features

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

object VideoParseEngine {
    enum class Mode(val label: String) { AUTO("智能匹配"), SHORT("短视频"), YTDLP("yt-dlp"), AGGREGATE("聚合解析") }
    private const val AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"

    private val initializationMutex = Mutex()
    private var youtubeInitialized = false

    suspend fun parse(context: Context, text: String, mode: Mode): ParsedVideo {
        val link = VideoParseCodec.link(text)
        if (mode == Mode.YTDLP) return ytInfo(context, link)
        val local = try { publicPage(link) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
        if (mode != Mode.AGGREGATE && local != null) return local
        val upstream = try { ytInfo(context, link) }
            catch (timeout: kotlinx.coroutines.TimeoutCancellationException) { if (local != null) null else throw timeout }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: LinkageError) { if (local != null) null else throw error }
            catch (error: Exception) { if (local != null) null else throw error }
        if (local != null && upstream != null) return local.copy(
            provider = "聚合 · ${local.provider} + ${upstream.provider}",
            formats = (local.formats + upstream.formats.map { it.copy(id = "yt:${it.id}") }).distinctBy { it.url },
            images = (local.images + upstream.images).distinct()
        )
        return upstream ?: local ?: error("未取得可用媒体")
    }

    suspend fun initialize(context: Context) = initializationMutex.withLock {
        if (youtubeInitialized) return@withLock
        runInterruptible(Dispatchers.IO) {
            YoutubeDL.init(context.applicationContext)
        }
        youtubeInitialized = true
    }

    suspend fun update(context: Context): String {
        initialize(context)
        return withTimeout(180_000) {
            runInterruptible(Dispatchers.IO) {
                val status = YoutubeDL.updateYoutubeDL(context.applicationContext)
                if (status == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE) "引擎已是最新版" else "yt-dlp 引擎已更新"
            }
        }
    }

    private suspend fun ytInfo(context: Context, link: String): ParsedVideo {
        initialize(context)
        val id = "parse-${UUID.randomUUID()}"
        val request = YoutubeDLRequest(link).addOption("--dump-single-json").addOption("--skip-download")
            .addOption("--no-playlist").addOption("--socket-timeout", 20).addOption("--retries", 1)
            .addOption("--no-warnings").addOption("--ignore-config")
        return try {
            val raw = withTimeout(120_000) { runInterruptible(Dispatchers.IO) { YoutubeDL.execute(request, id, null).out } }
            withContext(Dispatchers.Default) { VideoParseCodec.ytdlp(raw.trim(), link) }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                try { YoutubeDL.destroyProcessById(id) }
                catch (_: LinkageError) { /* A broken optional engine must not mask the parse result during cleanup. */ }
                catch (_: Exception) { /* Preserve the parse result when native process cleanup fails. */ }
            }
        }
    }

    private suspend fun publicPage(link: String): ParsedVideo? = withContext(Dispatchers.IO) {
        val uri = URI(link)
        val path = uri.path.orEmpty().lowercase()
        val headers = mapOf("User-Agent" to AGENT)
        if (listOf(".mp4", ".webm", ".m3u8", ".mov", ".mp3", ".m4a", ".flac", ".ogg").any(path::endsWith)) {
            val audio = listOf(".mp3", ".m4a", ".flac", ".ogg").any(path::endsWith)
            val ext = path.substringAfterLast('.')
            return@withContext ParsedVideo(link, uri.path.substringAfterLast('/').take(180).ifEmpty { "媒体文件" }, provider = "媒体直链",
                formats = listOf(ParsedVideoFormat("direct", if (audio) "音频原文件" else "媒体原文件", ext, link, !audio, true, headers = headers)), headers = headers)
        }
        val (resolved, html) = page(link)
        val host = URI(resolved).host.orEmpty()
        if (host.endsWith("iesdouyin.com") || host.endsWith("douyin.com")) {
            VideoParseCodec.douyin(html, link)?.let { return@withContext it }
        }
        if (host.endsWith("bilibili.com") || host == "b23.tv") {
            val bv = Regex("BV[0-9A-Za-z]{10}").find(resolved)?.value ?: Regex("BV[0-9A-Za-z]{10}").find(html)?.value
            if (bv != null) bilibili(bv, link)?.let { return@withContext it }
        }
        val document = Jsoup.parse(html, resolved)
        val title = document.selectFirst("meta[property=og:title]")?.attr("content")?.takeIf { it.isNotBlank() }
            ?: document.title().take(300).ifBlank { "分享作品" }
        val refs = mapOf("User-Agent" to AGENT, "Referer" to resolved)
        val urls = linkedSetOf<String>()
        document.select("meta[property=og:video],meta[property=og:video:url],meta[property=og:video:secure_url],meta[name=twitter:player:stream]").forEach {
            val url = document.baseUri().let { base -> URI(base).resolve(it.attr("content")).toString() }
            if (VideoParseCodec.validUrl(url)) urls += url
        }
        document.select("video[src],video source[src],audio[src],audio source[src]").forEach {
            val url = it.absUrl("src"); if (VideoParseCodec.validUrl(url)) urls += url
        }
        document.select("script[type=application/ld+json]").forEach { element ->
            fun visit(value: Any?, depth: Int = 0) {
                if (depth > 8) return
                when (value) {
                    is JSONObject -> {
                        if (value.optString("@type") in setOf("VideoObject", "AudioObject")) {
                            val url = value.optString("contentUrl"); if (VideoParseCodec.validUrl(url)) urls += url
                        }
                        value.keys().forEach { visit(value.opt(it), depth + 1) }
                    }
                    is org.json.JSONArray -> for (i in 0 until value.length().coerceAtMost(100)) visit(value.opt(i), depth + 1)
                }
            }
            runCatching { visit(org.json.JSONTokener(element.data()).nextValue()) }
        }
        if (urls.isEmpty()) return@withContext null
        ParsedVideo(link, title, provider = "公开网页 · 视频标签 / 结构化数据", formats = urls.take(20).mapIndexed { i, url ->
            val ext = URI(url).path.substringAfterLast('.', "mp4").take(8)
            ParsedVideoFormat("page-$i", "公开媒体 ${i + 1}", ext, url, ext !in setOf("mp3", "m4a", "flac", "ogg"), true, headers = refs)
        }, headers = refs)
    }

    private suspend fun bilibili(bvid: String, link: String): ParsedVideo? {
        val (_, raw) = page("https://api.bilibili.com/x/web-interface/view?bvid=$bvid")
        val root = JSONObject(raw)
        if (root.optInt("code", -1) != 0) return null
        val info = root.getJSONObject("data"); val cid = info.optLong("cid")
        val (_, stream) = page("https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=64&fnval=0&fnver=0&fourk=0", mapOf("Referer" to "https://www.bilibili.com/"))
        val play = JSONObject(stream)
        if (play.optInt("code", -1) != 0) return null
        val durl = play.optJSONObject("data")?.optJSONArray("durl") ?: return null
        if (durl.length() != 1) return null // yt-dlp merges multi-segment streams correctly.
        val url = durl.getJSONObject(0).optString("url")
        if (!VideoParseCodec.validUrl(url)) return null
        val headers = mapOf("User-Agent" to AGENT, "Referer" to "https://www.bilibili.com/video/$bvid")
        return ParsedVideo(link, info.optString("title", bvid), info.optJSONObject("owner")?.optString("name").orEmpty(),
            "哔哩哔哩公开播放接口", info.optDouble("duration", 0.0),
            listOf(ParsedVideoFormat("bili", "公开可用画质", "mp4", url, true, true, durl.getJSONObject(0).optLong("size"), headers)), headers = headers)
    }

    private suspend fun page(input: String, extra: Map<String, String> = emptyMap()): Pair<String, String> {
        var link = input
        repeat(6) {
            currentCoroutineContext().ensureActive()
            val conn = URL(VideoParseCodec.checkedUrl(link)).openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false; conn.connectTimeout = 15_000; conn.readTimeout = 20_000
                conn.setRequestProperty("User-Agent", AGENT); extra.forEach(conn::setRequestProperty)
                val status = conn.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    link = URI(link).resolve(conn.getHeaderField("Location") ?: error("重定向缺少地址")).toString()
                    return@repeat
                }
                require(status in 200..299) { "来源返回 HTTP $status" }
                val bytes = ByteArrayOutputStream()
                conn.inputStream.use { stream ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive(); val n = stream.read(buffer); if (n < 0) break
                        require(bytes.size() + n <= 4_000_000) { "页面信息过大" }; bytes.write(buffer, 0, n)
                    }
                }
                return link to bytes.toString("UTF-8")
            } finally { conn.disconnect() }
        }
        error("来源重定向次数过多")
    }

    fun errorMessage(error: Throwable): String {
        if (error is LinkageError) return "视频引擎组件无法加载；请更新应用或改用支持的链接，不要反复重试"
        if (error is kotlinx.coroutines.TimeoutCancellationException) return "解析超时，请稍后重试或切换解析方式"
        val message = error.message.orEmpty()
        return when {
            message.contains("Sign in", true) || message.contains("login", true) || message.contains("cookies", true) -> "来源要求登录或验证；请使用可公开访问的作品链接"
            message.contains("Unsupported URL", true) -> "当前引擎不支持这个链接，可以尝试更新 yt-dlp 引擎"
            message.contains("HTTP Error 403", true) -> "来源拒绝访问（403），请换一个公开链接或稍后重试"
            message.contains("Unable to extract", true) -> "来源页面已变化，建议更新 yt-dlp 引擎后重试"
            else -> message.replace(Regex("https?://\\S+"), "[来源地址]").take(500).ifBlank { "解析失败，请检查网络和链接后重试" }
        }
    }
}
