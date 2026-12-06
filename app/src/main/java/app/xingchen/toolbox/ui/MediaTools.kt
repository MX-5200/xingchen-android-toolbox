package app.xingchen.toolbox.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.MediaEngine
import app.xingchen.toolbox.features.MediaOutput
import app.xingchen.toolbox.tools.ToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import android.graphics.Bitmap
import android.net.Uri
import java.util.Locale

@Composable
internal fun MediaToolContent(tool: ToolSpec) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sources by rememberSaveable(stateSaver = SelectedUrisSaver) { mutableStateOf(emptyList<Uri>()) }
    var names by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var output by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    var saving by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var quality by rememberSaveable { mutableFloatStateOf(85f) }
    var maxEdge by rememberSaveable { mutableIntStateOf(2560) }
    var horizontal by rememberSaveable { mutableStateOf(false) }
    var gap by rememberSaveable { mutableStateOf(false) }
    var watermark by rememberSaveable { mutableStateOf("仅用于办理业务 · 他用无效") }
    val busy = running || saving != null
    val single = tool.id in setOf("image_compress", "image_watermark", "image_split")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selected ->
        if (selected.isNotEmpty()) {
            sources = selected.take(if (single) 1 else if (tool.id == "image_stitch") 8 else 30)
            val selection = sources.toList()
            names = selection.indices.map { "图片 ${it + 1}" }
            scope.launch {
                val resolved = selection.map { NativeFiles.name(context, it) }
                if (sources == selection) names = resolved
            }
            output = null
            message = if (selected.size != sources.size) "本工具最多选择 ${sources.size} 张，已采用前 ${sources.size} 张" else null
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val selectedOutput = saving
        saving = null
        if (uri != null && selectedOutput != null) {
            running = true
            job = scope.launch {
            try { NativeFiles.save(context, selectedOutput, uri); message = "已保存到所选位置" }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "保存失败，请换一个位置" }
            finally { running = false }
            }
        }
    }
    fun invalidate() { output = null; message = null }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ToolHero(tool.title, tool.subtitle, Icons.Outlined.Image, "选择图片  →  调整参数  →  保存结果")
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("01  添加图片", style = MaterialTheme.typography.titleMedium)
                    Text("所有处理在本机完成；原文件保留，输出另存。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(enabled = !busy, onClick = { picker.launch(arrayOf("image/*")) }) {
                        Text(if (sources.isEmpty()) "选择${if (single) "一张图片" else "多张图片"}" else "重新选择（已选 ${sources.size} 张）")
                    }
                }
            }
        }
        itemsIndexed(names) { index, name ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("${index + 1}. $name", modifier = Modifier.weight(1f), maxLines = 2)
                if (!single) {
                    TextButton(enabled = !busy && index > 0, onClick = {
                        val reordered = sources.toMutableList().apply { add(index - 1, removeAt(index)) }
                        val reorderedNames = names.toMutableList().apply { add(index - 1, removeAt(index)) }
                        sources = reordered; names = reorderedNames; invalidate()
                    }) { Text("上移") }
                    TextButton(enabled = !busy, onClick = {
                        sources = sources.filterIndexed { i, _ -> i != index }
                        names = names.filterIndexed { i, _ -> i != index }; invalidate()
                    }) { Text("移除") }
                }
            }
        }
        if (tool.id == "image_compress") item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Text("JPEG 质量：${quality.toInt()}%")
                    Slider(value = quality, onValueChange = { quality = it; invalidate() }, enabled = !busy, valueRange = 20f..100f)
                    Text("最长边")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1280, 1920, 2560).forEach { edge ->
                            FilterChip(selected = maxEdge == edge, enabled = !busy,
                                onClick = { maxEdge = edge; invalidate() }, label = { Text("$edge px") })
                        }
                    }
                    Text("JPEG 不支持透明背景，透明区域将填白；导出不保留原照片元数据。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (tool.id == "image_stitch") item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !horizontal, enabled = !busy, onClick = { horizontal = false; invalidate() }, label = { Text("竖拼") })
                        FilterChip(selected = horizontal, enabled = !busy, onClick = { horizontal = true; invalidate() }, label = { Text("横拼") })
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("图片间留白", Modifier.weight(1f))
                        Switch(checked = gap, enabled = !busy, onCheckedChange = { gap = it; invalidate() })
                    }
                    Text("按列表顺序拼接；为避免超大图片耗尽内存，输出采用受限尺寸。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (tool.id == "image_watermark") item {
            OutlinedTextField(value = watermark, enabled = !busy, onValueChange = { watermark = it.take(100); invalidate() },
                modifier = Modifier.fillMaxWidth(), label = { Text("重复水印文字") }, supportingText = { Text("覆盖整张图片的可见斜向文字水印") })
        }
        if (tool.id == "image_split") item { Text("按原图比例切成 3×3 九块 PNG，按 1–9 排序打包 ZIP。") }
        if (tool.id == "pdf_images") item { Text("每张图片单独占一页 A4，保持比例，不拉伸。可用“上移”调整页序，最多 30 页。") }
        item {
            Button(enabled = !busy && sources.size >= if (tool.id == "image_stitch") 2 else 1, modifier = Modifier.fillMaxWidth(), onClick = {
                if (running || saving != null) return@Button
                running = true; message = null; output = null
                val selected = sources.toList()
                val params = Triple(quality.toInt(), maxEdge, watermark)
                job = scope.launch {
                    try {
                        output = MediaEngine.generate(context, tool.id, selected, params.first, params.second, horizontal, if (gap) 16 else 0, params.third)
                    } catch (e: CancellationException) { message = "已取消"; throw e }
                    catch (e: Exception) { message = e.message ?: "处理失败，请尝试较小图片" }
                    finally { running = false }
                }
            }) { Text(if (running) "正在处理…" else "生成${if (tool.id == "pdf_images") " PDF" else "结果"}") }
        }
        if (running) item {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = { job?.cancel() }) { Text("取消处理") }
        }
        message?.let { text -> item { Text(text, color = MaterialTheme.colorScheme.primary) } }
        output?.let { generated ->
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("处理完成", style = MaterialTheme.typography.titleMedium)
                        Text("${generated.displayName} · ${String.format(Locale.ROOT, "%.2f", generated.file.length() / 1_000_000.0)} MB")
                        if (generated.width > 0) Text("${generated.width} × ${generated.height} px")
                        if (generated.note.isNotBlank()) Text(generated.note, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = !busy, onClick = { if (running || saving != null) return@Button; saving = generated; saver.launch(generated.displayName) }) { Text("保存到文件") }
                            OutlinedButton(enabled = !busy, onClick = { runCatching { NativeFiles.share(context, generated) }.onFailure { message = it.message } }) { Text("分享") }
                        }
                    }
                }
            }
            if (generated.mime.startsWith("image/")) item { LocalImagePreview(generated.file.absolutePath) }
        }
        item { Spacer(Modifier.height(18.dp)) }
    }
}

@Composable
private fun LocalImagePreview(path: String) {
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path) {
        bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, bounds)
            val sample = (maxOf(bounds.outWidth, bounds.outHeight) / 1200).coerceAtLeast(1)
            android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
    bitmap?.let { Image(it.asImageBitmap(), "处理结果预览", Modifier.fillMaxWidth().heightIn(max = 500.dp)) }
}
