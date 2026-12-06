package app.xingchen.toolbox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

private fun elapsedLabel(milliseconds: Long): String {
    val safe = milliseconds.coerceAtLeast(0)
    return String.format(Locale.ROOT, "%02d:%02d.%02d", safe / 60000, (safe / 1000) % 60, (safe / 10) % 100)
}

@Composable
internal fun StopwatchContent() {
    val context = LocalContext.current
    var running by rememberSaveable { mutableStateOf(false) }
    var accumulated by rememberSaveable { mutableLongStateOf(0L) }
    var started by rememberSaveable { mutableLongStateOf(0L) }
    var laps by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(running, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (running) { now = SystemClock.elapsedRealtime(); delay(30) }
        }
    }
    val elapsed = accumulated + if (running) (now - started).coerceAtLeast(0) else 0L
    val deltas = laps.mapIndexed { index, total -> total - laps.getOrElse(index - 1) { 0L } }
    val fastest = deltas.filter { it > 0 }.minOrNull()
    val slowest = deltas.maxOrNull()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(8.dp).background(
                            if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .4f),
                            CircleShape))
                        Text(if (running) "计时中" else if (elapsed > 0) "已暂停" else "准备开始",
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    BasicText(elapsedLabel(elapsed), modifier = Modifier.fillMaxWidth(), maxLines = 1,
                        autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 60.sp, stepSize = 1.sp),
                        style = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurface))
                    Text(if (laps.isEmpty()) "分圈记录单圈与累计用时" else "已记录 ${laps.size} 圈 · 最快 ${elapsedLabel(fastest ?: 0)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center)
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp), onClick = {
                    val instant = SystemClock.elapsedRealtime()
                    if (running) accumulated += (instant - started).coerceAtLeast(0)
                    else { started = instant; now = instant }
                    running = !running
                }) { Text(if (running) "暂停" else if (elapsed > 0) "继续" else "开始", style = MaterialTheme.typography.titleMedium) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(modifier = Modifier.weight(1f).heightIn(min = 48.dp), enabled = running && laps.size < 200,
                        onClick = { laps = laps + (accumulated + (SystemClock.elapsedRealtime() - started).coerceAtLeast(0)) }) { Text("分圈") }
                    OutlinedButton(modifier = Modifier.weight(1f).heightIn(min = 48.dp), enabled = !running && elapsed > 0,
                        onClick = { accumulated = 0; started = 0; laps = emptyList() }) { Text("重置") }
                }
            }
        }
        if (laps.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("分圈明细", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("${laps.size} / 200", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = {
                    val text = laps.mapIndexed { i, t -> "第 ${i + 1} 圈 ${elapsedLabel(t - laps.getOrElse(i - 1) { 0L })} · 累计 ${elapsedLabel(t)}" }.joinToString("\n")
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("圈速", text))
                }) { Text("复制") }
            }
        }
        itemsIndexed(laps.asReversed()) { reverse, total ->
            val index = laps.lastIndex - reverse
            val delta = total - laps.getOrElse(index - 1) { 0L }
            val highlight = deltas.size > 1 && delta == fastest
            GlassCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape, color = if (highlight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                        Text("${index + 1}", Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(elapsedLabel(delta), style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                        if (highlight) Text("本组最快", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        else if (deltas.size > 1 && delta == slowest) Text("本组最慢", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("累计 ${elapsedLabel(total)}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Text("切到后台后按时钟差继续计时，不占用后台服务。计时由系统恢复状态保留，设备重启或移除任务后不保留。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ScoreboardContent() {
    var left by rememberSaveable { mutableStateOf("甲队") }
    var right by rememberSaveable { mutableStateOf("乙队") }
    var history by rememberSaveable { mutableStateOf(listOf(0, 0)) }
    val a = history[history.size - 2]
    val b = history.last()
    var newGame by remember { mutableStateOf(false) }
    var editingNames by rememberSaveable { mutableStateOf(false) }
    fun score(first: Int, second: Int) { history = (history + listOf(first, second)).takeLast(402) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (a == b) "比分持平" else if (a > b) "$left 领先 ${a - b} 分" else "$right 领先 ${b - a} 分",
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("手动计分 0–999 分 · 可撤销最近 200 步", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stack = maxWidth < 340.dp || LocalDensity.current.fontScale > 1.25f
                if (stack) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ScoreColumn(left, a, true, Modifier.fillMaxWidth(), onDelta = { score((a + it).coerceIn(0, 999), b) })
                    ScoreColumn(right, b, false, Modifier.fillMaxWidth(), onDelta = { score(a, (b + it).coerceIn(0, 999)) })
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ScoreColumn(left, a, true, Modifier.weight(1f), onDelta = { score((a + it).coerceIn(0, 999), b) })
                    ScoreColumn(right, b, false, Modifier.weight(1f), onDelta = { score(a, (b + it).coerceIn(0, 999)) })
                }
            }
        }
        item {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(enabled = history.size > 2, onClick = { history = history.dropLast(2) }) { Text("撤销") }
                OutlinedButton(onClick = {
                    val old = left; left = right; right = old
                    history = history.chunked(2).flatMap { listOf(it[1], it[0]) }
                }) { Text("交换双方") }
                OutlinedButton(onClick = { newGame = true }) { Text("新一局") }
            }
        }
        item {
            TextButton(onClick = { editingNames = !editingNames }) { Text(if (editingNames) "收起名称设置" else "修改双方名称") }
            if (editingNames) {
                OutlinedTextField(left, { left = it.take(30) }, label = { Text("左方名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(right, { right = it.take(30) }, label = { Text("右方名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
        }
        item {
            Text("通用手动计分，不自动判定特定球类胜负；新一局会清空本局撤销记录。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (newGame) AlertDialog(onDismissRequest = { newGame = false }, title = { Text("开始新一局") },
        text = { Text("比分将归零，本局撤销记录清空。") },
        confirmButton = { TextButton(onClick = { history = listOf(0, 0); newGame = false }) { Text("开始") } },
        dismissButton = { TextButton(onClick = { newGame = false }) { Text("取消") } })
}

@Composable
private fun ScoreColumn(
    name: String,
    value: Int,
    isLeft: Boolean,
    modifier: Modifier,
    onDelta: (Int) -> Unit
) {
    GlassCard(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, textAlign = TextAlign.Center)
            BasicText(value.toString(), modifier = Modifier.fillMaxWidth(), maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 52.sp, stepSize = 1.sp),
                style = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
                    color = if (isLeft) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary))
            FilledTonalButton(modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = value < 999,
                onClick = { onDelta(1) }) { Text("+1", style = MaterialTheme.typography.titleLarge) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2, 3).forEach { step ->
                    OutlinedButton(modifier = Modifier.weight(1f), enabled = value + step <= 999,
                        onClick = { onDelta(step) }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) { Text("+$step") }
                }
            }
            TextButton(modifier = Modifier.fillMaxWidth(), enabled = value > 0, onClick = { onDelta(-1) }) { Text("减 1 分") }
        }
    }
}
