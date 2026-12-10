@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Register stable tool id `focus_timer` and route to this single, self-contained page. */
@Composable
internal fun FocusTimerContent() {
    val context = LocalContext.current
    val store = remember(context) { FocusTimerStore.get(context) }
    val state by store.state.collectAsState()
    val reminderIssue by store.reminderIssue.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var foreground by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var clock by remember { mutableStateOf(store.clock()) }
    var notificationsAllowed by remember { mutableStateOf(false) }
    var retryRevision by remember { mutableIntStateOf(0) }

    fun runAction(success: String? = null, action: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null; notice = null
        scope.launch {
            try { action(); clock = store.clock(); notice = success }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "操作未完成，请重试；原有记录会保留" }
            finally { busy = false }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsAllowed = granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (notificationsAllowed) runAction("后台提醒已开启，系统省电策略可能使提醒稍有延迟") { store.setNotifications(true) }
        else notice = "未获得通知权限，计时仍可使用；返回页面会按截止时间校正。"
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val timerRunning = state?.let { it.pomodoro.status == FocusTimerStatus.RUNNING || it.countdown.status == FocusTimerStatus.RUNNING } == true
    LaunchedEffect(foreground, retryRevision, timerRunning) {
        if (!foreground) return@LaunchedEffect
        notificationsAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        var first = true
        var ticks = 0
        while (true) {
            clock = store.clock()
            if (!timerRunning || ticks % 4 == 0) {
                try { store.refresh(reschedule = first); first = false }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message ?: "无法读取专注计时记录，请重试"; break }
            }
            ticks++
            delay(if (timerRunning) 250 else 30_000)
        }
    }

    val today = remember(foreground, clock.wallMs / 30_000) { LocalDate.now() }
    val config = state?.config ?: FocusTimerConfig()
    val enabled = state != null && !busy
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            ToolHero("把时间留给重要的事", "番茄钟会自动在工作与休息之间切换，最后一轮工作结束后完成。倒计时独立运行。倒数日按本机日期显示，不发送日期提醒。", Icons.Outlined.Timer,
                "番茄钟 · 倒计时 · 倒数日")
        }
        item {
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .8f)) {
                listOf("番茄钟", "倒计时", "倒数日").forEachIndexed { index, label ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(label) })
                }
            }
        }
        if (state == null && error == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        error?.let { message -> item {
            ToolNotice(message, error = true)
            TextButton(onClick = { error = null; retryRevision++ }) { Text("重试读取") }
        } }
        notice?.let { message -> item { ToolNotice(message) } }
        if (tab < 2) {
            val kind = if (tab == 0) FocusTimerKind.POMODORO else FocusTimerKind.COUNTDOWN
            state?.timer(kind)?.let { timer ->
                item {
                    FocusTimerDial(timer, clock, config, enabled,
                        onStart = { runAction { store.start(kind) } },
                        onPause = { runAction { store.pause(kind) } },
                        onResume = { runAction { store.resume(kind) } },
                        onReset = { runAction("计时已重置，后台提醒已取消") { store.reset(kind) } })
                }
                item {
                    FocusTimerConfiguration(kind, config, editable = enabled && !timer.active) { configured ->
                        runAction("配置已保存") { store.configure(configured) }
                    }
                }
            }
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("后台到时提醒", style = MaterialTheme.typography.titleSmall)
                                Text(if (config.notificationsEnabled) "已开启 · 使用系统非精确闹钟" else "默认关闭，开启时才请求通知权限", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = config.notificationsEnabled, enabled = enabled, onCheckedChange = { checked ->
                                if (!checked) runAction("后台提醒已关闭，已取消计划中的闹钟") { store.setNotifications(false) }
                                else if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                                    notice = "系统通知已关闭。请在系统应用通知设置中开启，再返回启用提醒。"
                                } else runAction("后台提醒已开启") { store.setNotifications(true) }
                            })
                        }
                        if (config.notificationsEnabled && !notificationsAllowed) Text("通知权限或系统通知已关闭，后台提示可能无法显示。", color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                        reminderIssue?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        Text("息屏、Doze 与厂商省电可能延迟通知；本工具不申请精确闹钟豁免。暂停或重置会取消对应闹钟。", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Text("同一次开机按单调时钟计时，前后台切换不会累计漂移。设备重启后按保存的系统截止时间恢复，并限制时钟回拨导致的延长；手动大幅改时间可能改变重启后的恢复结果。离开期间经过的阶段会自动补算。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            item { FocusCountdownDayEditorAndListHeader(state?.days.orEmpty()) }
            // The editor/list owns only local drafts; mutations go through the store transaction.
            item {
                FocusCountdownDays(state?.days.orEmpty(), today, enabled,
                    onSave = { id, title, date, done -> runAction("倒数日已保存") { store.saveDay(id, title, date); done() } },
                    onDelete = { id, done -> runAction("倒数日已删除") { store.deleteDay(id); done() } })
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun FocusTimerDial(
    timer: FocusTimerSession, clock: FocusTimerClock, config: FocusTimerConfig, enabled: Boolean,
    onStart: () -> Unit, onPause: () -> Unit, onResume: () -> Unit, onReset: () -> Unit
) {
    val reduced = LocalGlassAppearance.current?.reduceMotion == true
    val phaseLabel = when (timer.phase) { FocusTimerPhase.WORK -> "专注"; FocusTimerPhase.BREAK -> "休息"; FocusTimerPhase.COUNTDOWN -> "倒计时" }
    val color by animateColorAsState(if (timer.phase == FocusTimerPhase.BREAK) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
        tween(if (reduced) 0 else 240), label = "focus-color")
    val progress by animateFloatAsState(FocusTimerLogic.progress(timer, clock), tween(if (reduced) 0 else 220), label = "focus-progress")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val remaining = FocusTimerLogic.formatRemaining(FocusTimerLogic.remaining(timer, clock))
    val status = when (timer.status) { FocusTimerStatus.IDLE -> "准备开始"; FocusTimerStatus.RUNNING -> "正在$phaseLabel"; FocusTimerStatus.PAUSED -> "已暂停"; FocusTimerStatus.FINISHED -> "已完成" }
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(status, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = color, fontWeight = FontWeight.SemiBold)
                if (timer.kind == FocusTimerKind.POMODORO) Text("第 ${timer.round} / ${config.rounds} 轮", style = MaterialTheme.typography.labelLarge)
            }
            Box(Modifier.sizeIn(maxWidth = 260.dp, maxHeight = 260.dp).fillMaxWidth().aspectRatio(1f)
                .semantics { stateDescription = "$status，剩余 $remaining" }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                    drawArc(track, -90f, 360f, false, style = Stroke(8.dp.toPx(), cap = StrokeCap.Round))
                    drawArc(color, -90f, progress * 360f, false, style = Stroke(8.dp.toPx(), cap = StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(remaining, style = MaterialTheme.typography.displayMedium.copy(fontFamily = FontFamily.Monospace, fontSize = if (remaining.length > 5) 34.sp else 46.sp), fontWeight = FontWeight.SemiBold)
                    Text(if (timer.status == FocusTimerStatus.FINISHED) "做得不错，休息一下" else phaseLabel, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (timer.kind == FocusTimerKind.POMODORO) Text("已完成 ${timer.completedRounds} 轮 · ${config.workMinutes} 分钟工作 / ${config.breakMinutes} 分钟休息",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(enabled = enabled, onClick = when (timer.status) {
                    FocusTimerStatus.RUNNING -> onPause; FocusTimerStatus.PAUSED -> onResume; else -> onStart
                }) { Text(when (timer.status) { FocusTimerStatus.RUNNING -> "暂停"; FocusTimerStatus.PAUSED -> "继续"; FocusTimerStatus.FINISHED -> "再来一次"; else -> "开始" }) }
                OutlinedButton(enabled = enabled && timer.status != FocusTimerStatus.IDLE, onClick = onReset) { Text("重置") }
            }
        }
    }
}

@Composable
private fun FocusTimerConfiguration(kind: FocusTimerKind, config: FocusTimerConfig, editable: Boolean, onSave: (FocusTimerConfig) -> Unit) {
    var work by rememberSaveable(config.workMinutes) { mutableStateOf(config.workMinutes.toString()) }
    var rest by rememberSaveable(config.breakMinutes) { mutableStateOf(config.breakMinutes.toString()) }
    var rounds by rememberSaveable(config.rounds) { mutableStateOf(config.rounds.toString()) }
    var hours by rememberSaveable(config.countdownSeconds) { mutableStateOf((config.countdownSeconds / 3600).toString()) }
    var minutes by rememberSaveable(config.countdownSeconds) { mutableStateOf((config.countdownSeconds / 60 % 60).toString()) }
    var seconds by rememberSaveable(config.countdownSeconds) { mutableStateOf((config.countdownSeconds % 60).toString()) }
    val draft = focusTimerConfigDraft(kind, config, work, rest, rounds, hours, minutes, seconds)
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("计时设置", style = MaterialTheme.typography.titleSmall)
            if (kind == FocusTimerKind.POMODORO) {
                FocusNumberField(work, { work = it }, "工作（分钟）", "1–180", editable)
                FocusNumberField(rest, { rest = it }, "休息（分钟）", "1–60", editable)
                FocusNumberField(rounds, { rounds = it }, "工作轮数", "1–12", editable)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FocusNumberField(hours, { hours = it }, "小时", "0–24", editable, Modifier.weight(1f))
                    FocusNumberField(minutes, { minutes = it }, "分钟", "0–59", editable, Modifier.weight(1f))
                    FocusNumberField(seconds, { seconds = it }, "秒", "0–59", editable, Modifier.weight(1f))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 5, 10, 30).forEach { value -> AssistChip(enabled = editable,
                        onClick = { hours = "0"; minutes = value.toString(); seconds = "0" }, label = { Text("$value 分钟") }) }
                }
            }
            if (!editable) Text("运行或暂停中需先重置，才能修改配置。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else draft.exceptionOrNull()?.let { Text(it.message ?: "请检查配置", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(enabled = editable && draft.isSuccess && draft.getOrNull() != config,
                onClick = { draft.getOrNull()?.let(onSave) }, modifier = Modifier.fillMaxWidth()) { Text("保存配置") }
        }
    }
}

private fun focusTimerConfigDraft(
    kind: FocusTimerKind, config: FocusTimerConfig, work: String, rest: String, rounds: String,
    hours: String, minutes: String, seconds: String
): Result<FocusTimerConfig> = runCatching {
    val configured = if (kind == FocusTimerKind.POMODORO) config.copy(workMinutes = work.toIntOrNull() ?: 0,
        breakMinutes = rest.toIntOrNull() ?: 0, rounds = rounds.toIntOrNull() ?: 0)
    else {
        val h = hours.toIntOrNull() ?: -1; val m = minutes.toIntOrNull() ?: -1; val s = seconds.toIntOrNull() ?: -1
        require(h in 0..24 && m in 0..59 && s in 0..59) { "小时 0–24，分钟和秒 0–59；总时长最多 24 小时" }
        config.copy(countdownSeconds = h * 3600 + m * 60 + s)
    }
    FocusTimerLogic.validateConfig(configured)
    configured
}

@Composable
private fun FocusNumberField(value: String, onChange: (String) -> Unit, label: String, range: String, enabled: Boolean, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(value, { input -> if (input.length <= 4 && input.all { it in '0'..'9' }) onChange(input) }, modifier = modifier,
        label = { Text(label) }, placeholder = { Text(range) }, enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
}

@Composable
private fun FocusCountdownDayEditorAndListHeader(days: List<FocusCountdownDay>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("记住值得期待的日子", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("共 ${days.size}/${FocusTimerLogic.MAX_DAYS} 项 · 日期按本机时区计算，不包含今天", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FocusCountdownDays(
    days: List<FocusCountdownDay>, today: LocalDate, enabled: Boolean,
    onSave: (String, String, LocalDate, () -> Unit) -> Unit, onDelete: (String, () -> Unit) -> Unit
) {
    var sortName by rememberSaveable { mutableStateOf(FocusDaySort.UPCOMING.name) }
    val sort = runCatching { FocusDaySort.valueOf(sortName) }.getOrDefault(FocusDaySort.UPCOMING)
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(today.toString()) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = enabled && days.size < FocusTimerLogic.MAX_DAYS, onClick = {
            editId = UUID.randomUUID().toString(); title = ""; date = today.toString()
        }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("新建倒数日") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FocusDaySort.entries.forEach { option -> FilterChip(selected = sort == option, onClick = { sortName = option.name },
                label = { Text(when (option) { FocusDaySort.UPCOMING -> "即将到来"; FocusDaySort.DATE -> "日期升序"; FocusDaySort.TITLE -> "标题" }) }) }
        }
        if (days.isEmpty()) ToolNotice("还没有倒数日。可以添加考试、旅行、生日或纪念日。记录只保存在本机，卸载会清除。")
        FocusTimerLogic.sortedDays(days, today, sort).forEach { day -> key(day.id) {
            val left = FocusTimerLogic.daysUntil(day, today)
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(day.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(when { left > 0 -> "还有 $left 天"; left < 0 -> "已经 ${-left} 天"; else -> "就是今天" },
                        style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                    Text(day.date.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = enabled, onClick = { editId = day.id; title = day.title; date = day.date.toString() }) {
                            Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("编辑") }
                        TextButton(enabled = enabled, onClick = { deleteId = day.id }) {
                            Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("删除…") }
                    }
                }
            }
        } }
    }
    if (editId != null) {
        val valid = runCatching { FocusTimerLogic.normalizeTitle(title) to FocusTimerLogic.parseDate(date) }
        AlertDialog(onDismissRequest = { if (enabled) editId = null }, title = { Text(if (days.any { it.id == editId }) "编辑倒数日" else "新建倒数日") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { if (it.length <= FocusTimerLogic.MAX_TITLE_CHARS) title = it }, enabled = enabled,
                    label = { Text("标题") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(date, { if (it.length <= 10) date = it }, enabled = enabled, label = { Text("日期 YYYY-MM-DD") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(enabled = enabled, onClick = { pickDate = true }) { Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("选择日期") }
                valid.exceptionOrNull()?.let { Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }, confirmButton = { TextButton(enabled = enabled && valid.isSuccess, onClick = {
            val id = editId ?: return@TextButton
            val value = valid.getOrNull() ?: return@TextButton
            onSave(id, value.first, value.second) { editId = null }
        }) { Text("保存") } }, dismissButton = { TextButton(enabled = enabled, onClick = { editId = null }) { Text("取消") } })
    }
    if (pickDate) {
        val initial = runCatching { FocusTimerLogic.parseDate(date) }.getOrDefault(today)
        val picker = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), yearRange = 1900..9999)
        DatePickerDialog(onDismissRequest = { pickDate = false }, confirmButton = {
            TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                picker.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() }; pickDate = false
            }) { Text("选择") }
        }, dismissButton = { TextButton(onClick = { pickDate = false }) { Text("取消") } }) { DatePicker(picker) }
    }
    deleteId?.let { id -> AlertDialog(onDismissRequest = { if (enabled) deleteId = null }, title = { Text("删除倒数日？") },
        text = { Text("将删除“${days.find { it.id == id }?.title.orEmpty()}”，其他记录不受影响。") },
        confirmButton = { TextButton(enabled = enabled, onClick = { onDelete(id) { deleteId = null } }) { Text("删除") } },
        dismissButton = { TextButton(enabled = enabled, onClick = { deleteId = null }) { Text("取消") } }) }
}
