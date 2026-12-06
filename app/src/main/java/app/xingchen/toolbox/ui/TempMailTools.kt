package app.xingchen.toolbox.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Surface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.xingchen.toolbox.features.TempMailCodec
import app.xingchen.toolbox.features.TempMailHistoryStore
import app.xingchen.toolbox.features.TempMailMessage
import app.xingchen.toolbox.features.TempMailMode
import app.xingchen.toolbox.features.TempMailProvider
import app.xingchen.toolbox.features.TempMailService
import app.xingchen.toolbox.features.TempMailServiceException
import app.xingchen.toolbox.features.TempMailbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private data class MailInboxState(
    val messages: List<TempMailMessage> = emptyList(), val checkedAt: Long = 0,
    val loading: Boolean = false, val error: String? = null
)
private data class MailListEntry(val box: TempMailbox, val message: TempMailMessage, val monitor: Boolean = false)

/** Screen state has no saved-instance token fields and does not retain message bodies on disk. */
private class TempMailUi(private val store: TempMailHistoryStore, private val scope: CoroutineScope) {
    val service = TempMailService()
    var boxes by mutableStateOf(emptyList<TempMailbox>())
    var inboxes by mutableStateOf(emptyMap<String, MailInboxState>())
    var selectedKey by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var busy by mutableStateOf(false)
    var refreshBusy by mutableStateOf(false)
    var status by mutableStateOf<String?>(null)
    var statusError by mutableStateOf(false)
    var storageError by mutableStateOf(false)
    var domains by mutableStateOf(emptyList<String>())
    var domainsLoading by mutableStateOf(false)
    var domainsError by mutableStateOf<String?>(null)
    var domainProvider by mutableStateOf<TempMailProvider?>(null)
    var detail by mutableStateOf<MailListEntry?>(null)
    var detailLoading by mutableStateOf(false)
    var detailError by mutableStateOf<String?>(null)
    var monitorEntries by mutableStateOf(emptyList<MailListEntry>())
    var monitorError by mutableStateOf<String?>(null)
    var monitorCheckedAt by mutableStateOf(0L)
    private var domainRequest = 0
    private val stopped = mutableSetOf<String>()
    private var monitorStopped = false
    val selected get() = boxes.find { it.key == selectedKey }

    suspend fun load() {
        loading = true
        try {
            boxes = store.load()
            loaded = true; storageError = false
            if (selectedKey == null) selectedKey = boxes.firstOrNull()?.key
            status = null
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { storageError = true; loaded = false; report("无法解密本机邮箱历史，请重试；密钥丢失后需清除历史重新添加。") }
        finally { loading = false }
    }

    fun loadDomains(provider: TempMailProvider) {
        val request = ++domainRequest
        domainsLoading = true; domainsError = null; domains = emptyList(); domainProvider = provider
        scope.launch {
            try {
                val values = service.domains(provider)
                if (domainRequest == request) domains = values
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (domainRequest == request) domainsError = safeError(error) }
            finally { if (domainRequest == request) domainsLoading = false }
        }
    }

    fun create(provider: TempMailProvider, prefix: String, domain: String) = action {
        require(boxes.size < TempMailCodec.MAX_HISTORY) { "本机邮箱已达上限，请先移除不再使用的地址" }
        val box = keep(service.create(provider, prefix, domain))
        if (!storageError) status = "邮箱已生成，地址已加密保存在本机"
        refresh(box, force = true)
    }

    fun openYm(address: String, mode: TempMailMode) = action {
        val (incoming, messages) = service.openYm(address, mode)
        val box = keep(incoming)
        inboxes = inboxes + (box.key to MailInboxState(messages, System.currentTimeMillis()))
        if (!storageError) status = "已连接收件箱"
    }

    private suspend fun keep(box: TempMailbox): TempMailbox {
        val duplicate = boxes.firstOrNull { it.provider == box.provider && it.address.equals(box.address, true) && it.mode == box.mode }
        require(duplicate != null || boxes.size < TempMailCodec.MAX_HISTORY) { "本机最多保存 ${TempMailCodec.MAX_HISTORY} 个邮箱，请先移除不再使用的邮箱" }
        val saved = TempMailbox(duplicate?.key ?: box.key, box.provider, box.address, box.token, box.mode, box.createdAt,
            duplicate?.watch ?: (boxes.count { it.watch } < TempMailCodec.MAX_WATCH))
        boxes = listOf(saved) + boxes.filterNot { it.key == saved.key }
        selectedKey = saved.key
        // The mailbox already exists remotely. Keep the working address in memory if storage fails.
        try { store.save(boxes); storageError = false }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { storageError = true; report("邮箱已生成，但本机加密保存失败。请先复制地址并重试保存，退出后可能丢失访问凭据。") }
        return saved
    }

    fun select(box: TempMailbox) { selectedKey = box.key }
    fun report(text: String) { status = text; statusError = true }
    fun clearStatus() { status = null; statusError = false }
    fun copied(label: String) { status = "$label 已复制"; statusError = false }

    fun watch(box: TempMailbox) = action {
        require(box.watch || boxes.count { it.watch } < TempMailCodec.MAX_WATCH) { "最多同时监控 ${TempMailCodec.MAX_WATCH} 个邮箱" }
        val updated = boxes.map { if (it.key == box.key) it.watching(!it.watch) else it }
        store.save(updated); boxes = updated
        stopped.remove(box.key); monitorStopped = false
    }

    fun remove(box: TempMailbox) = action {
        val updated = boxes.filterNot { it.key == box.key }
        store.save(updated); boxes = updated
        inboxes = inboxes - box.key
        monitorEntries = monitorEntries.filterNot { it.box.key == box.key }
        if (selectedKey == box.key) selectedKey = updated.firstOrNull()?.key
        status = "已从本机移除，服务端邮箱保留至其到期"
    }

    fun retrySave() = action { store.save(boxes); storageError = false; status = "本机邮箱历史已加密保存" }
    fun clearHistory() = action(requireLoaded = false) {
        store.clear(); boxes = emptyList(); inboxes = emptyMap(); monitorEntries = emptyList(); selectedKey = null
        storageError = false; loaded = true; status = "已清除本机邮箱历史"
    }

    fun refreshNow(batch: Boolean) {
        if (refreshBusy) return
        scope.launch { refreshCurrent(batch, force = true) }
    }

    suspend fun refreshCurrent(batch: Boolean, force: Boolean = false) {
        if (!loaded || loading || refreshBusy || busy) return
        refreshBusy = true
        try {
            if (!batch) { selected?.let { refresh(it, force) }; return }
            val watched = boxes.filter { it.watch }.take(TempMailCodec.MAX_WATCH)
            watched.filter { it.provider == TempMailProvider.ORIGINAL }.forEach { refresh(it, force) }
            val ym = watched.filter { it.provider == TempMailProvider.YM }
            if (ym.isNotEmpty() && (!monitorStopped || force)) {
                try {
                    val messages = service.monitorYm(ym)
                    monitorEntries = messages.mapNotNull { message ->
                        val recipients = message.recipient.split(Regex("[\\s<>,;]+"))
                        val box = ym.firstOrNull { box -> recipients.any { it.equals(box.address, true) } }
                            ?: ym.singleOrNull() ?: return@mapNotNull null
                        MailListEntry(box, message, true)
                    }
                    monitorError = null; monitorCheckedAt = System.currentTimeMillis(); monitorStopped = false
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { monitorError = safeError(error); monitorStopped = true }
            } else if (ym.isEmpty()) { monitorEntries = emptyList(); monitorError = null }
        } finally { refreshBusy = false }
    }

    private suspend fun refresh(box: TempMailbox, force: Boolean) {
        if (box.key in stopped && !force) return
        val before = inboxes[box.key] ?: MailInboxState()
        inboxes = inboxes + (box.key to before.copy(loading = true, error = null))
        try {
            val messages = service.inbox(box)
            inboxes = inboxes + (box.key to MailInboxState(messages, System.currentTimeMillis()))
            stopped.remove(box.key)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            inboxes = inboxes + (box.key to before.copy(error = safeError(error)))
            stopped.add(box.key) // Do not loop through a challenge, an expired inbox or rate limit.
        } finally {
            inboxes[box.key]?.let { inboxes = inboxes + (box.key to it.copy(loading = false)) }
        }
    }

    fun openDetail(entry: MailListEntry) {
        if (detailLoading) return
        detail = entry; detailError = null; detailLoading = true
        scope.launch {
            try {
                val message = if (entry.monitor) service.monitorYmDetail(entry.message) else service.detail(entry.box, entry.message)
                if (detail?.message?.id == entry.message.id && detail?.box?.key == entry.box.key) detail = entry.copy(message = message)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { detailError = safeError(error) }
            finally { detailLoading = false }
        }
    }

    private fun action(requireLoaded: Boolean = true, block: suspend () -> Unit) {
        if (busy || loading || (requireLoaded && !loaded)) return
        busy = true; clearStatus()
        scope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { report(safeError(error)) }
            finally { busy = false }
        }
    }
}

private fun safeError(error: Exception): String = when (error) {
    is TempMailServiceException -> error.message ?: "邮箱服务暂时不可用，请重试"
    is IllegalArgumentException -> error.message?.take(180) ?: "请检查邮箱输入后重试"
    else -> "操作未完成，请保留当前邮箱并重试"
}

@Composable
internal fun TempMailContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui = remember { TempMailUi(TempMailHistoryStore.get(context), scope) }
    var providerName by rememberSaveable { mutableStateOf(TempMailProvider.ORIGINAL.name) }
    val provider = TempMailProvider.valueOf(providerName)
    var modeName by rememberSaveable { mutableStateOf(TempMailMode.GENERATED.name) }
    val mode = TempMailMode.valueOf(modeName)
    var prefix by rememberSaveable { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var selectedDomain by rememberSaveable { mutableStateOf("") }
    var batch by rememberSaveable { mutableStateOf(false) }
    var autoRefresh by rememberSaveable { mutableStateOf(true) }
    var removing by remember { mutableStateOf<TempMailbox?>(null) }
    var clearHistory by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ui) { ui.load() }
    LaunchedEffect(provider) { ui.loadDomains(provider) }
    LaunchedEffect(ui.domains) { if (selectedDomain !in ui.domains) selectedDomain = ui.domains.firstOrNull().orEmpty() }
    LaunchedEffect(ui.loaded, ui.selectedKey, batch, autoRefresh, lifecycle) {
        if (!ui.loaded || !autoRefresh) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { ui.refreshCurrent(batch); delay(if (batch) 15_000 else 10_000) }
        }
    }
    val selected = ui.selected
    val inbox = selected?.let { ui.inboxes[it.key] }
    val entries = if (batch) {
        ui.boxes.filter { it.watch && it.provider == TempMailProvider.ORIGINAL }.flatMap { box ->
            ui.inboxes[box.key]?.messages.orEmpty().map { MailListEntry(box, it) }
        } + ui.monitorEntries.filter { entry -> ui.boxes.any { it.key == entry.box.key && it.watch } }
    } else if (selected != null) inbox?.messages.orEmpty().map { MailListEntry(selected, it) } else emptyList()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 18.dp, 20.dp, 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("临时邮箱", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("生成地址，接收邮件与验证码。两个来源独立使用，最近的邮箱加密保存在本机。",
                        style = MaterialTheme.typography.bodyMedium)
                    Text("${ui.boxes.size} 个本机邮箱 · ${ui.boxes.count { it.watch }} 个监控中",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        item {
            if (ui.loading || ui.busy || ui.refreshBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            ui.status?.let { MailStatus(it, ui.statusError) }
            if (!ui.loaded && !ui.loading) {
                Button(onClick = { scope.launch { ui.load() } }, enabled = !ui.busy) { Text("重试读取本机历史") }
                TextButton(onClick = { clearHistory = true }) { Text("清除无法读取的本机历史…") }
            } else if (ui.storageError && ui.loaded) {
                OutlinedButton(onClick = ui::retrySave, enabled = !ui.busy) { Text("重试加密保存") }
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("添加邮箱", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TempMailProvider.entries.forEach { source ->
                            FilterChip(selected = provider == source, onClick = { providerName = source.name; ui.clearStatus() },
                                label = { Text(source.title) }, enabled = !ui.busy)
                        }
                    }
                    if (provider == TempMailProvider.YM) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TempMailMode.entries.forEach { choice -> FilterChip(selected = mode == choice,
                            onClick = { modeName = choice.name }, label = { Text(choice.title) }, enabled = !ui.busy) }
                    }
                    if (provider == TempMailProvider.ORIGINAL || mode == TempMailMode.GENERATED) {
                        OutlinedTextField(prefix, { if (it.length <= 254) prefix = it }, label = { Text("邮箱前缀（留空随机生成）") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !ui.busy,
                            supportingText = { Text("粘贴完整地址时仅提取 @ 前的部分") })
                        if (ui.domainsLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        ui.domainsError?.let { MailStatus(it, true) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ui.domains.forEach { domain -> FilterChip(selected = selectedDomain == domain,
                                onClick = { selectedDomain = domain }, label = { Text("@$domain") }, enabled = !ui.busy) }
                        }
                        if (!ui.domainsLoading && ui.domains.isEmpty()) OutlinedButton(onClick = { ui.loadDomains(provider) }) { Text("重试获取邮箱域名") }
                        Button(onClick = { ui.create(provider, prefix, selectedDomain) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            enabled = ui.loaded && !ui.busy && !ui.domainsLoading && selectedDomain in ui.domains) { Text("生成并打开收件箱") }
                    } else {
                        OutlinedTextField(address, { if (it.length <= 254) address = it }, label = { Text("完整邮箱地址") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !ui.busy)
                        Text(if (mode == TempMailMode.EXISTING) "对应云梦 /mail-1，仅接收已在该站生成并激活的邮箱。"
                            else "对应云梦 /ym，自定义地址由云梦服务校验。请使用本站支持的域名。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { ui.openYm(address, mode) }, modifier = Modifier.fillMaxWidth(),
                            enabled = ui.loaded && !ui.busy && address.isNotBlank()) { Text("连接收件箱") }
                    }
                }
            }
        }
        if (ui.boxes.isNotEmpty()) item {
            Text("本机邮箱", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        items(ui.boxes, key = TempMailbox::key) { box ->
            GlassCard(Modifier.fillMaxWidth(), tint = if (box.key == ui.selectedKey) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SelectionContainer { Text(box.address, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
                    Text("${box.provider.title} · ${box.mode.title}", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { ui.select(box); batch = false }, enabled = !ui.busy) { Text(if (box.key == ui.selectedKey && !batch) "当前收件箱" else "打开") }
                        TextButton(onClick = { copyMailText(context, "邮箱地址", box.address); ui.copied("地址") }) { Text("复制地址") }
                        TextButton(onClick = { ui.watch(box) }, enabled = !ui.busy) { Text(if (box.watch) "停止监控" else "加入监控") }
                        TextButton(onClick = { removing = box }, enabled = !ui.busy) { Text("移除…") }
                    }
                }
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !batch, onClick = { batch = false }, label = { Text("当前收件箱") })
                FilterChip(selected = batch, onClick = { batch = true }, label = { Text("批量监控") })
                FilterChip(selected = autoRefresh, onClick = { autoRefresh = !autoRefresh }, label = { Text(if (autoRefresh) "自动刷新已开" else "自动刷新已关") })
            }
            Text(if (batch) "页面可见时每 15 秒检查；云梦使用 /mail-2 监控会话，最多监控 ${TempMailCodec.MAX_WATCH} 个邮箱。"
                else "页面可见时每 10 秒检查。遇到错误会暂停该邮箱的自动请求，请手动重试。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { ui.refreshNow(batch) }, enabled = ui.loaded && !ui.busy && !ui.refreshBusy &&
                (if (batch) ui.boxes.any { it.watch } else selected != null), modifier = Modifier.fillMaxWidth()) {
                Text(if (ui.refreshBusy) "正在刷新…" else "刷新 / 重试收件")
            }
        }
        if (batch) {
            ui.monitorError?.let { error -> item { MailStatus("云梦监控：$error", true) } }
            ui.boxes.filter { it.watch && it.provider == TempMailProvider.ORIGINAL }.forEach { box ->
                ui.inboxes[box.key]?.error?.let { error -> item { MailStatus("${box.provider.title}：$error", true) } }
            }
        } else inbox?.error?.let { error -> item { MailStatus(error, true) } }
        item {
            Text(if (batch) "监控邮件 · ${entries.size}" else "收件箱 · ${entries.size}",
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val checked = if (batch) ui.monitorCheckedAt else inbox?.checkedAt ?: 0L
            if (checked > 0) Text("上次刷新 ${mailTime(checked)}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (entries.isEmpty()) item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (ui.refreshBusy) "正在检查邮件…" else if (ui.boxes.isEmpty()) "先添加一个邮箱" else "暂时没有邮件",
                        style = MaterialTheme.typography.titleMedium)
                    Text(if (batch && ui.boxes.none { it.watch }) "在上方为邮箱选择「加入监控」。"
                        else "复制地址并用于接收邮件。邮件到达时间由来源服务决定；有错误时请点击重试。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        items(entries.sortedByDescending { it.message.timestamp }, key = { it.box.key + ":" + it.message.id }) { entry ->
            GlassCard(Modifier.fillMaxWidth().clickable { ui.openDetail(entry) }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (batch) Text(entry.box.address, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(entry.message.subject, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(entry.message.sender.ifBlank { "未知发件人" }, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    Text(entry.message.text.take(160).ifBlank { "点击查看邮件详情" }, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (entry.message.timestamp > 0) Text(mailTime(entry.message.timestamp), style = MaterialTheme.typography.labelSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        entry.message.codes.take(3).forEach { code -> TextButton(onClick = {
                            copyMailText(context, "验证码", code); ui.copied("验证码")
                        }) { Text("复制 $code") } }
                        TextButton(onClick = { ui.openDetail(entry) }, enabled = !ui.detailLoading) { Text("查看详情") }
                    }
                }
            }
        }
        item {
            Text("临时邮箱由第三方服务托管，地址持有人可能查看邮件；请勿用于重要账号。正文以纯文本显示，不加载邮件中的图片或脚本。邮箱和访问凭据使用 Android Keystore 加密保存在本机，邮件正文不写入历史。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    ui.detail?.let { entry ->
        Dialog(onDismissRequest = { ui.detail = null }) {
            Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 620.dp), contentPadding = PaddingValues(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { Text(entry.message.subject, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
                    item {
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("发件人：${entry.message.sender.ifBlank { "未知" }}")
                                Text("收件人：${entry.message.recipient.ifBlank { entry.box.address }}")
                                if (entry.message.timestamp > 0) Text(mailTime(entry.message.timestamp))
                            }
                        }
                    }
                    if (ui.detailLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    ui.detailError?.let { error -> item {
                        MailStatus(error, true)
                        TextButton(onClick = { ui.openDetail(entry) }, enabled = !ui.detailLoading) { Text("重试加载详情") }
                    } }
                    if (entry.message.codes.isNotEmpty()) item {
                        Text("识别到的验证码", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            entry.message.codes.forEach { code -> OutlinedButton(onClick = {
                                copyMailText(context, "验证码", code); ui.copied("验证码")
                            }) { Text("复制 $code") } }
                        }
                    }
                    item { SelectionContainer { Text(entry.message.text.ifBlank { if (ui.detailLoading) "正在加载正文…" else "该邮件没有可显示的文本正文" }) } }
                    if (entry.message.attachments.isNotEmpty()) item {
                        Text("附件 · ${entry.message.attachments.size}", style = MaterialTheme.typography.titleSmall)
                        entry.message.attachments.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Text("当前版本仅显示附件名称。", style = MaterialTheme.typography.bodySmall)
                    }
                    item {
                        TextButton(onClick = { copyMailText(context, "邮件正文", entry.message.text); ui.copied("正文") }) { Text("复制正文") }
                        TextButton(onClick = { ui.detail = null }) { Text("关闭") }
                    }
                }
            }
        }
    }
    removing?.let { box -> AlertDialog(onDismissRequest = { removing = null }, title = { Text("从本机移除邮箱？") },
        text = { Text("将移除 ${box.address} 的本机历史和访问凭据，不会删除服务端邮件。移除后可能无法恢复访问。") },
        confirmButton = { TextButton(onClick = { ui.remove(box); removing = null }, enabled = !ui.busy) { Text("移除") } },
        dismissButton = { TextButton(onClick = { removing = null }) { Text("保留") } }) }
    if (clearHistory) AlertDialog(onDismissRequest = { clearHistory = false }, title = { Text("清除本机邮箱历史？") },
        text = { Text("这会删除本机保存的全部邮箱访问凭据，无法撤销；服务端邮件不受影响。") },
        confirmButton = { TextButton(onClick = { ui.clearHistory(); clearHistory = false }, enabled = !ui.busy) { Text("清除") } },
        dismissButton = { TextButton(onClick = { clearHistory = false }) { Text("取消") } })
}

@Composable
private fun MailStatus(text: String, error: Boolean) {
    Text(text, modifier = Modifier.padding(vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
}

private fun mailTime(time: Long): String = runCatching {
    DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(time))
}.getOrDefault("")

private fun copyMailText(context: Context, label: String, text: String) {
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(clip)
}
