package app.xingchen.toolbox.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.sqrt

internal enum class OcrLanguage(val label: String) {
    CHINESE("中文"),
    LATIN("英文 / 拉丁")
}

internal data class OcrResult(
    val text: String,
    val language: OcrLanguage,
    val width: Int,
    val height: Int,
    val blocks: Int,
    val lines: Int,
    val truncated: Boolean
)

/** Pure limits shared by the Android OCR path and JVM boundary tests. */
internal object OcrLogic {
    const val MAX_INPUT_BYTES = 64L * 1024 * 1024
    const val MAX_PIXELS = 12_000_000L
    const val MAX_EDGE = 4096
    const val MAX_OUTPUT_CHARS = 100_000

    fun targetSize(width: Int, height: Int, maxEdge: Int = MAX_EDGE, maxPixels: Long = MAX_PIXELS): Pair<Int, Int> {
        require(width in 1..65_535 && height in 1..65_535) { "图片尺寸无效或过大" }
        val pixels = width.toLong() * height
        require(pixels <= 200_000_000L) { "图片原尺寸过大，请先缩小后识别" }
        require(maxEdge in 256..8192 && maxPixels in 4096..MAX_PIXELS) { "OCR 图片预算无效" }
        val scale = min(1.0, min(maxEdge.toDouble() / maxOf(width, height), sqrt(maxPixels.toDouble() / pixels)))
        return ((width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1))
    }

    fun boundedText(value: String, limit: Int = MAX_OUTPUT_CHARS): String {
        require(limit in 1..MAX_OUTPUT_CHARS)
        return value.take(limit)
    }

    fun lineCount(value: String): Int = if (value.isEmpty()) 0 else value.count { it == '\n' } + 1
}

/** On-device ML Kit OCR. The recognizer owns the bitmap until its Task completes. */
internal object OcrEngine {
    suspend fun recognize(context: Context, uri: Uri, language: OcrLanguage): OcrResult {
        val app = context.applicationContext
        val staged = stage(app, uri)
        var bitmap: Bitmap? = null
        var recognizer: TextRecognizer? = null
        try {
            bitmap = decode(staged)
            val dimensions = bitmap.width to bitmap.height
            recognizer = when (language) {
                OcrLanguage.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                OcrLanguage.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            }
            val ownedBitmap = bitmap
            val ownedRecognizer = recognizer
            bitmap = null
            recognizer = null
            val recognized = awaitTask(ownedRecognizer, ownedBitmap)
            val raw = recognized.text.orEmpty()
            val text = OcrLogic.boundedText(raw)
            return OcrResult(
                text = text,
                language = language,
                width = dimensions.first,
                height = dimensions.second,
                blocks = recognized.textBlocks.size,
                lines = recognized.textBlocks.sumOf { it.lines.size },
                truncated = raw.length > text.length
            )
        } finally {
            // If ownership was transferred to awaitTask, its completion listener releases both.
            bitmap?.recycle()
            recognizer?.close()
            staged.delete()
        }
    }

    suspend fun exportText(context: Context, destination: Uri, text: String) = withContext(Dispatchers.IO) {
        require(destination.scheme == "content") { "请选择系统文件提供器中的保存位置" }
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= OcrLogic.MAX_OUTPUT_CHARS * 4L) { "识别结果过大，请删减后再导出" }
        context.contentResolver.openOutputStream(destination, "w")?.use { output ->
            var offset = 0
            while (offset < bytes.size) {
                coroutineContext.ensureActive()
                val size = min(64 * 1024, bytes.size - offset)
                output.write(bytes, offset, size)
                offset += size
            }
            output.flush()
        } ?: error("无法写入所选位置")
    }

    private suspend fun awaitTask(recognizer: TextRecognizer, bitmap: Bitmap): com.google.mlkit.vision.text.Text =
        suspendCancellableCoroutine { continuation ->
            val released = AtomicBoolean(false)
            fun release() {
                if (released.compareAndSet(false, true)) {
                    bitmap.recycle()
                    recognizer.close()
                }
            }
            try {
                val task = recognizer.process(InputImage.fromBitmap(bitmap, 0))
                // Do not release on coroutine cancellation: the ML Kit Task is not cancellable.
                // Its completion listener owns cleanup and runs for success, failure, or cancellation.
                task.addOnCompleteListener { completed ->
                    release()
                    if (!continuation.isActive) return@addOnCompleteListener
                    if (completed.isSuccessful) {
                        val result = completed.result
                        if (result != null) continuation.resume(result)
                        else continuation.resumeWithException(IllegalStateException("识别结果为空"))
                    } else {
                        continuation.resumeWithException(completed.exception ?: IllegalStateException("文字识别失败"))
                    }
                }
            } catch (error: Throwable) {
                release()
                if (continuation.isActive) continuation.resumeWithException(error)
            }
            continuation.invokeOnCancellation {
                // Intentionally empty; see comment above. The listener still closes resources.
            }
        }

    private suspend fun stage(context: Context, uri: Uri): File = withContext(Dispatchers.IO) {
        val size = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }
        require(size == null || size in 1..OcrLogic.MAX_INPUT_BYTES) {
            "图片文件过大，最多支持 ${OcrLogic.MAX_INPUT_BYTES / (1024 * 1024)} MiB"
        }
        val directory = File(context.cacheDir, "xingchen-ocr").apply { mkdirs() }
        val file = File(directory, "${UUID.randomUUID()}.image")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        total += count
                        require(total <= OcrLogic.MAX_INPUT_BYTES) {
                            "图片文件过大，最多支持 ${OcrLogic.MAX_INPUT_BYTES / (1024 * 1024)} MiB"
                        }
                        output.write(buffer, 0, count)
                    }
                    require(total > 0) { "所选文件为空" }
                }
            } ?: error("无法读取所选图片，请重新选择")
            file
        } catch (cancelled: CancellationException) {
            file.delete()
            throw cancelled
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
    }

    private suspend fun decode(file: File): Bitmap = withContext(Dispatchers.Default) {
        coroutineContext.ensureActive()
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val target = OcrLogic.targetSize(info.size.width, info.size.height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(target.first, target.second)
                // ImageDecoder applies encoded EXIF orientation before this bitmap is returned.
                decoder.setOnPartialImageListener { false }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: IOException) {
            throw IllegalArgumentException("图片损坏或格式不受支持，请重新选择 JPG、PNG 或 WebP 图片", error)
        } catch (error: Throwable) {
            throw IllegalArgumentException("图片解码失败，请重新选择一张清晰图片", error)
        }
    }
}
