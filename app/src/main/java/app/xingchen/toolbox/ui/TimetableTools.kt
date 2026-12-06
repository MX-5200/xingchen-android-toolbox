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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.Course
import app.xingchen.toolbox.features.TimetableCodec
import app.xingchen.toolbox.features.TimetableEngine
import app.xingchen.toolbox.features.TimetableState
import app.xingchen.toolbox.features.TimetableStore
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.delay

private val weekdayLabels = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val weekPatterns = linkedMapOf("all" to "每周", "odd" to "单周", "even" to "双周")

@Composable
internal fun TimetableContent() {
    val context = LocalContext.current
    val store = remember { TimetableStore.get(context) }
    val ui = rememberSnapshotUiState(store, TimetableState())
    val keyboard = LocalSoftwareKeyboardController.current
    var today by remember { mutableStateOf(LocalDate.now()) }
    var termDraft by rememberSaveable { mutableStateOf("") }
    var termInitialized by rememberSaveable { mutableStateOf(false) }
    var followCurrent by rememberSaveable { mutableStateOf(true) }
    var weekInput by rememberSaveable { mutableStateOf("1") }
    var day by rememberSaveable { mutableIntStateOf(LocalDate.now().dayOfWeek.value) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var titleDraft by rememberSaveable { mutableStateOf("") }
    var locationDraft by rememberSaveable { mutableStateOf("") }
    var dayDraft by rememberSaveable { mutableIntStateOf(1) }
    var startDraft by rememberSaveable { mutableStateOf("08:00") }
    var endDraft by rememberSaveable { mutableStateOf("08:45") }
    var firstWeekDraft by rememberSaveable { mutableStateOf("1") }
    var lastWeekDraft by rememberSaveable { mutableStateOf("30") }
    var patternDraft by rememberSaveable { mutableStateOf("all") }
    LaunchedEffect(Unit) { while (true) { today = LocalDate.now(); delay(60_000) } }
    LaunchedEffect(ui.loaded) {
        if (ui.loaded && !termInitialized) {
            termDraft = (ui.state.termStart ?: today.minusDays((today.dayOfWeek.value - 1).toLong())).toString()
            termInitialized = true
        }
    }
    val currentWeek = TimetableEngine.weekFor(ui.state, today)
    val manualWeek = weekInput.toIntOrNull()?.takeIf { weekInput.matches(Regex("[0-9]{1,2}")) && it in 1..30 }
    val week = if (followCurrent) currentWeek ?: 1 else manualWeek
    val termParsed = remember(termDraft) {
        runCatching { TimetableCodec.parseDate(termDraft).also { require(it.dayOfWeek.value == 1) { "首周起始日必须是周一" } } }
    }
    val courses = if (showAll) ui.state.courses.sortedWith(compareBy<Course> { it.dayOfWeek }.thenBy { it.startMinute })
        else if (week != null) TimetableEngine.coursesFor(ui.state, week, day) else emptyList()
    val deleting = ui.state.courses.find { it.id == deletingId }
    LaunchedEffect(ui.loaded, ui.state.courses, deletingId) {
        if (ui.loaded && deletingId != null && deleting == null) deletingId = null
    }
    fun openEditor(course: Course?) {
        ui.clearMessage()
        creating = course == null
        titleDraft = course?.title ?: ""
        locationDraft = course?.location ?: ""
        dayDraft = course?.dayOfWeek ?: day
        startDraft = course?.let { TimetableCodec.formatTime(it.startMinute) } ?: "08:00"
        endDraft = course?.let { TimetableCodec.formatTime(it.endMinute) } ?: "08:45"
        firstWeekDraft = (course?.startWeek ?: 1).toString()
        lastWeekDraft = (course?.endWeek ?: 30).toString()
        patternDraft = course?.weekPattern ?: "all"
        editingId = course?.id ?: UUID.randomUUID().toString()
    }

    LazyColumn(Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("一周课程，清楚安排", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("按星期与周次查看课程，支持单周、双周和上课地点。",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("今天 $today · ${currentWeek?.let { "第 $it 周" } ?: "未处于已设置的 1–30 周学期内"}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { SnapshotStatus(ui, "课表") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("学期首周", style = MaterialTheme.typography.titleMedium)
                    Text(ui.state.termStart?.let { "已保存：$it（周一）" } ?: "尚未设置，先输入第一周的周一日期。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ToolTextInput(termDraft, { termDraft = it }, "第一周周一 · YYYY-MM-DD", 10, !ui.locked, ui::reportError,
                        error = termParsed.exceptionOrNull()?.message)
                    Button(modifier = Modifier.fillMaxWidth(), enabled = !ui.locked && termParsed.isSuccess,
                        onClick = {
                            val date = termParsed.getOrThrow()
                            keyboard?.hide()
                            ui.runAction({ store.setTermStart(date) }, "学期起始日已保存") { termDraft = date.toString() }
                        }) { Text("保存学期起始日") }
                }
            }
        }
        item {
            Text("查看课程", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            ToolTextInput(if (followCurrent) (currentWeek ?: 1).toString() else weekInput,
                { weekInput = it; followCurrent = false }, "周次 · 1–30", 2, !ui.locked, ui::reportError,
                error = if (week == null) "请输入 1 至 30 的周次" else null)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !ui.locked, onClick = {
                    today = LocalDate.now(); followCurrent = true; day = today.dayOfWeek.value; showAll = false
                }) { Text("本周今天") }
                FilterChip(selected = showAll, enabled = !ui.locked, onClick = { showAll = !showAll }, label = { Text("管理全部课程") })
            }
            if (followCurrent && currentWeek == null) Text("当前按第 1 周预览，可手动选择其他周次。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                weekdayLabels.forEachIndexed { index, label ->
                    FilterChip(selected = day == index + 1 && !showAll, enabled = !ui.locked, onClick = {
                        day = index + 1; showAll = false
                    }, label = { Text(label) })
                }
            }
            Button(modifier = Modifier.fillMaxWidth(), enabled = !ui.locked && ui.state.courses.size < TimetableCodec.MAX_COURSES,
                onClick = { openEditor(null) }) { Text("添加课程") }
        }
        if (ui.loaded && courses.isEmpty()) item {
            Text(if (showAll) "还没有课程，添加第一门课吧。" else "所选周次和星期没有课程。可切换到“管理全部课程”查找已有课程。",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ui.loaded) items(courses, key = Course::id) { course ->
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(course.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("${weekdayLabels[course.dayOfWeek - 1]} ${TimetableCodec.formatTime(course.startMinute)}–${TimetableCodec.formatTime(course.endMinute)}",
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text("第 ${course.startWeek}–${course.endWeek} 周 · ${weekPatterns[course.weekPattern]}",
                        style = MaterialTheme.typography.bodyMedium)
                    if (course.location.isNotEmpty()) Text(course.location, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val overlaps = TimetableEngine.conflicts(ui.state, course)
                    if (overlaps.isNotEmpty()) Text("与 ${overlaps.joinToString("、") { it.title }} 存在时间重叠",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = !ui.locked, onClick = { openEditor(course) }) { Text("编辑") }
                        TextButton(enabled = !ui.locked, onClick = { deletingId = course.id }) { Text("删除课程…") }
                    }
                }
            }
        }
        item { Text("最多 ${TimetableCodec.MAX_COURSES} 门课程，按 1–30 周重复安排。日期随手机本地日期计算。数据只保存在本机，卸载会清除；当前未提供导入导出和后台提醒。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

    if (editingId != null) {
        val draft = runCatching {
            TimetableCodec.validateCourse(Course(
                id = editingId!!, title = TimetableCodec.normalizeTitle(titleDraft),
                location = TimetableCodec.normalizeLocation(locationDraft), dayOfWeek = dayDraft,
                startMinute = TimetableCodec.parseTime(startDraft), endMinute = TimetableCodec.parseTime(endDraft),
                startWeek = firstWeekDraft.toIntOrNull() ?: error("请输入起始周次"),
                endWeek = lastWeekDraft.toIntOrNull() ?: error("请输入结束周次"), weekPattern = patternDraft
            ))
        }
        val conflicts = draft.getOrNull()?.let { TimetableEngine.conflicts(ui.state, it) }.orEmpty()
        AlertDialog(onDismissRequest = { if (!ui.busy) editingId = null },
            title = { Text(if (creating) "添加课程" else "编辑课程") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { ToolTextInput(titleDraft, { titleDraft = it }, "课程名称", TimetableCodec.MAX_TITLE_CHARS, !ui.locked, ui::reportError) }
                    item { ToolTextInput(locationDraft, { locationDraft = it }, "上课地点（可选）", TimetableCodec.MAX_LOCATION_CHARS, !ui.locked, ui::reportError) }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            weekdayLabels.forEachIndexed { index, label ->
                                FilterChip(selected = dayDraft == index + 1, enabled = !ui.locked, onClick = { dayDraft = index + 1 }, label = { Text(label) })
                            }
                        }
                    }
                    item { ToolTextInput(startDraft, { startDraft = it }, "开始时间 · HH:mm", 5, !ui.locked, ui::reportError) }
                    item { ToolTextInput(endDraft, { endDraft = it }, "结束时间 · HH:mm", 5, !ui.locked, ui::reportError) }
                    item { ToolTextInput(firstWeekDraft, { firstWeekDraft = it }, "起始周次 · 1–30", 2, !ui.locked, ui::reportError) }
                    item { ToolTextInput(lastWeekDraft, { lastWeekDraft = it }, "结束周次 · 1–30", 2, !ui.locked, ui::reportError) }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            weekPatterns.forEach { (key, label) ->
                                FilterChip(selected = patternDraft == key, enabled = !ui.locked, onClick = { patternDraft = key }, label = { Text(label) })
                            }
                        }
                    }
                    draft.exceptionOrNull()?.message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                    if (conflicts.isNotEmpty()) item {
                        Text("与 ${conflicts.joinToString("、") { it.title }} 在部分周次时间重叠，仍可保存。", color = MaterialTheme.colorScheme.error)
                    }
                    if (ui.messageIsError) ui.message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                }
            },
            confirmButton = {
                TextButton(enabled = !ui.locked && draft.isSuccess, onClick = {
                    val course = draft.getOrThrow()
                    keyboard?.hide()
                    ui.runAction({ store.save(course) }, "课程已保存") { if (editingId == course.id) editingId = null }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(enabled = !ui.busy, onClick = { editingId = null }) { Text("取消") } }
        )
    }
    if (deletingId != null) AlertDialog(
        onDismissRequest = { if (!ui.busy) deletingId = null }, title = { Text("删除这门课程？") },
        text = { Text(deleting?.let { "将删除“${it.title}”的整条周次安排，无法撤销。" } ?: "请等待读取本机课程完成。") },
        confirmButton = {
            TextButton(enabled = !ui.locked && deleting != null, onClick = {
                deleting?.let { course -> ui.runAction({ store.delete(course.id) }, "课程已删除") { deletingId = null } }
            }) { Text("删除课程") }
        },
        dismissButton = { TextButton(enabled = !ui.busy, onClick = { deletingId = null }) { Text("取消") } }
    )
}

/** Bounded fields reject the whole oversized edit, retaining the user's previous draft. */
@Composable
internal fun ToolTextInput(
    value: String, onChange: (String) -> Unit, label: String, maxChars: Int, enabled: Boolean,
    onError: (String) -> Unit, error: String? = null
) {
    OutlinedTextField(value = value, onValueChange = {
        if (it.length <= maxChars) onChange(it) else onError("输入最多 $maxChars 个字符，本次修改未采用")
    }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled, label = { Text(label) },
        isError = error != null, supportingText = error?.let { { Text(it) } })
}
