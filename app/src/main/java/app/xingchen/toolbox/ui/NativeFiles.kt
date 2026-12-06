package app.xingchen.toolbox.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.compose.runtime.saveable.listSaver
import app.xingchen.toolbox.features.MediaOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal val MediaOutputSaver = listSaver<MediaOutput?, String>(
    save = { output -> output?.let { listOf(it.file.absolutePath, it.mime, it.displayName, it.width.toString(), it.height.toString(), it.note) } ?: emptyList() },
    restore = { values -> if (values.isEmpty()) null else MediaOutput(File(values[0]), values[1], values[2], values[3].toInt(), values[4].toInt(), values[5]) }
)
internal val SelectedUriSaver = listSaver<Uri?, String>(
    save = { it?.let { uri -> listOf(uri.toString()) } ?: emptyList() },
    restore = { it.firstOrNull()?.let(Uri::parse) }
)
internal val SelectedUrisSaver = listSaver<List<Uri>, String>(
    save = { uris -> uris.map(Uri::toString) }, restore = { values -> values.map(Uri::parse) }
)

internal object NativeFiles {
    suspend fun name(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0)?.take(240) else null
            }
        }.getOrNull() ?: "所选文件"
    }

    suspend fun save(context: Context, output: MediaOutput, destination: Uri) = withContext(Dispatchers.IO) {
        val owned = File(context.cacheDir, "xingchen-media").canonicalFile
        require(output.file.canonicalFile.parentFile == owned && output.file.isFile) { "导出文件已过期，请重新生成" }
        require(destination.scheme == "content") { "请选择系统文件提供器中的保存位置" }
        context.contentResolver.openOutputStream(destination, "w")?.use { target ->
            output.file.inputStream().use { source ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    target.write(buffer, 0, count)
                }
            }
        } ?: error("无法写入所选位置，请换一个文件夹")
    }

    suspend fun text(context: Context, name: String, mime: String, text: String): MediaOutput = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "xingchen-media").apply { mkdirs() }
        val file = File(directory, "${UUID.randomUUID()}-${name.substringAfterLast('/')}")
        file.writeText(text, Charsets.UTF_8)
        MediaOutput(file, mime, name)
    }

    fun share(context: Context, output: MediaOutput) {
        val owned = File(context.cacheDir, "xingchen-media").canonicalFile
        require(output.file.canonicalFile.parentFile == owned && output.file.isFile) { "文件已过期，请重新生成" }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", output.file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = output.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri(output.displayName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(share, "分享 ${output.displayName}"))
    }
}
