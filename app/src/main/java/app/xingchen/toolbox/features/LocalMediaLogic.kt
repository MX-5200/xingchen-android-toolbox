package app.xingchen.toolbox.features

import java.io.InputStream
import java.io.OutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

/** All values passed to the native process are generated here, never interpreted by a shell. */
enum class LocalMediaOperation(val label: String) {
    VIDEO_TRIM("视频裁剪"), VIDEO_COMPRESS("视频压缩"), VIDEO_GIF("视频转 GIF"),
    AUDIO_TRIM("音频裁剪"), AUDIO_CONVERT("音频转换");

    val needsVideo: Boolean get() = this in setOf(VIDEO_TRIM, VIDEO_COMPRESS, VIDEO_GIF)
}

enum class LocalAudioFormat(val label: String, val extension: String, val mime: String, val encoder: String) {
    M4A("M4A · AAC", "m4a", "audio/mp4", "aac"),
    MP3("MP3", "mp3", "audio/mpeg", "libmp3lame")
}

data class LocalMediaInfo(
    val name: String,
    val bytes: Long,
    val durationMs: Long,
    val width: Int = 0,
    val height: Int = 0,
    val rotation: Int = 0,
    val hasVideo: Boolean = false,
    val hasAudio: Boolean = false,
    val videoMime: String = "",
    val audioMime: String = ""
)

data class LocalMediaRequest(
    val operation: LocalMediaOperation,
    val startMs: Long = 0,
    val endMs: Long? = null,
    val maxEdge: Int = 1280,
    val crf: Int = 26,
    val gifFps: Int = 10,
    val audioFormat: LocalAudioFormat = LocalAudioFormat.M4A,
    val audioBitrateKbps: Int = 128
)

data class LocalMediaPlan(
    val request: LocalMediaRequest,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val extension: String,
    val mime: String,
    val encoder: String,
    val hasAudio: Boolean,
    val maxOutputBytes: Long
)

data class LocalMediaProgress(val phase: String, val completed: Long = 0, val total: Long? = null, val bytes: Boolean = false) {
    val fraction: Float? get() = total?.takeIf { it > 0 }?.let { (completed.toDouble() / it).coerceIn(0.0, 1.0).toFloat() }
}

/** Pure limits/argument planning, shared by Android execution and JVM regression tests. */
object LocalMediaLogic {
    const val MAX_INPUT_BYTES = 512L * 1024 * 1024
    const val MAX_OUTPUT_BYTES = 512L * 1024 * 1024
    const val MAX_GIF_BYTES = 32L * 1024 * 1024
    const val MAX_SOURCE_DURATION_MS = 6L * 60 * 60 * 1000
    const val MAX_CLIP_DURATION_MS = 30L * 60 * 1000
    const val MAX_GIF_DURATION_MS = 15_000L
    const val MAX_GIF_FRAMES = 180
    const val MAX_SOURCE_PIXELS = 40_000_000L
    const val MAX_PROCESS_MS = 30L * 60 * 1000
    const val DEMUXERS = "mov,matroska,avi,flv,mp3,wav,ogg,flac,aac,amr,aiff,asf,mpeg,mpegts,gif"
    val audioBitrates = listOf(64, 96, 128, 192, 256, 320)
    val videoEdges = listOf(480, 720, 1080, 1280, 1920)
    val gifEdges = listOf(320, 480, 640)
    val gifFrameRates = listOf(5, 8, 10, 12)

    /** Seconds or mm:ss[.SSS] / hh:mm:ss[.SSS], with explicit overflow and locale handling. */
    fun parseTime(value: String): Long {
        val text = value.trim()
        require(text.length in 1..24 && Regex("[0-9]+(?::[0-9]{1,2}){0,2}(?:\\.[0-9]{1,3})?").matches(text)) {
            "时间请填写秒数、分:秒或时:分:秒，最多 3 位小数"
        }
        val parts = text.split(':')
        if (parts.size > 1) {
            require(parts.last().toBigDecimal() < BigDecimal(60)) { "秒数应小于 60" }
            if (parts.size == 3) require(parts[1].toInt() < 60) { "分钟应小于 60" }
        }
        val seconds = parts.fold(BigDecimal.ZERO) { total, part -> total.multiply(BigDecimal(60)).add(part.toBigDecimal()) }
        val millis = try { seconds.multiply(BigDecimal(1000)).setScale(0, RoundingMode.UNNECESSARY).longValueExact() }
            catch (_: ArithmeticException) { throw IllegalArgumentException("时间超出可处理范围") }
        require(millis in 0..MAX_SOURCE_DURATION_MS) { "时间不能超过 6 小时" }
        return millis
    }

    fun formatTime(milliseconds: Long): String {
        val ms = milliseconds.coerceAtLeast(0)
        val seconds = ms / 1000
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", seconds / 3600, seconds / 60 % 60, seconds % 60, ms % 1000)
    }

    fun validateSource(info: LocalMediaInfo) {
        require(info.bytes in 1..MAX_INPUT_BYTES) { "输入文件须非空，且不超过 512 MiB" }
        require(info.durationMs in 1..MAX_SOURCE_DURATION_MS) { "无法读取有效时长，或来源超过 6 小时；不处理直播、加密或未知时长媒体" }
        require(info.hasAudio || info.hasVideo) { "所选文件没有可处理的音视频轨道" }
        if (info.hasVideo) {
            require(info.width in 2..8192 && info.height in 2..8192 && info.width.toLong() * info.height <= MAX_SOURCE_PIXELS) {
                "视频尺寸无效或过大，单边最多 8192 像素、总计最多 4000 万像素"
            }
            require(info.rotation in setOf(0, 90, 180, 270)) { "视频方向信息无效" }
        }
    }

    fun plan(info: LocalMediaInfo, request: LocalMediaRequest): LocalMediaPlan {
        validateSource(info)
        val video = request.operation.needsVideo
        require(if (video) info.hasVideo else info.hasAudio) {
            if (video) "请选择含视频画面的文件" else "所选文件没有音轨，请选择音频或含音轨的视频"
        }
        val end = request.endMs ?: info.durationMs
        require(request.startMs >= 0 && request.startMs < info.durationMs && end in 1..info.durationMs && end > request.startMs) {
            "裁剪范围必须在文件时长内，且结束时间大于开始时间"
        }
        val duration = end - request.startMs
        require(duration >= 100) { "片段至少 0.1 秒" }
        val gif = request.operation == LocalMediaOperation.VIDEO_GIF
        require(duration <= if (gif) MAX_GIF_DURATION_MS else MAX_CLIP_DURATION_MS) {
            if (gif) "GIF 最长 15 秒，请缩短片段" else "每次最多处理 30 分钟，请缩短片段"
        }
        require(request.audioBitrateKbps in audioBitrates) { "音频码率不受支持" }
        require(request.crf in 18..35) { "视频质量参数应在 18–35 之间" }
        var width = 0
        var height = 0
        if (video) {
            require(request.maxEdge in if (gif) gifEdges else videoEdges) { "请选择支持的输出边长" }
            val rotated = info.rotation == 90 || info.rotation == 270
            val sourceWidth = if (rotated) info.height else info.width
            val sourceHeight = if (rotated) info.width else info.height
            val scale = min(1.0, request.maxEdge.toDouble() / maxOf(sourceWidth, sourceHeight))
            width = ((sourceWidth * scale).toInt() / 2 * 2).coerceAtLeast(2)
            height = ((sourceHeight * scale).toInt() / 2 * 2).coerceAtLeast(2)
            require(width <= sourceWidth && height <= sourceHeight && maxOf(width, height) <= request.maxEdge) { "视频比例过于极端，请换一个文件" }
        }
        if (gif) {
            require(request.gifFps in gifFrameRates) { "GIF 帧率请选择 5、8、10 或 12 fps" }
            require(ceil(duration * request.gifFps / 1000.0).toInt() <= MAX_GIF_FRAMES) { "GIF 最多 180 帧，请降低帧率或缩短片段" }
        }
        val audioFormat = request.audioFormat
        return LocalMediaPlan(request, duration, width, height,
            if (gif) "gif" else if (video) "mp4" else audioFormat.extension,
            if (gif) "image/gif" else if (video) "video/mp4" else audioFormat.mime,
            if (gif) "gif" else if (video) "libx264" else audioFormat.encoder,
            !gif && info.hasAudio, if (gif) MAX_GIF_BYTES else MAX_OUTPUT_BYTES)
    }

    private fun seconds(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

    /** The engine supplies absolute, UUID-owned paths. User names and URIs never enter these options. */
    fun arguments(plan: LocalMediaPlan, input: String, output: String): List<String> {
        require(input.startsWith('/') && output.startsWith('/') && input != output && '\u0000' !in input && '\u0000' !in output) { "媒体任务路径无效" }
        val request = plan.request
        val args = mutableListOf("-hide_banner", "-nostdin", "-n", "-loglevel", "error", "-xerror", "-progress", "pipe:1", "-stats_period", "0.25",
            "-threads", "2", "-filter_threads", "1", "-filter_complex_threads", "1", "-protocol_whitelist", "file,pipe", "-format_whitelist", DEMUXERS,
            "-ss", seconds(request.startMs), "-i", input, "-t", seconds(plan.durationMs), "-map_metadata", "-1", "-map_chapters", "-1")
        when (request.operation) {
            LocalMediaOperation.VIDEO_TRIM, LocalMediaOperation.VIDEO_COMPRESS -> {
                args += listOf("-map", "0:v:0", "-vf", "scale=${plan.width}:${plan.height}:flags=lanczos,setsar=1",
                    "-c:v", "libx264", "-preset", "veryfast", "-crf", request.crf.toString(), "-pix_fmt", "yuv420p", "-fpsmax", "30", "-threads", "2")
                if (plan.hasAudio) args += listOf("-map", "0:a:0", "-c:a", "aac", "-b:a", "${request.audioBitrateKbps}k", "-ac", "2")
                else args += "-an"
                args += listOf("-sn", "-dn", "-metadata:s:v:0", "rotate=0", "-movflags", "+faststart", "-f", "mp4")
            }
            LocalMediaOperation.VIDEO_GIF -> {
                // Per-frame palettes keep memory bounded; a full-clip palette can buffer the entire split stream.
                args += listOf("-filter_complex", "[0:v:0]fps=${request.gifFps},scale=${plan.width}:${plan.height}:flags=lanczos,split[v][p];" +
                    "[p]palettegen=stats_mode=single:max_colors=128[pal];[v][pal]paletteuse=new=1:dither=bayer:bayer_scale=3[out]",
                    "-map", "[out]", "-an", "-sn", "-dn", "-c:v", "gif", "-loop", "0", "-f", "gif")
            }
            LocalMediaOperation.AUDIO_TRIM, LocalMediaOperation.AUDIO_CONVERT -> {
                args += listOf("-map", "0:a:0", "-vn", "-sn", "-dn", "-c:a", request.audioFormat.encoder, "-b:a", "${request.audioBitrateKbps}k", "-ar", "44100", "-ac", "2")
                if (request.audioFormat == LocalAudioFormat.M4A) args += listOf("-movflags", "+faststart", "-f", "ipod")
                else args += listOf("-f", "mp3")
            }
        }
        args += listOf("-fs", plan.maxOutputBytes.toString(), output)
        return args
    }

    fun verificationArguments(input: String): List<String> {
        require(input.startsWith('/') && '\u0000' !in input) { "输出路径无效" }
        return listOf("-hide_banner", "-nostdin", "-loglevel", "error", "-xerror", "-err_detect", "explode", "-threads", "2",
            "-protocol_whitelist", "file,pipe", "-format_whitelist", DEMUXERS, "-i", input,
            "-map", "0:v:0?", "-map", "0:a:0?", "-sn", "-dn", "-f", "null", "-")
    }

    fun requiredEncoders(plan: LocalMediaPlan): Set<String> = buildSet {
        add(plan.encoder)
        if (plan.request.operation.needsVideo && plan.hasAudio) add("aac")
    }

    fun encoders(raw: String): Set<String> = raw.lineSequence().mapNotNull {
        Regex("^\\s*[VAS][A-Z.]{5}\\s+([A-Za-z0-9_]+)\\s+.+$").matchEntire(it)?.groupValues?.get(1)
    }.toSet()

    /** ffmpeg -progress reports out_time_us in microseconds (out_time_ms is historically misleading). */
    fun progressTime(line: String): Long? {
        if (!line.startsWith("out_time_us=")) return null
        return line.substringAfter('=').toLongOrNull()?.takeIf { it >= 0 }?.div(1000)
    }

    fun validateOutputBytes(bytes: Long, limit: Long) {
        // -fs may stop with exit 0 just before its boundary. Never deliver that potentially clipped file.
        require(bytes > 0 && bytes < limit - 128 * 1024) { "输出为空或接近体积上限，可能未完整生成；请缩短时长、降低边长或码率" }
    }

    fun validateDuration(actualMs: Long, expectedMs: Long) {
        val tolerance = minOf(1200L, maxOf(250L, expectedMs / 100))
        require(actualMs > 0 && abs(actualMs - expectedMs) <= tolerance) { "输出时长与所选片段不一致，未交付可能不完整的文件" }
    }

    /** Bounded streaming copy; the caller owns streams, cancellation is checked after every read too. */
    fun copyInput(input: InputStream, output: OutputStream, checkCancelled: () -> Unit = {}, progress: (Long) -> Unit = {}): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkCancelled()
            val count = input.read(buffer)
            checkCancelled()
            if (count < 0) break
            if (count == 0) {
                val single = input.read()
                checkCancelled()
                if (single < 0) break
                require(total < MAX_INPUT_BYTES) { "输入文件超过 512 MiB 上限" }
                output.write(single); total++; progress(total)
            } else {
                require(count <= MAX_INPUT_BYTES - total) { "输入文件超过 512 MiB 上限" }
                output.write(buffer, 0, count); total += count; progress(total)
            }
        }
        checkCancelled()
        require(total > 0) { "所选文件为空" }
        return total
    }
}
