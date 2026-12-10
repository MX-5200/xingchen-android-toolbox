package app.xingchen.toolbox.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Registration is deliberately left to the parent integration: suggested stable id archive_zip. */
@Composable
internal fun ArchiveContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var encodingName by rememberSaveable { mutableStateOf(ArchiveNameEncoding.UTF8.name) }
    val encoding = ArchiveNameEncoding.entries.firstOrNull { it.name == encodingName } ?: ArchiveNameEncoding.UTF8
    var session by remember { mutableStateOf<ArchiveSession?>(null) }
    var selected by remember { mutableStateOf(emptySet<Int>()) }
    var folder by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var documents by remember { mutableStateOf(emptyList<ArchiveSourceDocument>()) }
    var prepared by remember { mutableStateOf<ArchivePreparedExtraction?>(null) }
    var outputName by rememberSaveable { mutableStateOf("星辰文件.zip") }
    var output by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    var saving by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    var waiting by remember { mutableStateOf<ArchivePreparedExtraction?>(null) }
    var choosingTree by rememberSaveable { mutableStateOf(false) }
    var showExportConfirm by remember { mutableStateOf(false) }
    val latestSession = rememberUpdatedState(session)
    val latestPrepared = rememberUpdatedState(prepared)
    DisposableEffect(context) {
        onDispose { releaseArchiveCache(context.applicationContext, latestSession.value, latestPrepared.value) }
    }

    fun releasePrepared() {
        val old = prepared
        prepared = null
        if (old != null) releaseArchiveCache(context.applicationContext, prepared = old)
    }
    fun selectionChanged(value: Set<Int>) { selected = value; output = null; releasePrepared(); task.clearMessage() }
    val browse = remember(session, folder, search) { session?.catalog?.let { ArchiveLogic.browse(it, folder, search) }.orEmpty() }
    val selectedInfo = remember(session, selected) {
        session?.catalog?.let { catalog -> if (selected.isNotEmpty()) runCatching { ArchiveLogic.selection(catalog, selected) }.getOrNull() else null }
    }
    val validOutputName = remember(outputName) { runCatching { ArchiveLogic.zipName(outputName) }.isSuccess }

    val openZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        task.choosingDestination = false
        if (uri != null && !task.busy) {
            retainUtilityReadPermission(context, uri)
            task.start("正在读取 ZIP 并检查目录", bytesProgress = true) {
                val loaded = ArchiveEngine.open(context, uri, encoding) { task.progress.value = it }
                val oldSession = session; val oldPrepared = prepared
                session = loaded; prepared = null; selected = emptySet(); folder = ""; search = ""; output = null
                task.success("已打开 ${loaded.catalog.members.size} 个条目；尚未解压或写入手机目录")
                runCatching { ArchiveEngine.release(context, oldSession, oldPrepared) }
            }
        }
    }
    val chooseFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        task.choosingDestination = false
        if (uris.isNotEmpty() && !task.busy) {
            if (uris.size > ArchiveLogic.MAX_COMPRESS_FILES) task.failure("每次最多选择 500 个文件，请重新选择")
            else {
                uris.forEach { retainUtilityReadPermission(context, it) }
                task.start("正在检查所选文件名称与大小") {
                    documents = ArchiveEngine.documents(context, uris)
                    output = null
                    task.success("已选择 ${documents.size} 个文件；ZIP 内同名文件会自动加序号，原文件名不变")
                }
            }
        }
    }
    val saveZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { destination ->
        val pending = saving; saving = null; task.choosingDestination = false
        if (destination != null && pending != null) task.start("正在保存 ZIP", bytesProgress = true,
            cancellationMessage = "已取消保存；所选位置可能留有不完整 ZIP，请核对。本页缓存结果仍可另存") {
            try { NativeFiles.save(context, pending, destination) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                throw IllegalArgumentException("${failure.message ?: "保存失败"}；所选位置可能留有不完整文件，请核对，可重新另存", failure)
            }
            task.success("ZIP 已保存到所选位置")
        }
    }
    val chooseDirectory = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { destination ->
        val pending = waiting
        waiting = null; choosingTree = false; task.choosingDestination = false
        if (destination != null && pending != null) task.start("正在导出所选条目到新子目录", bytesProgress = true,
            cancellationMessage = "已取消目录导出；应用会尝试删除本次新建子目录。部分文件提供器可能留有不完整子目录，请到所选位置核对；已有文件未覆盖") {
            val result = ArchiveEngine.exportToDirectory(context, pending, destination) { task.progress.value = it }
            task.success("已导出 ${result.fileCount} 个文件（${utilityBytes(result.bytes)}）到「${result.name}」；已有文件未覆盖")
        } else if (destination != null) task.failure("页面重建后解压暂存信息已失效，请重新点击“准备选择性解压”")
        else if (pending != null) task.success("已取消选择文件夹，缓存中的已校验结果仍可再次导出")
    }

    if (showExportConfirm) AlertDialog(
        onDismissRequest = { showExportConfirm = false },
        title = { Text("导出到你选择的文件夹") },
        text = { Text("下一步将打开系统文件夹选择器。应用只会在所选目录中新建“星辰解压-日期-随机编号”子目录，保留 ZIP 内的目录结构，不合并、不覆盖已有文件。选择文件夹即开始导出；如中途取消或文件提供器失败，可能留下不完整子目录。") },
        confirmButton = { TextButton(enabled = !task.busy && prepared != null, onClick = {
            showExportConfirm = false
            waiting = prepared; choosingTree = true; task.choosingDestination = true
            try { chooseDirectory.launch(null) }
            catch (failure: Exception) {
                waiting = null; choosingTree = false; task.choosingDestination = false
                task.failure(failure.message ?: "无法打开系统文件夹选择器")
            }
        }) { Text("选择文件夹并导出") } },
        dismissButton = { TextButton(onClick = { showExportConfirm = false }) { Text("返回") } }
    )

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ToolHero("ZIP 文件工具", "先看清内容，再选择要保存的文件。支持文件压缩、目录浏览、选择性打包和解压。", Icons.Outlined.FolderZip, "本机处理 · 原文件只读") }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(selected = mode == 0, enabled = !task.busy, onClick = { mode = 0 }, label = { Text("打开 ZIP") }, leadingIcon = { Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp)) })
                FilterChip(selected = mode == 1, enabled = !task.busy, onClick = { mode = 1 }, label = { Text("压缩文件") }, leadingIcon = { Icon(Icons.Outlined.Archive, null, Modifier.size(18.dp)) })
            }
        }
        if (mode == 0) {
            item {
                UtilityStep("01", "打开压缩包", Icons.Outlined.FolderOpen) {
                    session?.let { loaded ->
                        Text(loaded.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text("ZIP ${utilityBytes(loaded.catalog.archiveBytes)} · ${loaded.catalog.fileCount} 个文件 · 解压数据 ${utilityBytes(loaded.catalog.expandedBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } ?: UtilityEmpty("选择一份 ZIP 查看内容", "支持普通存储/Deflate ZIP；无需先解压，也不会改动压缩包。")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ArchiveNameEncoding.entries.forEach { option -> FilterChip(
                            selected = encoding == option, enabled = !task.busy,
                            onClick = { encodingName = option.name }, label = { Text(option.label) }
                        ) }
                    }
                    Text("编码仅用于下一次打开；UTF-8 标记的条目始终按 UTF-8 读取。旧中文名乱码时，切换 GB18030 后重新选择 ZIP。", style = MaterialTheme.typography.bodySmall)
                    Button(enabled = !task.busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        task.choosingDestination = true
                        try { openZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
                        catch (failure: Exception) { task.choosingDestination = false; task.failure(failure.message ?: "无法打开系统文件选择器") }
                    }) { Text(if (session == null) "选择 ZIP 文件" else "重新选择 ZIP") }
                }
            }
            session?.let { loaded ->
                item {
                    UtilityStep("02", "浏览与选择", Icons.Outlined.Checklist) {
                        OutlinedTextField(search, { search = it.take(160) }, enabled = !task.busy, modifier = Modifier.fillMaxWidth(),
                            singleLine = true, label = { Text("搜索包内完整路径") }, leadingIcon = { Icon(Icons.Outlined.Search, null) })
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (folder.isNotEmpty()) IconButton(enabled = !task.busy && search.isEmpty(), onClick = { folder = folder.substringBeforeLast('/', "") }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "上一级目录")
                            }
                            Text(if (search.isNotBlank()) "搜索全部条目" else if (folder.isEmpty()) "ZIP 根目录" else folder,
                                Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(enabled = !task.busy && browse.isNotEmpty(), onClick = { selectionChanged(selected + browse.flatMap { it.indices }) }) { Text("选择当前结果") }
                            TextButton(enabled = !task.busy && loaded.catalog.members.isNotEmpty(), onClick = { selectionChanged(loaded.catalog.members.indices.toSet()) }) { Text("全选") }
                            TextButton(enabled = !task.busy && selected.isNotEmpty(), onClick = { selectionChanged(emptySet()) }) { Text("清空选择") }
                        }
                        Text("选择文件夹会包含其全部后代；点击文件夹名称进入，勾选框用于选择。", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (browse.isEmpty()) item { ToolNotice(if (loaded.catalog.members.isEmpty()) "这是一个空 ZIP，可浏览但没有可解压的条目。" else "当前目录或搜索没有匹配条目。") }
                items(browse, key = { it.path }) { item ->
                    val all = item.indices.all { it in selected }
                    val partial = !all && item.indices.any { it in selected }
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = all, enabled = !task.busy, onCheckedChange = { checked ->
                                selectionChanged(if (checked) selected + item.indices else ArchiveLogic.unselect(loaded.catalog, selected, item.indices))
                            })
                            Icon(if (item.directory) Icons.Outlined.Folder else Icons.Outlined.InsertDriveFile, null,
                                Modifier.padding(horizontal = 6.dp).size(24.dp), tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f).then(if (item.directory) Modifier.clickable(enabled = !task.busy) { folder = item.path; search = "" } else Modifier)
                                .padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(item.label, style = MaterialTheme.typography.bodyMedium, fontWeight = if (item.directory) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Text("${if (item.directory) "目录 · ${item.indices.size} 个条目 · " else ""}${utilityBytes(item.bytes)}${if (partial) " · 部分已选" else ""}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (item.directory) IconButton(enabled = !task.busy, onClick = { folder = item.path; search = "" }) { Icon(Icons.Outlined.ChevronRight, "进入目录") }
                        }
                    }
                }
                item {
                    UtilityStep("03", "所选内容与导出", Icons.Outlined.Unarchive) {
                        selectedInfo?.let { choice -> Text("已选择 ${choice.fileCount} 个文件、${choice.directoryCount} 个显式目录 · ${utilityBytes(choice.bytes)}", style = MaterialTheme.typography.titleSmall) }
                            ?: Text("勾选条目后可打包或选择性解压。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ArchiveZipName(outputName, { outputName = it }, !task.busy, validOutputName)
                        Button(enabled = !task.busy && selectedInfo != null && validOutputName, modifier = Modifier.fillMaxWidth(), onClick = {
                            val snapshot = selected.toSet()
                            task.start("正在校验并生成所选条目的 ZIP", bytesProgress = true) {
                                output = null
                                output = ArchiveEngine.selectedZip(context, loaded, snapshot, outputName) { task.progress.value = it }
                                task.success("已生成所选内容的 ZIP；目录结构保留，可另存或分享")
                            }
                        }) { Text("所选内容另打包为 ZIP") }
                        OutlinedButton(enabled = !task.busy && selectedInfo != null, modifier = Modifier.fillMaxWidth(), onClick = {
                            val snapshot = selected.toSet()
                            task.start("正在应用缓存中解压并验证 CRC", bytesProgress = true) {
                                val made = ArchiveEngine.prepareExtraction(context, loaded, snapshot) { task.progress.value = it }
                                val old = prepared; prepared = made
                                runCatching { ArchiveEngine.release(context, prepared = old) }
                                task.success("所选内容已在应用缓存中校验完成；点击下方按钮选择目录后才会写入手机文件夹")
                            }
                        }) { Text("准备选择性解压") }
                        prepared?.let { cache ->
                            Text("已校验 ${cache.fileCount} 个文件 · ${utilityBytes(cache.bytes)}", style = MaterialTheme.typography.bodyMedium)
                            Button(enabled = !task.busy, modifier = Modifier.fillMaxWidth(), onClick = { showExportConfirm = true }) {
                                Icon(Icons.Outlined.CreateNewFolder, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("选择文件夹并导出解压结果")
                            }
                        }
                    }
                }
            }
        } else {
            item {
                UtilityStep("01", "选择需要压缩的文件", Icons.Outlined.Add) {
                    UtilityEmpty("把照片、文档和其他文件打成 ZIP", "通过系统多选文件，按选择顺序写入。当前不递归选择文件夹；同名文件在 ZIP 内加序号。")
                    Button(enabled = !task.busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        task.choosingDestination = true
                        try { chooseFiles.launch(arrayOf("*/*")) }
                        catch (failure: Exception) { task.choosingDestination = false; task.failure(failure.message ?: "无法打开多文件选择器") }
                    }) { Text(if (documents.isEmpty()) "选择多个文件" else "重新选择文件") }
                    if (documents.isNotEmpty()) Text("共 ${documents.size} 个文件；可在下方逐项移除。", style = MaterialTheme.typography.bodySmall)
                }
            }
            items(documents, key = { it.uri.toString() }) { document ->
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(document.name, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text(document.bytes?.let(::utilityBytes) ?: "大小由实际读取核对", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(enabled = !task.busy, onClick = { documents = documents.filterNot { it.uri == document.uri }; output = null }) { Icon(Icons.Outlined.Close, "移除 ${document.name}") }
                    }
                }
            }
            item {
                UtilityStep("02", "生成 ZIP", Icons.Outlined.Archive) {
                    ArchiveZipName(outputName, { outputName = it }, !task.busy, validOutputName)
                    Text("使用标准 Deflate 和 UTF-8 文件名；照片、视频等已压缩文件可能不会变小。", style = MaterialTheme.typography.bodySmall)
                    Button(enabled = !task.busy && documents.isNotEmpty() && validOutputName, modifier = Modifier.fillMaxWidth(), onClick = {
                        val snapshot = documents.toList()
                        task.start("正在流式压缩并检查输出 ZIP", bytesProgress = true) {
                            output = null
                            output = ArchiveEngine.compress(context, snapshot, outputName) { task.progress.value = it }
                            task.success("ZIP 已生成，可另存或分享；所选原文件未修改")
                        }
                    }) { Text("压缩为 ZIP") }
                }
            }
        }
        item {
            if (task.choosingDestination) ToolNotice(if (choosingTree) "正在选择解压输出文件夹；返回后将创建新子目录。" else "正在打开系统文件选择器，请完成或返回。")
            // The existing helper's picker notice only describes a save, so show our own above.
            if (!task.choosingDestination) UtilityTaskStatus(task)
        }
        output?.let { generated -> item {
            UtilityStep("完成", "ZIP 结果", Icons.Outlined.CheckCircle) {
                Text(generated.displayName, style = MaterialTheme.typography.titleSmall)
                Text(utilityBytes(generated.file.length()), style = MaterialTheme.typography.bodyMedium)
                Text(generated.note, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !task.busy, onClick = {
                        saving = generated; task.choosingDestination = true
                        try { saveZip.launch(generated.displayName) }
                        catch (failure: Exception) { saving = null; task.choosingDestination = false; task.failure(failure.message ?: "无法打开系统另存界面") }
                    }) { Icon(Icons.Outlined.SaveAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("另存 ZIP") }
                    OutlinedButton(enabled = !task.busy, onClick = {
                        try { NativeFiles.share(context, generated) }
                        catch (failure: Exception) { task.failure(failure.message ?: "ZIP 缓存已失效，请重新生成") }
                    }) { Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("分享") }
                }
                Text("结果先留在应用缓存，Android 可能回收；请及时另存。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } }
        item { ToolNotice("支持普通 ZIP（存储 / Deflate），不支持 RAR、7z、密码/加密、ZIP64、分卷或符号链接。压缩包和输出 ZIP 各最多 256 MiB，单文件 128 MiB，解压总量 512 MiB，2000 个条目、20 层目录；压缩多选最多 500 个文件。异常路径、重复或大小写冲突路径会拒绝。仅按需读取压缩数据，不递归解压条目内的压缩包。") }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

/** Finite cleanup survives disposal of the page's task scope; it never touches saved output. */
private fun releaseArchiveCache(context: Context, session: ArchiveSession? = null, prepared: ArchivePreparedExtraction? = null) {
    if (session == null && prepared == null) return
    CoroutineScope(Dispatchers.IO).launch { runCatching { ArchiveEngine.release(context, session, prepared) } }
}

@Composable
private fun ArchiveZipName(value: String, change: (String) -> Unit, enabled: Boolean, valid: Boolean) {
    OutlinedTextField(value, { if (it.length <= 120) change(it) }, modifier = Modifier.fillMaxWidth(), enabled = enabled,
        singleLine = true, label = { Text("输出 ZIP 文件名") }, isError = !valid,
        supportingText = { Text("只为新输出命名，不改动原文件；省略 .zip 时自动补齐") })
}
