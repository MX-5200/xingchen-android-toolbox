package app.xingchen.toolbox.features

import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI

/** Independent adapters for embedded public JSON only. No JavaScript is evaluated. */
object VideoPublicPageCodec {
    fun parse(html: String, page: String, resolved: String = page): ParsedVideo? {
        require(html.length <= 4_000_000)
        val host = URI(resolved).host.orEmpty()
        val platform = when {
            VideoParseCodec.hostMatches(host, "xiaohongshu.com") || VideoParseCodec.hostMatches(host, "xhslink.com") -> "小红书"
            VideoParseCodec.hostMatches(host, "kuaishou.com") || VideoParseCodec.hostMatches(host, "gifshow.com") -> "快手"
            VideoParseCodec.hostMatches(host, "weibo.com") || VideoParseCodec.hostMatches(host, "weibo.cn") -> "微博"
            else -> return null
        }
        val document = Jsoup.parse(html, resolved)
        val roots = mutableListOf<JSONObject>()
        document.select("script[type=application/json],script#__NEXT_DATA__").take(12).forEach { script ->
            runCatching { VideoBackendJson.checkJsonDepth(script.data()); JSONObject(script.data()) }.getOrNull()?.let(roots::add)
        }
        listOf("window.__INITIAL_STATE__", "window.INITIAL_STATE", "window.__APOLLO_STATE__").forEach { marker ->
            embeddedObject(html, marker)?.let(roots::add)
        }
        val videos = linkedSetOf<String>()
        val images = linkedSetOf<String>()
        var title = document.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()
        var visited = 0
        val videoKeys = when (platform) {
            "小红书" -> setOf("masterUrl", "originVideoKey", "backupUrls")
            "快手" -> setOf("photoUrl", "playUrl", "play_url", "mainMvUrls")
            else -> setOf("stream_url", "stream_url_hd", "mp4_hd_url", "mp4_sd_url")
        }
        fun visit(value: Any?, key: String = "", depth: Int = 0) {
            if (++visited > 4000 || depth > 16) return
            when (value) {
                is String -> if (key in videoKeys && VideoParseCodec.validUrl(value)) videos += value
                is org.json.JSONArray -> for (i in 0 until value.length().coerceAtMost(100)) visit(value.opt(i), key, depth + 1)
                is JSONObject -> {
                    if (title.isBlank()) title = value.optString("title", value.optString("desc", value.optString("caption"))).take(300)
                    if (key == "mainMvUrls") value.optString("url").takeIf(VideoParseCodec::validUrl)?.let(videos::add)
                    // Only dedicated photo/image collections are images; avatars/covers are not works.
                    if (key in setOf("imageList", "images", "pics")) {
                        val image = value.optString("urlDefault", value.optJSONObject("large")?.optString("url") ?: value.optString("url"))
                        if (VideoParseCodec.validUrl(image)) images += image
                    }
                    value.keys().asSequence().take(200).forEach { visit(value.opt(it), it, depth + 1) }
                }
            }
        }
        roots.forEach { visit(it) }
        if (videos.isEmpty() && images.isEmpty()) return null
        val headers = mapOf("Referer" to resolved, "User-Agent" to "Mozilla/5.0")
        return ParsedVideo(page, title.ifBlank { "$platform 公开作品" }, provider = "$platform 公开页 JSON", formats = videos.take(30).mapIndexed { i, url ->
            ParsedVideoFormat("local-$i", "$platform 公开媒体 ${i + 1}", VideoDownloadRules.extension(url, "mp4"), url, true, true, headers = headers)
        }, images = images.take(100), headers = headers)
    }

    private fun embeddedObject(text: String, marker: String): JSONObject? {
        val markerAt = text.indexOf(marker)
        if (markerAt < 0) return null
        val start = text.indexOf('{', markerAt + marker.length)
        if (start < 0 || start - markerAt > 100) return null
        var depth = 0
        var quote = false
        var escape = false
        for (i in start until minOf(text.length, start + 2_000_000)) {
            val c = text[i]
            if (quote) { if (escape) escape = false else if (c == '\\') escape = true else if (c == '"') quote = false }
            else when (c) { '"' -> quote = true; '{' -> depth++; '}' -> { depth--; if (depth == 0) return runCatching { val raw = text.substring(start, i + 1); VideoBackendJson.checkJsonDepth(raw); JSONObject(raw) }.getOrNull() } }
        }
        return null
    }
}
