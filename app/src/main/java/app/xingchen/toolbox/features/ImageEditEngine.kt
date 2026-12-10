package app.xingchen.toolbox.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.IOException
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Real, local image editing. Inputs are staged read-only; results are fresh cache files. */
object ImageEditEngine {
    private const val MAX_EDGE = 4096
    private const val MAX_SOURCE_EDGE = 65_535
    private const val MAX_SOURCE_PIXELS = 200_000_000L
    private const val MAX_PREVIEW_EDGE = 1200
    private const val PDF_WIDTH = 595
    private const val PDF_HEIGHT = 842
    private const val PDF_MARGIN = 24f
    private val mutex = Mutex()

    suspend fun apply(context: Context, uri: Uri, request: ImageEditRequest, maxEdge: Int = 2560): MediaOutput =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                currentCoroutineContext().ensureActive()
                require(maxEdge in 256..MAX_EDGE) { "输出最长边应在 256–4096 像素之间" }
                ImageEditLogic.validateRect(request.crop)
                request.mask?.let { ImageEditLogic.validateRect(it, 0.005f) }
                request.perspective?.let { ImageEditLogic.validateQuad(it) }
                val files = ImageFiles(context.applicationContext)
                var input: File? = null
                var current: Bitmap? = null
                var output: File? = null
                var delivered = false
                try {
                    val staged = files.stage(uri)
                    input = staged
                    current = decode(ImageDecoder.createSource(staged), maxEdge, pixelBudget())
                    request.perspective?.let { quad ->
                        val next = perspective(current!!, quad, maxEdge, pixelBudget())
                        current!!.recycle(); current = next
                    }
                    request.mask?.let { rect ->
                        val next = pixelate(current!!, rect, ImageEditLogic.maskBlock(request.maskBlock))
                        current!!.recycle(); current = next
                    }
                    val crop = ImageEditLogic.cropPixels(request.crop, current!!.width, current!!.height)
                    if (!(crop[0] == 0 && crop[1] == 0 && crop[2] == current!!.width && crop[3] == current!!.height)) {
                        val next = Bitmap.createBitmap(current!!, crop[0], crop[1], crop[2] - crop[0], crop[3] - crop[1])
                        current!!.recycle(); current = next
                    }
                    val turns = ImageEditLogic.rotateTurns(request.rotateQuarterTurns)
                    if (turns != 0) {
                        val matrix = Matrix().apply { postRotate(turns * 90f) }
                        val next = Bitmap.createBitmap(current!!, 0, 0, current!!.width, current!!.height, matrix, true)
                        current!!.recycle(); current = next
                    }
                    if (request.grayscale || ImageEditLogic.contrast(request.contrast) != 1f) {
                        val next = colorTransform(current!!, request.grayscale, ImageEditLogic.contrast(request.contrast))
                        current!!.recycle(); current = next
                    }
                    currentCoroutineContext().ensureActive()
                    val generatedFile = files.newFile(request.output.extension)
                    output = generatedFile
                    when (request.output) {
                        ImageEditOutput.JPEG -> encodeImage(current!!, generatedFile, Bitmap.CompressFormat.JPEG, 92)
                        ImageEditOutput.PNG -> encodeImage(current!!, generatedFile, Bitmap.CompressFormat.PNG, 100)
                        ImageEditOutput.PDF -> encodePdf(current!!, generatedFile)
                    }
                    currentCoroutineContext().ensureActive()
                    require(generatedFile.length() in 1..ImageEditLogic.MAX_OUTPUT_BYTES) { "输出文件超过 128 MiB，请缩小图片或改用 JPEG" }
                    val label = when (request.output) {
                        ImageEditOutput.JPEG -> "星辰-编辑图片.jpg"
                        ImageEditOutput.PNG -> "星辰-编辑图片.png"
                        ImageEditOutput.PDF -> "星辰-编辑文档.pdf"
                    }
                    MediaOutput(generatedFile, request.output.mime, label, current!!.width, current!!.height,
                        "已按 EXIF 方向正确解码；裁剪、旋转、局部打码、颜色调整和手动四角校正均在本机完成。原图未修改.").also { delivered = true }
                } finally {
                    current?.recycle()
                    files.cleanupExcept(if (delivered) output else null)
                }
            }
        }

    /** Bounded source preview. ImageDecoder applies the encoded EXIF orientation by default. */
    suspend fun preview(context: Context, uri: Uri, maxEdge: Int = MAX_PREVIEW_EDGE): Bitmap =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                currentCoroutineContext().ensureActive()
                require(maxEdge in 256..MAX_PREVIEW_EDGE) { "预览尺寸无效" }
                val files = ImageFiles(context.applicationContext)
                try {
                    val input = files.stage(uri)
                    try { decode(ImageDecoder.createSource(input), maxEdge, pixelBudget()) }
                    finally { files.cleanupExcept(null) }
                } catch (error: Throwable) {
                    files.cleanupExcept(null)
                    throw error
                }
            }
        }

    private fun pixelBudget(): Long {
        val runtime = Runtime.getRuntime()
        val available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
        val reserve = max(16L * 1024 * 1024, runtime.maxMemory() / 8)
        return min(ImageEditLogic.MAX_PIXELS, ((available - reserve) / 16).coerceAtLeast(4096))
    }

    private suspend fun decode(source: ImageDecoder.Source, maxEdge: Int, budget: Long): Bitmap {
        var decoded: Bitmap? = null
        try {
            decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                require(width in 1..MAX_SOURCE_EDGE && height in 1..MAX_SOURCE_EDGE && width.toLong() * height <= MAX_SOURCE_PIXELS) {
                    "图片尺寸过大：最多 2 亿像素、单边 65535 像素"
                }
                val scale = min(1.0, min(maxEdge.toDouble() / max(width, height), kotlin.math.sqrt(budget.toDouble() / (width.toLong() * height))))
                val targetW = (width * scale).toInt().coerceAtLeast(1)
                val targetH = (height * scale).toInt().coerceAtLeast(1)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(targetW, targetH)
                decoder.setOnPartialImageListener { false }
            }
            currentCoroutineContext().ensureActive()
            require(decoded!!.config != Bitmap.Config.HARDWARE && decoded!!.width.toLong() * decoded!!.height <= budget) {
                "图片解码超出安全像素预算，请减小图片后重试"
            }
            decoded.density = Bitmap.DENSITY_NONE
            return decoded
        } catch (error: Throwable) {
            decoded?.recycle()
            throw when (error) {
                is ImageDecoder.DecodeException -> IllegalArgumentException("图片无法解码，请换一张系统支持的图片", error)
                else -> error
            }
        }
    }

    private fun perspective(source: Bitmap, quad: ImageEditQuad, maxEdge: Int, budget: Long): Bitmap {
        val p = quad.points().map { ImageEditLogic.pointPixels(it, source.width, source.height) }
        val width = (((distance(p[0], p[1]) + distance(p[2], p[3])) / 2f).toInt()).coerceAtLeast(64)
        val height = (((distance(p[0], p[3]) + distance(p[1], p[2])) / 2f).toInt()).coerceAtLeast(64)
        val scale = min(1.0, min(maxEdge.toDouble() / max(width, height), kotlin.math.sqrt(budget.toDouble() / (width.toLong() * height))))
        val outW = (width * scale).toInt().coerceAtLeast(1)
        val outH = (height * scale).toInt().coerceAtLeast(1)
        val src = p.flatMap { it.asList() }.toFloatArray()
        val dst = floatArrayOf(0f, 0f, outW.toFloat(), 0f, outW.toFloat(), outH.toFloat(), 0f, outH.toFloat())
        val matrix = Matrix()
        require(matrix.setPolyToPoly(src, 0, dst, 0, 4)) { "四角校正参数无法计算" }
        return Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).also { result ->
            result.eraseColor(Color.WHITE)
            Canvas(result).drawBitmap(source, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
    }

    private fun distance(a: FloatArray, b: FloatArray): Float = hypot(a[0] - b[0], a[1] - b[1])

    private fun colorTransform(source: Bitmap, grayscale: Boolean, contrast: Float): Bitmap {
        val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val matrix = ColorMatrix()
        if (grayscale) matrix.setSaturation(0f)
        if (contrast != 1f) {
            val shift = 128f * (1f - contrast)
            val c = floatArrayOf(contrast, 0f, 0f, 0f, shift, 0f, contrast, 0f, 0f, shift,
                0f, 0f, contrast, 0f, shift, 0f, 0f, 0f, 1f, 0f)
            val adjustment = ColorMatrix(c)
            matrix.postConcat(adjustment)
        }
        Canvas(result).drawBitmap(source, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        })
        return result
    }

    private fun pixelate(source: Bitmap, rect: ImageEditRect, block: Int): Bitmap {
        val bounds = ImageEditLogic.cropPixels(rect, source.width, source.height)
        val result = source.copy(Bitmap.Config.ARGB_8888, true)
        val width = bounds[2] - bounds[0]
        val height = bounds[3] - bounds[1]
        val smallW = max(1, (width + block - 1) / block)
        val smallH = max(1, (height + block - 1) / block)
        val sample = Bitmap.createBitmap(source, bounds[0], bounds[1], width, height)
        val reduced = Bitmap.createScaledBitmap(sample, smallW, smallH, false)
        try {
            Canvas(result).drawBitmap(reduced, null, Rect(bounds[0], bounds[1], bounds[2], bounds[3]), Paint())
        } finally {
            sample.recycle(); reduced.recycle()
        }
        return result
    }

    private fun encodeImage(source: Bitmap, file: File, format: Bitmap.CompressFormat, quality: Int) {
        val target = if (format == Bitmap.CompressFormat.JPEG && source.hasAlpha()) Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888) else null
        try {
            target?.eraseColor(Color.WHITE)
            if (target != null) Canvas(target).drawBitmap(source, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            val bitmap = target ?: source
            LimitedOutput(FileOutputStream(file)).use { output -> require(bitmap.compress(format, quality, output)) { "图片编码失败，请换一种输出格式" } }
        } finally { target?.recycle() }
    }

    private fun encodePdf(source: Bitmap, file: File) {
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(PDF_WIDTH, PDF_HEIGHT, 1).create())
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            val scale = min((PDF_WIDTH - PDF_MARGIN * 2) / source.width, (PDF_HEIGHT - PDF_MARGIN * 2) / source.height)
            val w = source.width * scale; val h = source.height * scale
            val left = (PDF_WIDTH - w) / 2f; val top = (PDF_HEIGHT - h) / 2f
            canvas.drawBitmap(source, null, RectF(left, top, left + w, top + h), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            document.finishPage(page)
            LimitedOutput(FileOutputStream(file)).use { document.writeTo(it) }
        } finally { document.close() }
    }

    private class ImageFiles(private val context: Context) {
        private val root = File(context.cacheDir, "xingchen-media").canonicalFile
        private val created = LinkedHashSet<File>()
        init { require(root.parentFile == context.cacheDir.canonicalFile); if (!root.isDirectory && !root.mkdirs()) throw IOException("无法创建媒体缓存目录") }
        fun newFile(extension: String): File = File(root, "${UUID.randomUUID()}.$extension").also { file ->
            require(file.canonicalFile.parentFile == root && file.createNewFile())
            created += file
        }
        suspend fun stage(uri: Uri): File {
            require(uri.scheme in setOf("content", "file", "android.resource")) { "请选择本机图片，不支持远程地址" }
            val file = newFile("bin")
            var bytes = 0L
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(file).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            bytes += read
                            require(bytes <= ImageEditLogic.MAX_INPUT_BYTES) { "单张输入图片最多 60 MiB" }
                            output.write(buffer, 0, read)
                        }
                    }
                } ?: error("无法打开图片，请重新选择并授予读取权限")
                require(bytes > 0) { "图片文件为空" }
                return file
            } catch (error: Throwable) { file.delete(); created.remove(file); throw error }
        }
        fun cleanupExcept(keep: File?) { created.toList().forEach { if (it != keep) { runCatching { it.delete() }; created.remove(it) } } }
    }

    private class LimitedOutput(output: OutputStream) : FilterOutputStream(output) {
        private var written = 0L
        override fun write(value: Int) { check(written < ImageEditLogic.MAX_OUTPUT_BYTES) { "输出文件超过 128 MiB" }; out.write(value); written++ }
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            require(length >= 0 && written + length <= ImageEditLogic.MAX_OUTPUT_BYTES) { "输出文件超过 128 MiB" }
            out.write(buffer, offset, length); written += length
        }
    }
}
