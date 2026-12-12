@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Composable
internal fun ContentSourceSelector(kind: ContentKind, selected: String, onSelected: (String) -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { ContentSourceStore.get(context) }
    var revision by remember { mutableIntStateOf(0) }
    var managing by remember { mutableStateOf(false) }
    val loaded = remember(kind, revision) { runCatching { store.sources(kind) } }
    val sources = loaded.getOrDefault(emptyList())
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected == "all", onClick = { onSelected("all") }, label = { Text("全部已启用 · ${sources.count { it.enabled }}") })
        sources.filter { it.enabled }.forEach { source ->
            FilterChip(selected == source.id, onClick = { onSelected(source.id) }, label = { Text(source.name) })
        }
        TextButton(onClick = { managing = true }) { Text("管理${kind.label}") }
    }
    loaded.exceptionOrNull()?.let { Text("来源配置读取失败：${it.message.orEmpty()}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    sources.firstOrNull { it.id == selected }?.description?.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (kind != ContentKind.VIDEO) Text("RSS 与无搜索模板的书目仅筛选当前订阅/目录（最多 500 条），可搜索标题、作者；不是全站搜索。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (managing) ContentSourceManager(kind, onDismiss = { managing = false }, onChanged = {
        revision++
        onSelected("all")
    })
}

@Composable
internal fun ContentSearchStatuses(statuses: List<ContentSourceStatus>, enabled: Boolean = true, onRetrySource: ((String) -> Unit)? = null) {
    if (statuses.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("来源结果 · ${statuses.count { it.error.isBlank() }} / ${statuses.size} 响应成功", style = MaterialTheme.typography.labelMedium)
        statuses.forEach { status ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("${status.name} · ${if (status.error.isBlank()) "${status.count} 条" else status.error}", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = if (status.error.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                if (status.error.isNotBlank() && onRetrySource != null) TextButton(enabled = enabled, onClick = { onRetrySource(status.source) }) { Text("单源重试") }
            }
        }
    }
}

@Composable
private fun ContentSourceManager(kind: ContentKind, onDismiss: () -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { ContentSourceStore.get(context) }
    val scope = rememberCoroutineScope()
    val request = remember { ContentRequest() }
    var revision by remember { mutableIntStateOf(0) }
    val loaded = remember(kind, revision) { runCatching { store.sources(kind) } }
    val sources = loaded.getOrDefault(emptyList())
    val protocols = remember(kind) { ContentSourceCodec.customProtocols.filter { it.kind == kind } }
    var protocol by remember { mutableStateOf(protocols.first()) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<ContentSource?>(null) }
    var importRaw by remember { mutableStateOf("") }
    var importMode by remember { mutableStateOf(false) }
    var ruleImportRaw by remember { mutableStateOf("") }
    var rulePreview by remember { mutableStateOf(emptyList<BookSourceImport>()) }
    var ruleImportMode by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<ContentSource?>(null) }
    var saving by remember { mutableStateOf(false) }
    val busy = request.loading || saving
    fun changed() { revision++; onChanged() }
    suspend fun mutate(change: () -> Unit, after: () -> Unit = {}) {
        currentCoroutineContext().ensureActive()
        saving = true
        try {
            // Once a preference commit starts it cannot be rolled back by cancelling a coroutine.
            // Finish its UI refresh too, so a successful write never leaves a stale source list.
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) { change() }
                changed(); after()
            }
        } finally { saving = false }
    }
    fun clearEditor() { name = ""; url = ""; description = ""; editing = null }
    fun save(check: Boolean) {
        val previous = editing
        val sourceName = name; val sourceUrl = url; val sourceProtocol = protocol; val sourceDescription = description
        message = ""
        request.run(scope) {
            val source = ContentSourceCodec.custom(sourceName, sourceUrl, sourceProtocol, sourceDescription, id = previous?.id ?: "user-${java.util.UUID.randomUUID()}")
                .copy(enabled = check)
            val validation = if (check) ContentProviders.validate(source) else ""
            mutate({ if (previous == null) store.add(source) else store.update(source) }) {
                message = if (check) "已保存。$validation" else "已保存为禁用，可在来源列表联网校验后启用"
                clearEditor()
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) request.run(scope) {
            try {
                val count = store.importFile(context, uri)
                message = "已导入 $count 个来源；仅校验配置结构，请逐项联网校验"
            } finally { changed() }
        }
    }
    val rulePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) request.run(scope) {
            val raw = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= BookSourceRules.MAX_IMPORT_BYTES) { "书源配置最大支持 256 KiB" }
                        output.write(buffer, 0, count)
                    }
                    output.toString("UTF-8")
                } ?: error("无法读取Reading JSON文件")
            }
            ruleImportRaw = raw
            rulePreview = withContext(Dispatchers.Default) { BookSourceRules.parseImport(raw) }
            message = "静态检查完成：${rulePreview.count { it.rules != null }} 项兼容，${rulePreview.count { it.rules == null }} 项不可兼容；未联网验证"
        }
    }
    DisposableEffect(Unit) { onDispose { request.cancel(false) } }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("${kind.label}管理") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 500.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text("已启用 ${sources.count { it.enabled }} / ${sources.size} 个${kind.label} · 每类最多启用 12 个、全局最多 50 个自定义来源；并发 4 路。配置仅保存在本机，不执行脚本，不处理登录、Cookie 或付费解锁。", style = MaterialTheme.typography.bodySmall)
                    loaded.exceptionOrNull()?.let { Text("来源配置读取失败：${it.message.orEmpty()}。未清空原配置。", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
                items(sources, key = { it.id }) { source ->
                    HorizontalDivider()
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(source.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            Switch(source.enabled, onCheckedChange = { enabled -> request.run(scope) {
                                mutate({ store.setEnabled(source.id, enabled) })
                            } }, enabled = !busy && source.canEnable)
                        }
                        Text("${if (source.builtIn) "内置" else "自定义"} · ${source.protocol.label}\n${source.url}", style = MaterialTheme.typography.bodySmall, maxLines = 4)
                        if (source.protocol == ContentProtocol.BOOK_SOURCE_RULES) {
                             Text(if (source.canEnable) "静态规则检查：兼容 · 网络可用性尚未验证" else "静态规则检查：${source.support.label} · ${source.supportReason}",
                                 style = MaterialTheme.typography.bodySmall, color = if (source.canEnable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                         }
                         if (source.description.isNotBlank()) Text(source.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(enabled = !busy, onClick = { request.run(scope) { message = "${source.name}：${ContentProviders.validate(source)}" } }) { Text("联网校验") }
                            if (!source.builtIn) {
                                if (source.protocol != ContentProtocol.BOOK_SOURCE_RULES) TextButton(enabled = !busy, onClick = { editing = source; name = source.name; url = source.url; description = source.description; protocol = source.protocol; importMode = false; ruleImportMode = false; message = "编辑 ${source.name}（保留来源 ID）" }) { Text("编辑") }
                                TextButton(enabled = !busy, onClick = { deleting = source }) { Text("移除") }
                            }
                        }
                    }
                }
                item {
                    HorizontalDivider()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(!importMode && !ruleImportMode, onClick = { importMode = false; ruleImportMode = false }, enabled = !busy, label = { Text(if (editing == null) "手动添加" else "编辑来源") })
                        FilterChip(importMode, onClick = { importMode = true; ruleImportMode = false }, enabled = !busy, label = { Text("JSON 导入/导出") })
                         FilterChip(ruleImportMode, onClick = { ruleImportMode = true; importMode = false }, enabled = !busy, label = { Text("安全Reading规则") })
                    }
                    if (ruleImportMode) {
                         Text("导入后先进行离线规则检查；拒绝脚本、登录、请求头、Cookie、签名私参、POST 与任意正则替换。不兼容项只显示在预览中，不保存、不启用。联网校验由来源列表单独执行。", style = MaterialTheme.typography.bodySmall)
                         Text("Voyage 聚合审计：${VoyageBookSourceCatalog.summary}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                         OutlinedTextField(ruleImportRaw, { ruleImportRaw = it.take(BookSourceRules.MAX_IMPORT_BYTES) }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("Reading JSON 规则配置") }, minLines = 4, maxLines = 8)
                         FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                             TextButton(enabled = !busy, onClick = { rulePicker.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) { Text("选择规则文件") }
                              Button(enabled = !busy && ruleImportRaw.isNotBlank(), onClick = {
                                 val raw = ruleImportRaw
                                 request.run(scope) { rulePreview = BookSourceRules.parseImport(raw); message = "静态检查完成：${rulePreview.count { it.rules != null }} 项兼容，${rulePreview.count { it.rules == null }} 项不可兼容；未联网验证" }
                             }) { Text("静态检查并预览") }
                             Button(enabled = !busy && rulePreview.any { it.rules != null }, onClick = {
                                 val compatible = rulePreview.filter { it.rules != null }.map { it.source.copy(ruleJson = it.normalizedJson, enabled = false) }
                                 request.run(scope) {
                                     val payload = org.json.JSONObject().put("version", 1).put("sources", org.json.JSONArray().apply { compatible.forEach { put(ContentSourceCodec.json(it)) } }).toString()
                                     var count = 0
                                     mutate({ count = store.import(payload) }) { message = "已安全导入 $count 项兼容规则；来源默认关闭，请逐项联网校验后再启用" }
                                 }
                             }) { Text("导入兼容项（默认关闭）") }
                         }
                         rulePreview.forEach { entry ->
                             Text("${entry.source.name} · ${entry.source.support.label}${if (entry.source.supportReason.isBlank()) "" else "：${entry.source.supportReason}"}",
                                 style = MaterialTheme.typography.bodySmall, color = if (entry.rules != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                         }
                     } else if (importMode) {
                        Text("支持单个对象、数组或 {\"version\":1,\"sources\":[…]}；字段为 name、protocol、url，可选 id、enabled、description。protocol 支持 MACCMS / OPDS / JSON_BOOKS / AUDIO_RSS。批量导入遇重复或错误时整批不写入。", style = MaterialTheme.typography.bodySmall)
                        Text("导出仅包含来源配置与原 ID，不含书架、收藏和本机文件；地址参数仍可能含私人访问值，复制或分享前请检查。", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(importRaw, { importRaw = it.take(ContentSourceCodec.MAX_IMPORT_BYTES) }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("来源 JSON（可长按复制导出内容）") }, minLines = 4, maxLines = 8)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(enabled = !busy, onClick = { picker.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) { Text("选择 JSON 文件") }
                            Button(enabled = !busy && importRaw.isNotBlank(), onClick = {
                                val raw = importRaw
                                request.run(scope) {
                                    var count = 0
                                    mutate({ count = store.import(raw) }) { message = "已导入 $count 个来源；请逐项联网校验"; importRaw = "" }
                                }
                            }) { Text("校验配置并导入") }
                            TextButton(enabled = !busy, onClick = { request.run(scope) { importRaw = withContext(Dispatchers.IO) { store.export() }; message = "已生成所有类别的自定义来源 JSON，包含原 ID；分享前检查地址参数中是否含私人信息" } }) { Text("导出自定义配置") }
                        }
                    } else {
                        Text(if (editing == null) "添加自己的${kind.label}" else "编辑 ${editing!!.name}", style = MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { protocols.forEach { choice -> FilterChip(protocol == choice, onClick = { protocol = choice }, enabled = !busy, label = { Text(choice.label) }) } }
                        OutlinedTextField(name, { name = it.take(61) }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("名称（最多 60 字）") }, singleLine = true)
                        OutlinedTextField(url, { url = it.take(4097) }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("HTTP(S) API / 订阅地址") }, minLines = 2, maxLines = 4)
                        OutlinedTextField(description, { description = it.take(501) }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("说明（可选，最多 500 字）") }, maxLines = 3)
                        Text(when (protocol) {
                            ContentProtocol.MACCMS -> "填写 MacCMS JSON provide/vod 端点，自动附加 ac=detail、wd、pg、ids。仅播放明确的媒体直链。"
                            ContentProtocol.OPDS -> "填写含 text/plain acquisition 链接的 OPDS Atom 目录；EPUB/PDF 与导航目录不支持。可用 {searchTerms}、{page} 模板。"
                            ContentProtocol.JSON_BOOKS -> "格式：{\"books\":[{\"title\":\"书名\",\"textUrl\":\"https://…/book.txt\",\"author\":\"作者\"}]}。可用 {searchTerms}、{page} 模板。"
                            else -> "填写 RSS 2.0 或 Atom 音频订阅完整地址，必须有 audio/* enclosure。公开音频可用；不支持账号或付费权限。"
                        }, style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(enabled = !busy, onClick = { save(true) }) { Text("联网校验并保存") }
                            TextButton(enabled = !busy, onClick = { save(false) }) { Text("保存为禁用") }
                            if (editing != null) TextButton(enabled = !busy, onClick = { clearEditor() }) { Text("取消编辑") }
                        }
                    }
                }
                item {
                    if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    if (saving) Text("正在保存配置…", style = MaterialTheme.typography.bodySmall) else ContentLoading(request, "正在校验或读取…")
                    request.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("完成") } })
    deleting?.let { source -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("移除 ${source.name}？") },
        text = { Text("仅移除来源配置，保留书架、阅读进度、收藏、播放器与已缓存正文。重新导入带原 ID 的配置可恢复该来源关联。") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            deleting = null; request.run(scope) { mutate({ store.remove(source.id) }) { message = "已移除来源，私人内容与收藏仍保留" } }
        }) { Text("移除来源") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }) }
}
