package app.xingchen.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.TransactionalStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Keeps database refreshes separate from restorable editor drafts. */
internal class SnapshotUiState<T>(
    private val store: TransactionalStateStore<T>,
    initial: T,
    private val scope: CoroutineScope
) {
    var state by mutableStateOf(initial)
        private set
    var loaded by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var messageIsError by mutableStateOf(false)
        private set
    val locked get() = loading || busy || !loaded
    private val loadMutex = Mutex()

    suspend fun reload() = loadMutex.withLock {
        loading = true
        try {
            state = store.load()
            if (!loaded && messageIsError) clearMessage()
            loaded = true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            loaded = false
            reportError(error.message ?: "无法读取本机记录，请重试")
        } finally {
            loading = false
        }
    }

    fun clearMessage() {
        message = null
        messageIsError = false
    }

    fun reportError(text: String) {
        message = text
        messageIsError = true
    }

    fun retry() {
        if (loading || busy) return
        message = null
        scope.launch { reload() }
    }

    fun runAction(
        action: suspend () -> T,
        successMessage: String,
        requiresLoaded: Boolean = true,
        onSuccess: (T) -> Unit = {}
    ) {
        if (busy || loading || (requiresLoaded && !loaded)) return
        busy = true
        message = null
        messageIsError = false
        scope.launch {
            try {
                val saved = action()
                onSuccess(saved)
                message = successMessage
                messageIsError = false
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportError(error.message ?: "操作失败，请保留草稿后重试")
            } finally {
                busy = false
            }
        }
    }

    fun reset() = runAction({ store.reset() }, "本机记录已重置", requiresLoaded = false)
}

@Composable
internal fun <T> rememberSnapshotUiState(store: TransactionalStateStore<T>, initial: T): SnapshotUiState<T> {
    val scope = rememberCoroutineScope()
    val ui = remember(store) { SnapshotUiState(store, initial, scope) }
    LaunchedEffect(store) { store.changes.collect { ui.reload() } }
    return ui
}

@Composable
internal fun <T> SnapshotStatus(ui: SnapshotUiState<T>, toolName: String) {
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui.loaded) { if (ui.loaded) confirmReset = false }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ui.loading || ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        ui.message?.let { text ->
            Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (ui.messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
        if (!ui.loaded && !ui.loading) {
            TextButton(enabled = !ui.busy, onClick = ui::retry) { Text("重试读取本机记录") }
            TextButton(enabled = !ui.busy, onClick = { confirmReset = true }) { Text("重置本机${toolName}记录…") }
        }
    }
    if (confirmReset) AlertDialog(
        onDismissRequest = { if (!ui.busy) confirmReset = false },
        title = { Text("重置本机${toolName}记录？") },
        text = { Text("将删除此工具已保存的全部记录，无法撤销。其他工具的数据和当前编辑草稿会保留。") },
        confirmButton = {
            TextButton(enabled = !ui.busy && !ui.loading && !ui.loaded, onClick = {
                confirmReset = false
                ui.reset()
            }) { Text("重置记录") }
        },
        dismissButton = { TextButton(enabled = !ui.busy, onClick = { confirmReset = false }) { Text("取消") } }
    )
}
