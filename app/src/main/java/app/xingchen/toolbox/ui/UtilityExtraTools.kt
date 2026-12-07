package app.xingchen.toolbox.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val UtilitySourceImageSaver = listSaver<UtilitySourceImage?, String>(
    save = { image -> image?.let { listOf(it.name, it.bytes.toString(), it.width.toString(), it.height.toString(), it.mime) } ?: emptyList() },
    restore = { values -> if (values.size == 5) runCatching {
        UtilitySourceImage(values[0], values[1].toLong(), values[2].toInt(), values[3].toInt(), values[4])
    }.getOrNull() else null }
)

@Composable
internal fun ImageConvertContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var uri by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var source by rememberSaveable(stateSaver = UtilitySourceImageSaver) { mutableStateOf<UtilitySourceImage?>(null) }
    var output by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    var formatName by rememberSaveable { mutableStateOf(UtilityImageFormat.JPEG.name) }
    var maxEdgeText by rememberSaveable { mutableStateOf("2560") }
    var quality by rememberSaveable { mutableFloatStateOf(85f) }
    val format = UtilityImageFormat.entries.firstOrNull { it.name == formatName } ?: UtilityImageFormat.JPEG
    val maxEdge = maxEdgeText.toIntOrNull()
    val validEdge = maxEdge != null && maxEdge in 64..8192
    val planned = remember(source, maxEdge) { source?.let { image -> maxEdge?.let {
        runCatching { UtilityImageLogic.plan(image.width, image.height, it) }.getOrNull()
    } } }
    fun invalidate() { output = null; task.clearMessage() }
    fun inspect(selected: Uri) {
        task.start("正在核对原图尺寸和实际字节数") { source = UtilityEngine.inspectImage(context, selected) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null && !task.busy) {
            retainUtilityReadPermission(context, selected)
            uri = selected; source = null; output = null
            inspect(selected)
        }
    }
    LaunchedEffect(uri) { uri?.let { if (source == null && !task.busy) inspect(it) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ToolHero("图片压缩 / 转换", "按比例缩小照片，在 JPEG、PNG 和 WebP 间转换。先生成实测结果，再决定是否保存。", Icons.Outlined.Image, "全程本机处理 · 原图保留") }
        item {
            UtilityStep("01", "选择原图", Icons.Outlined.FolderOpen) {
                val image = source
                if (image == null) UtilityEmpty(if (uri == null) "还没有选择图片" else "等待图片信息", "使用系统文件选择器，支持系统能解码的图片；不申请全盘存储权限。")
                else {
                    Text(image.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("${image.width} × ${image.height} px · ${image.mime}", style = MaterialTheme.typography.bodyMedium)
                    Text("实际读取 ${utilityBytes(image.bytes)}（${image.bytes} 字节）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(enabled = !task.busy, modifier = Modifier.fillMaxWidth(), onClick = {
                    try { picker.launch(arrayOf("image/*")) }
                    catch (error: Exception) { task.failure(error.message ?: "无法打开系统图片选择器") }
                }) { Icon(Icons.Outlined.Image, null); Spacer(Modifier.width(8.dp)); Text(if (uri == null) "选择一张图片" else "更换图片") }
                if (uri != null && source == null) TextButton(enabled = !task.busy, onClick = { uri?.let(::inspect) }) { Text("重新读取原图") }
                Text("输入与输出各最多 64 MiB；云盘图片请先下载到本机。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            UtilityStep("02", "输出格式与尺寸", Icons.Outlined.Tune) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UtilityImageFormat.entries.forEach { choice ->
                        FilterChip(selected = format == choice, enabled = !task.busy,
                            onClick = { formatName = choice.name; invalidate() }, label = { Text(choice.label) })
                    }
                }
                Text(when (format) {
                    UtilityImageFormat.JPEG -> "适合照片，有损编码；透明背景会填成白色。"
                    UtilityImageFormat.PNG -> "适合截图与透明图片；编码无损，缩放仍会改变像素，文件可能比原图大。"
                    UtilityImageFormat.WEBP -> "有损 WebP，支持透明背景；旧版软件可能无法打开。"
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (format.lossy) {
                    Text("编码质量：${quality.toInt()}", style = MaterialTheme.typography.titleSmall)
                    Slider(quality, { quality = it; invalidate() }, enabled = !task.busy, valueRange = 1f..100f, steps = 98)
                    Text("质量数值不是体积百分比；实际大小需生成后测量。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(maxEdgeText, { if (it.length <= 5) { maxEdgeText = it; invalidate() } },
                    enabled = !task.busy, modifier = Modifier.fillMaxWidth(), label = { Text("最长边上限（像素）") }, singleLine = true,
                    isError = !validEdge, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { Text("64–8192；保持比例、不放大，输出最多 1200 万像素") })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1280, 1920, 2560, 4096).forEach { edge ->
                        FilterChip(selected = maxEdge == edge, enabled = !task.busy,
                            onClick = { maxEdgeText = edge.toString(); invalidate() }, label = { Text("$edge px") })
                    }
                }
                planned?.let { Text("预计尺寸 ${it.width} × ${it.height} px。可用内存不足时会进一步缩小，以实测结果为准。", style = MaterialTheme.typography.bodySmall) }
                Button(enabled = !task.busy && source != null && uri != null && validEdge, modifier = Modifier.fillMaxWidth(), onClick = {
                    val selected = uri ?: return@Button
                    val edge = maxEdge ?: return@Button
                    task.start("正在缩放、编码并测量输出体积") {
                        output = null
                        output = UtilityEngine.convertImage(context, selected, format, edge, quality.toInt())
                        task.success("已完成真实编码与体积测量，可预览、保存或调整参数后重试")
                    }
                }) { Icon(Icons.Outlined.Compress, null); Spacer(Modifier.width(8.dp)); Text("生成并测量大小") }
            }
        }
        item { UtilityTaskStatus(task) }
        output?.let { generated -> item { UtilityOutputCard(generated, task, image = true, imageTitle = "实测输出 · ${generated.width} × ${generated.height} px") } }
        item { ToolNotice("导出为 sRGB 静态图片，不保留 EXIF、GPS 等元数据；动图仅取第一帧。原文件不会被修改。原生解码或编码调用可能需完成当前阶段后才响应取消。") }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
internal fun TextCompareContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var original by rememberSaveable { mutableStateOf("") }
    var revised by rememberSaveable { mutableStateOf("") }
    var ignoreCase by rememberSaveable { mutableStateOf(false) }
    var trimEdges by rememberSaveable { mutableStateOf(false) }
    var changesOnly by rememberSaveable { mutableStateOf(true) }
    var result by remember { mutableStateOf<TextComparisonResult?>(null) }
    fun invalidate() { result = null; task.clearMessage() }
    val displayed = remember(result, changesOnly) { result?.lines?.filter { !changesOnly || it.change != TextChange.SAME }.orEmpty() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ToolHero("文本比较", "比较两份备忘、配置或文案，按行显示新增和删除。输入可直接编辑，内容留在本机。", Icons.Outlined.CompareArrows, "逐行比较 · 支持复制带行号的报告") }
        item {
            UtilityStep("01", "输入两份文本", Icons.Outlined.EditNote) {
                OutlinedTextField(original, { value ->
                    if (value.length <= TextComparisonEngine.MAX_CHARS) { original = value; invalidate() }
                    else task.failure("每份最多 ${TextComparisonEngine.MAX_CHARS} 个 UTF-16 字符，未截断或替换已有原文，请分段粘贴")
                }, enabled = !task.busy, modifier = Modifier.fillMaxWidth(), label = { Text("原文") }, minLines = 4, maxLines = 10,
                    supportingText = { Text("${original.length} / ${TextComparisonEngine.MAX_CHARS} 字符") })
                OutlinedTextField(revised, { value ->
                    if (value.length <= TextComparisonEngine.MAX_CHARS) { revised = value; invalidate() }
                    else task.failure("每份最多 ${TextComparisonEngine.MAX_CHARS} 个 UTF-16 字符，未截断或替换已有新文，请分段粘贴")
                }, enabled = !task.busy, modifier = Modifier.fillMaxWidth(), label = { Text("新文") }, minLines = 4, maxLines = 10,
                    supportingText = { Text("${revised.length} / ${TextComparisonEngine.MAX_CHARS} 字符") })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(enabled = !task.busy, onClick = { val old = original; original = revised; revised = old; invalidate() }) {
                        Icon(Icons.Outlined.SwapVert, null); Spacer(Modifier.width(6.dp)); Text("交换原文 / 新文")
                    }
                    TextButton(enabled = !task.busy && (original.isNotEmpty() || revised.isNotEmpty()), onClick = { original = ""; revised = ""; invalidate() }) { Text("清空输入") }
                }
                Text("每份最多 1000 行；允许一侧为空，末尾换行会作为一个空行参与比较。CRLF、CR 与 LF 统一处理。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            UtilityStep("02", "设置比较规则", Icons.Outlined.Tune) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("忽略大小写", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(ignoreCase, { ignoreCase = it; invalidate() }, enabled = !task.busy)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("忽略每行首尾空白", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(trimEdges, { trimEdges = it; invalidate() }, enabled = !task.busy)
                }
                Text("不忽略行内空格、不重新排列行。替换显示为一行删除与一行新增；不是逐字比较。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(enabled = !task.busy && (original.isNotEmpty() || revised.isNotEmpty()), modifier = Modifier.fillMaxWidth(), onClick = {
                    val old = original; val new = revised; val case = ignoreCase; val trim = trimEdges
                    task.start("正在逐行比较", cancellationMessage = "已取消比较，可继续编辑后重新计算") {
                        result = null
                        result = withContext(Dispatchers.Default) {
                            val work = currentCoroutineContext()
                            TextComparisonEngine.compare(old, new, case, trim) { work.ensureActive() }
                        }
                        task.success("比较完成，结果在下方；编辑输入或规则会清除旧结果")
                    }
                }) { Icon(Icons.Outlined.CompareArrows, null); Spacer(Modifier.width(8.dp)); Text("开始比较") }
            }
        }
        item { UtilityTaskStatus(task) }
        if (original.isEmpty() && revised.isEmpty()) item { UtilityEmpty("粘贴文本后开始比较", "可以只填写一侧，用于查看另一份文本新增或删除的行。") }
        result?.let { comparison ->
            item {
                UtilityStep("03", "比较结果", Icons.Outlined.FactCheck) {
                    Text("原文 ${comparison.oldLineCount} 行 → 新文 ${comparison.newLineCount} 行", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("+ 新增 ${comparison.added}", color = MaterialTheme.colorScheme.primary)
                        Text("− 删除 ${comparison.removed}", color = MaterialTheme.colorScheme.error)
                        Text("= 相同 ${comparison.unchanged}")
                    }
                    if (comparison.equal) ToolNotice("两份文本按当前规则逐行一致。")
                    if (comparison.ignored > 0) Text("${comparison.ignored} 行因忽略选项视为相同；相同行显示新文内容。", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("只看变化", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(changesOnly, { changesOnly = it })
                    }
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                        copyUtilityText(context, "文本比较", TextComparisonEngine.report(comparison, changesOnly))
                        task.success(if (changesOnly) "已复制变化报告" else "已复制完整比较报告")
                    }) { Icon(Icons.Outlined.ContentCopy, null); Spacer(Modifier.width(8.dp)); Text(if (changesOnly) "复制变化报告" else "复制完整报告") }
                    Text("以下显示原文 / 新文行号，长行自动折行；（空行）表示没有字符。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(displayed) { line -> TextComparisonRow(line) }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun TextComparisonRow(line: TextComparisonLine) {
    val color = when (line.change) {
        TextChange.ADDED -> MaterialTheme.colorScheme.primaryContainer
        TextChange.REMOVED -> MaterialTheme.colorScheme.errorContainer
        TextChange.SAME -> MaterialTheme.colorScheme.surfaceVariant
    }
    val label = when (line.change) { TextChange.ADDED -> "+ 新增"; TextChange.REMOVED -> "− 删除"; TextChange.SAME -> "= 相同" }
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = color) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("$label · 原 ${line.oldNumber ?: "—"} / 新 ${line.newNumber ?: "—"}", style = MaterialTheme.typography.labelMedium)
            SelectionContainer { Text(line.text.ifEmpty { "（空行）" }, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
        }
    }
}
