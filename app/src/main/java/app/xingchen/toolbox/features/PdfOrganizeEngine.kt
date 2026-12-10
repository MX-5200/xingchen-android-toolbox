package app.xingchen.toolbox.features

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.UUID

/** Lossless page-level PDF work. Pages are imported as PDF objects, never rendered to images. */
object PdfOrganizeEngine {
    private const val TASK_ROOT = "xingchen-pdf-tasks"
    private const val OUTPUT_ROOT = "xingchen-media"
    private val mutex = Mutex()
    private val resourceMutex = Mutex()
    private var resourcesReady = false

    private suspend fun ensureResources(context: Context) {
        resourceMutex.withLock {
            if (!resourcesReady) {
                withContext(Dispatchers.IO) { PDFBoxResourceLoader.init(context.applicationContext) }
                resourcesReady = true
            }
        }
    }

    suspend fun inspect(context: Context, uris: List<Uri>, progress: (UtilityProgress) -> Unit = {}): List<PdfInputInfo> =
        withContext(Dispatchers.IO) {
            ensureResources(context)
            mutex.withLock {
                require(uris.size in 1..PdfOrganizeLogic.MAX_INPUTS) { "每次请选择 1–${PdfOrganizeLogic.MAX_INPUTS} 个 PDF" }
                val task = taskDirectory(context)
                val staged = ArrayList<File>()
                try {
                    var bytes = 0L
                    uris.forEachIndexed { index, uri ->
                        currentCoroutineContext().ensureActive()
                        val file = stage(context, uri, task, index, PdfOrganizeLogic.MAX_INPUT_BYTES - bytes) { count ->
                            progress(UtilityProgress(bytes + count, PdfOrganizeLogic.MAX_INPUT_BYTES))
                        }
                        staged += file
                        bytes += file.length()
                    }
                    val infos = staged.mapIndexed { index, file ->
                        currentCoroutineContext().ensureActive()
                        progress(UtilityProgress(index.toLong(), staged.size.toLong()))
                        inspectFile(file, uris[index].toString(), scratchStores = 1)
                    }
                    PdfOrganizeLogic.validateInputs(infos)
                    infos
                } finally { runCatching { task.deleteRecursively() } }
            }
        }

    suspend fun organize(
        context: Context,
        uris: List<Uri>,
        plan: PdfOrganizePlan,
        progress: (UtilityProgress) -> Unit = {}
    ): MediaOutput {
        var pendingOutput: File? = null
        var delivered = false
        try {
            val generated = withContext(Dispatchers.IO) {
        ensureResources(context)
        mutex.withLock {
            PdfOrganizeLogic.validateInputs(plan.inputs)
            PdfOrganizeLogic.validatePlan(plan)
            require(plan.inputs.size == uris.size) { "PDF 来源已变化，请重新选择" }
            val task = taskDirectory(context)
            var output: File? = null
            var keepOutput = false
            val staged = ArrayList<File>()
            val documents = ArrayList<PDDocument>()
            try {
                var stagedBytes = 0L
                uris.forEachIndexed { index, uri ->
                    currentCoroutineContext().ensureActive()
                    val file = stage(context, uri, task, index, PdfOrganizeLogic.MAX_INPUT_BYTES - stagedBytes) { count ->
                        progress(UtilityProgress(stagedBytes + count, PdfOrganizeLogic.MAX_INPUT_BYTES))
                    }
                    staged += file
                    stagedBytes += file.length()
                }
                val actualInputs = staged.mapIndexed { index, file ->
                    currentCoroutineContext().ensureActive()
                    inspectFile(file, uris[index].toString(), scratchStores = uris.size + 1).also { actual ->
                        require(actual == plan.inputs[index]) { "PDF 在处理前发生变化，请重新选择" }
                    }
                }
                PdfOrganizeLogic.validateInputs(actualInputs)
                val scratchStores = uris.size + 1
                staged.forEach { file ->
                    currentCoroutineContext().ensureActive()
                    documents += load(file, scratchStores)
                }
                val sources = documents
                val (resultMemory, resultScratch) = PdfOrganizeLogic.scratchBudget(scratchStores)
                val resultStorage = MemoryUsageSetting.setupMixed(resultMemory, resultScratch).setTempDir(task)
                val result = PDDocument(resultStorage)
                val cloneUtility = PDFCloneUtility(result)
                try {
                    plan.pages.forEachIndexed { index, ref ->
                        currentCoroutineContext().ensureActive()
                        val source = sources.getOrNull(ref.inputIndex) ?: error("页来源无效")
                        val page = source.getPage(ref.pageIndex)
                        val imported = result.importPage(page)
                        // PdfBox-Android does not copy inherited /Resources from the page tree.
                        // Clone the resolved dictionary into the destination document so fonts, images,
                        // forms and other indirect objects remain valid after the source closes.
                        page.resources?.let { sourceResources ->
                            val cloned = cloneUtility.cloneForNewDocument(sourceResources.cosObject) as COSDictionary
                            imported.resources = PDResources(cloned, result.resourceCache)
                        }
                        imported.rotation = PdfOrganizeLogic.normalizeRotation(page.rotation + ref.rotation)
                        progress(UtilityProgress((index + 1).toLong(), plan.pages.size.toLong()))
                    }
                    val root = File(context.cacheDir, OUTPUT_ROOT).canonicalFile
                    require(root.parentFile == context.cacheDir.canonicalFile)
                    require(root.mkdirs() || root.isDirectory)
                    output = File(root, "${UUID.randomUUID()}-${plan.outputName}").canonicalFile
                    require(output!!.parentFile == root && output!!.createNewFile())
                    BoundedFileOutputStream(output!!, PdfOrganizeLogic.MAX_OUTPUT_BYTES).use { result.save(it) }
                } finally { result.close() }
                require(output!!.isFile && output!!.length() in 1..PdfOrganizeLogic.MAX_OUTPUT_BYTES) { "输出 PDF 超过 512 MiB，未交付结果" }
                pendingOutput = output
                keepOutput = true
                MediaOutput(output!!, "application/pdf", plan.outputName, note = "保留 PDF 页面对象的合并/拆分/重排结果；未将页面渲染为图片，原件未修改。")
            } finally {
                documents.forEach { runCatching { it.close() } }
                staged.forEach { runCatching { it.delete() } }
                if (!keepOutput) output?.let { runCatching { it.delete() } }
                runCatching { task.deleteRecursively() }
            }
        }
            }
            currentCoroutineContext().ensureActive()
            delivered = true
            return generated
        } finally {
            // Includes prompt cancellation when returning from the IO dispatcher.
            if (!delivered) pendingOutput?.let { runCatching { it.delete() } }
        }
    }

    private fun inspectFile(file: File, name: String, scratchStores: Int = 1): PdfInputInfo {
        try {
            load(file, scratchStores).use { document ->
                if (document.isEncrypted) throw IllegalArgumentException("PDF 已加密，不支持密码文件")
                val signed = document.signatureDictionaries.isNotEmpty()
                val pages = document.numberOfPages
                require(pages in 1..PdfOrganizeLogic.MAX_PAGES) { "PDF 页数须在 1–${PdfOrganizeLogic.MAX_PAGES} 页以内" }
                return PdfInputInfo(name.substringAfterLast('/').take(240), file.length(), pages, encrypted = false, signed = signed)
            }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Throwable) {
            throw IllegalArgumentException("PDF 无法读取、已损坏或需要密码；不会尝试破解", error)
        }
    }

    private fun load(file: File, scratchStores: Int = 1): PDDocument = try {
        val (memory, scratch) = PdfOrganizeLogic.scratchBudget(scratchStores)
        val storage = MemoryUsageSetting.setupMixed(memory, scratch).setTempDir(file.parentFile)
        PDDocument.load(file, storage)
    } catch (error: java.io.IOException) {
        throw IllegalArgumentException("PDF 无法读取、已损坏或需要密码；不会尝试破解", error)
    } catch (error: RuntimeException) {
        throw IllegalArgumentException("PDF 无法读取、已损坏或需要密码；不会尝试破解", error)
    }

    private fun taskDirectory(context: Context): File {
        val root = File(context.cacheDir, TASK_ROOT).canonicalFile
        require(root.parentFile == context.cacheDir.canonicalFile)
        require(root.mkdirs() || root.isDirectory)
        val task = File(root, UUID.randomUUID().toString()).canonicalFile
        require(task.parentFile == root && task.mkdirs())
        return task
    }

    private class BoundedFileOutputStream(file: File, private val limit: Long) : FilterOutputStream(FileOutputStream(file)) {
        private var count = 0L
        override fun write(value: Int) {
            require(count < limit) { "输出 PDF 超过 512 MiB" }
            out.write(value)
            count++
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            require(count + length <= limit) { "输出 PDF 超过 512 MiB" }
            out.write(buffer, offset, length)
            count += length
        }
    }

    private suspend fun stage(
        context: Context,
        uri: Uri,
        directory: File,
        index: Int,
        remainingBytes: Long,
        progress: (Long) -> Unit
    ): File {
        require(uri.scheme == "content") { "请选择系统文件提供器中的 PDF" }
        require(remainingBytes > 0) { "本次 PDF 总大小最多 512 MiB" }
        val target = File(directory, "$index.pdf").canonicalFile
        require(target.parentFile == directory && !target.exists())
        var total = 0L
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        require(read <= remainingBytes - total) { "本次 PDF 总大小最多 512 MiB" }
                        total += read
                        output.write(buffer, 0, read)
                        progress(total)
                    }
                }
            } ?: error("无法打开 PDF，请重新选择并授予读取权限")
            require(total > 0L) { "PDF 文件为空" }
            return target
        } catch (error: Throwable) {
            runCatching { target.delete() }
            throw error
        }
    }
}
