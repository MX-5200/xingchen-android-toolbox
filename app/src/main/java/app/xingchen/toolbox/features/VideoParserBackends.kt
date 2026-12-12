package app.xingchen.toolbox.features

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder

/** Explicit JSON contract, no remote scripts, cookies or executable extraction rules. */
data class VideoParserConfig(val template: String = "", val mediaPath: String = "data.url", val imagesPath: String = "data.images", val titlePath: String = "data.title") {
    fun checked(): VideoParserConfig {
        require(template.length <= 6000 && template.count { it == '{' } == 1 && template.contains("{link}")) { "API 模板必须包含一次 {link}" }
        val endpoint = VideoParseCodec.checkedPublicUrl(template.replace("{link}", "sample"))
        require(URI(endpoint).scheme == "https" && URI(endpoint).fragment == null) { "API 必须使用 HTTPS 且不能带 fragment" }
        listOf(mediaPath, imagesPath, titlePath).forEach { require(it.matches(Regex("[A-Za-z0-9_.]{1,120}"))) { "JSON 字段路径无效" } }
        return this
    }
    fun address(link: String): String = checked().template.replace("{link}", URLEncoder.encode(VideoParseCodec.checkedUrl(link), "UTF-8"))
}
object VideoParserSettings {
    fun load(context: Context): VideoParserConfig {
        val p = context.getSharedPreferences("video-parser-api", Context.MODE_PRIVATE)
        return VideoParserConfig(p.getString("template", "").orEmpty(), p.getString("media", "data.url").orEmpty(), p.getString("images", "data.images").orEmpty(), p.getString("title", "data.title").orEmpty())
    }
    fun save(context: Context, config: VideoParserConfig) {
        if (config.template.isNotBlank()) config.checked()
        context.getSharedPreferences("video-parser-api", Context.MODE_PRIVATE).edit().putString("template", config.template.trim()).putString("media", config.mediaPath).putString("images", config.imagesPath).putString("title", config.titlePath).apply()
    }
}
data class VideoBackendAttempt(val backend: String, val success: Boolean, val message: String)
class VideoParseFailure(val attempts: List<VideoBackendAttempt>) : IllegalArgumentException(attempts.joinToString("；") { "${it.backend}：${it.message}" })

object VideoBackendJson {
    const val KIT9 = "https://apis.kit9.cn/api/aggregate_videos/api.php?link={link}"
    fun at(root: JSONObject, path: String): Any? {
        var value: Any? = root
        path.split('.').forEach { key -> value = when (val current = value) { is JSONObject -> current.opt(key); is JSONArray -> key.toIntOrNull()?.let(current::opt); else -> null } }
        return value
    }
    fun parse(raw: String, page: String, name: String, config: VideoParserConfig, kit9: Boolean = false): ParsedVideo {
        require(raw.toByteArray(Charsets.UTF_8).size <= 2_000_000) { "API 响应超过 2 MB" }
        checkJsonDepth(raw)
        val root = JSONObject(raw)
        if (root.has("code")) {
            val code = root.optString("code")
            require(code in (if (kit9) setOf("200") else setOf("0", "200", "1"))) { "$name 返回错误 $code：${safe(root.optString("data").takeIf { !it.startsWith("{") && !it.startsWith("[") } ?: root.optString("msg"))}" }
        }
        require(!root.has("success") || root.optBoolean("success")) { "$name：${safe(root.optString("message", root.optString("msg")))}" }
        val data = root.optJSONObject("data") ?: root
        var nodes = 0
        fun urls(value: Any?, depth: Int = 0): List<String> {
            if (depth > 8 || ++nodes > 1000) return emptyList()
            return when (value) {
                is String -> listOf(value)
                is JSONArray -> (0 until value.length().coerceAtMost(100)).flatMap { urls(value.opt(it), depth + 1) }
                is JSONObject -> listOf("url", "play_url", "video_url", "src").mapNotNull { value.optString(it).takeIf(VideoParseCodec::validUrl) }
                else -> emptyList()
            }.filter(VideoParseCodec::validUrl).distinct().take(100)
        }
        val media = if (kit9) listOf("video_link", "url", "video_url", "play_url", "video").flatMap { urls(data.opt(it)) } else urls(at(root, config.mediaPath))
        val images = if (kit9) listOf("images", "pics").flatMap { urls(data.opt(it)) } else urls(at(root, config.imagesPath))
        val headers = VideoParseCodec.headers(data.optJSONObject("headers") ?: root.optJSONObject("headers"))
        val formats = media.distinct().take(30).mapIndexed { i, url -> ParsedVideoFormat("api-$i", "$name · 媒体 ${i + 1}", VideoDownloadRules.extension(url, "mp4"), url, true, true, headers = headers) }
        require(formats.isNotEmpty() || images.isNotEmpty()) { "$name 未返回合同中的有效媒体 URL" }
        val title = (if (kit9) data.optString("video_title", data.optString("title", data.optString("video_desc", data.optString("desc")))) else at(root, config.titlePath) as? String).orEmpty().take(300).ifBlank { "分享作品" }
        return ParsedVideo(page, title, author = data.optJSONObject("author")?.optString("name").orEmpty().take(180), provider = name, formats = formats, images = images.distinct(), headers = headers)
    }
    internal fun checkJsonDepth(raw: String) {
        var depth = 0
        var quoted = false
        var escaped = false
        raw.forEach { c ->
            if (quoted) { if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false }
            else when (c) { '"' -> quoted = true; '{', '[' -> { depth++; require(depth <= 32) { "JSON 嵌套过深" } }; '}', ']' -> depth-- }
        }
    }
    fun safe(value: String): String = value.replace(Regex("https?://\\S+"), "[地址]").take(160).ifBlank { "请求失败" }
}

/** Sequential fallback is injectable for JVM regressions and never catches parent cancellation. */
internal suspend fun runVideoBackends(names: List<String>, aggregate: Boolean, run: suspend (String) -> ParsedVideo?): ParsedVideo {
    val attempts = mutableListOf<VideoBackendAttempt>()
    val results = mutableListOf<ParsedVideo>()
    for (name in names) {
        currentCoroutineContext().ensureActive()
        try {
            val result = run(name) ?: error("未发现公开媒体")
            attempts += VideoBackendAttempt(name, true, "${result.formats.size} 个媒体 / ${result.images.size} 张图片")
            results += result
            if (!aggregate) return result.copy(attempts = attempts.toList())
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            attempts += VideoBackendAttempt(name, false, "此路解析超时")
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: LinkageError) { attempts += VideoBackendAttempt(name, false, "运行时组件不可用") }
        catch (error: Exception) { attempts += VideoBackendAttempt(name, false, VideoBackendJson.safe(error.message.orEmpty())) }
    }
    if (results.isEmpty()) throw VideoParseFailure(attempts)
    val first = results.first()
    return first.copy(provider = results.joinToString(" + ") { it.provider }, formats = results.flatMapIndexed { i, item -> item.formats.map { it.copy(id = "b$i:${it.id}") } }.distinctBy { it.url }, images = results.flatMap { it.images }.distinct(), attempts = attempts)
}
