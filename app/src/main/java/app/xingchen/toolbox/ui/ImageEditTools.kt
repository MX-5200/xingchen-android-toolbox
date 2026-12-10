@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min

/** Offline image editor: one SAF image in, a new cache output out. */
@Composable
internal fun ImageEditContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var uri by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var crop by remember(uri) { mutableStateOf(ImageEditLogic.FULL_RECT) }
    var mask by remember(uri) { mutableStateOf<ImageEditRect?>(null) }
    var perspective by remember(uri) { mutableStateOf(defaultQuad()) }
    var maskEnabled by rememberSaveable { mutableStateOf(false) }
    var perspectiveEnabled by rememberSaveable { mutableStateOf(false) }
    var gray by rememberSaveable { mutableStateOf(false) }
    var contrast by rememberSaveable { mutableFloatStateOf(1f) }
    var turns by rememberSaveable { mutableIntStateOf(0) }
    var outputName by rememberSaveable { mutableStateOf(ImageEditOutput.JPEG.name) }
    var activeBox by rememberSaveable { mutableStateOf("crop") }
    var name by rememberSaveable { mutableStateOf("") }
    var output by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    val format = ImageEditOutput.entries.firstOrNull { it.name == outputName } ?: ImageEditOutput.JPEG

    LaunchedEffect(uri) {
        preview = null; output = null; loadError = null
        val selected = uri ?: return@LaunchedEffect
        try {
            preview = ImageEditEngine.preview(context, selected)
            name = NativeFiles.name(context, selected)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { loadError = error.message ?: "图片无法读取" }
    }
    val ownedPreview = preview
    DisposableEffect(ownedPreview) { onDispose { ownedPreview?.takeUnless { it.isRecycled }?.recycle() } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null && !task.busy) {
            retainUtilityReadPermission(context, selected)
            uri = selected; maskEnabled = false; perspectiveEnabled = false; gray = false; contrast = 1f; turns = 0
            crop = ImageEditLogic.FULL_RECT; mask = null; perspective = defaultQuad(); output = null
        }
    }
    val changeBox: (ImageEditRect) -> Unit = { value ->
        if (activeBox == "mask") mask = value else crop = value
        output = null
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ToolHero("图片编辑", "裁剪、旋转、局部打码、文档四角校正、灰度和对比度增强。所有处理在本机完成，原图只读。", Icons.Outlined.Edit, "单图 · SAF · JPEG / PNG / PDF") }
        item {
            UtilityStep("01", "选择一张图片", Icons.Outlined.FolderOpen) {
                if (name.isBlank()) UtilityEmpty("还没有选择图片", "不申请相机或全盘存储权限；支持系统文件选择器能读取的静态图片。")
                else Text(name, style = MaterialTheme.typography.titleMedium)
                OutlinedButton(enabled = !task.busy, modifier = Modifier.fillMaxWidth(), onClick = { picker.launch(arrayOf("image/*")) }) {
                    Icon(Icons.Outlined.Image, null); Spacer(Modifier.width(8.dp)); Text(if (uri == null) "选择图片" else "更换图片")
                }
                loadError?.let { ToolNotice(it, error = true) }
            }
        }
        preview?.let { bitmap ->
            item {
                UtilityStep("02", "拖动选择区域", Icons.Outlined.Crop) {
                    Text("拖动边框内部移动，拖动四角调整大小。当前编辑：${if (activeBox == "crop") "裁剪" else "打码"}。灰色留白是预览缩放造成的，不会写入输出。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    EditPreview(bitmap, crop, if (maskEnabled) mask else null, activeBox, changeBox)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = activeBox == "crop", onClick = { activeBox = "crop" }, label = { Text("裁剪框") })
                        FilterChip(selected = activeBox == "mask", enabled = maskEnabled, onClick = { activeBox = "mask" }, label = { Text("打码框") })
                        TextButton(onClick = { crop = ImageEditLogic.FULL_RECT; output = null }) { Text("裁剪重置") }
                    }
                }
            }
            item {
                UtilityStep("03", "编辑效果", Icons.Outlined.Tune) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("局部打码（像素化）"); Switch(maskEnabled, { maskEnabled = it; if (it && mask == null) mask = ImageEditRect(.3f, .3f, .7f, .7f); output = null })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("灰度"); Switch(gray, { gray = it; output = null })
                    }
                    Text("对比度 ${(contrast * 100).toInt()}%", style = MaterialTheme.typography.titleSmall)
                    Slider(contrast, { contrast = it; output = null }, valueRange = .5f..2f, steps = 29)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("旋转"); OutlinedButton(onClick = { turns = ImageEditLogic.rotateTurns(turns - 1); output = null }) { Text("↶") }
                        Text("${ImageEditLogic.rotateTurns(turns) * 90}°")
                        OutlinedButton(onClick = { turns = ImageEditLogic.rotateTurns(turns + 1); output = null }) { Text("↷") }
                    }
                }
            }
            item {
                UtilityStep("04", "文档四角校正（可选）", Icons.Outlined.DocumentScanner) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) { Text("手动透视校正"); Text("开启后按左上、右上、右下、左下调整四角；不承诺自动找边。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(perspectiveEnabled, { perspectiveEnabled = it; if (it) { crop = ImageEditLogic.FULL_RECT; maskEnabled = false; mask = null; activeBox = "crop" }; output = null })
                    }
                    if (perspectiveEnabled) {
                        PerspectiveSliders(perspective) { perspective = it; output = null }
                        ToolNotice("四角校正先生成整张校正图；请另存后重新选择校正图，再裁剪或打码。")
                    }
                }
            }
            item {
                UtilityStep("05", "输出格式", Icons.Outlined.SaveAlt) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ImageEditOutput.entries.forEach { candidate ->
                            FilterChip(selected = format == candidate, onClick = { outputName = candidate.name; output = null }, label = { Text(candidate.label) })
                        }
                    }
                    Text("PNG 保留透明区域；JPEG 透明区域填白；PDF 输出一页 A4，图片等比居中。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(enabled = !task.busy && uri != null, modifier = Modifier.fillMaxWidth(), onClick = {
                        val selected = uri ?: return@Button
                        val request = ImageEditRequest(if (perspectiveEnabled) ImageEditLogic.FULL_RECT else crop, turns, if (maskEnabled && !perspectiveEnabled) mask else null, perspective = if (perspectiveEnabled) perspective else null, grayscale = gray, contrast = contrast, output = format)
                        task.start("正在生成 ${format.label}") {
                            output = ImageEditEngine.apply(context, selected, request)
                            task.success("处理完成，可预览、另存或分享")
                        }
                    }) { Icon(Icons.Outlined.AutoFixHigh, null); Spacer(Modifier.width(8.dp)); Text("生成 ${format.label}") }
                }
            }
        }
        item { UtilityTaskStatus(task) }
        output?.let { generated -> item { ImageEditOutputCard(generated, task, isPdf = format == ImageEditOutput.PDF, title = "编辑结果 · ${generated.width} × ${generated.height} px") } }
        if (uri == null) item { UtilityEmpty("选择图片后开始", "建议先用裁剪框去除边缘，再开启四角校正或打码；编辑结果不会覆盖原图。") }
        item { ToolNotice("限制：单张输入最多 60 MiB，输出最多 128 MiB、最多 1200 万像素；只处理静态图，不申请相机权限，不自动识别文档边缘。取消会在当前解码/编码阶段结束后生效。") }
    }
}

@Composable
private fun EditPreview(bitmap: Bitmap, crop: ImageEditRect, mask: ImageEditRect?, active: String, onChange: (ImageEditRect) -> Unit) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val latestCrop by rememberUpdatedState(crop)
    val latestMask by rememberUpdatedState(mask)
    val latestOnChange by rememberUpdatedState(onChange)
    Canvas(Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 360.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF101218)).pointerInput(bitmap, active) {
        var start = Offset.Zero
        var initial = latestCrop
        var totalDx = 0f
        var totalDy = 0f
        var corner = -1
        detectDragGestures(onDragStart = { offset ->
            start = offset
            totalDx = 0f; totalDy = 0f
            initial = if (active == "mask") (latestMask ?: ImageEditRect(.3f, .3f, .7f, .7f)) else latestCrop
            val map = mapFor(bitmap.width, bitmap.height, size.width.toInt(), size.height.toInt())
            val target = corners(initial, map)
            corner = target.indices.minByOrNull { distance(target[it], offset) }?.takeIf { distance(target[it], offset) < 42f } ?: -1
        }, onDrag = { change, delta ->
            change.consume()
            val map = mapFor(bitmap.width, bitmap.height, size.width.toInt(), size.height.toInt())
            totalDx += delta.x / map.scale / bitmap.width
            totalDy += delta.y / map.scale / bitmap.height
            val updated = if (corner >= 0) ImageEditLogic.resizeRect(initial, corner, totalDx, totalDy) else {
                val normalized = ImageEditLogic.clampRect(initial)
                val point = toNormalized(start, map)
                if (point.x in normalized.left..normalized.right && point.y in normalized.top..normalized.bottom) ImageEditLogic.moveRect(initial, totalDx, totalDy) else normalized
            }
            latestOnChange(updated)
        }, onDragEnd = { corner = -1 })
    }) {
        val map = mapFor(bitmap.width, bitmap.height, size.width.toInt(), size.height.toInt())
        drawImage(image, dstOffset = IntOffset(map.left.toInt(), map.top.toInt()), dstSize = IntSize(map.width.toInt(), map.height.toInt()))
        drawRect(Color.Black.copy(alpha = .38f), Offset(map.left, map.top), androidx.compose.ui.geometry.Size(map.width, map.height))
        fun drawBox(rect: ImageEditRect, color: Color, heavy: Boolean) {
            val l = map.left + rect.left * map.width; val t = map.top + rect.top * map.height
            val r = map.left + rect.right * map.width; val b = map.top + rect.bottom * map.height
            drawRect(Color.White.copy(alpha = .08f), Offset(l, t), androidx.compose.ui.geometry.Size(r - l, b - t))
            drawRect(color, Offset(l, t), androidx.compose.ui.geometry.Size(r - l, b - t), style = androidx.compose.ui.graphics.drawscope.Stroke(if (heavy) 5f else 3f))
            corners(rect, map).forEach { drawCircle(color, if (heavy) 12f else 8f, it) }
        }
        drawBox(crop, Color.White, active == "crop")
        mask?.let { drawBox(it, Color(0xFFFFC107), active == "mask") }
    }
}

private data class PreviewMap(val left: Float, val top: Float, val width: Float, val height: Float, val scale: Float)
private fun mapFor(imageWidth: Int, imageHeight: Int, canvasWidth: Int, canvasHeight: Int): PreviewMap {
    val scale = min(canvasWidth.toFloat() / imageWidth, canvasHeight.toFloat() / imageHeight)
    val width = imageWidth * scale; val height = imageHeight * scale
    return PreviewMap((canvasWidth - width) / 2f, (canvasHeight - height) / 2f, width, height, scale)
}
private fun corners(rect: ImageEditRect, map: PreviewMap) = listOf(
    Offset(map.left + rect.left * map.width, map.top + rect.top * map.height), Offset(map.left + rect.right * map.width, map.top + rect.top * map.height),
    Offset(map.left + rect.right * map.width, map.top + rect.bottom * map.height), Offset(map.left + rect.left * map.width, map.top + rect.bottom * map.height)
)
private fun toNormalized(point: Offset, map: PreviewMap) = ImageEditPoint(((point.x - map.left) / map.width).coerceIn(0f, 1f), ((point.y - map.top) / map.height).coerceIn(0f, 1f))
private fun distance(a: Offset, b: Offset): Float = hypot(a.x - b.x, a.y - b.y)

@Composable
private fun PerspectiveSliders(value: ImageEditQuad, onChange: (ImageEditQuad) -> Unit) {
    val labels = listOf("左上", "右上", "右下", "左下")
    val points = value.points()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        points.forEachIndexed { index, point ->
            Text("${labels[index]}：X ${(point.x * 100).toInt()}% · Y ${(point.y * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
            Slider(point.x, { v -> onChange(value.withPoint(index, ImageEditPoint(v, point.y))) }, valueRange = 0f..1f)
            Slider(point.y, { v -> onChange(value.withPoint(index, ImageEditPoint(point.x, v))) }, valueRange = 0f..1f)
        }
    }
}

private fun ImageEditQuad.withPoint(index: Int, point: ImageEditPoint): ImageEditQuad = when (index) {
    0 -> copy(topLeft = point); 1 -> copy(topRight = point); 2 -> copy(bottomRight = point); else -> copy(bottomLeft = point)
}
private fun defaultQuad() = ImageEditQuad(ImageEditPoint(.08f, .08f), ImageEditPoint(.92f, .08f), ImageEditPoint(.92f, .92f), ImageEditPoint(.08f, .92f))

@Composable
private fun ImageEditOutputCard(output: MediaOutput, task: UtilityTask, isPdf: Boolean, title: String) {
    val context = LocalContext.current
    var saving by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(output.mime)) { destination ->
        val pending = saving
        saving = null; task.choosingDestination = false
        if (destination != null && pending != null) task.start("正在保存到所选位置", bytesProgress = true) {
            NativeFiles.save(context, pending, destination)
            task.success("已保存到所选位置")
        } else if (pending != null) task.success("已取消另存，结果仍保留在本页")
    }
    UtilityStep("完成", title, if (isPdf) Icons.Outlined.PictureAsPdf else Icons.Outlined.CheckCircle) {
        if (isPdf) PdfOutputPreview(output.file.absolutePath) else ImageEditFilePreview(output.file.absolutePath, title)
        Text(output.displayName, style = MaterialTheme.typography.titleSmall)
        Text(utilityBytes(output.file.length()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(output.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = !task.busy, onClick = { saving = output; task.choosingDestination = true; saver.launch(output.displayName) }) { Icon(Icons.Outlined.SaveAlt, null); Spacer(Modifier.width(8.dp)); Text("另存到文件") }
            OutlinedButton(enabled = !task.busy, onClick = { NativeFiles.share(context, output) }) { Icon(Icons.Outlined.Share, null); Spacer(Modifier.width(8.dp)); Text("分享") }
        }
    }
}

@Composable
private fun ImageEditFilePreview(path: String, description: String) {
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(path) }.getOrNull() }
    }
    val ownedBitmap = bitmap
    DisposableEffect(ownedBitmap) {
        onDispose { ownedBitmap?.takeUnless { it.isRecycled }?.recycle() }
    }
    bitmap?.let { Image(it.asImageBitmap(), description, Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 360.dp), contentScale = ContentScale.Fit) }
        ?: Text("图片预览暂不可用，但文件仍可另存或分享。", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun PdfOutputPreview(path: String) {
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ParcelFileDescriptor.open(java.io.File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                    require(renderer.pageCount == 1)
                    renderer.openPage(0).use { page ->
                        val result = Bitmap.createBitmap(900, 1273, Bitmap.Config.ARGB_8888)
                        result.eraseColor(android.graphics.Color.WHITE)
                        page.render(result, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        result
                    }
                    }
                }
            }.getOrNull()
        }
    }
    val ownedBitmap = bitmap
    DisposableEffect(ownedBitmap) {
        onDispose { ownedBitmap?.takeUnless { it.isRecycled }?.recycle() }
    }
    bitmap?.let { androidx.compose.foundation.Image(it.asImageBitmap(), "PDF 单页预览", Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 360.dp)) }
        ?: Text("PDF 预览暂不可用，但文件仍可另存或分享。", style = MaterialTheme.typography.bodySmall)
}
