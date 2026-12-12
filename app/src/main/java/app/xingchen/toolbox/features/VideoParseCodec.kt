package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/** Independent data adapters for public metadata and the upstream yt-dlp JSON contract. */
data class ParsedVideoFormat(
    val id: String, val label: String, val extension: String, val url: String,
    val hasVideo: Boolean, val hasAudio: Boolean, val bytes: Long = 0,
    val headers: Map<String, String> = emptyMap(), val engineRequired: Boolean = false
)
data class ParsedVideo(
    val pageUrl: String, val title: String, val author: String = "", val provider: String,
    val duration: Double = 0.0, val formats: List<ParsedVideoFormat>, val images: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap(), val attempts: List<VideoBackendAttempt> = emptyList()
) {
    val preview: ParsedVideoFormat? get() = formats.lastOrNull { it.hasVideo && it.hasAudio }
}

object VideoParseCodec {
    fun link(text: String): String {
        require(text.length <= 6000) { "分享内容太长，请只粘贴链接" }
        val match = Regex("https?://[^\\s<>\"\\u3000]+", RegexOption.IGNORE_CASE).find(text.trim())
            ?: error("请粘贴包含 http 或 https 链接的分享文字")
        val url = match.value.trimEnd('.', ',', ';', '!', '?', '，', '。', '；', '！', '？', '）', ')', '】', ']', '”', '’')
        return checkedUrl(url)
    }

    fun checkedUrl(value: String): String {
        require(value.length in 8..8192 && value.none { it.isWhitespace() || it.isISOControl() }) { "链接长度无效" }
        val uri = runCatching { URI(value) }.getOrNull() ?: error("链接格式无效")
        require(uri.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null) {
            "仅支持不含账号密码的 http / https 链接"
        }
        return uri.toASCIIString()
    }

    fun headers(json: JSONObject?): Map<String, String> = json?.keys()?.asSequence()?.mapNotNull { key ->
        val value = json.optString(key)
        if (key.lowercase(Locale.ROOT) in setOf("user-agent", "referer", "origin", "accept", "accept-language") &&
            value.length <= 2048 && !value.contains('\r') && !value.contains('\n')) key to value else null
    }?.toMap() ?: emptyMap()

    fun ytdlp(raw: String, page: String): ParsedVideo {
        require(raw.length <= 8_000_000) { "视频信息过大，请使用单个作品链接" }
        val root = JSONObject(raw)
        require(!root.optBoolean("has_drm", false)) { "此媒体受 DRM 保护，无法使用公开媒体下载" }
        require(root.optString("_type") !in setOf("playlist", "multi_video") || root.optJSONArray("entries").isNullOrEmpty()) {
            "这是播放列表，请打开其中一个视频后再解析"
        }
        val common = headers(root.optJSONObject("http_headers"))
        val list = root.optJSONArray("formats") ?: JSONArray()
        val formats = (0 until list.length()).mapNotNull { index ->
            list.optJSONObject(index)?.let { item ->
                val url = item.optString("url"); val id = item.optString("format_id")
                if (!validUrl(url) || !Regex("[A-Za-z0-9_.:-]{1,100}").matches(id)) return@let null
                if (item.optBoolean("has_drm", false)) return@let null
                val video = item.optString("vcodec", "none") != "none"
                val audio = item.optString("acodec", "none") != "none"
                if (!video && !audio) return@let null
                val height = item.optInt("height", 0)
                val note = item.optString("format_note").takeIf { it.isNotBlank() }
                val ext = item.optString("ext", "mp4").take(12)
                val label = listOfNotNull(if (height > 0) "${height}p" else if (video) "视频" else "音频", ext.uppercase(Locale.ROOT),
                    note, if (video && !audio) "另合并音轨" else null).joinToString(" · ")
                ParsedVideoFormat(id, label.take(160), ext, url, video, audio,
                    item.optLong("filesize", item.optLong("filesize_approx", 0)), common + headers(item.optJSONObject("http_headers")), engineRequired = true)
            }
        }.takeLast(100).toMutableList()
        val direct = root.optString("url")
        if (formats.isEmpty() && validUrl(direct)) formats += ParsedVideoFormat("best", "默认格式", root.optString("ext", "mp4"), direct, true, true, headers = common, engineRequired = true)
        require(formats.isNotEmpty()) { "此页面未提供可下载的公开媒体，可能需要平台登录或当前引擎不支持" }
        return ParsedVideo(page, root.optString("title", "视频").take(300), root.optString("uploader", root.optString("creator")).take(180),
            "yt-dlp · ${root.optString("extractor_key", root.optString("extractor", "通用"))}", root.optDouble("duration", 0.0).takeIf { it.isFinite() } ?: 0.0,
            formats, headers = common)
    }

    fun douyin(raw: String, page: String): ParsedVideo? {
        val marker = "window._ROUTER_DATA ="
        val start = raw.indexOf(marker).takeIf { it >= 0 }?.plus(marker.length) ?: return null
        val value = raw.substring(start).trimStart().substringBefore("</script>").trim().trimEnd(';')
        val root = runCatching { JSONObject(value) }.getOrNull() ?: return null
        val loader = root.optJSONObject("loaderData") ?: return null
        val item = loader.keys().asSequence().mapNotNull { loader.optJSONObject(it)?.optJSONObject("videoInfoRes")?.optJSONArray("item_list")?.optJSONObject(0) }.firstOrNull() ?: return null
        return douyinItem(item, page)
    }

    fun douyinItem(item: JSONObject, page: String): ParsedVideo? {
        val video = item.optJSONObject("video")
        val url = video?.optJSONObject("play_addr")?.optJSONArray("url_list")?.optString(0)
        val hdr = mapOf("Referer" to "https://www.douyin.com/", "User-Agent" to "Mozilla/5.0")
        val formats = if (url != null && validUrl(url)) listOf(ParsedVideoFormat("short", "分享页视频", "mp4", url, true, true, headers = hdr)) else emptyList()
        val images = item.optJSONArray("images")?.let { array -> (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.optJSONArray("url_list")?.optString(0)?.takeIf(::validUrl)
        } } ?: emptyList()
        if (formats.isEmpty() && images.isEmpty()) return null
        return ParsedVideo(page, item.optString("desc", "抖音作品").take(300), item.optJSONObject("author")?.optString("nickname").orEmpty(),
            "抖音公开分享页", formats = formats, images = images.take(100), headers = hdr)
    }

    fun hostMatches(host: String, expected: String): Boolean = host.equals(expected, true) || host.endsWith(".$expected", true)

    fun checkedPublicUrl(value: String): String {
        val checked = checkedUrl(value)
        val host = URI(checked).host.lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]")
        require(host != "localhost" && !host.endsWith(".localhost") && !host.endsWith(".local") &&
            !host.contains(':') && !host.matches(Regex("[0-9.]+")) && host.contains('.')) { "仅允许公开域名地址" }
        return checked
    }

    fun validUrl(value: String): Boolean = runCatching { checkedPublicUrl(value); true }.getOrDefault(false)
    private fun JSONArray?.isNullOrEmpty() = this == null || length() == 0
}
