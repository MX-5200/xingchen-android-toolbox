package app.xingchen.toolbox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.CrashReportCodec

@Composable
internal fun CrashReportDialog(
    report: String,
    title: String,
    onConfirm: () -> Boolean = { true },
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val safeReport = remember(report) { runCatching { CrashReportCodec.sanitize(report) }.getOrNull() }
    var actionError by remember(report) { mutableStateOf<String?>(null) }
    fun close() {
        runCatching(onDismiss).onFailure { actionError = "暂时无法关闭报告，请稍后重试。" }
    }
    fun confirm(completedAction: String = "") {
        // Copy/share failure never reaches this point. Failed persistence keeps the report open too.
        if (runCatching(onConfirm).getOrDefault(false)) close()
        else actionError = completedAction + "无法保存确认状态，报告仍已保留，请稍后重试。"
    }
    AlertDialog(
        // Back/outside dismissal postpones confirmation; it must not acknowledge the report.
        onDismissRequest = ::close,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    safeReport?.take(12_000) ?: "报告脱敏暂时失败，已暂停复制与分享；原报告仍已保留。",
                    modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodySmall
                )
                actionError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { confirm() }) { Text("知道了") }
        },
        dismissButton = {
            Row {
                TextButton(enabled = safeReport != null, onClick = {
                    val text = safeReport ?: return@TextButton
                    runCatching {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            ?: error("Clipboard unavailable")
                        clipboard.setPrimaryClip(ClipData.newPlainText("星辰故障报告", text))
                    }.fold(
                        onSuccess = { confirm("报告已复制。") },
                        onFailure = { actionError = "复制失败，报告仍已保留，请稍后重试。" }
                    )
                }) { Text("复制") }
                TextButton(enabled = safeReport != null, onClick = {
                    val text = safeReport ?: return@TextButton
                    runCatching {
                        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "星辰故障报告")
                            .putExtra(Intent.EXTRA_TEXT, text)
                        context.startActivity(Intent.createChooser(intent, "分享故障报告"))
                    }.fold(
                        onSuccess = { confirm("分享面板已打开。") },
                        onFailure = { actionError = "无法打开分享面板，报告仍已保留，请稍后重试。" }
                    )
                }) { Text("分享") }
            }
        }
    )
}
