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

    fun imageExtension(extension: String): Boolean = extension.lowercase(Locale.ROOT) in images
}
