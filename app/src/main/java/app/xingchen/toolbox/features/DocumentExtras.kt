package app.xingchen.toolbox.features

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.Writer
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class PdfTextResult(val text: String, val pages: Int, val first: Int, val last: Int)
internal object DocumentExtras {
    suspend fun readText(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "请选择本机文档" }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(chunk); if (n < 0) break
                require(buffer.size() + n <= 512 * 1024) { "文档最多 512 KiB" }
                buffer.write(chunk, 0, n)
            }
            buffer.toByteArray()
        } ?: error("无法读取文档")
        ContentCodec.decodeText(bytes).also { require(it.length <= MarkdownCodec.MAX_CHARACTERS) { "文档最多 12 万字符" } }
    }
    suspend fun pdfText(context: Context, uri: Uri, first: Int, last: Int?): PdfTextResult = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "请选择本机 PDF" }
        require(first in 1..5000 && (last == null || last in first..5000)) { "页码范围无效" }
        val cache = context.cacheDir.canonicalFile
        val root = File(cache, "xingchen-pdf-text-tasks").canonicalFile
        require(root.parentFile == cache && (root.mkdirs() || root.isDirectory))
        val task = File(root, UUID.randomUUID().toString()).canonicalFile
        require(task.parentFile == root && task.mkdir())
        try {
            val staged = File(task, "input.pdf")
            context.contentResolver.openInputStream(uri)?.use { input ->
                staged.outputStream().use { output ->
                    val buffer = ByteArray(65536); var bytes = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer); if (n < 0) break
                        bytes += n; require(bytes <= 128L * 1024 * 1024) { "PDF 最大支持 128 MiB" }
                        output.write(buffer, 0, n)
                    }
                }
            } ?: error("无法读取 PDF")
            PDFBoxResourceLoader.init(context.applicationContext)
            val storage = MemoryUsageSetting.setupMixed(16L * 1024 * 1024, 192L * 1024 * 1024).setTempDir(task)
            PDDocument.load(staged, storage).use { document ->
                require(!document.isEncrypted && document.currentAccessPermission.canExtractContent()) { "此 PDF 已加密或不允许文字提取" }
                require(document.numberOfPages in 1..5000) { "PDF 页数需在 1–5000 页以内" }
                val end = last ?: document.numberOfPages
                require(first <= document.numberOfPages && end <= document.numberOfPages) { "页码超出 ${document.numberOfPages} 页" }
                val text = StringBuilder()
                val coroutine = currentCoroutineContext()
                val writer = object : Writer() {
                    override fun write(cbuf: CharArray, off: Int, len: Int) {
                        coroutine.ensureActive()
                        require(text.length + len <= 2_000_000) { "提取结果超过 200 万字符，请缩小页码范围" }
                        text.append(cbuf, off, len)
                    }
                    override fun flush() = Unit
                    override fun close() = Unit
                }
                PDFTextStripper().apply { startPage = first; endPage = end; sortByPosition = true }.writeText(document, writer)
                currentCoroutineContext().ensureActive()
                PdfTextResult(text.toString().trim(), document.numberOfPages, first, end)
            }
        } finally {
            // Task and root were both canonicalized and checked before any file was created.
            require(task.parentFile == root && root.parentFile == cache)
            task.deleteRecursively()
        }
    }
    suspend fun imageInfo(context: Context, uri: Uri): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "请选择本机图片" }
        val source = UtilityEngine.inspectImage(context, uri)
        val result = mutableListOf("格式" to source.mime, "尺寸" to "${source.width} × ${source.height}", "文件大小" to "${source.bytes} 字节")
        context.contentResolver.openInputStream(uri)?.use { input ->
            val exif = runCatching { ExifInterface(input) }.getOrNull()
            exif?.let {
                listOf("制造商" to ExifInterface.TAG_MAKE, "机型" to ExifInterface.TAG_MODEL,
                    "拍摄时间" to ExifInterface.TAG_DATETIME_ORIGINAL, "方向" to ExifInterface.TAG_ORIENTATION,
                    "镜头" to ExifInterface.TAG_LENS_MODEL, "曝光" to ExifInterface.TAG_EXPOSURE_TIME,
                    "ISO" to ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, "软件" to ExifInterface.TAG_SOFTWARE).forEach { (label, tag) ->
                    it.getAttribute(tag)?.takeIf(String::isNotBlank)?.let { value -> result += label to value.take(240) }
                }
                result += "地理位置" to if (it.latLong != null) "含 GPS 坐标（本页不展示）" else "未发现可读 GPS 坐标"
            }
        }
        currentCoroutineContext().ensureActive()
        result
    }
}
