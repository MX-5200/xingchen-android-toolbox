package app.xingchen.toolbox.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.xingchen.toolbox.tools.MediaLayout
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** New cache output only; the UI is responsible for a user-selected save/share destination. */
data class MediaOutput(
    val file: File,
    val mime: String,
    val displayName: String,
    val width: Int = 0,
    val height: Int = 0,
    val note: String = ""
)

/**
 * Independent, offline Android media workflows. No input is changed or deleted.
 *
 * Inputs are copied through ContentResolver into bounded, UUID-owned cache files;
 * this also makes nonseekable document-provider PDFs usable by PdfRenderer.
 * ImageDecoder applies encoded orientation before the target software/sRGB decode.
 * Each long native operation is checked for cancellation before and afterwards;
 * copies, output writes, watermark rows and multi-image loops also check within work.
 *
 * Returned files live in cacheDir/xingchen-media/ and can be evicted by Android.
 * These are JPEG/PNG image operations and basic platform PDF rendering/creation,
 * not lossless source preservation, OCR, PDF editing or universal PDF support.
 */
object MediaEngine {
    private const val MAX_INPUT_BYTES = 60L * 1024 * 1024
    private const val MAX_LIVE_INPUT_BYTES = 240L * 1024 * 1024
    private const val MAX_OUTPUT_BYTES = 128L * 1024 * 1024
    private const val MAX_SOURCE_PIXELS = 200_000_000L
    private const val MAX_SOURCE_EDGE = 65_535
    private const val A4_WIDTH = 595
    private const val A4_HEIGHT = 842
    private const val PDF_MARGIN = 24f
    private val operationMutex = Mutex()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** gap and maxEdge are output pixels; a stitch normalizes the cross axis without upscaling. */
    suspend fun generate(
        context: Context,
        toolId: String,
        uris: List<Uri>,
        quality: Int = 85,
        maxEdge: Int = 2560,
        horizontal: Boolean = false,
        gap: Int = 0,
        watermark: String = "仅用于办理业务"
    ): MediaOutput = fileWork(context) { files ->
        require(quality in 1..100) { "JPEG 质量应在 1–100 之间" }
        validateMaxEdge(maxEdge)
        require(gap in 0..256) { "拼接间隙应在 0–256 像素之间" }
        require(uris.isNotEmpty()) { "请先选择图片" }
        val budget = pixelBudget()
        when (toolId) {
            "image_compress" -> {
                require(uris.size == 1) { "图片压缩每次请选择 1 张图片" }
                compress(files, uris.single(), quality, maxEdge, budget)
            }
            "image_stitch" -> {
                require(uris.size in 2..8) { "拼接需要选择 2–8 张图片，并按所需顺序排列" }
                stitch(files, uris, quality, maxEdge, horizontal, gap, budget)
            }
            "image_watermark" -> {
                require(uris.size == 1) { "文字水印每次请选择 1 张图片" }
                val text = watermark.trim()
                require(text.isNotBlank()) { "请输入可见的水印文字" }
                require(text.codePointCount(0, text.length) <= 120) { "水印最多 120 个字符" }
                require(text.none { Character.isISOControl(it) }) { "水印不能包含换行、制表符或控制字符" }
                require(text.any { !it.isWhitespace() && !Character.isSpaceChar(it) && Character.getType(it) != Character.FORMAT.toInt() }) {
                    "水印需要包含可见的文字，不能只有空格或零宽字符"
                }
                applyWatermark(files, uris.single(), quality, maxEdge, text, budget)
            }
            "image_split" -> {
                require(uris.size == 1) { "九宫格切图每次请选择 1 张图片" }
                split(files, uris.single(), maxEdge, budget)
            }
            "pdf_images" -> {
                require(uris.size in 1..30) { "图片转 PDF 每次支持 1–30 张图片" }
                imagesPdf(files, uris, maxEdge, budget)
            }
            else -> throw IllegalArgumentException("不支持的媒体操作：$toolId")
        }
    }

    /** Number of pages; password/encrypted, corrupt and unsupported PDFs return a readable error. */
    suspend fun pdfInfo(context: Context, uri: Uri): Int = readWork(context) { files ->
        withPdf(files, uri) { renderer ->
            currentCoroutineContext().ensureActive()
            renderer.pageCount.also { require(it > 0) { "PDF 没有可显示的页面" } }
        }
    }

    /**
     * pageIndex is zero-based. The caller owns the returned software ARGB_8888 bitmap
     * and must recycle it once no longer displayed (never recycle a live UI bitmap).
     */
    suspend fun renderPdfPage(context: Context, uri: Uri, pageIndex: Int, maxEdge: Int = 1600): Bitmap {
        var produced: Bitmap? = null
        try {
            val result = readWork(context) { files ->
                validateMaxEdge(maxEdge)
                renderPage(files, uri, pageIndex, maxEdge, pixelBudget()).also { produced = it }
            }
            currentCoroutineContext().ensureActive()
            return result
        } catch (error: Throwable) {
            // withContext has prompt cancellation: recycle a result discarded at its return boundary.
            produced?.recycle()
            throw error
        }
    }

    /** A FileProvider-friendly PNG export for the viewer; does not touch the PDF. */
    suspend fun exportPdfPage(context: Context, uri: Uri, pageIndex: Int, maxEdge: Int = 1600): MediaOutput =
        fileWork(context) { files ->
            validateMaxEdge(maxEdge)
            val bitmap = renderPage(files, uri, pageIndex, maxEdge, pixelBudget())
            try {
                val file = files.newFile("png")
                writeBitmap(files, file, bitmap, Bitmap.CompressFormat.PNG, 100)
                MediaOutput(file, "image/png", "星辰-PDF第${pageIndex + 1}页.png", bitmap.width, bitmap.height,
                    "仅将当前页栅格化导出，不提取文字；最多 1200 万像素，白色背景，未改动原 PDF。")
            } finally { bitmap.recycle() }
        }

    private fun validateMaxEdge(maxEdge: Int) {
        require(maxEdge in 64..8192) { "最大边长应在 64–8192 像素之间" }
    }

    /** Conservative budget for a source, destination and native decoding overhead together. */
    private fun pixelBudget(): Long {
        val runtime = Runtime.getRuntime()
        val available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
        val reserve = max(16L * 1024 * 1024, runtime.maxMemory() / 8)
        val budget = min(MediaLayout.MAX_OUTPUT_PIXELS, (available - reserve) / 16)
        require(budget >= 4096) { "当前可用内存不足，请关闭其他页面或减小图片后重试" }
        return budget
    }

    private data class Decoded(val bitmap: Bitmap, val source: MediaLayout.Size)

    private suspend fun decode(
        file: File, maxEdge: Int, budget: Long, requested: MediaLayout.Size? = null
    ): Decoded {
        currentCoroutineContext().ensureActive()
        var original: MediaLayout.Size? = null
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val source = MediaLayout.Size(info.size.width, info.size.height)
                require(source.width <= MAX_SOURCE_EDGE && source.height <= MAX_SOURCE_EDGE && source.pixels <= MAX_SOURCE_PIXELS) {
                    "图片尺寸过大：原图最多 2 亿像素、单边最多 65535 像素，请先缩小原图"
                }
                original = source
                val target = requested ?: MediaLayout.fit(source, maxEdge, budget)
                require(maxOf(target.width, target.height) <= maxEdge && target.pixels <= budget) { "解码目标超出安全像素预算" }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                decoder.setTargetSize(target.width, target.height)
                decoder.setOnPartialImageListener { false }
            }
        } catch (error: ImageDecoder.DecodeException) {
            throw IllegalArgumentException("图片无法解码：文件可能损坏、授权失效或格式不受系统支持", error)
        }
        try {
            currentCoroutineContext().ensureActive()
            require(bitmap.config != Bitmap.Config.HARDWARE && bitmap.width.toLong() * bitmap.height <= budget) {
                "图片解码结果超出安全预算，请减小边长"
            }
            bitmap.density = Bitmap.DENSITY_NONE
            return Decoded(bitmap, original ?: throw IllegalArgumentException("无法读取图片尺寸"))
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    private suspend fun sizeOf(file: File): MediaLayout.Size {
        val decoded = decode(file, 1, 1)
        try { return decoded.source } finally { decoded.bitmap.recycle() }
    }

    private suspend fun decodeUri(files: WorkFiles, uri: Uri, maxEdge: Int, budget: Long): Decoded {
        val input = files.stage(uri)
        try { return decode(input, maxEdge, budget) } finally { files.discard(input) }
    }

    private fun newBitmap(size: MediaLayout.Size, white: Boolean): Bitmap =
        Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888).also {
            it.density = Bitmap.DENSITY_NONE
            it.eraseColor(if (white) Color.WHITE else Color.TRANSPARENT)
        }

    private fun opaqueCopy(source: Bitmap): Bitmap {
        val result = newBitmap(MediaLayout.Size(source.width, source.height), white = true)
        try {
            Canvas(result).drawBitmap(source, 0f, 0f, bitmapPaint)
            return result
        } catch (error: Throwable) { result.recycle(); throw error }
    }

    private suspend fun compress(files: WorkFiles, uri: Uri, quality: Int, maxEdge: Int, budget: Long): MediaOutput {
        val decoded = decodeUri(files, uri, maxEdge, budget)
        val source = decoded.bitmap
        try {
            val flattened = if (source.hasAlpha()) opaqueCopy(source) else source
            try {
                val output = files.newFile("jpg")
                writeBitmap(files, output, flattened, Bitmap.CompressFormat.JPEG, quality)
                return MediaOutput(output, "image/jpeg", "星辰-压缩图片.jpg", source.width, source.height,
                    "JPEG 质量 $quality；原尺寸 ${decoded.source.width}×${decoded.source.height}，输出 ${source.width}×${source.height}。" +
                        "透明区域转为白色，已应用原图方向；不会保留原 EXIF/色域/动画，也不保证文件一定更小。")
            } finally { if (flattened !== source) flattened.recycle() }
        } finally { source.recycle() }
    }

    private suspend fun stitch(
        files: WorkFiles, uris: List<Uri>, quality: Int, maxEdge: Int,
        horizontal: Boolean, gap: Int, budget: Long
    ): MediaOutput {
        val inputs = ArrayList<File>(uris.size)
        val sizes = ArrayList<MediaLayout.Size>(uris.size)
        uris.forEach { uri ->
            currentCoroutineContext().ensureActive()
            val input = files.stage(uri)
            inputs.add(input)
            sizes.add(sizeOf(input))
        }
        val layout = MediaLayout.stitch(sizes, horizontal, gap, maxEdge, budget)
        val result = newBitmap(layout.size, white = true)
        try {
            val canvas = Canvas(result)
            inputs.forEachIndexed { index, input ->
                currentCoroutineContext().ensureActive()
                val cell = layout.cells[index]
                val target = MediaLayout.Size(cell.width, cell.height)
                val decoded = try { decode(input, maxOf(target.width, target.height), target.pixels, target) }
                    finally { files.discard(input) }
                try {
                    canvas.drawBitmap(decoded.bitmap, null, Rect(cell.left, cell.top, cell.right, cell.bottom), bitmapPaint)
                } finally { decoded.bitmap.recycle() }
            }
            val output = files.newFile("jpg")
            writeBitmap(files, output, result, Bitmap.CompressFormat.JPEG, quality)
            return MediaOutput(output, "image/jpeg", "星辰-${if (horizontal) "横向" else "纵向"}拼图.jpg", result.width, result.height,
                "按选择顺序拼接 ${uris.size} 张图片，间隙 $gap 像素；以最小原图横截面统一尺寸，必要时整图继续缩小，不放大小图。" +
                    "白色背景、JPEG 质量 $quality，最多 1200 万像素；原图未改动。")
        } finally { result.recycle() }
    }

    private suspend fun applyWatermark(
        files: WorkFiles, uri: Uri, quality: Int, maxEdge: Int, text: String, budget: Long
    ): MediaOutput {
        val decoded = decodeUri(files, uri, maxEdge, budget)
        val source = decoded.bitmap
        val bitmap = try { opaqueCopy(source) } finally { source.recycle() }
        try {
            require(min(bitmap.width, bitmap.height) >= 32) { "图片太小，请选择至少 32×32 像素的图片添加可见水印" }
            val canvas = Canvas(bitmap)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(110, 30, 30, 30)
                textSize = (min(bitmap.width, bitmap.height) / 18f).coerceIn(14f, 80f)
                setShadowLayer(1.2f, 0f, 0f, Color.argb(145, 255, 255, 255))
            }
            val radians = Math.toRadians(28.0)
            val rotatedWidth = (abs(cos(radians)) * bitmap.width + abs(sin(radians)) * bitmap.height).toFloat()
            val rotatedHeight = (abs(sin(radians)) * bitmap.width + abs(cos(radians)) * bitmap.height).toFloat()
            // Keep a long watermark legible within a tile without unbounded text draws.
            val maximumTextWidth = max(40f, rotatedWidth * 0.72f)
            val measured = textPaint.measureText(text)
            require(measured > 0f) { "请输入系统字体可以显示的水印文字" }
            if (measured > maximumTextWidth) textPaint.textSize *= maximumTextWidth / measured
            require(textPaint.textSize >= 8f) { "水印相对图片太长，请缩短文字或选择较大图片" }
            val stepX = max(textPaint.measureText(text) + max(24f, textPaint.textSize * 2f), rotatedWidth / 48f)
            val stepY = max(max(32f, textPaint.textSize * 3.5f), rotatedHeight / 48f)
            val save = canvas.save()
            try {
                canvas.translate(bitmap.width / 2f, bitmap.height / 2f)
                canvas.rotate(-28f)
                var y = -rotatedHeight / 2f - stepY
                var row = 0
                while (y <= rotatedHeight / 2f + stepY) {
                    currentCoroutineContext().ensureActive()
                    var x = -rotatedWidth / 2f - stepX + if (row % 2 == 0) 0f else stepX / 2f
                    while (x <= rotatedWidth / 2f + stepX) {
                        canvas.drawText(text, x, y, textPaint)
                        x += stepX
                    }
                    row++
                    y += stepY
                }
            } finally { canvas.restoreToCount(save) }
            val output = files.newFile("jpg")
            writeBitmap(files, output, bitmap, Bitmap.CompressFormat.JPEG, quality)
            return MediaOutput(output, "image/jpeg", "星辰-文字水印.jpg", bitmap.width, bitmap.height,
                "重复可见文字水印；白色透明背景转底，输出 JPEG 质量 $quality。仅增加可见标记，不是数字版权保护，无法保证不可去除。")
        } finally { bitmap.recycle() }
    }

    private suspend fun split(files: WorkFiles, uri: Uri, maxEdge: Int, budget: Long): MediaOutput {
        val decoded = decodeUri(files, uri, maxEdge, budget)
        val source = decoded.bitmap
        try {
            val cells = MediaLayout.grid(MediaLayout.Size(source.width, source.height))
            val output = files.newFile("zip")
            val context = currentCoroutineContext()
            ZipOutputStream(files.outputStream(output, context)).use { zip ->
                zip.setLevel(Deflater.NO_COMPRESSION) // The nine PNG members are already compressed.
                cells.forEachIndexed { index, cell ->
                    context.ensureActive()
                    val tile = newBitmap(MediaLayout.Size(cell.width, cell.height), white = false)
                    try {
                        Canvas(tile).drawBitmap(source, Rect(cell.left, cell.top, cell.right, cell.bottom),
                            Rect(0, 0, tile.width, tile.height), bitmapPaint)
                        zip.putNextEntry(ZipEntry("${index + 1}_r${index / 3 + 1}_c${index % 3 + 1}.png"))
                        require(tile.compress(Bitmap.CompressFormat.PNG, 100, zip)) { "无法写出切图 PNG" }
                        context.ensureActive()
                        zip.closeEntry()
                    } finally { tile.recycle() }
                }
            }
            return MediaOutput(output, "application/zip", "星辰-九宫格切图.zip", source.width, source.height,
                "按从左到右、从上到下导出 9 张 PNG，保留透明像素；原尺寸不可整除时边缘像素完整分配。" +
                    "切分画布 ${source.width}×${source.height}；可能已按边长/内存预算缩小，未修改原图。")
        } finally { source.recycle() }
    }

    private suspend fun imagesPdf(files: WorkFiles, uris: List<Uri>, maxEdge: Int, budget: Long): MediaOutput {
        // PdfDocument may retain native snapshots until writeTo. Bound the total,
        // not only the currently decoded image, and release each Java Bitmap promptly.
        val totalEmbeddedBudget = min(24_000_000L, budget * 2)
        val pageBudget = min(budget, totalEmbeddedBudget / uris.size).coerceAtLeast(1)
        val imageEdge = min(maxEdge, 2400)
        val output = files.newFile("pdf")
        val document = PdfDocument()
        try {
            uris.forEachIndexed { index, uri ->
                currentCoroutineContext().ensureActive()
                val decoded = decodeUri(files, uri, imageEdge, pageBudget)
                try {
                    val page = document.startPage(PdfDocument.PageInfo.Builder(A4_WIDTH, A4_HEIGHT, index + 1).create())
                    try {
                        val canvas = page.canvas
                        canvas.drawColor(Color.WHITE)
                        val source = decoded.bitmap
                        val scale = min((A4_WIDTH - 2 * PDF_MARGIN) / source.width, (A4_HEIGHT - 2 * PDF_MARGIN) / source.height)
                        val width = source.width * scale
                        val height = source.height * scale
                        val left = (A4_WIDTH - width) / 2f
                        val top = (A4_HEIGHT - height) / 2f
                        canvas.drawBitmap(source, null, RectF(left, top, left + width, top + height), bitmapPaint)
                    } finally { document.finishPage(page) }
                } finally { decoded.bitmap.recycle() }
            }
            currentCoroutineContext().ensureActive()
            files.outputStream(output, currentCoroutineContext()).use { document.writeTo(it) }
            currentCoroutineContext().ensureActive()
        } finally { document.close() }
        return MediaOutput(output, "application/pdf", "星辰-照片文档.pdf", note =
            "按选择顺序生成 ${uris.size} 页 A4 纵向 PDF，每图一页、等比居中、白边。" +
                "图片最长不超过 $imageEdge 像素，并受整份文档像素预算限制；不含 OCR 或可搜索文字，不是无损原图打包。")
    }

    private suspend fun renderPage(files: WorkFiles, uri: Uri, index: Int, maxEdge: Int, budget: Long): Bitmap {
        var produced: Bitmap? = null
        try {
            return withPdf(files, uri) { renderer ->
                require(index >= 0 && index < renderer.pageCount) { "PDF 页码越界，请选择 1–${renderer.pageCount} 页" }
                renderer.openPage(index).use { page ->
                    currentCoroutineContext().ensureActive()
                    val target = MediaLayout.fit(MediaLayout.Size(page.width, page.height), maxEdge, budget, allowUpscale = true)
                    val bitmap = newBitmap(target, white = true)
                    produced = bitmap
                    val matrix = Matrix().apply { setScale(target.width.toFloat() / page.width, target.height.toFloat() / page.height) }
                    page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    currentCoroutineContext().ensureActive()
                    bitmap
                }
            }
        } catch (error: Throwable) {
            // Includes page/renderer close errors after rendering but before the bitmap is returned.
            produced?.recycle()
            throw error
        }
    }

    private suspend fun <T> withPdf(files: WorkFiles, uri: Uri, block: suspend (PdfRenderer) -> T): T {
        val input = files.stage(uri)
        try {
            currentCoroutineContext().ensureActive()
            val descriptor = ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try {
                PdfRenderer(descriptor)
            } catch (error: Throwable) {
                runCatching { descriptor.close() }
                when (error) {
                    is SecurityException -> throw IllegalArgumentException("暂不支持加密或需要密码的 PDF，请先提供无密码版本", error)
                    is IOException, is IllegalArgumentException -> throw IllegalArgumentException("PDF 无法打开：可能损坏或不受 Android PDF 引擎支持", error)
                    else -> throw error
                }
            }
            // Renderer owns and closes the descriptor after a successful construction.
            renderer.use { return block(it) }
        } finally { files.discard(input) }
    }

    private suspend fun writeBitmap(files: WorkFiles, file: File, bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int) {
        val context = currentCoroutineContext()
        context.ensureActive()
        files.outputStream(file, context).use { stream ->
            require(bitmap.compress(format, quality, stream)) { "图片编码失败，请更换图片或减小尺寸" }
        }
        context.ensureActive()
    }

    private suspend fun <T> readWork(context: Context, block: suspend (WorkFiles) -> T): T = translatedErrors {
        withContext(Dispatchers.IO) {
            operationMutex.withLock {
                currentCoroutineContext().ensureActive()
                val files = WorkFiles(context.applicationContext)
                try { block(files) } finally { files.cleanupExcept(null) }
            }
        }
    }

    private suspend fun fileWork(context: Context, block: suspend (WorkFiles) -> MediaOutput): MediaOutput = translatedErrors {
        var owner: WorkFiles? = null
        var delivered = false
        try {
            val result = withContext(Dispatchers.IO) {
                operationMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    val files = WorkFiles(context.applicationContext)
                    owner = files
                    var output: MediaOutput? = null
                    try {
                        val generated = block(files)
                        output = generated
                        currentCoroutineContext().ensureActive()
                        require(generated.file.isFile && generated.file.length() > 0) { "未能生成有效媒体文件" }
                        generated
                    } finally { files.cleanupExcept(output?.file) }
                }
            }
            currentCoroutineContext().ensureActive()
            delivered = true
            result
        } finally {
            // Covers cancellation at withContext's return boundary as well as native/IO failures.
            if (!delivered) owner?.cleanupExcept(null)
        }
    }

    private suspend fun <T> translatedErrors(block: suspend () -> T): T = try { block() }
        catch (error: CancellationException) { throw error }
        catch (error: OutOfMemoryError) {
            throw IllegalArgumentException("处理图片或 PDF 时内存不足，请减小边长、减少图片数量，或换较小文件重试", error)
        } catch (error: SecurityException) {
            throw IllegalArgumentException("无法读取所选文件，授权可能已失效，请重新选择文件", error)
        } catch (error: IOException) {
            throw IllegalArgumentException("媒体文件读写失败，请确认文件可读、缓存空间充足，并重新选择文件", error)
        } catch (error: IllegalStateException) {
            throw IllegalArgumentException("系统媒体处理失败，请换一个受支持的文件或减小尺寸后重试", error)
        }

    /** Tracks exact newly created paths, never scans/deletes arbitrary cache or user files. */
    private class WorkFiles(private val context: Context) {
        private val root: File
        private val created = LinkedHashSet<File>()
        private val inputSizes = HashMap<File, Long>()
        private var liveInputBytes = 0L

        init {
            val cache = context.cacheDir.canonicalFile
            val candidate = File(cache, "xingchen-media")
            require(candidate.canonicalFile.parentFile == cache) { "媒体缓存目录位置异常" }
            if (!candidate.isDirectory && !candidate.mkdirs()) throw IOException("无法创建媒体缓存目录")
            root = candidate.canonicalFile
            require(root.parentFile == cache && root.isDirectory) { "媒体缓存目录位置异常" }
        }

        fun newFile(extension: String): File {
            require(extension in setOf("bin", "jpg", "png", "zip", "pdf")) { "不支持的缓存文件类型" }
            val file = File(root, "${UUID.randomUUID()}.$extension")
            require(file.canonicalFile.parentFile == root) { "媒体缓存文件位置异常" }
            if (!file.createNewFile()) throw IOException("无法创建独立媒体缓存文件")
            created.add(file)
            return file
        }

        private fun verifyOwned(file: File) {
            require(file in created && file.canonicalFile.parentFile == root && file.isFile) { "拒绝访问非本次创建的媒体缓存文件" }
        }

        suspend fun stage(uri: Uri): File {
            require(uri.scheme in setOf("content", "file", "android.resource")) { "请选择本机文件；不支持网络图片或远程 URL" }
            val task = currentCoroutineContext()
            task.ensureActive()
            val file = newFile("bin")
            inputSizes[file] = 0L
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(file).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var bytes = 0L
                    while (true) {
                        task.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        require(bytes + read <= MAX_INPUT_BYTES) { "单个输入文件最多 60 MiB，请先缩小文件或减少 PDF 内容" }
                        require(liveInputBytes + read <= MAX_LIVE_INPUT_BYTES) { "待拼接文件总量最多 240 MiB，请减少图片数量或使用较小文件" }
                        output.write(buffer, 0, read)
                        bytes += read
                        liveInputBytes += read
                        inputSizes[file] = bytes
                    }
                    require(bytes > 0) { "所选文件为空，请重新选择" }
                }
            } ?: throw IllegalArgumentException("无法打开所选文件，请重新选择并授予读取权限")
            task.ensureActive()
            return file
        }

        fun outputStream(file: File, context: CoroutineContext): OutputStream {
            verifyOwned(file)
            return CheckedOutputStream(FileOutputStream(file), context)
        }

        fun discard(file: File) {
            if (file !in created) return
            // Resolve and verify immediately before deletion, even on failure/cancellation.
            val safe = runCatching { file.canonicalFile.parentFile == root && file.isFile }.getOrDefault(false)
            if (safe && runCatching { file.delete() }.getOrDefault(false)) {
                created.remove(file)
                liveInputBytes -= inputSizes.remove(file) ?: 0L
            }
        }

        fun cleanupExcept(keep: File?) {
            created.toList().forEach { file -> if (file != keep) discard(file) }
        }
    }

    private class CheckedOutputStream(output: OutputStream, private val context: CoroutineContext) : FilterOutputStream(output) {
        private var written = 0L
        private fun before(length: Int) {
            context.ensureActive()
            require(length >= 0 && length.toLong() <= MAX_OUTPUT_BYTES - written) {
                "输出文件超过 128 MiB 安全上限，请减小边长或减少图片数量"
            }
        }
        override fun write(value: Int) {
            before(1)
            out.write(value)
            written++
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            before(length)
            out.write(buffer, offset, length)
            written += length
        }
    }
}
