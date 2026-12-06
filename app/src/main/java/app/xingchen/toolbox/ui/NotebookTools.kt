package app.xingchen.toolbox.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.LocalEntry
import app.xingchen.toolbox.features.NotebookCodec
import app.xingchen.toolbox.features.NotebookStore
import app.xingchen.toolbox.features.MediaOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val EntryStateSaver = listSaver<LocalEntry, String>(
    save = { listOf(it.id, it.kind, it.title, it.body, it.done.toString(), it.pinned.toString(), it.archived.toString(), it.due, it.updated.toString()) },
    restore = { LocalEntry(it[0], it[1], it[2], it[3], it[4].toBoolean(), it[5].toBoolean(), it[6].toBoolean(), it[7], it[8].toLong()) }
)

@Composable
internal fun NotebookContent(kind: String) {
    val context = LocalContext.current
    val store = remember { NotebookStore.get(context) }
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<LocalEntry>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var archives by rememberSaveable { mutableStateOf(false) }
    var editor by rememberSaveable(stateSaver = EntryStateSaver) { mutableStateOf(LocalEntry(id = "", kind = kind, title = "")) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var selectingImport by rememberSaveable { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var undo by remember { mutableStateOf<LocalEntry?>(null) }
    var saving by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    val locked = busy || loading || selectingImport || saving != null || !loaded
    suspend fun refresh() { entries = store.entries(kind); loaded = true }
    fun save(entry: LocalEntry, onSaved: () -> Unit = {}) {
        if (busy || loading || selectingImport || saving != null || !loaded) return
        busy = true
        scope.launch {
        try { store.save(entry); refresh(); onSaved() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = e.message ?: "保存失败" }
        finally { busy = false }
    } }
    LaunchedEffect(kind) {
        try { refresh() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = e.message ?: "读取失败" }
        finally { loading = false }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        selectingImport = false
        if (uri != null) {
            busy = true
            scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                        val buffer = CharArray(8192)
                        val body = StringBuilder()
                        while (true) {
                            val n = reader.read(buffer)
                            if (n < 0) break
                            require(body.length + n <= NotebookCodec.MAX_BACKUP_CHARACTERS) { "备份最多 800 万字符" }
                            body.append(buffer, 0, n)
                        }
                        body.toString()
                    } ?: error("无法读取文件")
                }
                val count = store.import(kind, text)
                refresh(); message = "已导入 $count 条，原记录保留"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "导入失败，原记录未改动" }
            finally { busy = false }
            }
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val file = saving; saving = null
        if (uri != null && file != null) {
            busy = true
            scope.launch {
                try { NativeFiles.save(context, file, uri); message = "已保存" }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { message = e.message ?: "导出失败" }
                finally { busy = false }
            }
        } else busy = false
    }
    fun export(snapshot: List<LocalEntry>, backup: Boolean) {
        if (busy || loading || selectingImport || saving != null || !loaded) return
        busy = true
        scope.launch {
            try {
                val extension = if (backup) "json" else "md"
                val name = "xingchen-$kind.$extension"
                val encoded = withContext(Dispatchers.Default) {
                    if (backup) NotebookCodec.encode(kind, snapshot) else NotebookCodec.markdown(snapshot)
                }
                saving = NativeFiles.text(context, name, if (backup) "application/json" else "text/markdown", encoded)
                saver.launch(name)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { saving = null; message = e.message ?: "导出失败" }
            finally { busy = false }
        }
    }
    val shown = entries.filter { it.archived == archives && (query.isBlank() || it.title.contains(query, true) || it.body.contains(query, true)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (kind == "todo") "${entries.count { !it.archived && !it.done }} 项待完成" else "${entries.count { !it.archived }} 篇便签", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Button(enabled = !locked && entries.size < 500, onClick = { editor = LocalEntry(kind = kind, title = ""); message = null; editing = true }) { Text("新建") }
            }
            OutlinedTextField(query, { query = it.take(160) }, modifier = Modifier.fillMaxWidth(), label = { Text("搜索标题和正文") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !archives, onClick = { archives = false }, label = { Text("当前") })
                FilterChip(selected = archives, onClick = { archives = true }, label = { Text("归档") })
            }
        }
        if (busy || loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (!loaded && !loading && !busy) item {
            TextButton(onClick = {
                loading = true
                scope.launch {
                    try { refresh(); message = null }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { message = e.message ?: "读取失败" }
                    finally { loading = false }
                }
            }) { Text("重试读取本机记录") }
        }
        message?.let { item { Text(it, color = MaterialTheme.colorScheme.primary) } }
        undo?.let { previous -> item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("已归档，可从归档中恢复", Modifier.weight(1f))
                TextButton(enabled = !locked, onClick = { entries.firstOrNull { it.id == previous.id }?.let { saved -> save(saved.copy(archived = false)) { undo = null } } }) { Text("撤销") }
            }
        } }
        if (loaded && shown.isEmpty()) item { Text(if (query.isNotBlank()) "没有找到匹配内容" else if (archives) "归档为空" else "点“新建”记下第一条，内容会保存在本机。") }
        items(shown, key = { it.id }) { entry ->
            GlassCard(Modifier.fillMaxWidth(), onClick = { if (!locked) { editor = entry; message = null; editing = true } }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (kind == "todo") Checkbox(entry.done, enabled = !locked, onCheckedChange = { save(entry.copy(done = it)) })
                        Column(Modifier.weight(1f)) {
                            Text((if (entry.pinned) "★ " else "") + entry.title, style = MaterialTheme.typography.titleMedium)
                            if (entry.due.isNotEmpty()) Text("日期 ${entry.due}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (entry.body.isNotBlank()) Text(entry.body.take(500), maxLines = 5, style = MaterialTheme.typography.bodyMedium)
                    Row {
                        TextButton(enabled = !locked, onClick = { editor = entry; message = null; editing = true }) { Text("编辑") }
                        TextButton(enabled = !locked, onClick = { save(entry.copy(pinned = !entry.pinned)) }) { Text(if (entry.pinned) "取消置顶" else "置顶") }
                        TextButton(enabled = !locked, onClick = {
                            save(entry.copy(archived = !entry.archived)) { if (!entry.archived) undo = entry }
                        }) { Text(if (entry.archived) "恢复" else "归档") }
                    }
                }
            }
        }
        item {
            HorizontalDivider()
            Text("每个工具最多 500 条、内容合计 1 MB。数据仅保存在应用内；卸载前请导出备份。导入会新增记录，保留已有内容。", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(enabled = !locked, onClick = { export(entries.toList(), true) }) { Text("备份 JSON") }
                TextButton(enabled = !locked, onClick = {
                    if (!busy && !loading && !selectingImport && saving == null && loaded) {
                        selectingImport = true
                        try { import.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }
                        catch (e: Exception) { selectingImport = false; message = e.message ?: "无法打开文件选择器" }
                    }
                }) { Text("导入备份") }
                TextButton(enabled = !locked, onClick = { export(shown.toList(), false) }) { Text("导出文本") }
            }
            if (kind == "todo") Text("日期用于清单标记，本版没有后台通知提醒。", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (editing) EntryDialog(editor, enabled = !locked, saveError = message, onDismiss = { if (!locked) editing = false }, onSave = {
        message = null
        save(it) { editing = false }
    })
}

@Composable
private fun EntryDialog(entry: LocalEntry, enabled: Boolean, saveError: String?, onDismiss: () -> Unit, onSave: (LocalEntry) -> Unit) {
    var title by rememberSaveable(entry.id) { mutableStateOf(entry.title) }
    var body by rememberSaveable(entry.id) { mutableStateOf(entry.body) }
    var due by rememberSaveable(entry.id) { mutableStateOf(entry.due) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (entry.kind == "todo") "待办事项" else "编辑便签") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it.take(120) }, enabled = enabled, label = { Text("标题") }, singleLine = true)
                OutlinedTextField(body, { body = it.take(16000) }, enabled = enabled, label = { Text(if (entry.kind == "todo") "补充说明" else "正文") }, minLines = 4, maxLines = 8)
                if (entry.kind == "todo") OutlinedTextField(due, { due = it.take(10) }, enabled = enabled, label = { Text("日期（可留空）") }, placeholder = { Text("yyyy-MM-dd") }, singleLine = true)
                (error ?: saveError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = enabled, onClick = {
            val updated = entry.copy(title = title.trim(), body = body, due = due)
            try { NotebookCodec.validate(updated); onSave(updated) } catch (e: IllegalArgumentException) { error = e.message }
        }) { Text("保存") } }, dismissButton = { TextButton(enabled = enabled, onClick = onDismiss) { Text("取消") } })
}
