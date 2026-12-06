package app.xingchen.toolbox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.unit.dp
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(elapsedLabel(elapsed), style = MaterialTheme.typography.displayMedium)
                    Text("单调时钟计时 · 暂停后可继续", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(modifier = Modifier.weight(1f), onClick = {
                    val instant = SystemClock.elapsedRealtime()
                    if (running) accumulated += (instant - started).coerceAtLeast(0)
                    else { started = instant; now = instant }
                    running = !running
                }) { Text(if (running) "暂停" else if (elapsed > 0) "继续" else "开始") }
                OutlinedButton(enabled = running && laps.size < 200, onClick = { laps = laps + (accumulated + (SystemClock.elapsedRealtime() - started).coerceAtLeast(0)) }) { Text("分圈") }
                TextButton(enabled = !running, onClick = { accumulated = 0; laps = emptyList() }) { Text("重置") }
            }
        }
        if (laps.isNotEmpty()) item {
            TextButton(onClick = {
                val text = laps.mapIndexed { i, t -> "第 ${i + 1} 圈 ${elapsedLabel(t - laps.getOrElse(i - 1) { 0L })} · 累计 ${elapsedLabel(t)}" }.joinToString("\n")
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("圈速", text))
            }) { Text("复制全部圈速") }
        }
        itemsIndexed(laps.asReversed()) { reverse, total ->
            val index = laps.lastIndex - reverse
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("第 ${index + 1} 圈")
                Text(elapsedLabel(total - laps.getOrElse(index - 1) { 0L }))
                Text(elapsedLabel(total), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { Text("切到后台后按时钟差继续计时；不占用后台服务。本次计时由系统恢复状态保留，设备重启或移除任务后不保留。", style = MaterialTheme.typography.bodySmall) }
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
    fun score(first: Int, second: Int) { history = (history + listOf(first, second)).takeLast(402) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            OutlinedTextField(left, { left = it.take(30) }, label = { Text("左方名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(right, { right = it.take(30) }, label = { Text("右方名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(Triple(left, a, true), Triple(right, b, false)).forEach { (name, value, isLeft) ->
                    GlassCard(Modifier.weight(1f)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Text(value.toString(), style = MaterialTheme.typography.displayMedium)
                            Button(enabled = value < 999, onClick = { if (isLeft) score(a + 1, b) else score(a, b + 1) }) { Text("+1") }
                            OutlinedButton(enabled = value > 0, onClick = { if (isLeft) score(a - 1, b) else score(a, b - 1) }) { Text("−1") }
                        }
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(enabled = history.size > 2, onClick = { history = history.dropLast(2) }) { Text("撤销上一笔") }
                OutlinedButton(onClick = { val old = left; left = right; right = old; history = history.chunked(2).flatMap { listOf(it[1], it[0]) } }) { Text("交换双方") }
                TextButton(onClick = { newGame = true }) { Text("新一局") }
            }
            Text("通用手动计分，0–999 分；保留最近 200 步撤销，不自动判定特定球类胜负。", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (newGame) AlertDialog(onDismissRequest = { newGame = false }, title = { Text("开始新一局") }, text = { Text("比分将归零，本局撤销记录清空。") }, confirmButton = { TextButton(onClick = { history = listOf(0, 0); newGame = false }) { Text("开始") } }, dismissButton = { TextButton(onClick = { newGame = false }) { Text("取消") } })
}
