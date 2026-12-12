package app.xingchen.toolbox.ui

import android.net.Uri
import android.widget.TextView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.HtmlCompat
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun MarkdownContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var text by rememberSaveable { mutableStateOf("") }
    var loaded by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(false) }
    var html by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<MediaOutput?>(null) }
    val draft = remember { File(context.filesDir, "markdown-draft.md") }
    LaunchedEffect(Unit) {
        if (loaded) return@LaunchedEffect
        text = withContext(Dispatchers.IO) { runCatching { if (draft.length() <= 512 * 1024) draft.takeIf(File::isFile)?.readText().orEmpty() else "" }.getOrDefault("") }.take(MarkdownCodec.MAX_CHARACTERS)
        loaded = true
    }
    LaunchedEffect(text) {
        delay(250)
        html = withContext(Dispatchers.Default) { MarkdownCodec.fragment(text) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !task.busy) task.start("正在导入 Markdown") { text = DocumentExtras.readText(context, uri); output = null }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ToolHero("写下想法，即刻预览", "支持 CommonMark 标题、列表、引用、链接与代码块。预览不加载网络图片，不执行 HTML 或脚本。可保存本机草稿或导出 Markdown / HTML。", Icons.Outlined.Description, "离线写作") }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!preview, { preview = false }, label = { Text("编辑") })
                FilterChip(preview, { preview = true }, label = { Text("预览") })
                OutlinedButton(enabled = loaded && !task.busy, onClick = { picker.launch(arrayOf("text/*", "application/octet-stream")) }) { Text("导入") }
                OutlinedButton(enabled = loaded && !task.busy, onClick = {
                    val captured = text
                    task.start("正在保存草稿") {
                        withContext(Dispatchers.IO) {
                            val atomic = android.util.AtomicFile(draft)
                            val stream = atomic.startWrite()
                            try { stream.write(captured.toByteArray()); atomic.finishWrite(stream) }
                            catch (e: Exception) { atomic.failWrite(stream); throw e }
                        }
                        task.success("草稿已保存，下次打开可继续编辑")
                    }
                }) { Text("保存草稿") }
            }
        }
        item {
            if (!preview) OutlinedTextField(text, { if (it.length <= MarkdownCodec.MAX_CHARACTERS) { text = it; output = null } },
                enabled = loaded && !task.busy, modifier = Modifier.fillMaxWidth(), minLines = 12, maxLines = 24,
                label = { Text("Markdown 正文") }, placeholder = { Text("# 我的文档\n\n- 第一件事\n- 第二件事") },
                supportingText = { Text("${text.length} / ${MarkdownCodec.MAX_CHARACTERS} 字符 · 离开前请保存草稿") })
            else GlassCard(Modifier.fillMaxWidth()) {
                val foreground = MaterialTheme.colorScheme.onSurface
                AndroidView(modifier = Modifier.fillMaxWidth().padding(18.dp), factory = { TextView(it).apply { textSize = 17f; setTextIsSelectable(true) } },
                    update = { view ->
                        view.setTextColor(foreground.toArgb())
                        view.text = HtmlCompat.fromHtml(html.ifBlank { "<p>还没有正文</p>" }, HtmlCompat.FROM_HTML_MODE_COMPACT)
                    })
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(enabled = loaded && text.isNotBlank() && !task.busy, onClick = { task.start("正在生成 Markdown") { output = NativeFiles.text(context, "星辰文档.md", "text/markdown", text) } }) { Text("导出 Markdown") }
                OutlinedButton(enabled = loaded && text.isNotBlank() && !task.busy, onClick = { task.start("正在生成 HTML") {
                    val rendered = withContext(Dispatchers.Default) { MarkdownCodec.html(text) }
                    output = NativeFiles.text(context, "星辰文档.html", "text/html", rendered)
                } }) { Text("导出 HTML") }
            }
            UtilityTaskStatus(task)
        }
        output?.let { result -> item { DocumentOutputCard(result, task) } }
    }
}

@Composable
internal fun PdfTextContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var uri by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var first by rememberSaveable { mutableStateOf("1") }
    var last by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<PdfTextResult?>(null) }
    var output by remember { mutableStateOf<MediaOutput?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null && !task.busy) {
            uri = selected; result = null; output = null
            task.start("正在读取文件名") { name = NativeFiles.name(context, selected) }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ToolHero("把 PDF 文字带出来", "提取已有文字层，支持按页选择、复制与 TXT 导出。扫描件或无文字页请使用图片文字识别；本工具不替代 OCR。", Icons.Outlined.PictureAsPdf, "本机处理 · 最多 128 MiB") }
        item { UtilityStep("01", "选择 PDF 与页码", Icons.Outlined.FolderOpen) {
            Text(name.ifBlank { "尚未选择 PDF" })
            OutlinedButton(enabled = !task.busy, onClick = { picker.launch(arrayOf("application/pdf")) }) { Text("选择 PDF") }
            OutlinedTextField(first, { first = it.take(4); result = null; output = null }, enabled = !task.busy, label = { Text("开始页") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(last, { last = it.take(4); result = null; output = null }, enabled = !task.busy, label = { Text("结束页（留空到末页）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(enabled = uri != null && !task.busy, onClick = { task.start("正在提取 PDF 文字") {
                val start = first.toIntOrNull() ?: error("请输入正确的开始页")
                val end = if (last.isBlank()) null else last.toIntOrNull() ?: error("请输入正确的结束页")
                result = DocumentExtras.pdfText(context, uri!!, start, end)
                output = null
                task.success(if (result!!.text.isBlank()) "这些页面没有可提取文字，扫描件请改用 OCR" else "已提取第 ${result!!.first}–${result!!.last} 页")
            } }) { Text("提取文字") }
        } }
        item { UtilityTaskStatus(task) }
        result?.let { found -> item { GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${found.text.length} 字符 · PDF 共 ${found.pages} 页", style = MaterialTheme.typography.titleMedium)
                SelectionContainer { Text(found.text.take(20000).ifBlank { "未发现文字层" }) }
                if (found.text.length > 20000) Text("已显示前 20000 字符，导出包含完整内容。", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = found.text.isNotBlank() && found.text.length <= 50000, onClick = { copyUtilityText(context, "PDF 文字", found.text) }) { Text("复制文字") }
                    Button(enabled = !task.busy && found.text.isNotBlank(), onClick = { task.start("正在生成 TXT") { output = NativeFiles.text(context, "星辰-PDF文字.txt", "text/plain", found.text) } }) { Text("导出完整 TXT") }
                }
            }
        } } }
        output?.let { generated -> item { DocumentOutputCard(generated, task) } }
    }
}

@Composable
internal fun ImageMetadataContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var uri by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var entries by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var output by remember { mutableStateOf<MediaOutput?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null && !task.busy) { uri = selected; output = null; entries = emptyList(); task.start("正在读取图片信息") { entries = DocumentExtras.imageInfo(context, selected) } }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ToolHero("查看照片携带的信息", "查看尺寸、机型、时间和 GPS 是否存在；生成不含 EXIF 的 PNG 新副本。会重新编码并按内存预算缩放，保留格式支持的透明度，原件保持不变。", Icons.Outlined.PrivacyTip, "离线 · 元数据不上传") }
        item { OutlinedButton(enabled = !task.busy, onClick = { picker.launch(arrayOf("image/*")) }) { Text("选择图片") }; UtilityTaskStatus(task) }
        if (entries.isNotEmpty()) item { GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                entries.forEach { (label, value) -> Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium); SelectionContainer { Text(value) } }
                Button(enabled = !task.busy && uri != null, onClick = { task.start("正在生成无 EXIF 副本") {
                    output = UtilityEngine.convertImage(context, uri!!, UtilityImageFormat.PNG, 8192, 100)
                    task.success("已生成不含 EXIF / GPS 的 PNG 副本，请另存后使用")
                } }) { Text("生成无 EXIF 副本") }
            }
        } }
        output?.let { result -> item { UtilityOutputCard(result, task, image = true, imageTitle = "新副本") } }
    }
}

@Composable
private fun DocumentOutputCard(output: MediaOutput, task: UtilityTask) {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<MediaOutput?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(output.mime)) { destination ->
        val captured = pending; pending = null; task.choosingDestination = false
        if (destination != null && captured != null) task.start("正在另存文档", cancellationMessage = "已取消；目标位置可能留有不完整文件，请检查") {
            NativeFiles.save(context, captured, destination); task.success("已保存文档")
        }
    }
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(output.displayName, style = MaterialTheme.typography.titleMedium)
            Text(utilityBytes(output.file.length()))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(enabled = !task.busy, onClick = { pending = output; task.choosingDestination = true; saver.launch(output.displayName) }) { Text("另存到文件") }
                OutlinedButton(enabled = !task.busy, onClick = { runCatching { NativeFiles.share(context, output) }.onFailure { task.failure(it.message ?: "无法分享") } }) { Text("分享") }
            }
        }
    }
}
