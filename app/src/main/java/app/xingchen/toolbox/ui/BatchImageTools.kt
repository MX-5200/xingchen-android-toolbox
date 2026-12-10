@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.BatchImageEngine
import app.xingchen.toolbox.features.BatchImageFormat
import app.xingchen.toolbox.features.BatchImageReport
import app.xingchen.toolbox.features.BatchImageRequest
import app.xingchen.toolbox.features.BatchImageItemResult
import app.xingchen.toolbox.features.MediaOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

/** Batch image conversion keeps one decoded bitmap at a time and never changes source files. */
@Composable
internal fun BatchImageContent() {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val task = rememberUtilityTask()
    var uris by rememberSaveable(stateSaver = SelectedUrisSaver) { mutableStateOf(emptyList<Uri>()) }
    var names by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var formatName by rememberSaveable { mutableStateOf(BatchImageFormat.JPEG.name) }
    var quality by rememberSaveable { mutableFloatStateOf(84f) }
    var maxEdge by rememberSaveable { mutableStateOf(2560) }
    var targetText by rememberSaveable { mutableStateOf("") }
    var makeZip by rememberSaveable { mutableStateOf(true) }
    var report by remember { mutableStateOf<BatchImageReport?>(null) }
    var saving by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    val format = BatchImageFormat.entries.firstOrNull { it.name == formatName } ?: BatchImageFormat.JPEG

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selected ->
        if (selected.isNotEmpty() && !task.busy) {
            val limited = selected.take(BatchImageEngineLimit.MAX_IMAGES)
            limited.forEach { retainUtilityReadPermission(context, it) }
            uris = limited
            report = null
            scope.launch {
                names = limited.map { NativeFiles.name(context, it) }
                task.success(if (selected.size > limited.size) "已选择前 ${limited.size} 张；每批最多 ${BatchImageEngineLimit.MAX_IMAGES} 张" else "已选择 ${limited.size} 张图片")
            }
        }
    }
    fun completeSave(destination: Uri?) {
        val pending = saving
        saving = null
        task.choosingDestination = false
        if (destination != null && pending != null) task.start("正在保存图片结果", bytesProgress = true) {
            NativeFiles.save(context, pending, destination)
            task.success("已保存到所选位置")
        } else if (pending != null) task.success("已取消另存，结果仍保留在本页")
    }
    val saverJpeg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg"), ::completeSave)
    val saverPng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png"), ::completeSave)
    val saverWebp = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/webp"), ::completeSave)
    val saverZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip"), ::completeSave)

    val request = remember(format, quality, maxEdge, targetText, makeZip) {
        BatchImageRequest(format, quality.toInt(), maxEdge, targetText.trim().toIntOrNull(), makeZip)
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            ToolHero("批量图片压缩", "一次处理多张图片，按目标体积做有限次质量/尺寸尝试；逐项报告真实输入输出字节，不修改原图。", Icons.Outlined.Compress,
                "最多 30 张 · JPEG / PNG / WebP · 可打包 ZIP")
        }
        item {
            UtilityStep("01", "选择图片", Icons.Outlined.FolderOpen) {
                Button(enabled = !task.busy, onClick = { picker.launch(arrayOf("image/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (uris.isEmpty()) "选择最多 30 张图片" else "重新选择（${uris.size} 张）")
                }
                if (names.isNotEmpty()) Text(names.joinToString("、").take(500), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("总读取上限 240 MiB；系统提供器拒绝、损坏或超过限制的项目会单独报告。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            UtilityStep("02", "输出参数", Icons.Outlined.Compress) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BatchImageFormat.entries.forEach { candidate ->
                        FilterChip(selected = candidate == format, enabled = !task.busy,
                            onClick = { formatName = candidate.name; report = null }, label = { Text(candidate.label) })
                    }
                }
                if (format.lossy) {
                    Text("质量：${quality.toInt()}%", style = MaterialTheme.typography.labelLarge)
                    Slider(quality, { quality = it; report = null }, enabled = !task.busy, valueRange = 20f..100f)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(1280, 1920, 2560, 4096).forEach { edge ->
                        FilterChip(selected = maxEdge == edge, enabled = !task.busy,
                            onClick = { maxEdge = edge; report = null }, label = { Text("${edge}px") })
                    }
                }
                OutlinedTextField(targetText, { targetText = it.filter(Char::isDigit).take(5); report = null },
                    modifier = Modifier.fillMaxWidth(), enabled = !task.busy, singleLine = true,
                    label = { Text("每张目标体积（KiB，可选）") }, placeholder = { Text("16–10240；仅有限次尝试") })
                FilterChip(selected = makeZip, enabled = !task.busy, onClick = { makeZip = !makeZip }, label = { Text("生成全部成功结果 ZIP") })
            }
        }
        item {
            Button(enabled = uris.isNotEmpty() && !task.busy, onClick = {
                val selectedUris = uris.toList(); val selectedNames = names.toList()
                task.start("正在逐张处理图片", countProgress = true) {
                    report = BatchImageEngine.process(context, selectedUris, selectedNames, request) { progress -> task.progress.value = progress }
                    val current = report
                    if (current?.cancelled == true) task.failure("已取消；未交付的本次缓存结果已清理")
                    else task.success("完成 ${current?.succeeded ?: 0} 项，失败 ${current?.failed ?: 0} 项")
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("开始批量处理") }
        }
        item { UtilityTaskStatus(task) }
        report?.let { current ->
            val saveOutput: (MediaOutput) -> Unit = { output ->
                saving = output
                task.choosingDestination = true
                runCatching { when (output.mime) { "image/jpeg" -> saverJpeg.launch(output.displayName); "image/png" -> saverPng.launch(output.displayName); "image/webp" -> saverWebp.launch(output.displayName); else -> saverZip.launch(output.displayName) } }.onFailure {
                    saving = null
                    task.choosingDestination = false
                    task.failure(it.message ?: "无法打开另存位置")
                }
            }
            item { ToolNotice("成功 ${current.succeeded} 项 · 失败 ${current.failed} 项${current.zipError?.let { " · ZIP：$it" } ?: ""}", error = current.zipError != null) }
            current.zip?.let { zip -> item { BatchImageOutputCard(zip, task, context, "全部成功结果 ZIP", saveOutput) } }
            items(current.items, key = { it.index }) { result -> BatchImageItemCard(result, task, context, saveOutput) }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

private object BatchImageEngineLimit { const val MAX_IMAGES = 30 }

@Composable
private fun BatchImageReportCard(report: BatchImageReport, task: UtilityTask, context: android.content.Context, onSave: (MediaOutput) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolNotice("成功 ${report.succeeded} 项 · 失败 ${report.failed} 项${if (report.cancelled) " · 已取消" else ""}")
        report.zip?.let { zip ->
            BatchImageOutputCard(zip, task, context, "全部成功结果 ZIP", onSave)
        }
        report.items.forEach { item -> BatchImageItemCard(item, task, context, onSave) }
    }
}

@Composable
private fun BatchImageItemCard(item: BatchImageItemResult, task: UtilityTask, context: android.content.Context, onSave: (MediaOutput) -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.outputName, style = MaterialTheme.typography.titleSmall)
            Text(item.inputName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            item.output?.let { output ->
                Text(item.note, style = MaterialTheme.typography.bodySmall)
                BatchImagePreview(output.file.absolutePath)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !task.busy, onClick = { onSave(output) }) { Icon(Icons.Outlined.SaveAlt, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("另存") }
                    OutlinedButton(enabled = !task.busy, onClick = { runCatching { NativeFiles.share(context, output) }.onFailure { task.failure(it.message ?: "分享失败") } }) {
                        Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("分享")
                    }
                }
            } ?: Text("失败：${item.error ?: "未生成结果"}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun BatchImageOutputCard(output: MediaOutput, task: UtilityTask, context: android.content.Context, title: String, onSave: (MediaOutput) -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text("${output.displayName} · ${utilityBytes(output.file.length())}", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !task.busy, onClick = { onSave(output) }) { Text("另存 ZIP") }
                OutlinedButton(enabled = !task.busy, onClick = { runCatching { NativeFiles.share(context, output) }.onFailure { task.failure(it.message ?: "分享失败") } }) { Text("分享") }
            }
        }
    }
}

@Composable
private fun BatchImagePreview(path: String) {
    val bitmap by androidx.compose.runtime.produceState<Bitmap?>(null, path) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 768 || bounds.outHeight / sample > 768) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
    DisposableEffect(bitmap) { onDispose { bitmap?.takeUnless { it.isRecycled }?.recycle() } }
    bitmap?.let { Image(it.asImageBitmap(), "批量图片结果预览", Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp), contentScale = ContentScale.Fit) }
}
