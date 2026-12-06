package app.xingchen.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.DrawLotsCodec
import app.xingchen.toolbox.features.DrawLotsRecord
import app.xingchen.toolbox.features.DrawLotsState
import app.xingchen.toolbox.features.DrawLotsStore
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DrawLotsContent() {
    val context = LocalContext.current
    val store = remember { DrawLotsStore.get(context) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    var state by remember { mutableStateOf(DrawLotsState()) }
    var draft by rememberSaveable { mutableStateOf("") }
    var draftInitialized by rememberSaveable { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    val parsed = remember(draft) { runCatching { DrawLotsCodec.parseCandidates(draft) } }
    val candidates = parsed.getOrNull()
    val candidateError = parsed.exceptionOrNull()?.message
    val locked = loading || busy || !loaded

    suspend fun load() {
        try {
            val saved = store.load()
            state = saved
            if (!draftInitialized) {
                draft = saved.candidates.joinToString("\n")
                draftInitialized = true
            }
            loaded = true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            loaded = false
            message = error.message ?: "读取抽签数据失败"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(store) { store.changes.collect { load() } }

    fun runAction(
        action: suspend () -> DrawLotsState,
        successMessage: String,
        updateDraft: Boolean = false,
        revealResult: Boolean = false,
        requiresLoaded: Boolean = true
    ) {
        if (busy || loading || (requiresLoaded && !loaded)) return
        busy = true
        message = null
        keyboard?.hide()
        scope.launch {
            try {
                val updated = action()
                draftInitialized = true
                if (updateDraft) draft = updated.candidates.joinToString("\n")
                message = successMessage
                if (revealResult) listState.animateScrollToItem(1)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = error.message ?: "操作失败，请重试"
            } finally {
                busy = false
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("抽签", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("每行一个候选项，抽签时同时保存名单和结果。每次独立抽取，可以重复抽中。",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // This item always stays at index 1 so a completed draw can reveal its result.
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(18.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("最近结果", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(when {
                        loading -> "读取中…"
                        !loaded -> "未能读取本机记录"
                        else -> state.history.firstOrNull()?.candidate ?: "尚未抽取"
                    }, Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    if (loaded) state.history.firstOrNull()?.let {
                        Text(formatDrawTime(it), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (loading || busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        message?.let { item { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.primary) } }
        if (!loaded && !loading) item {
            Column {
                TextButton(enabled = !busy, onClick = { loading = true; message = null; scope.launch { load() } }) {
                    Text("重试读取本机记录")
                }
                TextButton(enabled = !busy, onClick = { confirmReset = true }) { Text("重置本机抽签记录…") }
            }
        }
        item {
            Text("候选名单", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    if (it.length <= DrawLotsCodec.MAX_INPUT_CHARS) draft = it
                    else message = "输入超过 ${DrawLotsCodec.MAX_INPUT_CHARS} 个字符，本次修改未采用"
                },
                modifier = Modifier.fillMaxWidth(), enabled = !locked, minLines = 5, maxLines = 10,
                isError = candidateError != null, label = { Text("每行一个候选项") },
                supportingText = { Text(candidateError ?: "${candidates?.size ?: 0} / ${DrawLotsCodec.MAX_CANDIDATES} 项 · 忽略空行") }
            )
            Text("每项最多 ${DrawLotsCodec.MAX_CANDIDATE_CHARS} 个字符，不接受同名项（忽略大小写）。至少 2 项才能抽签。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Button(modifier = Modifier.fillMaxWidth(),
                enabled = !locked && candidateError == null && (candidates?.size ?: 0) >= 2,
                onClick = {
                    val input = draft
                    runAction({ store.draw(input) }, "本次结果与名单已保存", updateDraft = true, revealResult = true)
                }) { Text("开始抽签") }
            OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !locked && candidateError == null,
                onClick = {
                    val input = draft
                    runAction({ store.saveCandidates(input) }, "名单已保存", updateDraft = true)
                }) { Text("保存名单") }
        }
        if (loaded) {
            item {
                Column {
                    Text("抽取历史（${state.history.size}）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    TextButton(enabled = !locked && state.history.isNotEmpty(), onClick = { confirmClear = true }) { Text("清空历史…") }
                }
            }
            if (state.history.isEmpty()) {
                item { Text("抽取结果会保存在这里，最多保留 ${DrawLotsCodec.MAX_HISTORY} 条。", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                items(state.history, key = DrawLotsRecord::id) { record ->
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(record.candidate, style = MaterialTheme.typography.titleMedium)
                            Text(formatDrawTime(record), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item { Text("数据仅在本机保存，卸载会清除。本工具暂不提供备份导出。", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { if (!busy) confirmClear = false },
        title = { Text("清空抽取历史？") },
        text = { Text(if (loaded) "将删除 ${state.history.size} 条抽取记录，候选名单和当前草稿会保留。" else "正在重新读取记录，请稍候。") },
        confirmButton = {
            TextButton(enabled = !locked, onClick = {
                confirmClear = false
                runAction({ store.clearHistory() }, "抽取历史已清空")
            }) { Text("清空历史") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { confirmClear = false }) { Text("取消") } }
    )
    if (confirmReset) AlertDialog(
        onDismissRequest = { if (!busy) confirmReset = false },
        title = { Text("重置本机抽签记录？") },
        text = { Text("将删除本工具已保存的候选名单和全部历史，无法撤销。当前编辑草稿会保留，可在重置后重新保存。") },
        confirmButton = {
            TextButton(enabled = !busy && !loading && !loaded, onClick = {
                confirmReset = false
                runAction({ store.reset() }, "本机抽签记录已重置", requiresLoaded = false)
            }) { Text("重置记录") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { confirmReset = false }) { Text("取消") } }
    )
}

private fun formatDrawTime(record: DrawLotsRecord): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(record.drawnAtMillis))
