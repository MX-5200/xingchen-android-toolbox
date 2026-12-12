@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import app.xingchen.toolbox.features.LocalAudioFormat
import app.xingchen.toolbox.features.LocalMediaEngine
import app.xingchen.toolbox.features.LocalMediaInfo
import app.xingchen.toolbox.features.LocalMediaLogic
import app.xingchen.toolbox.features.LocalMediaOperation
import app.xingchen.toolbox.features.LocalMediaProgress
import app.xingchen.toolbox.features.LocalMediaRequest
import app.xingchen.toolbox.features.MediaOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
internal fun LocalMediaContent() {
    if (!app.xingchen.toolbox.BuildConfig.BUNDLED_MEDIA_ENGINE) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ToolHero("本机影音工作台", "视频裁剪、压缩与格式转换需要标准版中的 FFmpeg 组件。", Icons.Outlined.Movie, "精简版")
            ToolNotice("当前安装的是精简版。请安装标准版使用影音转码；视频提取 AAC 音频、内置播放、公开页和 API 解析、普通直链下载仍可在对应工具中使用。")
        }
        return
    }
    val context = LocalContext.current
    val task = rememberUtilityTask()
    val progressState = remember { MutableStateFlow<LocalMediaProgress?>(null) }
    val currentProgress by progressState.collectAsState()
    var uri by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var name by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<LocalMediaInfo?>(null) }
    var output by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    var operationName by rememberSaveable { mutableStateOf(LocalMediaOperation.VIDEO_TRIM.name) }
    val operation = LocalMediaOperation.valueOf(operationName)
    var startText by rememberSaveable { mutableStateOf("0") }
    var endText by rememberSaveable { mutableStateOf("") }
    var edge by rememberSaveable { mutableIntStateOf(1280) }
    var crf by rememberSaveable { mutableIntStateOf(26) }
    var fps by rememberSaveable { mutableIntStateOf(10) }
    var audioFormatName by rememberSaveable { mutableStateOf(LocalAudioFormat.M4A.name) }
    val audioFormat = LocalAudioFormat.valueOf(audioFormatName)
    var bitrate by rememberSaveable { mutableIntStateOf(128) }
    var savePending by remember { mutableStateOf<MediaOutput?>(null) }

    fun inspect(selected: Uri) {
        info = null
        output = null
        progressState.value = null
        task.start("正在读取媒体信息", bytesProgress = true) {
            val found = LocalMediaEngine.inspect(context, selected) { progress ->
                progressState.value = progress
                task.progress.value = app.xingchen.toolbox.features.UtilityProgress(progress.completed, progress.total)
            }
            info = found
            name = found.name
            endText = ""
            startText = "0"
            task.success("文件可读取。生成前仍会重新检查输入、输出时长和解码完整性。")
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null && !task.busy) {
            retainUtilityReadPermission(context, selected)
            uri = selected
            name = "正在读取…"
            inspect(selected)
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { destination ->
        val pending = savePending
        savePending = null
        task.choosingDestination = false
        if (destination != null && pending != null) task.start("正在另存结果", bytesProgress = true) {
            try {
                NativeFiles.save(context, pending, destination)
                task.success("已保存到所选位置")
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { throw IllegalArgumentException("保存失败；所选位置可能留有不完整文件，请检查。${error.message.orEmpty()}", error) }
        } else if (pending != null) task.success("已取消另存，结果仍保留在本页")
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, top = 20.dp, end = 18.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            ToolHero("本机影音工作台", "视频裁剪、压缩、转 GIF；音频裁剪并转 MP3 / M4A。只处理你通过系统选择器授权的文件，不联网、不改原件。",
                Icons.Outlined.Movie, "设备本地处理")
        }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("选择任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        LocalMediaOperation.entries.forEach { item ->
                            FilterChip(selected = operation == item, enabled = !task.busy, onClick = {
                                operationName = item.name
                                if (item == LocalMediaOperation.VIDEO_GIF) {
                                    if (edge !in LocalMediaLogic.gifEdges) edge = 480
                                    if (endText.isBlank()) endText = "5"
                                } else if (edge !in LocalMediaLogic.videoEdges) edge = 1280
                                output = null
                            }, label = { Text(item.label) })
                        }
                    }
                    OutlinedButton(enabled = !task.busy, onClick = {
                        val types = if (operation.needsVideo) arrayOf("video/*") else arrayOf("audio/*", "video/*")
                        picker.launch(types)
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(if (operation.needsVideo) Icons.Outlined.FolderOpen else Icons.Outlined.AudioFile, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (uri == null) "从手机选择媒体" else "更换文件")
                    }
                    if (uri != null) {
                        Text(name.ifBlank { "所选媒体" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        info?.let { MediaInfoPanel(it) }
                    }
                }
            }
        }
        if (info != null) item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Tune, null, tint = MaterialTheme.colorScheme.primary)
                        Text("处理参数", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(startText, { startText = it.take(16); output = null }, Modifier.weight(1f), enabled = !task.busy,
                            label = { Text("开始时间") }, placeholder = { Text("秒 / 分:秒") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        OutlinedTextField(endText, { endText = it.take(16); output = null }, Modifier.weight(1f), enabled = !task.busy,
                            label = { Text("结束时间") }, placeholder = { Text("空白=到结尾") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                    Text("支持 12.5、01:23.400 或 00:01:23.400。视频片段最多 30 分钟，GIF 最多 15 秒。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (operation == LocalMediaOperation.VIDEO_TRIM || operation == LocalMediaOperation.VIDEO_COMPRESS || operation == LocalMediaOperation.VIDEO_GIF) {
                        Text(if (operation == LocalMediaOperation.VIDEO_TRIM) "裁剪输出边长（只缩小，不放大）" else "输出最长边（只缩小，不放大）",
                            style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            (if (operation == LocalMediaOperation.VIDEO_GIF) LocalMediaLogic.gifEdges else LocalMediaLogic.videoEdges).forEach { value ->
                                FilterChip(selected = edge == value, enabled = !task.busy, onClick = { edge = value; output = null }, label = { Text("${value}px") })
                            }
                        }
                    }
                    if (operation == LocalMediaOperation.VIDEO_COMPRESS) {
                        Text("H.264 质量 · CRF 较小画质较高、文件可能更大", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf(22, 26, 30, 34).forEach { value ->
                                FilterChip(selected = crf == value, enabled = !task.busy, onClick = { crf = value; output = null }, label = { Text("$value") })
                            }
                        }
                        Text("转码会重新编码，压缩体积取决于画面与参数，不保证一定小于原文件。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (operation == LocalMediaOperation.VIDEO_GIF) {
                        Text("GIF 帧率 · 上限 180 帧", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            LocalMediaLogic.gifFrameRates.forEach { value ->
                                FilterChip(selected = fps == value, enabled = !task.busy, onClick = { fps = value; output = null }, label = { Text("$value fps") })
                            }
                        }
                    }
                    if (operation == LocalMediaOperation.AUDIO_TRIM || operation == LocalMediaOperation.AUDIO_CONVERT) {
                        Text("输出格式", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            LocalAudioFormat.entries.forEach { format ->
                                FilterChip(selected = audioFormat == format, enabled = !task.busy, onClick = { audioFormatName = format.name; output = null }, label = { Text(format.label) })
                            }
                        }
                        Text("音频码率", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            LocalMediaLogic.audioBitrates.forEach { value ->
                                FilterChip(selected = bitrate == value, enabled = !task.busy, onClick = { bitrate = value; output = null }, label = { Text("$value kbps") })
                            }
                        }
                    }
                    Button(enabled = !task.busy && info != null && uri != null, onClick = {
                        val source = uri ?: return@Button
                        val current = info ?: return@Button
                        output = null
                        progressState.value = null
                        task.start("正在${operation.label}") {
                            val start = LocalMediaLogic.parseTime(startText)
                            val end = endText.trim().takeIf { it.isNotEmpty() }?.let(LocalMediaLogic::parseTime) ?: current.durationMs
                            val request = LocalMediaRequest(operation, start, end, edge, crf, fps, audioFormat, bitrate)
                            val result = LocalMediaEngine.generate(context, source, request) { progress ->
                                progressState.value = progress
                                task.progress.value = app.xingchen.toolbox.features.UtilityProgress(progress.completed, progress.total)
                            }
                            output = result
                            task.success("完成并已完整校验；源文件没有被修改。结果暂存在应用缓存，请另存以长期保留。")
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("开始${operation.label}") }
                    currentProgress?.let { MediaProgressLine(it) }
                }
            }
        }
        item { UtilityTaskStatus(task) }
        output?.let { produced -> item { LocalMediaOutputCard(produced, task, onSave = {
            if (task.busy) return@LocalMediaOutputCard
            savePending = produced
            task.choosingDestination = true
            try { exporter.launch(produced.displayName) }
            catch (error: Exception) { savePending = null; task.choosingDestination = false; task.failure(error.message ?: "无法打开系统另存界面") }
        }) } }
        item {
            ToolNotice("安全限制：输入最多 512 MiB、时长最多 6 小时；单次处理最多 30 分钟，GIF 最多 15 秒 / 180 帧 / 32 MiB；结果最多 512 MiB。需设备已安装且可执行 FFmpeg 编码器。组件缺失、取消、超时、空间不足或完整性检查失败时不提供结果文件。")
        }
    }
}

@Composable
private fun MediaInfoPanel(info: LocalMediaInfo) {
    val seconds = info.durationMs / 1000
    val length = if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%d:%02d".format(seconds / 60, seconds % 60)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${if (info.hasVideo) "视频" else "音频"}${if (info.hasAudio) " + 音轨" else ""} · $length · ${utilityBytes(info.bytes)}",
            style = MaterialTheme.typography.bodyMedium)
        if (info.hasVideo) Text("${info.width} × ${info.height}${if (info.rotation != 0) " · ${info.rotation}°" else ""} · ${info.videoMime}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (info.hasAudio) Text(info.audioMime, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MediaProgressLine(progress: LocalMediaProgress) {
    val fraction = progress.fraction
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(progress.phase, style = MaterialTheme.typography.labelMedium)
        if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        if (progress.bytes) Text("已复制 ${utilityBytes(progress.completed)}${progress.total?.let { " / ${utilityBytes(it)}" }.orEmpty()}", style = MaterialTheme.typography.bodySmall)
        else if (progress.total != null) Text("${(fraction?.times(100)?.toInt() ?: 0)}% · ${LocalMediaLogic.formatTime(progress.completed)} / ${LocalMediaLogic.formatTime(progress.total)}",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LocalMediaOutputCard(output: MediaOutput, task: UtilityTask, onSave: () -> Unit) {
    val context = LocalContext.current
    UtilityStep("完成", "已校验的本机影音结果", Icons.Outlined.CheckCircle) {
        Text(output.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(listOfNotNull(
            if (output.width > 0 && output.height > 0) "${output.width} × ${output.height}" else null,
            utilityBytes(output.file.length()), output.mime
        ).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (output.note.isNotBlank()) Text(output.note, style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Button(enabled = !task.busy, onClick = onSave) {
                Icon(Icons.Outlined.SaveAlt, null); Spacer(Modifier.width(6.dp)); Text("另存到文件")
            }
            OutlinedButton(enabled = !task.busy, onClick = {
                try { NativeFiles.share(context, output) }
                catch (error: Exception) { task.failure(error.message ?: "分享失败") }
            }) { Icon(Icons.Outlined.Share, null); Spacer(Modifier.width(6.dp)); Text("分享") }
        }
        Text("输出暂存在应用缓存中；请另存后再清理应用或卸载。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
