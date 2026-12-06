package app.xingchen.toolbox.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.MediaEngine
import app.xingchen.toolbox.features.MediaOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PdfReaderContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var pages by remember { mutableIntStateOf(0) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingSave by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    val busy = exporting || pendingSave != null
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri; name = "PDF 文档"; page = 0; pages = 0; loading = true; bitmap = null
            scope.launch {
                val resolved = NativeFiles.name(context, uri)
                if (source == uri) name = resolved
            }
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val file = pendingSave
        pendingSave = null
        if (uri == null) exporting = false
        if (uri != null && file != null) scope.launch {
            exporting = true
            try { NativeFiles.save(context, file, uri); message = "当前页已保存为 PNG" }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "保存失败" }
            finally { exporting = false }
        }
    }
    LaunchedEffect(source, page) {
        val uri = source ?: return@LaunchedEffect
        loading = true; message = null; bitmap = null
        try {
            if (pages == 0) pages = MediaEngine.pdfInfo(context, uri)
            bitmap = MediaEngine.renderPdfPage(context, uri, page)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = e.message ?: "PDF 无法打开，文件可能损坏或需要密码" }
        finally { loading = false }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ToolHero("随手打开，清晰阅读", "从手机选择 PDF，逐页查看，需要时把当前页保存成图片。", Icons.Outlined.PictureAsPdf, "本机文档 · 原文件保留")
            Spacer(Modifier.height(14.dp))
            Button(onClick = { picker.launch(arrayOf("application/pdf")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("打开本机 PDF") }
            if (name.isNotBlank()) Text(name, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
            Text("逐页阅读，支持将当前页导出为图片；本版不包含文字检索、OCR 或密码解锁。", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (loading || exporting) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        message?.let { item { Text(it, color = MaterialTheme.colorScheme.primary) } }
        if (pages > 0) item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                OutlinedButton(enabled = !loading && !busy && page > 0, onClick = { if (loading || exporting || pendingSave != null) return@OutlinedButton; loading = true; bitmap = null; page-- }) { Text("上一页") }
                Text("${page + 1} / $pages", Modifier.padding(top = 12.dp))
                OutlinedButton(enabled = !loading && !busy && page + 1 < pages, onClick = { if (loading || exporting || pendingSave != null) return@OutlinedButton; loading = true; bitmap = null; page++ }) { Text("下一页") }
            }
        }
        bitmap?.let { current -> item { Image(current.asImageBitmap(), "PDF 第 ${page + 1} 页", Modifier.fillMaxWidth().heightIn(min = 160.dp)) } }
        if (bitmap != null) item {
            Button(enabled = !loading && !busy, onClick = {
                if (loading || exporting || pendingSave != null) return@Button
                val uri = source ?: return@Button
                val selectedPage = page
                exporting = true
                scope.launch {
                    try {
                        pendingSave = MediaEngine.exportPdfPage(context, uri, selectedPage)
                        saver.launch("PDF-第${selectedPage + 1}页.png")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { pendingSave = null; message = e.message ?: "导出失败" }
                    finally { exporting = false }
                }
            }) { Text("导出当前页 PNG") }
        }
    }
}
