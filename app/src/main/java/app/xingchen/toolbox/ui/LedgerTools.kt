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
import app.xingchen.toolbox.features.LedgerCodec
import app.xingchen.toolbox.features.LedgerEngine
import app.xingchen.toolbox.features.LedgerEntry
import app.xingchen.toolbox.features.LedgerState
import app.xingchen.toolbox.features.LedgerStore
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

@Composable
internal fun LedgerContent() {
    val context = LocalContext.current
    val store = remember { LedgerStore.get(context) }
    val ui = rememberSnapshotUiState(store, LedgerState())
    val keyboard = LocalSoftwareKeyboardController.current
    var monthInput by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var kindFilter by rememberSaveable { mutableStateOf("all") }
    var categoryKind by rememberSaveable { mutableStateOf("expense") }
    var query by rememberSaveable { mutableStateOf("") }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var kindDraft by rememberSaveable { mutableStateOf("expense") }
    var amountDraft by rememberSaveable { mutableStateOf("") }
    var categoryDraft by rememberSaveable { mutableStateOf("餐饮") }
    var noteDraft by rememberSaveable { mutableStateOf("") }
    var dateDraft by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val monthParsed = remember(monthInput) {
        runCatching {
            require(monthInput.matches(Regex("[0-9]{4}-[0-9]{2}"))) { "月份请按 YYYY-MM 输入" }
            YearMonth.parse(monthInput).also { require(it.year in 1900..9999) { "年份请在 1900 至 9999 之间选择" } }
        }
    }
    val month = monthParsed.getOrNull()
    val monthly = remember(ui.state, month) { month?.let { LedgerEngine.entriesForMonth(ui.state, it) }.orEmpty() }
    val needle = query.trim()
    val visible = remember(monthly, kindFilter, needle) {
        monthly.filter { (kindFilter == "all" || it.kind == kindFilter) &&
            (needle.isBlank() || it.category.contains(needle, ignoreCase = true) || it.note.contains(needle, ignoreCase = true)) }
    }
    val summary = remember(ui.state, month) { month?.let { LedgerEngine.summary(ui.state, it) } }
    val categories = remember(ui.state, month, categoryKind) {
        month?.let { LedgerEngine.categoryTotals(ui.state, it, categoryKind) }.orEmpty()
    }
    val deleting = ui.state.entries.find { it.id == deletingId }
    LaunchedEffect(ui.loaded, ui.state.entries, deletingId) { if (ui.loaded && deletingId != null && deleting == null) deletingId = null }
    fun openEditor(entry: LedgerEntry?) {
        ui.clearMessage()
        creating = entry == null
        kindDraft = entry?.kind ?: "expense"
        amountDraft = entry?.let { LedgerCodec.formatAmount(it.amountCents) } ?: ""
        categoryDraft = entry?.category ?: "餐饮"
        noteDraft = entry?.note ?: ""
        dateDraft = (entry?.date ?: if (month != null && month != YearMonth.now()) month.atDay(1) else LocalDate.now()).toString()
        editingId = entry?.id ?: UUID.randomUUID().toString()
    }

    LazyColumn(Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("每笔收支，有迹可查", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("记录人民币收入和支出，按月查看结余与分类汇总。",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (ui.loaded && summary != null) {
                        Text("$month · 全月收支", style = MaterialTheme.typography.labelLarge)
                        Text("收入 ¥${LedgerCodec.formatAmount(summary.incomeCents)}", style = MaterialTheme.typography.titleMedium)
                        Text("支出 ¥${LedgerCodec.formatAmount(summary.expenseCents)}", style = MaterialTheme.typography.titleMedium)
                        Text("结余 ¥${LedgerCodec.formatAmount(summary.balanceCents)}", style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        item { SnapshotStatus(ui, "记账") }
        item {
            ToolTextInput(monthInput, { monthInput = it }, "查看月份 · YYYY-MM", 7, !ui.locked, ui::reportError,
                error = monthParsed.exceptionOrNull()?.message)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !ui.locked && month != null && month > YearMonth.of(1900, 1),
                    onClick = { monthInput = month!!.minusMonths(1).toString() }) { Text("上月") }
                TextButton(enabled = !ui.locked, onClick = { monthInput = YearMonth.now().toString() }) { Text("本月") }
                TextButton(enabled = !ui.locked && month != null && month < YearMonth.of(9999, 12),
                    onClick = { monthInput = month!!.plusMonths(1).toString() }) { Text("下月") }
            }
            Button(modifier = Modifier.fillMaxWidth(), enabled = !ui.locked && ui.state.entries.size < LedgerCodec.MAX_ENTRIES,
                onClick = { openEditor(null) }) { Text("记一笔") }
        }
        if (ui.loaded && month != null) {
            item {
                Text("分类汇总", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = categoryKind == "expense", onClick = { categoryKind = "expense" }, label = { Text("支出分类") })
                    FilterChip(selected = categoryKind == "income", onClick = { categoryKind = "income" }, label = { Text("收入分类") })
                }
                if (categories.isEmpty()) Text("这个月还没有${if (categoryKind == "expense") "支出" else "收入"}记录。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(categories.take(5), key = { "category_${categoryKind}_${it.category}" }) { total ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(total.category, style = MaterialTheme.typography.titleMedium)
                        Text("¥${LedgerCodec.formatAmount(total.amountCents)}", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (categories.size > 5) item { Text("按金额显示前 5 类，共 ${categories.size} 类。", style = MaterialTheme.typography.bodySmall) }
        }
        item {
            Text("收支记录（${visible.size}）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            ToolTextInput(query, { query = it }, "搜索分类或备注", 80, !ui.locked, ui::reportError)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                linkedMapOf("all" to "全部", "expense" to "支出", "income" to "收入").forEach { (key, label) ->
                    FilterChip(selected = kindFilter == key, enabled = !ui.locked, onClick = { kindFilter = key }, label = { Text(label) })
                }
            }
        }
        if (ui.loaded && visible.isEmpty()) item {
            Text(if (month == null) "请先输入有效月份。" else "没有符合条件的收支记录。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ui.loaded) items(visible, key = LedgerEntry::id) { entry ->
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.category, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("${if (entry.kind == "income") "+" else "−"} ¥${LedgerCodec.formatAmount(entry.amountCents)}",
                        style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                    Text("${entry.date} · ${if (entry.kind == "income") "收入" else "支出"}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (entry.note.isNotEmpty()) Text(entry.note, style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = !ui.locked, onClick = { openEditor(entry) }) { Text("编辑") }
                        TextButton(enabled = !ui.locked, onClick = { deletingId = entry.id }) { Text("删除记录…") }
                    }
                }
            }
        }
        item { Text("金额精确到分；最多 ${LedgerCodec.MAX_ENTRIES} 笔、全部数据最多 2 MiB。记录只保存在本机，卸载会清除；当前未提供备份、多币种、账户或转账功能。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

    if (editingId != null) {
        val draft = runCatching {
            LedgerCodec.validateEntry(LedgerEntry(id = editingId!!, kind = kindDraft,
                amountCents = LedgerCodec.parseAmount(amountDraft), category = LedgerCodec.normalizeCategory(categoryDraft),
                note = LedgerCodec.normalizeNote(noteDraft), date = LedgerCodec.parseDate(dateDraft)))
        }
        val suggestions = if (kindDraft == "income") listOf("工资", "奖金", "兼职", "其他") else listOf("餐饮", "交通", "购物", "居住", "其他")
        AlertDialog(onDismissRequest = { if (!ui.busy) editingId = null }, title = { Text(if (creating) "记一笔" else "编辑收支") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = kindDraft == "expense", enabled = !ui.locked, onClick = {
                                if (kindDraft != "expense") { kindDraft = "expense"; categoryDraft = "餐饮" }
                            }, label = { Text("支出") })
                            FilterChip(selected = kindDraft == "income", enabled = !ui.locked, onClick = {
                                if (kindDraft != "income") { kindDraft = "income"; categoryDraft = "工资" }
                            }, label = { Text("收入") })
                        }
                    }
                    item { ToolTextInput(amountDraft, { amountDraft = it }, "金额（元）· 最多两位小数", 12, !ui.locked, ui::reportError) }
                    item { ToolTextInput(dateDraft, { dateDraft = it }, "日期 · YYYY-MM-DD", 10, !ui.locked, ui::reportError) }
                    item { ToolTextInput(categoryDraft, { categoryDraft = it }, "分类", LedgerCodec.MAX_CATEGORY_CHARS, !ui.locked, ui::reportError) }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            suggestions.forEach { suggestion ->
                                FilterChip(selected = categoryDraft == suggestion, enabled = !ui.locked,
                                    onClick = { categoryDraft = suggestion }, label = { Text(suggestion) })
                            }
                        }
                    }
                    item { ToolTextInput(noteDraft, { noteDraft = it }, "备注（可选）", LedgerCodec.MAX_NOTE_CHARS, !ui.locked, ui::reportError) }
                    draft.exceptionOrNull()?.message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                    if (ui.messageIsError) ui.message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                }
            },
            confirmButton = {
                TextButton(enabled = !ui.locked && draft.isSuccess, onClick = {
                    val entry = draft.getOrThrow()
                    keyboard?.hide()
                    ui.runAction({ store.save(entry) }, "收支记录已保存") {
                        if (editingId == entry.id) editingId = null
                        monthInput = YearMonth.from(entry.date).toString(); kindFilter = "all"; query = ""
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(enabled = !ui.busy, onClick = { editingId = null }) { Text("取消") } }
        )
    }
    if (deletingId != null) AlertDialog(onDismissRequest = { if (!ui.busy) deletingId = null }, title = { Text("删除这笔记录？") },
        text = { Text(deleting?.let { "将删除 ${it.date} 的“${it.category}” ¥${LedgerCodec.formatAmount(it.amountCents)}，无法撤销。" }
            ?: "请等待读取本机记录完成。") },
        confirmButton = {
            TextButton(enabled = !ui.locked && deleting != null, onClick = {
                deleting?.let { entry -> ui.runAction({ store.delete(entry.id) }, "收支记录已删除") { deletingId = null } }
            }) { Text("删除记录") }
        },
        dismissButton = { TextButton(enabled = !ui.busy, onClick = { deletingId = null }) { Text("取消") } }
    )
}
