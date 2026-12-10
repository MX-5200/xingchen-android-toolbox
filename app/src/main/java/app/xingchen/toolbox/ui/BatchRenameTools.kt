package app.xingchen.toolbox.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.*
import java.util.Locale

// URI selections only; no pending batch is resumed automatically after recreation or grant loss.
private val BatchRenameUrisSaver = listSaver<List<Uri>, String>(
    save = { values -> if (BatchRenameEngine.validSelection(values)) values.map(Uri::toString) else emptyList() },
    restore = { values -> values.map(Uri::parse).takeIf(BatchRenameEngine::validSelection).orEmpty() }
)

private fun batchRenameDocumentKey(uri: Uri): String = try {
    "${uri.authority}:${DocumentsContract.getDocumentId(uri)}"
} catch (_: Exception) { uri.toString() }

@Composable
internal fun BatchRenameContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var selected by rememberSaveable(stateSaver = BatchRenameUrisSaver) { mutableStateOf(emptyList<Uri>()) }
    var folderUri by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var folder by remember { mutableStateOf<BatchRenameFolder?>(null) }
    var prefix by rememberSaveable { mutableStateOf("") }
    var suffix by rememberSaveable { mutableStateOf("") }
    var find by rememberSaveable { mutableStateOf("") }
    var replacement by rememberSaveable { mutableStateOf("") }
    var numberingName by rememberSaveable { mutableStateOf(BatchRenameNumbering.NONE.name) }
    var startText by rememberSaveable { mutableStateOf("1") }
    var widthText by rememberSaveable { mutableStateOf("3") }
    var separator by rememberSaveable { mutableStateOf("_") }
    var search by rememberSaveable { mutableStateOf("") }
    var showFiles by rememberSaveable { mutableStateOf(true) }
    var displayedFileCount by rememberSaveable { mutableIntStateOf(50) }
    var prepared by remember { mutableStateOf<BatchRenamePrepared?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var run by remember { mutableStateOf<BatchRenameRun?>(null) }
    var lastReport by rememberSaveable { mutableStateOf("") }
    var reportTruncated by rememberSaveable { mutableStateOf(false) }
    var operationPending by rememberSaveable { mutableStateOf(false) }
    val restoredPending = remember { operationPending }
    val numbering = BatchRenameNumbering.entries.firstOrNull { it.name == numberingName } ?: BatchRenameNumbering.NONE
    val options = BatchRenameOptions(prefix, suffix, find, replacement, numbering,
        startText.toLongOrNull() ?: -1, widthText.toIntOrNull() ?: 0, separator)
    val files = remember(folder) { folder?.entries?.filterNot { it.directory }?.sortedWith(
        compareBy<BatchRenameFolderEntry> { it.name.lowercase(Locale.ROOT) }.thenBy { it.documentId }).orEmpty() }
    val visibleFiles = remember(files, search) { files.filter { it.name.contains(search, ignoreCase = true) } }
    val selectedIds = remember(selected) { selected.map(::batchRenameDocumentKey).toSet() }
    fun invalidate() { prepared = null; confirm = false; task.clearMessage() }
    fun loadFolder(uri: Uri) {
        if (task.busy) return
        invalidate()
        task.start("正在完整读取文件夹和重命名能力", cancellationMessage = "已取消读取；没有重命名文件") {
            val result = BatchRenameEngine.openFolder(context, uri)
            folderUri = uri
            folder = result
            showFiles = true
            displayedFileCount = 50
            search = ""
            task.success("已读取 ${result.entries.count { !it.directory }} 个文件；子文件夹不参与选择，但会参与重名检查")
        }
    }
    fun makePreview() {
        if (task.busy || selected.isEmpty()) return
        val input = selected.toList()
        val directory = folderUri
        val settings = options
        invalidate()
        task.start("正在核对全部原名、新名称和提供器权限", cancellationMessage = "已取消预览；没有重命名文件") {
            val preview = BatchRenameEngine.prepare(context, input, directory, settings)
            prepared = preview
            val plan = preview.plan
            if (plan.canExecute) task.success("预览已完成：${plan.readyCount} 项待改名，${plan.unchangedCount} 项不变；尚未修改文件")
            else if (plan.errors.isNotEmpty() || plan.blockedCount > 0) task.failure("预览发现不可执行项，请调整规则、重新授权或移除冲突文件")
            else task.success("当前规则没有产生可执行的名称变更")
        }
    }
    fun toggle(file: BatchRenameFolderEntry) {
        if (task.busy) return
        val uri = Uri.parse(file.uri)
        val key = batchRenameDocumentKey(uri)
        val values = if (key in selectedIds) selected.filterNot { batchRenameDocumentKey(it) == key } else selected + uri
        if (!BatchRenameEngine.validSelection(values)) task.failure("每批最多 ${BatchRenameLogic.MAX_FILES} 个文件；地址过长时请缩小选择")
        else { selected = values; invalidate() }
    }
    fun executeApproved() {
        val approved = prepared ?: return
        if (task.busy || !approved.plan.canExecute) return
        confirm = false
        task.start("正在逐项核对并重命名", cancellationMessage = "已取消后续操作；已完成的改名不会回滚，请核对下方逐项结果") {
            operationPending = true
            run = null
            try {
                val final = BatchRenameEngine.execute(context, approved) { current ->
                    run = current
                    val report = BatchRenameLogic.report(current)
                    reportTruncated = report.length > 60_000
                    lastReport = report.take(60_000)
                    val updatedUris = current.outcomes.mapNotNull { outcome -> outcome.returnedUri?.let { outcome.sourceKey to it } }.toMap()
                    selected = approved.selectedUris.map { Uri.parse(updatedUris[it] ?: it) }
                    operationPending = !current.finished
                }
                if (final.uncertainCount > 0 || final.failedCount > 0 || final.stoppedReason.isNotEmpty()) {
                    task.failure("本轮已停止：确认已改名 ${final.renamedCount} 项；请查看逐项结果再重新生成预览")
                } else task.success("本轮结束：已改名 ${final.renamedCount} 项，不变项已跳过")
            } finally {
                prepared = null
                folder = null // A returned document ID/name may differ; never offer the stale folder list.
                operationPending = run?.finished != true
            }
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && !task.busy) {
            BatchRenameEngine.retainPermission(context, uri)
            loadFolder(uri)
        }
    }
    val filesPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        if (response.resultCode == Activity.RESULT_OK && !task.busy) {
            val data = response.data
            val clips = data?.clipData
            if ((clips?.itemCount ?: 0) > BatchRenameLogic.MAX_FILES) task.failure("每批最多 ${BatchRenameLogic.MAX_FILES} 个文件，请重新选择较少文件")
            else {
                val uris = buildList {
                    data?.data?.let { add(it) }
                    if (clips != null) for (index in 0 until clips.itemCount) add(clips.getItemAt(index).uri)
                }.distinct()
                if (uris.isNotEmpty()) {
                    if (!BatchRenameEngine.validSelection(uris)) task.failure("文件数量或地址长度超限，请减少文件后重新选择")
                    else {
                        uris.forEach { BatchRenameEngine.retainPermission(context, it) }
                        selected = uris
                        invalidate()
                        makePreview()
                    }
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ToolHero("批量重命名", "先核对每个文件的新旧名称，再逐项修改。前后缀、文字替换和编号均保留最后一段扩展名。", Icons.Outlined.DriveFileRenameOutline, "本机文件 · 完整预览 · 冲突拒绝") }
        if (restoredPending) item {
            ToolNotice("上次操作可能在页面或进程重建时中断；不会自动继续或回滚。下方记录只代表已收到的结果，请重新选择并核对实际文件。", error = true)
        }
        item {
            UtilityStep("01", "选择所在文件夹与文件", Icons.Outlined.FolderOpen) {
                Text(folder?.name ?: if (folderUri == null) "先选择需要改名的文件所在文件夹" else "上次选择的目录地址已恢复，请重新读取以核对授权与内容", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(enabled = !task.busy, onClick = {
                        try { folderPicker.launch(folderUri) }
                        catch (_: Exception) { task.failure("无法打开系统文件夹选择器，请稍后重试") }
                    }) { Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("选择文件夹") }
                    if (folderUri != null) OutlinedButton(enabled = !task.busy, onClick = { folderUri?.let(::loadFolder) }) { Text("重新读取目录") }
                    TextButton(enabled = !task.busy, onClick = {
                        try {
                            filesPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                            })
                        } catch (_: Exception) { task.failure("无法打开系统多文件选择器，请稍后重试") }
                    }) { Text("也可多选文件") }
                }
                Text("文件选择只授权单个文档；还需授权同一文件夹，才能检查现有重名。只处理直接子文件，不遍历子目录，也不申请全盘权限。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (folder != null && folder?.writeGranted != true) ToolNotice("文件夹未授予写入权限；请重新选择可写文件夹。", error = true)
                Text("已选 ${selected.size} / ${BatchRenameLogic.MAX_FILES} 项 · 按预览中的选择顺序编号", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (files.isNotEmpty()) TextButton(enabled = !task.busy, onClick = {
                        val values = files.take(BatchRenameLogic.MAX_FILES).map { Uri.parse(it.uri) }
                        if (BatchRenameEngine.validSelection(values)) { selected = values; invalidate() }
                        else task.failure("文档地址过长，请手动选择较少文件")
                    }) { Text(if (files.size > BatchRenameLogic.MAX_FILES) "选择名称排序前 ${BatchRenameLogic.MAX_FILES} 项" else "选择全部文件") }
                    if (selected.isNotEmpty()) TextButton(enabled = !task.busy, onClick = { selected = emptyList(); invalidate() }) { Text("清空选择") }
                }
                if (files.isNotEmpty()) {
                    OutlinedTextField(search, { search = it.take(100); displayedFileCount = 50; showFiles = true }, enabled = !task.busy, modifier = Modifier.fillMaxWidth(),
                        label = { Text("筛选当前文件夹的文件") }, singleLine = true)
                    TextButton(onClick = { showFiles = !showFiles }) { Text(if (showFiles) "收起文件列表，继续设置规则" else "展开文件列表（${visibleFiles.size} 项）") }
                }
                if (files.isEmpty() && folder != null) UtilityEmpty("文件夹中没有直接子文件", "请选择另一个文件夹，或使用系统多选文件后授权其所在文件夹。")
            }
        }
        items(if (showFiles) visibleFiles.take(displayedFileCount) else emptyList(), key = { "file:${it.documentId}" }) { file ->
            val checked = batchRenameDocumentKey(Uri.parse(file.uri)) in selectedIds
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f)) {
                Row(Modifier.fillMaxWidth().toggleable(checked, enabled = !task.busy, role = Role.Checkbox, onValueChange = { toggle(file) }).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Checkbox(checked, onCheckedChange = null, enabled = !task.busy)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(file.name, style = MaterialTheme.typography.bodyMedium)
                        if (!file.supportsRename || folder?.writeGranted != true) Text("不可写或提供器不支持重命名", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        if (showFiles && visibleFiles.size > displayedFileCount) item {
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { displayedFileCount = (displayedFileCount + 50).coerceAtMost(visibleFiles.size) }) {
                Text("再显示 50 项（已显示 $displayedFileCount / ${visibleFiles.size}）")
            }
        }
        item {
            UtilityStep("02", "设置新名称规则", Icons.Outlined.Tune) {
                BatchRenameInput("前缀", prefix, !task.busy) { prefix = it; invalidate() }
                BatchRenameInput("后缀（在扩展名前）", suffix, !task.busy) { suffix = it; invalidate() }
                BatchRenameInput("查找文字（留空不替换）", find, !task.busy) { find = it; invalidate() }
                BatchRenameInput("替换为（允许留空）", replacement, !task.busy) { replacement = it; invalidate() }
                Text("仅按字面替换文件主体，不使用正则表达式，不修改最后一段扩展名。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BatchRenameNumbering.entries.forEach { choice -> FilterChip(selected = choice == numbering, enabled = !task.busy,
                        onClick = { numberingName = choice.name; invalidate() }, label = { Text(choice.label) }) }
                }
                if (numbering != BatchRenameNumbering.NONE) {
                    OutlinedTextField(startText, { if (it.length <= 12) { startText = it; invalidate() } }, enabled = !task.busy,
                        modifier = Modifier.fillMaxWidth(), label = { Text("起始编号") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(widthText, { if (it.length <= 2) { widthText = it; invalidate() } }, enabled = !task.busy,
                        modifier = Modifier.fillMaxWidth(), label = { Text("最少位数（1–12，不截断较大编号）") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    if (numbering == BatchRenameNumbering.APPEND) BatchRenameInput("主体与编号之间的分隔符", separator, !task.busy, 16) { separator = it; invalidate() }
                    Text("顺序为：前缀 + 文件主体及编号 + 后缀 + 原扩展名。“仅用编号”会替换原文件主体。", style = MaterialTheme.typography.bodySmall)
                }
                Button(enabled = !task.busy && selected.isNotEmpty(), modifier = Modifier.fillMaxWidth(), onClick = ::makePreview) {
                    Icon(Icons.Outlined.FactCheck, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("生成完整变更预览")
                }
            }
        }
        item { UtilityTaskStatus(task) }
        prepared?.let { snapshot ->
            item {
                UtilityStep("03", "完整变更预览 · 尚未执行", Icons.Outlined.FactCheck) {
                    Text("共 ${snapshot.plan.rows.size} 项 · 待改名 ${snapshot.plan.readyCount} · 冲突或不可执行 ${snapshot.plan.blockedCount} · 不变 ${snapshot.plan.unchangedCount}", style = MaterialTheme.typography.titleSmall)
                    snapshot.plan.errors.forEach { ToolNotice(it, error = true) }
                    if (snapshot.folderUri == null) ToolNotice("请选择这些文件所在的文件夹后重新生成预览。", error = true)
                    if (snapshot.plan.rows.isNotEmpty() && snapshot.plan.changedCount == 0) Text("所有名称不变，不会发送重命名调用。", style = MaterialTheme.typography.bodySmall)
                    Button(enabled = !task.busy && snapshot.plan.canExecute, modifier = Modifier.fillMaxWidth(), onClick = { confirm = true }) {
                        Text("执行 ${snapshot.plan.readyCount} 项重命名…")
                    }
                    Text("任何有冲突的变更都会阻止整批执行；可移除冲突项后重新预览。不变行会跳过。", style = MaterialTheme.typography.bodySmall)
                }
            }
            items(snapshot.plan.rows, key = { "preview:${it.source.key}" }) { row ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(if (!row.changed) "名称不变，执行时跳过" else if (row.ready) "待改名" else "不可执行", style = MaterialTheme.typography.labelLarge,
                            color = if (row.changed && !row.ready) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("原名：${row.source.name.ifEmpty { "（无法读取）" }}", style = MaterialTheme.typography.bodyMedium)
                            Text("新名：${row.targetName.ifEmpty { "（空名称）" }}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        } }
                        row.issues.forEach { issue -> Text(issue.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        TextButton(enabled = !task.busy, onClick = { selected = selected.filterNot { it.toString() == row.source.key }; invalidate() }) { Text("从本批次移除") }
                    }
                }
            }
        }
        run?.let { current ->
            item {
                UtilityStep("结果", if (current.finished) "最近一轮逐项结果" else "本轮已收到的结果", Icons.Outlined.CheckCircle) {
                    Text("确认已改名 ${current.renamedCount} · 未改名 ${current.failedCount} · 待核对 ${current.uncertainCount}", style = MaterialTheme.typography.titleSmall)
                    if (current.stoppedReason.isNotEmpty()) ToolNotice(current.stoppedReason, error = current.uncertainCount > 0)
                    Text("取消只停止后续文件，已经成功的重命名不会回滚。", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { copyUtilityText(context, "批量重命名结果", BatchRenameLogic.report(current)) }) { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("复制逐项报告") }
                }
            }
            items(current.outcomes, key = { "result:${it.sourceKey}" }) { outcome -> BatchRenameOutcomeCard(outcome) }
        }
        if (run == null && lastReport.isNotBlank()) item {
            UtilityStep("记录", "上次已收到的执行结果", Icons.Outlined.FactCheck) {
                Text("页面重建后仅恢复记录，不自动执行；文件实际状态和权限请重新选择核对。", style = MaterialTheme.typography.bodySmall)
                if (reportTruncated) ToolNotice("记录较长，此处只恢复前 60000 个字符，不能作为全部文件结果的证明。", error = true)
                SelectionContainer { Text(lastReport, style = MaterialTheme.typography.bodySmall) }
                OutlinedButton(onClick = { copyUtilityText(context, "已恢复的批量重命名记录", lastReport) }) { Text("复制恢复记录") }
            }
        }
        item { ToolNotice("检查会比较同名、大小写及 Unicode 规范形式，保守拒绝仅大小写改名和交换名称。文件名按通用规则限制为 255 个 UTF-8 字节。SAF 没有原子“仅在目标不存在时改名”接口，外部应用同时改动仍可能造成竞态；本工具执行前逐项重查，提供器返回其他名称或结果不明就停止。云盘或只读提供器可能不支持此操作。") }
        item { Text("进行中的批次不会在页面或进程重建后自动恢复；系统提供器调用可能完成当前一项后才响应取消。授权丢失、未知结果或选择恢复失败时，请重新选择实际文件。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (confirm) {
        val snapshot = prepared
        if (snapshot != null) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("确认修改文件名？") },
            text = { Text("将在“${snapshot.folderName ?: "所选文件夹"}”中原地重命名 ${snapshot.plan.readyCount} 个文件，不变项跳过。请确认上方全部新旧名称。取消不会回滚已完成的操作；本工具不覆盖冲突项，提供器结果不明时会停止。") },
            confirmButton = { TextButton(enabled = !task.busy, onClick = ::executeApproved) { Text("确认执行") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("返回预览") } })
    }
}

@Composable
private fun BatchRenameInput(label: String, value: String, enabled: Boolean, maxLength: Int = BatchRenameLogic.MAX_PARAMETER_CHARS, onChange: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= maxLength) onChange(it) }, modifier = Modifier.fillMaxWidth(), enabled = enabled,
        label = { Text(label) }, singleLine = true, supportingText = { Text("${value.length} / $maxLength 字符") })
}

@Composable
private fun BatchRenameOutcomeCard(outcome: BatchRenameOutcome) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(outcome.status.label, style = MaterialTheme.typography.labelLarge,
                color = if (outcome.status in setOf(BatchRenameOutcomeStatus.FAILED, BatchRenameOutcomeStatus.UNKNOWN, BatchRenameOutcomeStatus.DIFFERENT_NAME)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("原名：${outcome.originalName.ifEmpty { "（无法读取）" }}", style = MaterialTheme.typography.bodyMedium)
                Text("预览：${outcome.requestedName}", style = MaterialTheme.typography.bodyMedium)
                outcome.actualName?.let { Text("实际：$it", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
            } }
            if (outcome.detail.isNotBlank()) Text(outcome.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
