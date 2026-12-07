package app.xingchen.toolbox.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.ImageDecoder
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class WifiQrSecurity(val token: String, val label: String) {
    WPA("WPA", "WPA / WPA2"), WEP("WEP", "WEP"), OPEN("nopass", "开放网络")
}

data class UtilityFileInfo(val name: String, val size: Long?)
data class UtilityProgress(val completed: Long, val total: Long?)
data class FileDigests(val bytes: Long, val sha256: String, val md5: String, val sha1: String)
data class HashComparison(val algorithm: String, val expected: String, val actual: String) {
    val matches: Boolean get() = expected == actual
}
data class BarcodeReading(val text: String, val format: String)
data class UtilityImageSize(val width: Int, val height: Int)
data class AudioTrackDetails(
    val index: Int,
    val mime: String,
    val sampleRate: Int?,
    val channels: Int?,
    val durationUs: Long?,
    val language: String?,
    val unsupportedReason: String?
) {
    val supported: Boolean get() = unsupportedReason == null
}

/**
 * Local tools with SAF input and exact, newly-created cache outputs only.
 * Pure validation/digest functions are deliberately callable from JVM boundary tests.
 */
object UtilityEngine {
    const val MAX_QR_BYTES = 1800
    const val MAX_SCAN_INPUT_BYTES = 64L * 1024 * 1024
    const val MAX_SCAN_PIXELS = 4_000_000L
    const val MAX_AUDIO_SAMPLE_BYTES = 8 * 1024 * 1024
    const val MAX_AUDIO_OUTPUT_BYTES = 512L * 1024 * 1024
    private const val BUFFER_BYTES = 64 * 1024
    private val imageMutex = Mutex()

    fun escapeWifiField(value: String): String = buildString {
        value.forEach { ch ->
            if (ch in "\\;,:\"") append('\\')
            append(ch)
        }
    }

    fun wifiPayload(ssid: String, password: String, security: WifiQrSecurity, hidden: Boolean): String {
        require(ssid.isNotBlank() && ssid.toByteArray(Charsets.UTF_8).size <= 32) { "Wi-Fi 名称须为 1–32 个 UTF-8 字节" }
        require(ssid.none { Character.isISOControl(it) }) { "Wi-Fi 名称不能包含控制字符或换行" }
        if (security != WifiQrSecurity.OPEN) {
            require(password.none { Character.isISOControl(it) }) { "Wi-Fi 密码不能包含控制字符或换行" }
            val bytes = password.toByteArray(Charsets.UTF_8)
            when (security) {
                WifiQrSecurity.WPA -> require(bytes.size in 8..63 || (password.length == 64 && password.all(::hexChar))) {
                    "WPA 密码须为 8–63 个 UTF-8 字节，或 64 位十六进制密钥"
                }
                WifiQrSecurity.WEP -> require((password.length in listOf(5, 13) && password.all { it.code in 32..126 }) ||
                    (password.length in listOf(10, 26) && password.all(::hexChar))) {
                    "WEP 密钥须为 5/13 位 ASCII，或 10/26 位十六进制"
                }
                WifiQrSecurity.OPEN -> Unit
            }
        }
        return "WIFI:T:${security.token};S:${escapeWifiField(ssid)};" +
            (if (security == WifiQrSecurity.OPEN) "" else "P:${escapeWifiField(password)};") + "H:$hidden;;"
    }

    fun qrMatrix(text: String, size: Int = 768): BitMatrix {
        require(text.isNotBlank()) { "请输入文字、链接或 Wi-Fi 信息" }
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_QR_BYTES) { "二维码内容最多 $MAX_QR_BYTES 个 UTF-8 字节，请缩短内容" }
        require('\u0000' !in text) { "二维码内容不能包含 NUL 控制字符" }
        require(size in 256..2048) { "二维码边长须为 256–2048 像素" }
        return try {
            QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 4
            ))
        } catch (error: WriterException) {
            throw IllegalArgumentException("内容过于复杂，无法生成二维码，请缩短文字或链接", error)
        }
    }

    /** Preserve aspect ratio, bound decoded allocation, and never multiply hostile Ints. */
    fun scanImageSize(width: Int, height: Int, budget: Long = MAX_SCAN_PIXELS): UtilityImageSize {
        require(width in 1..65_535 && height in 1..65_535 && width.toLong() * height <= 200_000_000L) {
            "图片原尺寸过大或无效，最多 2 亿像素、单边最多 65535 像素"
        }
        require(budget in 4096..MAX_SCAN_PIXELS) { "当前可用内存不足，请换一张较小图片" }
        val scale = min(1.0, min(2048.0 / maxOf(width, height), sqrt(budget.toDouble() / (width.toLong() * height))))
        return UtilityImageSize((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
    }

    /** Read a bounded copy, rather than trusting provider size metadata or file extensions. */
    suspend fun inspectImage(context: Context, uri: Uri): UtilitySourceImage = translated {
        withContext(Dispatchers.IO) {
            imageMutex.withLock {
                val files = WorkFiles(context.applicationContext)
                try {
                    val input = files.stageImage(uri)
                    val name = fileInfo(context, uri).name
                    var details: UtilitySourceImage? = null
                    currentCoroutineContext().ensureActive()
                    val probe = ImageDecoder.decodeBitmap(ImageDecoder.createSource(input)) { decoder, info, _ ->
                        UtilityImageLogic.plan(info.size.width, info.size.height, 64)
                        details = UtilitySourceImage(name, input.length(), info.size.width, info.size.height, info.mimeType)
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetSize(1, 1)
                        decoder.setOnPartialImageListener { false }
                    }
                    try {
                        currentCoroutineContext().ensureActive()
                        details ?: throw IllegalArgumentException("无法读取图片信息，请重新选择")
                    } finally { probe.recycle() }
                } finally { files.cleanup(null) }
            }
        }
    }

    /** Actual encoding is also the size measurement; no guessed quality-to-byte ratio. */
    suspend fun convertImage(context: Context, uri: Uri, format: UtilityImageFormat, maxEdge: Int, quality: Int): MediaOutput =
        outputWork(context) { files ->
            imageMutex.withLock {
                UtilityImageLogic.validateQuality(quality)
                val input = files.stageImage(uri)
                val task = currentCoroutineContext()
                val runtime = Runtime.getRuntime()
                val available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
                val reserve = maxOf(16L * 1024 * 1024, runtime.maxMemory() / 8)
                val budget = min(UtilityImageLogic.MAX_PIXELS, (available - reserve) / 16)
                require(budget >= 4096) { "可用内存不足，请关闭其他页面或减小最长边后重试" }
                task.ensureActive()
                val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(input)) { decoder, info, _ ->
                    val target = UtilityImageLogic.plan(info.size.width, info.size.height, maxEdge, budget)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                    decoder.setTargetSize(target.width, target.height)
                    decoder.setOnPartialImageListener { false }
                }
                var opaque: Bitmap? = null
                try {
                    task.ensureActive()
                    require(bitmap.width.toLong() * bitmap.height <= budget) { "图片解码超出安全像素预算，请减小最长边" }
                    val encoded = if (format == UtilityImageFormat.JPEG && bitmap.hasAlpha()) {
                        Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also { target ->
                            opaque = target
                            target.eraseColor(Color.WHITE)
                            Canvas(target).drawBitmap(bitmap, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                        }
                    } else bitmap
                    task.ensureActive()
                    val compression = when (format) {
                        UtilityImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
                        UtilityImageFormat.PNG -> Bitmap.CompressFormat.PNG
                        UtilityImageFormat.WEBP -> Bitmap.CompressFormat.WEBP_LOSSY
                    }
                    val file = files.create(format.extension)
                    CheckedStream(FileOutputStream(file), task, UtilityImageLogic.MAX_OUTPUT_BYTES).use { target ->
                        require(encoded.compress(compression, if (format.lossy) quality else 100, target)) { "系统未能编码此图片，请换一种输出格式" }
                    }
                    task.ensureActive()
                    val sourceBytes = input.length()
                    val outputBytes = file.length()
                    val reduction = UtilityImageLogic.reductionPercent(sourceBytes, outputBytes)
                    val comparison = if (reduction >= 0) String.format(Locale.ROOT, "比输入减少 %.1f%%", reduction)
                        else String.format(Locale.ROOT, "比输入增大 %.1f%%", -reduction)
                    MediaOutput(file, format.mime, "星辰-图片.${format.extension}", encoded.width, encoded.height,
                        "实测输入 $sourceBytes 字节 → 输出 $outputBytes 字节，$comparison。" +
                            "已按图片方向等比缩小，不放大；最多 1200 万像素，内存不足时会进一步缩小。" +
                            (if (format == UtilityImageFormat.JPEG) "JPEG 透明区域填白。" else "保留格式支持的透明区域。") +
                            "导出为 sRGB 静态图片，不保留 EXIF、GPS 等元数据；动图仅取第一帧。")
                } finally { opaque?.recycle(); bitmap.recycle() }
            }
        }

    suspend fun generateQr(context: Context, text: String, size: Int = 768): MediaOutput = outputWork(context) { files ->
        imageMutex.withLock {
            val task = currentCoroutineContext()
            task.ensureActive()
            val matrix = qrMatrix(text, size)
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            try {
                val row = IntArray(size)
                for (y in 0 until size) {
                    task.ensureActive()
                    for (x in 0 until size) row[x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                    bitmap.setPixels(row, 0, size, 0, y, size, 1)
                }
                val file = files.create("png")
                CheckedStream(FileOutputStream(file), task).use { target ->
                    require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, target)) { "二维码 PNG 生成失败" }
                }
                task.ensureActive()
                MediaOutput(file, "image/png", "星辰-二维码.png", size, size,
                    "黑白 PNG · UTF-8 · M 级纠错 · 含四模块白边。Wi-Fi 二维码包含所填密码，请选择可信的分享对象。")
            } finally { bitmap.recycle() }
        }
    }

    suspend fun readBarcode(context: Context, uri: Uri): BarcodeReading = translated {
        withContext(Dispatchers.IO) {
            imageMutex.withLock {
                val files = WorkFiles(context.applicationContext)
                try {
                    val input = files.stageImage(uri)
                    val runtime = Runtime.getRuntime()
                    val available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
                    val budget = min(MAX_SCAN_PIXELS, (available - 16L * 1024 * 1024) / 20)
                    require(budget >= 4096) { "可用内存不足，请关闭其他页面后重试" }
                    currentCoroutineContext().ensureActive()
                    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(input)) { decoder, info, _ ->
                        val target = scanImageSize(info.size.width, info.size.height, budget)
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                        decoder.setTargetSize(target.width, target.height)
                        decoder.setOnPartialImageListener { false }
                    }
                    val source = try {
                        require(bitmap.width.toLong() * bitmap.height <= budget) { "图片解码超出像素预算，请裁剪后重试" }
                        val luminance = ByteArray(bitmap.width * bitmap.height)
                        val row = IntArray(bitmap.width)
                        for (y in 0 until bitmap.height) {
                            currentCoroutineContext().ensureActive()
                            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
                            for (x in row.indices) {
                                val color = row[x]
                                val alpha = color ushr 24
                                val gray = (((color shr 16) and 255) * 306 + ((color shr 8) and 255) * 601 + (color and 255) * 117) shr 10
                                luminance[y * bitmap.width + x] = (255 - (255 - gray) * alpha / 255).toByte()
                            }
                        }
                        ScanSource(bitmap.width, bitmap.height, luminance)
                    } finally { bitmap.recycle() }
                    decodeSource(source)
                } finally { files.cleanup(null) }
            }
        }
    }

    private suspend fun decodeSource(initial: ScanSource): BarcodeReading {
        val reader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.CHARACTER_SET to "UTF-8")) }
        var source = initial
        try {
            repeat(4) { turn ->
                for (inverted in listOf(false, true)) {
                    currentCoroutineContext().ensureActive()
                    try {
                        val result = reader.decodeWithState(BinaryBitmap(HybridBinarizer(if (inverted) source.invert() else source)))
                        return BarcodeReading(result.text.orEmpty(), result.barcodeFormat.name)
                    } catch (_: NotFoundException) { reader.reset() }
                }
                if (turn < 3) source = source.rotateCounterClockwise()
            }
        } finally { reader.reset() }
        throw IllegalArgumentException("未识别到清晰的二维码或条形码。请保留完整白边、裁剪到单个码，或选择更清晰的原图")
    }

    suspend fun fileInfo(context: Context, uri: Uri): UtilityFileInfo = withContext(Dispatchers.IO) {
        requireContent(uri)
        currentCoroutineContext().ensureActive()
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    return@withContext UtilityFileInfo(
                        if (nameIndex >= 0) cursor.getString(nameIndex)?.take(240) ?: "所选文件" else "所选文件",
                        if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex).takeIf { it >= 0 } else null
                    )
                }
            }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { /* A provider can omit metadata while the stream is still readable. */ }
        UtilityFileInfo("所选文件", null)
    }

    /** One bounded buffer and a single pass update all three digests. Does not close the caller's stream. */
    fun digestStream(input: InputStream, totalBytes: Long? = null,
        onProgress: (UtilityProgress) -> Unit = {}, checkCancelled: () -> Unit = {}): FileDigests {
        require(totalBytes == null || totalBytes >= 0) { "文件大小不能为负数" }
        val sha256 = MessageDigest.getInstance("SHA-256")
        val md5 = MessageDigest.getInstance("MD5")
        val sha1 = MessageDigest.getInstance("SHA-1")
        val buffer = ByteArray(BUFFER_BYTES)
        var bytes = 0L
        var reportedAt = 0L
        onProgress(UtilityProgress(0, totalBytes))
        while (true) {
            checkCancelled()
            var count = input.read(buffer)
            if (count < 0) break
            if (count == 0) {
                val next = input.read()
                if (next < 0) break
                buffer[0] = next.toByte(); count = 1
            }
            require(bytes <= Long.MAX_VALUE - count) { "文件字节数超出支持范围" }
            sha256.update(buffer, 0, count); md5.update(buffer, 0, count); sha1.update(buffer, 0, count)
            bytes += count
            if (bytes - reportedAt >= 1024 * 1024) { checkCancelled(); onProgress(UtilityProgress(bytes, totalBytes)); reportedAt = bytes }
        }
        checkCancelled()
        onProgress(UtilityProgress(bytes, totalBytes))
        return FileDigests(bytes, hex(sha256.digest()), hex(md5.digest()), hex(sha1.digest()))
    }

    suspend fun hashFile(context: Context, uri: Uri, onProgress: (UtilityProgress) -> Unit = {}): FileDigests = translated {
        withContext(Dispatchers.IO) {
            val task = currentCoroutineContext()
            val info = fileInfo(context, uri)
            context.contentResolver.openInputStream(uri)?.use { input ->
                digestStream(input, info.size, onProgress) { task.ensureActive() }
            } ?: throw IllegalArgumentException("无法打开文件，请重新选择并授予读取权限")
        }
    }

    /** Match by an unambiguous hex length, accepting copied whitespace and upper-case hex. */
    fun compareHash(reference: String, digests: FileDigests): HashComparison? {
        val normalized = reference.filterNot { it.isWhitespace() }.lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return null
        require(normalized.length in listOf(32, 40, 64) && normalized.all(::hexChar)) {
            "请输入 32 位 MD5、40 位 SHA-1 或 64 位 SHA-256 十六进制值"
        }
        val (algorithm, actual) = when (normalized.length) {
            32 -> "MD5" to digests.md5
            40 -> "SHA-1" to digests.sha1
            else -> "SHA-256" to digests.sha256
        }
        return HashComparison(algorithm, normalized, actual)
    }

    fun aacUnsupportedReason(mime: String): String? = if (mime.equals("audio/mp4a-latm", true)) null
        else "当前音轨为 ${mime.ifBlank { "未知编码" }}。无损 M4A 导出仅支持 AAC；请换用包含 AAC 音轨的视频"

    fun normalizedAudioTime(timeUs: Long, firstUs: Long, previousUs: Long): Long {
        require(timeUs >= 0 && firstUs >= 0 && previousUs >= 0 && timeUs >= firstUs) { "音轨时间戳无效，无法无损封装" }
        val result = timeUs - firstUs
        require(result >= previousUs) { "音轨时间戳倒退，无法无损封装，请换一个视频" }
        return result
    }

    suspend fun audioTracks(context: Context, uri: Uri): List<AudioTrackDetails> = translated {
        withContext(Dispatchers.IO) {
            val extractor = openExtractor(context, uri)
            try {
                currentCoroutineContext().ensureActive()
                require(extractor.trackCount in 1..128) { "视频轨道数量无效或超过 128 轨安全上限" }
                (0 until extractor.trackCount).mapNotNull { index ->
                    currentCoroutineContext().ensureActive()
                    val format = extractor.getTrackFormat(index)
                    val mime = format.stringOrNull(MediaFormat.KEY_MIME).orEmpty()
                    if (!mime.startsWith("audio/", true)) null else AudioTrackDetails(index, mime,
                        format.intOrNull(MediaFormat.KEY_SAMPLE_RATE), format.intOrNull(MediaFormat.KEY_CHANNEL_COUNT),
                        format.longOrNull(MediaFormat.KEY_DURATION)?.takeIf { it > 0 }, format.stringOrNull(MediaFormat.KEY_LANGUAGE), aacUnsupportedReason(mime))
                }.also { require(it.isNotEmpty()) { "所选视频没有可识别的音轨，请选择带声音的视频" } }
            } finally { extractor.release() }
        }
    }

    suspend fun extractAac(context: Context, uri: Uri, trackIndex: Int,
        onProgress: (UtilityProgress) -> Unit = {}): MediaOutput = outputWork(context) { files ->
        val task = currentCoroutineContext()
        task.ensureActive()
        val extractor = openExtractor(context, uri)
        var muxer: MediaMuxer? = null
        var started = false
        try {
            require(trackIndex in 0 until extractor.trackCount) { "所选音轨已失效，请重新读取视频" }
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.stringOrNull(MediaFormat.KEY_MIME).orEmpty()
            aacUnsupportedReason(mime)?.let { throw IllegalArgumentException(it) }
            val duration = format.longOrNull(MediaFormat.KEY_DURATION)?.takeIf { it > 0 }
            val file = files.create("m4a")
            val writer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            val targetTrack = writer.addTrack(format)
            extractor.selectTrack(trackIndex)
            writer.start(); started = true
            var buffer = ByteBuffer.allocateDirect(256 * 1024)
            val info = MediaCodec.BufferInfo()
            var firstTime = -1L
            var previousTime = 0L
            var bytesWritten = 0L
            var frames = 0L
            var lastReport = 0L
            onProgress(UtilityProgress(0, duration))
            while (extractor.sampleTrackIndex >= 0) {
                task.ensureActive()
                val sampleSize = extractor.sampleSize
                require(sampleSize in 0..MAX_AUDIO_SAMPLE_BYTES.toLong()) { "单帧音频超过 8 MiB 安全上限，无法提取" }
                val flags = extractor.sampleFlags
                require(flags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0) { "此音轨含加密样本，无法使用本机无损封装" }
                require(flags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME == 0) { "此音轨含不完整音频帧，无法直接封装为 M4A" }
                if (sampleSize > buffer.capacity()) buffer = ByteBuffer.allocateDirect(sampleSize.toInt())
                buffer.clear()
                val count = extractor.readSampleData(buffer, 0)
                if (count < 0) break
                require(count <= MAX_AUDIO_SAMPLE_BYTES) { "音频帧大小异常" }
                if (count > 0) {
                    val time = extractor.sampleTime
                    if (firstTime < 0) firstTime = time
                    val normalized = normalizedAudioTime(time, firstTime, previousTime)
                    require(bytesWritten <= MAX_AUDIO_OUTPUT_BYTES - count) { "音频输出超过 512 MiB 安全上限，请使用较短视频" }
                    info.set(0, count, normalized, if (flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    writer.writeSampleData(targetTrack, buffer, info)
                    previousTime = normalized; bytesWritten += count; frames++
                    if (normalized - lastReport >= 250_000) { onProgress(UtilityProgress(normalized, duration)); lastReport = normalized }
                }
                if (!extractor.advance()) break
            }
            task.ensureActive()
            require(frames > 0 && bytesWritten > 0) { "音轨没有有效 AAC 数据，未生成空音频" }
            writer.stop(); started = false
            task.ensureActive()
            require(file.length() in 1..(MAX_AUDIO_OUTPUT_BYTES + 16L * 1024 * 1024)) { "导出音频大小异常" }
            onProgress(UtilityProgress(duration ?: previousTime, duration ?: previousTime.takeIf { it > 0 }))
            MediaOutput(file, "audio/mp4", "星辰-音轨${trackIndex + 1}.m4a", note =
                "已无损封装 AAC 音轨，共 $frames 帧。未重新编码、未改动原视频；仅导出所选音轨，不包含画面。")
        } finally {
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    private fun openExtractor(context: Context, uri: Uri): MediaExtractor {
        requireContent(uri)
        val extractor = MediaExtractor()
        try { extractor.setDataSource(context, uri, null); return extractor }
        catch (error: Exception) {
            extractor.release()
            throw IllegalArgumentException("无法读取视频轨道。请重新选择本机可访问的视频；若文件来自云盘，请先完整下载到手机", error)
        }
    }

    private fun requireContent(uri: Uri) { require(uri.scheme == "content") { "请通过系统文件选择器选择文件" } }
    private fun hexChar(ch: Char): Boolean = ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
    private fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        val alphabet = "0123456789abcdef"
        bytes.forEach { value -> append(alphabet[(value.toInt() ushr 4) and 15]); append(alphabet[value.toInt() and 15]) }
    }
    private fun MediaFormat.stringOrNull(key: String): String? = if (containsKey(key)) runCatching { getString(key) }.getOrNull() else null
    private fun MediaFormat.intOrNull(key: String): Int? = if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null
    private fun MediaFormat.longOrNull(key: String): Long? = if (containsKey(key)) runCatching { getLong(key) }.getOrNull() else null

    private class ScanSource(width: Int, height: Int, private val bytes: ByteArray) : LuminanceSource(width, height) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            require(y in 0 until height)
            val result = if (row == null || row.size < width) ByteArray(width) else row
            bytes.copyInto(result, 0, y * width, (y + 1) * width)
            return result
        }
        override fun getMatrix(): ByteArray = bytes
        override fun isRotateSupported(): Boolean = true
        override fun rotateCounterClockwise(): ScanSource {
            val rotated = ByteArray(bytes.size)
            for (y in 0 until height) for (x in 0 until width) rotated[(width - x - 1) * height + y] = bytes[y * width + x]
            return ScanSource(height, width, rotated)
        }
    }

    private suspend fun <T> translated(block: suspend () -> T): T = try { withUtilityComponentErrors { block() } }
    catch (error: CancellationException) { throw error }
    catch (error: OutOfMemoryError) { throw IllegalArgumentException("可用内存不足，请换用较小文件或关闭其他页面后重试", error) }
    catch (error: SecurityException) { throw IllegalArgumentException("文件读取权限已失效，请重新选择文件", error) }
    catch (error: IOException) { throw IllegalArgumentException("文件读写失败，请检查文件可读且手机缓存空间充足", error) }
    catch (error: IllegalStateException) { throw IllegalArgumentException("系统无法处理此媒体文件，请换一个格式受支持且完整的文件", error) }

    private suspend fun outputWork(context: Context, block: suspend (WorkFiles) -> MediaOutput): MediaOutput = translated {
        var owner: WorkFiles? = null
        var delivered = false
        try {
            val result = withContext(Dispatchers.IO) {
                val files = WorkFiles(context.applicationContext)
                owner = files
                var output: MediaOutput? = null
                try {
                    val generated = block(files)
                    currentCoroutineContext().ensureActive()
                    require(generated.file.isFile && generated.file.length() > 0) { "未能生成有效文件" }
                    output = generated
                    generated
                } finally { files.cleanup(output?.file) }
            }
            currentCoroutineContext().ensureActive()
            delivered = true
            result
        } finally { if (!delivered) owner?.cleanup(null) }
    }

    /** Resolve and verify the absolute owned path immediately before creating/deleting. */
    private class WorkFiles(context: Context) {
        private val root: File
        private val created = LinkedHashSet<File>()
        init {
            val cache = context.cacheDir.canonicalFile
            val candidate = File(cache, "xingchen-media")
            require(candidate.canonicalFile.parentFile == cache) { "媒体缓存位置异常" }
            require(candidate.isDirectory || candidate.mkdirs()) { "无法创建媒体缓存目录" }
            root = candidate.canonicalFile
            require(root.parentFile == cache && root.isDirectory) { "媒体缓存位置异常" }
        }
        fun create(extension: String): File {
            require(extension in setOf("png", "bin", "m4a", "jpg", "webp"))
            val file = File(root, "${UUID.randomUUID()}.$extension")
            require(file.canonicalFile.parentFile == root) { "媒体缓存文件位置异常" }
            if (!file.createNewFile()) throw IOException("无法创建媒体缓存文件")
            created.add(file)
            return file
        }
        suspend fun stageImage(uri: Uri): File {
            requireContent(uri)
            val file = create("bin")
            val task = currentCoroutineContext()
            task.ensureActive()
            val input = fileContextResolver(uri)
            input.use { source ->
                FileOutputStream(file).use { target ->
                    UtilityImageLogic.copyInput(source, target) { task.ensureActive() }
                }
            }
            task.ensureActive()
            return file
        }
        private val resolver = context.applicationContext.contentResolver
        private fun fileContextResolver(uri: Uri): InputStream = resolver.openInputStream(uri)
            ?: throw IllegalArgumentException("无法打开所选图片，请重新选择")
        fun cleanup(keep: File?) {
            created.toList().forEach { file ->
                if (file != keep) {
                    val safe = runCatching { file.canonicalFile.parentFile == root && file.isFile }.getOrDefault(false)
                    if (safe && runCatching { file.delete() }.getOrDefault(false)) created.remove(file)
                }
            }
        }
    }
    private class CheckedStream(output: OutputStream, private val task: CoroutineContext, private val limit: Long = Long.MAX_VALUE) : FilterOutputStream(output) {
        private var written = 0L
        private fun check(count: Int) {
            task.ensureActive()
            require(count >= 0 && written <= limit - count) { "输出图片超过 64 MiB，请减小尺寸或换用 JPEG / WebP" }
            written += count
        }
        override fun write(value: Int) { check(1); out.write(value) }
        override fun write(buffer: ByteArray, offset: Int, length: Int) { check(length); out.write(buffer, offset, length) }
    }
}
