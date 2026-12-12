package app.xingchen.toolbox.features

import java.util.Locale

/** Validate the final output, excluding yt-dlp fragments, metadata and subtitle-only results. */
object VideoDownloadRules {
    private val video = setOf("mp4", "m4v", "mov", "mkv", "webm", "avi", "flv", "3gp", "ts")
    private val audio = setOf("mp3", "m4a", "flac", "ogg", "opus", "aac", "wav", "oga")
    private val images = setOf("jpg", "jpeg", "png", "webp", "heic", "avif", "gif", "bmp")
    private val subtitle = Regex("media\\.[a-z0-9_.-]+\\.(?:vtt|srt|ass|lrc)", RegexOption.IGNORE_CASE)
    const val MAX_FILE_BYTES = 2L * 1024 * 1024 * 1024

    /** Names come from a single verified task directory, after rejecting empty/nonregular files. */
    fun completedNames(names: List<String>, imageDownload: Boolean = false, audioOnly: Boolean = false): Set<String> {
        val extensions = if (imageDownload) images else if (audioOnly) audio else video + audio
        val primary = names.filter { name ->
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            name.equals("media.$ext", ignoreCase = true) && ext in extensions
        }
        require(primary.isNotEmpty()) { "来源未生成有效媒体文件，可能只返回了字幕、临时片段，或文件已超过 2 GB 上限" }
        return (primary + if (imageDownload) emptyList() else names.filter(subtitle::matches)).toSet()
    }

    fun extension(url: String, fallback: String): String = java.net.URI(url).path.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it in video + audio + images + setOf("m3u8", "mpd") } ?: fallback

    fun needsEngine(format: ParsedVideoFormat): Boolean = format.engineRequired ||
        format.extension.lowercase(Locale.ROOT) in setOf("m3u8", "mpd") ||
        extension(format.url, "") in setOf("m3u8", "mpd") || (format.hasVideo && !format.hasAudio)

    fun validateDirectResponse(type: String?, bytes: Long) {
        val mime = type.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
        require(bytes <= MAX_FILE_BYTES) { "单个文件最多 2 GB" }
        require(mime.isBlank() || mime.startsWith("video/") || mime.startsWith("audio/") || mime.startsWith("image/") || mime in setOf("application/octet-stream", "binary/octet-stream")) { "来源返回非媒体数据，请重新解析" }
    }

    fun validatePrefix(bytes: ByteArray) {
        val text = bytes.toString(Charsets.UTF_8).trimStart().lowercase(Locale.ROOT)
        require(!text.startsWith("<!doctype") && !text.startsWith("<html") && !text.startsWith("<?xml") && !text.startsWith("{") && !text.startsWith("[")) { "来源返回网页或 JSON，未保存为媒体" }
        require(!text.startsWith("#extm3u")) { "来源返回 HLS 清单，请选择引擎下载" }
    }

    fun imageExtension(extension: String): Boolean = extension.lowercase(Locale.ROOT) in images
}
