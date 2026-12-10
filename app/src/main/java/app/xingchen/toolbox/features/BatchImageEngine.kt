package app.xingchen.toolbox.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Bounded, sequential batch image conversion. Inputs stay read-only and are never held together. */
object BatchImageEngine {
    private const val ROOT = "xingchen-media"
    private const val STAGE = "xingchen-batch-image"
    private val operationMutex = Mutex()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    suspend fun process(
        context: Context,
        uris: List<Uri>,
        names: List<String>,
        request: BatchImageRequest,
        progress: (UtilityProgress) -> Unit = {}
    ): BatchImageReport {
        // Ownership transfers only after withContext has returned to the caller. Its prompt
        // cancellation may discard a computed result while dispatching back from IO.
        val created = ArrayList<File>()
        var delivered = false
        try {
            val report = withContext(Dispatchers.IO) {
                operationMutex.withLock {
                    BatchImageLogic.validateRequest(request)
                    require(uris.size == names.size) { "图片和名称数量不一致" }
                    require(uris.size in 1..BatchImageLogic.MAX_IMAGES) { "每批请选择 1–30 张图片" }
                    val outputs = ArrayList<BatchImageItemResult>(uris.size)
                    var totalRead = 0L
                    var retainedBytes = 0L
                    val cacheRoot = context.cacheDir.canonicalFile
                    val stageBase = File(cacheRoot, STAGE).canonicalFile
                    val outputRoot = File(cacheRoot, ROOT).canonicalFile
                    require(stageBase.parentFile == cacheRoot && outputRoot.parentFile == cacheRoot)
                    require(stageBase.mkdirs() || stageBase.isDirectory)
                    val stageRoot = File(stageBase, UUID.randomUUID().toString()).canonicalFile
                    require(stageRoot.parentFile == stageBase && stageRoot.mkdirs())
                    require(outputRoot.mkdirs() || outputRoot.isDirectory) { "无法创建图片输出目录" }
                    try {
                        for (position in uris.indices) {
                            currentCoroutineContext().ensureActive()
                            progress(UtilityProgress(position.toLong(), uris.size.toLong()))
                            val outputName = BatchImageLogic.safeOutputName(names[position], position, request.format)
                            var actualBytes = 0L
                            val result = try {
                                val metadataBytes = querySize(context, uris[position])
                                require(metadataBytes <= BatchImageLogic.MAX_INPUT_BYTES_PER_IMAGE) { "单张图片不能超过 60 MiB" }
                                require(totalRead < BatchImageLogic.MAX_TOTAL_INPUT_BYTES) { "所选图片总读取量不能超过 240 MiB" }
                                val item = BatchImageItemPlan(position, names[position], outputName, metadataBytes)
                                val limit = BatchImageLogic.remainingOutputBytes(retainedBytes)
                                require(limit > 0) { "批量输出总大小已达到 384 MiB" }
                                val staged = stage(context, uris[position], stageRoot, BatchImageLogic.MAX_TOTAL_INPUT_BYTES - totalRead) { read ->
                                    totalRead += read
                                    actualBytes += read
                                }
                                try {
                                    val output = convertOne(staged, item, request, outputRoot, created, progress, position, uris.size, limit)
                                    retainedBytes += output.file.length()
                                    BatchImageItemResult(position, names[position], outputName, actualBytes, output,
                                        note = note(actualBytes, output.file.length(), request))
                                } finally { staged.delete() }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                BatchImageItemResult(position, names[position], outputName, actualBytes,
                                    error = error.message?.take(300) ?: "处理失败")
                            }
                            outputs += result
                        }
                        var zipError: String? = null
                        val zip = if (request.zipOutput && outputs.any { it.success }) {
                            try {
                                val file = zipOutputs(outputs, outputRoot, created)
                                MediaOutput(file, "application/zip", "星辰-批量图片.zip", note = "共 ${outputs.count { it.success }} 个成功结果；失败项未写入 ZIP。")
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (error: Exception) {
                                zipError = error.message?.take(300) ?: "ZIP 生成失败"
                                null
                            }
                        } else null
                        currentCoroutineContext().ensureActive()
                        progress(UtilityProgress(uris.size.toLong(), uris.size.toLong()))
                        BatchImageReport(outputs, zip, zipError = zipError)
                    } finally {
                        stageRoot.listFiles()?.forEach { it.delete() }
                        stageRoot.delete()
                    }
                }
            }
            val retained = report.items.mapNotNull { it.output?.file }.toSet() + listOfNotNull(report.zip?.file)
            created.filter { it !in retained }.forEach { runCatching { it.delete() } }
            delivered = true
            return report
        } finally {
            if (!delivered) created.forEach { runCatching { it.delete() } }
        }
    }

    private fun querySize(context: Context, uri: Uri): Long {
        return context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            ?.takeIf { it >= 0 } ?: 1L
    }

    private suspend fun stage(context: Context, uri: Uri, root: File, remainingBudget: Long, onRead: (Long) -> Unit): File {
        require(uri.scheme == "content" || uri.scheme == "file") { "请选择系统文件提供器中的图片" }
        val target = File(root, "${UUID.randomUUID()}.input").canonicalFile
        require(target.parentFile == root && !target.exists())
        var bytes = 0L
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        bytes += count
                        onRead(count.toLong())
                        require(bytes <= BatchImageLogic.MAX_INPUT_BYTES_PER_IMAGE && bytes <= remainingBudget) { "所选图片总读取量不能超过 240 MiB" }
                        output.write(buffer, 0, count)
                    }
                }
            } ?: error("无法读取图片，请重新选择并授予读取权限")
            require(bytes > 0) { "图片文件为空" }
            return target
        } catch (error: Throwable) { target.delete(); throw error }
    }

    private suspend fun convertOne(
        staged: File, item: BatchImageItemPlan, request: BatchImageRequest, root: File,
        created: MutableList<File>, progress: (UtilityProgress) -> Unit, index: Int, total: Int, outputLimit: Long
    ): MediaOutput {
        val budget = pixelBudget()
        require(outputLimit > 0) { "批量输出总大小已达到 384 MiB" }
        val attempts = BatchImageLogic.searchAttempts(request)
        var best: File? = null
        var bestBytes = Long.MAX_VALUE
        for (values in attempts) {
            currentCoroutineContext().ensureActive()
            val bitmap = decode(staged, values.first, budget)
            try {
                val encoded = try {
                    encode(root, item.outputName, bitmap, request.format, values.second, outputLimit, created)
                } catch (tooLarge: OutputLimitExceeded) {
                    // A smaller bounded attempt may still fit the remaining aggregate budget.
                    continue
                }
                val bytes = encoded.length()
                if (bytes < bestBytes) {
                    best?.delete()
                    best = encoded
                    bestBytes = bytes
                } else encoded.delete()
                progress(UtilityProgress(index.toLong(), total.toLong()))
                val target = request.targetKiB
                if (target == null || bestBytes <= target.toLong() * 1024L || !request.format.lossy) break
            } finally { bitmap.recycle() }
        }
        val chosen = best ?: error("图片编码未生成结果")
        return MediaOutput(chosen, request.format.mime, item.outputName, note = "批量图片处理；输出仅保留新文件，原图未修改。")
    }

    private fun pixelBudget(): Long {
        val runtime = Runtime.getRuntime()
        val available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
        val reserve = max(16L * 1024 * 1024, runtime.maxMemory() / 8)
        return min(BatchImageLogic.MAX_OUTPUT_PIXELS, ((available - reserve) / 16).coerceAtLeast(4096))
    }

    private suspend fun decode(file: File, maxEdge: Int, budget: Long): Bitmap {
        var bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val target = BatchImageLogic.fitSize(info.size.width, info.size.height, maxEdge, budget)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            decoder.setTargetSize(target.first, target.second)
            decoder.setOnPartialImageListener { false }
        }
        try {
            currentCoroutineContext().ensureActive()
            require(bitmap.config != Bitmap.Config.HARDWARE && bitmap.width.toLong() * bitmap.height <= budget) { "图片解码超出内存预算" }
            bitmap.density = Bitmap.DENSITY_NONE
            return bitmap
        } catch (error: Throwable) { bitmap.recycle(); throw error }
    }

    private class OutputLimitExceeded : IllegalArgumentException("批量输出超过 384 MiB")

    private fun encode(root: File, name: String, source: Bitmap, format: BatchImageFormat, quality: Int, outputLimit: Long, created: MutableList<File>): File {
        val destination = File(root, "${UUID.randomUUID()}-$name").canonicalFile
        require(destination.parentFile == root && destination.createNewFile())
        try {
            val bitmap = if (format == BatchImageFormat.JPEG && source.hasAlpha()) {
                Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE); Canvas(it).drawBitmap(source, 0f, 0f, paint)
                }
            } else source
            try {
                FileOutputStream(destination).use { raw ->
                    LimitedOutput(raw, min(BatchImageLogic.MAX_OUTPUT_BYTES_PER_IMAGE, outputLimit)).use { out ->
                        val compression = when (format) {
                            BatchImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
                            BatchImageFormat.PNG -> Bitmap.CompressFormat.PNG
                            BatchImageFormat.WEBP -> Bitmap.CompressFormat.WEBP_LOSSY
                        }
                        require(bitmap.compress(compression, if (format.lossy) quality else 100, out)) { "系统未能编码图片" }
                    }
                }
            } finally { if (bitmap !== source) bitmap.recycle() }
            require(destination.length() in 1..BatchImageLogic.MAX_OUTPUT_BYTES_PER_IMAGE)
            created += destination
            return destination
        } catch (error: Throwable) { destination.delete(); throw error }
    }

    private suspend fun zipOutputs(items: List<BatchImageItemResult>, root: File, created: MutableList<File>): File {
        val destination = File(root, "${UUID.randomUUID()}-batch.zip").canonicalFile
        require(destination.parentFile == root && destination.createNewFile())
        var totalInput = 0L
        try {
            ZipOutputStream(FileOutputStream(destination)).use { zip ->
                items.filter { it.success }.forEach { item ->
                    currentCoroutineContext().ensureActive()
                    val output = item.output ?: return@forEach
                    require(output.file.canonicalFile.parentFile == root && output.file.isFile) { "批量结果缓存已失效" }
                    totalInput += output.file.length()
                    require(totalInput <= BatchImageLogic.MAX_TOTAL_OUTPUT_BYTES) { "批量输出超过 384 MiB，未生成 ZIP" }
                    zip.putNextEntry(ZipEntry(output.displayName))
                    FileInputStream(output.file).use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > 0) zip.write(buffer, 0, count)
                        }
                    }
                    zip.closeEntry()
                }
            }
            require(destination.length() in 1..BatchImageLogic.MAX_TOTAL_OUTPUT_BYTES)
            created += destination
            return destination
        } catch (error: Throwable) { destination.delete(); throw error }
    }

    private fun note(source: Long, output: Long, request: BatchImageRequest): String {
        val reduction = BatchImageLogic.reductionPercent(source, output)
        val direction = if (reduction >= 0) "减少" else "增加"
        return "实测 $source → $output 字节，体积$direction ${kotlin.math.abs(reduction).let { "%.1f".format(Locale.ROOT, it) }}%；" +
            (request.targetKiB?.let { "目标约 ${it} KiB（有限次尝试，未承诺达到）。" } ?: "未设置目标体积。")
    }

    private class LimitedOutput(private val output: OutputStream, private val limit: Long) : FilterOutputStream(output) {
        private var count = 0L
        override fun write(value: Int) {
            if (count >= limit) throw OutputLimitExceeded()
            output.write(value); count++
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            if (length < 0 || offset < 0 || offset > buffer.size - length) throw IndexOutOfBoundsException()
            if (count > limit - length) throw OutputLimitExceeded()
            output.write(buffer, offset, length); count += length
        }
    }
}
