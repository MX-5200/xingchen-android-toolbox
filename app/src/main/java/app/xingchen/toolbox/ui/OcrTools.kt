package app.xingchen.toolbox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.OcrEngine
import app.xingchen.toolbox.features.OcrLanguage
import app.xingchen.toolbox.features.OcrLogic
import app.xingchen.toolbox.features.OcrResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/** Offline image text recognition with explicit image selection and editable output. */
@Composable
internal fun OcrContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val task = rememberUtilityTask()
    var uri by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var fileName by rememberSaveable { mutableStateOf("") }
    var languageName by rememberSaveable { mutableStateOf(OcrLanguage.CHINESE.name) }
    var result by remember { mutableStateOf<OcrResult?>(null) }
    var editedText by rememberSaveable { mutableStateOf("") }
    var pendingExportText by remember { mutableStateOf<String?>(null) }
    val language = runCatching { OcrLanguage.valueOf(languageName) }.getOrDefault(OcrLanguage.CHINESE)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected == null || task.busy) return@rememberLauncherForActivityResult
        retainUtilityReadPermission(context, selected)
        uri = selected
        result = null
        editedText = ""
        task.clearMessage()
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { destination ->
        val text = pendingExportText
        pendingExportText = null
        task.choosingDestination = false
        if (destination == null || text == null) {
            if (text != null) task.success("已取消导出，识别结果仍保留在本页")
            return@rememberLauncherForActivityResult
        }
        task.start("正在导出识别文字") {
            OcrEngine.exportText(context, destination, text)
            task.success("文字已导出为 UTF-8 TXT")
        }
    }

    LaunchedEffect(uri) {
        fileName = uri?.let { withContext(Dispatchers.IO) { NativeFiles.name(context, it) } }.orEmpty()
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ToolHero(
                "图片文字识别",
                "从图片中提取可编辑文字，支持中文与英文 / 拉丁字符。文字识别在本机执行，不上传所选图片。",
                Icons.Outlined.ImageSearch,
                "选择图片 → 识别 → 编辑 / 导出"
            )
        }
        item {
            UtilityStep("01", "选择图片", Icons.Outlined.FolderOpen) {
                if (uri == null) {
                    UtilityEmpty("还没有选择图片", "支持系统文件选择器中的 JPG、PNG、WebP 等常见图片。单个文件最多 64 MiB，识别会限制解码像素预算。")
                } else {
                    Text(fileName.ifBlank { "所选图片" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("图片只读，识别过程会在应用缓存中暂存副本，完成后自动清理。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(
                    enabled = !task.busy,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { picker.launch(arrayOf("image/*")) }
                ) {
                    Icon(Icons.Outlined.FolderOpen, null)
                    Spacer(Modifier.size(8.dp))
                    Text(if (uri == null) "选择一张图片" else "更换图片")
                }
            }
        }
        item {
            UtilityStep("02", "选择识别语言", Icons.Outlined.ImageSearch) {
                Text("语言会影响模型对字符和版式的判断；不确定时可分别尝试两种语言。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OcrLanguage.entries.forEach { option ->
                        FilterChip(
                            selected = language == option,
                            enabled = !task.busy,
                            onClick = { languageName = option.name; result = null },
                            label = { Text(option.label) }
                        )
                    }
                }
                Button(
                    enabled = uri != null && !task.busy,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val source = uri ?: return@Button
                        task.start("正在识别图片文字") {
                            val recognized = OcrEngine.recognize(context, source, language)
                            result = recognized
                            editedText = recognized.text
                            if (recognized.text.isBlank()) {
                                task.success("未识别到文字，请换一张更清晰的图片或尝试另一种语言")
                            } else if (recognized.truncated) {
                                task.success("识别完成；结果已限制为 ${OcrLogic.MAX_OUTPUT_CHARS} 个字符，可先编辑再导出")
                            } else {
                                task.success("识别完成，可编辑、复制或导出文字")
                            }
                        }
                    }
                ) {
                    Icon(Icons.Outlined.ImageSearch, null)
                    Spacer(Modifier.size(8.dp))
                    Text("开始识别")
                }
            }
        }
        item { UtilityTaskStatus(task) }
        result?.let { recognized ->
            item {
                UtilityStep("03", "编辑识别结果", Icons.Outlined.ContentCopy) {
                    Text(
                        "${recognized.width} × ${recognized.height} · ${recognized.blocks} 个文本块 · ${recognized.lines} 行 · ${recognized.language.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (editedText.isBlank()) {
                        Text("没有识别到文字。你仍可以重新选择图片或切换语言后再试。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedTextField(
                        value = editedText,
                        onValueChange = { editedText = it.take(OcrLogic.MAX_OUTPUT_CHARS) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !task.busy,
                        minLines = 8,
                        maxLines = 18,
                        label = { Text("识别文字") },
                        placeholder = { Text("识别结果会显示在这里，可直接修改") },
                        supportingText = { Text("${editedText.length} / ${OcrLogic.MAX_OUTPUT_CHARS} 字符") }
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(enabled = editedText.isNotEmpty() && !task.busy, onClick = {
                            copyOcrText(context, editedText)
                            task.success("识别文字已复制")
                        }) {
                            Icon(Icons.Outlined.ContentCopy, null)
                            Spacer(Modifier.size(6.dp))
                            Text("复制")
                        }
                        OutlinedButton(enabled = !task.busy, onClick = {
                            val text = editedText
                            pendingExportText = text
                            task.choosingDestination = true
                            try { exporter.launch("星辰-OCR.txt") }
                            catch (failure: Exception) {
                                pendingExportText = null
                                task.choosingDestination = false
                                task.failure(failure.message ?: "无法打开系统保存界面")
                            }
                        }) {
                            Icon(Icons.Outlined.SaveAlt, null)
                            Spacer(Modifier.size(6.dp))
                            Text("导出 TXT")
                        }
                        OutlinedButton(enabled = editedText.isNotEmpty() && !task.busy, onClick = {
                            task.start("正在准备分享文字") {
                                val output = NativeFiles.text(context, "星辰-OCR.txt", "text/plain", editedText)
                                NativeFiles.share(context, output)
                                task.success("已打开分享面板")
                            }
                        }) {
                            Icon(Icons.Outlined.Share, null)
                            Spacer(Modifier.size(6.dp))
                            Text("分享")
                        }
                        TextButton(enabled = !task.busy, onClick = {
                            result = null
                            editedText = ""
                            task.clearMessage()
                        }) {
                            Icon(Icons.Outlined.Refresh, null)
                            Spacer(Modifier.size(6.dp))
                            Text("清除结果")
                        }
                    }
                    Text("分享和导出的是当前编辑后的文字，不会自动修改原图片。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            ToolNotice("识别失败时请检查图片是否损坏、文字是否清晰或切换语言。取消不会中断底层识别任务，但任务完成后会自动释放图片和识别器资源。")
        }
    }
}

private fun copyOcrText(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
        ?.setPrimaryClip(ClipData.newPlainText("星辰 OCR 文字", text))
}
