package app.xingchen.toolbox.ui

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.Habit
import app.xingchen.toolbox.features.HabitCodec
import app.xingchen.toolbox.features.HabitEngine
import app.xingchen.toolbox.features.HabitState
import app.xingchen.toolbox.features.HabitStore
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.delay

@Composable
internal fun HabitContent() {
    val context = LocalContext.current
    val store = remember { HabitStore.get(context) }
    val ui = rememberSnapshotUiState(store, HabitState())
    val listState = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    var today by remember { mutableStateOf(LocalDate.now()) }
    var followToday by rememberSaveable { mutableStateOf(true) }
    var dateInput by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var draftName by rememberSaveable { mutableStateOf("") }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var historyId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            today = LocalDate.now()
            if (followToday) dateInput = today.toString()
            delay(60_000)
        }
    }
    val parsedDate = remember(dateInput) { runCatching { HabitCodec.parseDate(dateInput) } }
    val selectedDate = parsedDate.getOrNull()
    val isFuture = selectedDate?.isAfter(today) == true
    val dateError = parsedDate.exceptionOrNull()?.message
        ?: if (isFuture) "未来日期不能新增打卡；已有的记录仍可撤销" else null
    val habits = ui.state.habits
    val deleting = habits.find { it.id == deletingId }
    val history = habits.find { it.id == historyId }
    LaunchedEffect(ui.loaded, habits, deletingId, historyId) {
        if (ui.loaded) {
            if (deletingId != null && deleting == null) deletingId = null
            if (historyId != null && history == null) historyId = null
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(), state = listState,
        contentPadding = PaddingValues(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("每天一点进步", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("创建项目，按所选日期打卡或补签。再次点击已打卡的日期即可撤销。",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("今天 $today · 手机本地日期", style = MaterialTheme.typography.bodySmall)
                    if (ui.loaded) Text("今日已完成 ${habits.count { today in it.dates }} / ${habits.size} 个项目",
                        style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        item { SnapshotStatus(ui, "打卡") }
        item {
            OutlinedTextField(value = dateInput, onValueChange = {
                if (it.length <= 10) { dateInput = it; followToday = false }
                else ui.reportError("日期请按 YYYY-MM-DD 输入，本次修改未采用")
            }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !ui.locked,
                label = { Text("打卡日期") }, isError = dateError != null,
                supportingText = { Text(dateError ?: "YYYY-MM-DD，可选今天或过去的日期") })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !ui.locked, onClick = {
                    today = LocalDate.now(); followToday = true; dateInput = today.toString()
                }) { Text("今天") }
                TextButton(enabled = !ui.locked, onClick = {
                    today = LocalDate.now(); followToday = false; dateInput = today.minusDays(1).toString()
                }) { Text("昨天") }
            }
            Button(modifier = Modifier.fillMaxWidth(), enabled = !ui.locked && habits.size < HabitCodec.MAX_HABITS,
                onClick = {
                    ui.clearMessage(); creating = true; draftName = ""; editingId = UUID.randomUUID().toString()
                }) { Text("新建打卡项目") }
        }
        if (ui.loaded && habits.isEmpty()) item {
            Text("还没有打卡项目。添加阅读、运动或其他想坚持的事，从今天开始。",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ui.loaded) items(habits, key = Habit::id) { habit ->
            HabitCard(habit, today, selectedDate, enabled = !ui.locked,
                onCheck = { date, checked ->
                    keyboard?.hide()
                    ui.runAction({ store.setChecked(habit.id, date, checked) },
                        if (checked) "$date 已打卡" else "$date 的打卡已撤销")
                },
                onRename = { ui.clearMessage(); creating = false; draftName = habit.name; editingId = habit.id },
                onHistory = { historyId = habit.id }, onDelete = { deletingId = habit.id })
        }
        item {
            Text("连续天数从今天回溯，今天尚未打卡时从昨天开始。累计和最长连续天数只统计到今天。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("最多 ${HabitCodec.MAX_HABITS} 个项目，单项目 ${HabitCodec.MAX_DATES_PER_HABIT} 天，合计 ${HabitCodec.MAX_TOTAL_DATES} 条记录。数据只保存在本机，卸载会清除；当前未提供备份和后台提醒。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (editingId != null) {
        val normalized = runCatching { HabitCodec.normalizeName(draftName) }
        val duplicate = normalized.getOrNull()?.let { name ->
            habits.any { it.id != editingId && it.name.equals(name, ignoreCase = true) }
        } == true
        val nameError = normalized.exceptionOrNull()?.message ?: if (duplicate) "已有同名项目" else null
        AlertDialog(
            onDismissRequest = { if (!ui.busy) editingId = null },
            title = { Text(if (creating) "新建打卡项目" else "修改项目名称") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = draftName, onValueChange = {
                        if (it.length <= HabitCodec.MAX_NAME_CHARS) draftName = it
                        else ui.reportError("项目名称最多 ${HabitCodec.MAX_NAME_CHARS} 个字符，本次修改未采用")
                    }, enabled = !ui.locked, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("项目名称") }, isError = nameError != null,
                        supportingText = { Text(nameError ?: "例如：阅读 20 分钟") })
                    if (ui.messageIsError) ui.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !ui.locked && nameError == null, onClick = {
                    editingId?.let { id ->
                        val input = draftName
                        keyboard?.hide()
                        ui.runAction({ store.save(id, input) }, "打卡项目已保存") {
                            if (editingId == id) { editingId = null; draftName = "" }
                        }
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(enabled = !ui.busy, onClick = { editingId = null }) { Text("取消") } }
        )
    }
    if (deletingId != null) AlertDialog(
        onDismissRequest = { if (!ui.busy) deletingId = null }, title = { Text("删除打卡项目？") },
        text = { Text(when {
            !ui.loaded -> "请等待读取本机记录完成，或取消后重试。"
            deleting == null -> "此项目已不存在。"
            else -> "将删除“${deleting.name}”和它的 ${deleting.dates.size} 条日期记录，无法撤销。"
        }) },
        confirmButton = {
            TextButton(enabled = !ui.locked && deleting != null, onClick = {
                deleting?.let { habit ->
                    ui.runAction({ store.delete(habit.id) }, "打卡项目已删除") { deletingId = null }
                }
            }) { Text("删除项目") }
        },
        dismissButton = { TextButton(enabled = !ui.busy, onClick = { deletingId = null }) { Text("取消") } }
    )
    if (historyId != null) AlertDialog(
        onDismissRequest = { historyId = null }, title = { Text(history?.name ?: "打卡记录") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("点击日期可选中该日，再在项目卡片中撤销打卡。")
                if (!ui.loaded) Text("正在读取本机记录…")
                else if (history?.dates.isNullOrEmpty()) Text("尚无打卡记录。")
                else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(history!!.dates.asReversed(), key = { it.toString() }) { date ->
                        TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                            followToday = false; dateInput = date.toString(); historyId = null
                        }) { Text("$date${if (date.isAfter(today)) "（未来日期）" else ""}") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { historyId = null }) { Text("关闭") } }
    )
}

@Composable
private fun HabitCard(
    habit: Habit, today: LocalDate, selectedDate: LocalDate?, enabled: Boolean,
    onCheck: (LocalDate, Boolean) -> Unit, onRename: () -> Unit, onHistory: () -> Unit, onDelete: () -> Unit
) {
    val stats = remember(habit, today) { HabitEngine.stats(habit, today) }
    val checked = selectedDate != null && selectedDate in habit.dates
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(habit.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("当前连续 ${stats.currentStreak} 天", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary)
            Text("累计 ${stats.totalDays} 天 · 最长连续 ${stats.longestStreak} 天",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val canCheck = enabled && selectedDate != null && (!selectedDate.isAfter(today) || checked)
            if (checked) OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = canCheck,
                onClick = { selectedDate?.let { onCheck(it, false) } }) { Text("$selectedDate 已打卡 · 撤销") }
            else Button(modifier = Modifier.fillMaxWidth(), enabled = canCheck,
                onClick = { selectedDate?.let { onCheck(it, true) } }) { Text("${selectedDate ?: "请选择有效日期"} · 打卡") }
            if (habit.dates.isNotEmpty()) Text("最近记录：${habit.dates.takeLast(5).asReversed().joinToString("、")}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(enabled = enabled, onClick = onHistory) { Text("查看记录") }
                TextButton(enabled = enabled, onClick = onRename) { Text("改名") }
                TextButton(enabled = enabled, onClick = onDelete) { Text("删除项目…") }
            }
        }
    }
}
