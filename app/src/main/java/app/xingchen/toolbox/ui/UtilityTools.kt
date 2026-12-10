package app.xingchen.toolbox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.xingchen.toolbox.features.AudioTrackDetails
import app.xingchen.toolbox.features.FileDigests
import app.xingchen.toolbox.features.MediaOutput
import app.xingchen.toolbox.features.UtilityEngine
import app.xingchen.toolbox.features.UtilityProgress
import app.xingchen.toolbox.features.WifiQrSecurity
import app.xingchen.toolbox.features.withUtilityComponentErrors
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** These pages deliberately use SAF instead of storage scanning or broad storage permission. */
@Composable
internal fun QrCodeContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var wifi by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    var ssid by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var securityName by rememberSaveable { mutableStateOf(WifiQrSecurity.WPA.name) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    var output by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    var decodedText by rememberSaveable { mutableStateOf<String?>(null) }
    var decodedFormat by rememberSaveable { mutableStateOf("") }
    val security = WifiQrSecurity.valueOf(securityName)
    fun changed() { output = null; task.clearMessage() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !task.busy) {
            retainUtilityReadPermission(context, uri)
            task.start("正在识别图片中的码") {
                decodedText = null; decodedFormat = ""
                val reading = UtilityEngine.readBarcode(context, uri)
                decodedText = reading.text; decodedFormat = reading.format
                task.success("识别完成，结果已显示在页面下方")
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ToolHero("二维码与条码", "把文字、链接或 Wi-Fi 生成清晰二维码，也可以从图片中识别二维码与常见条形码。", Icons.Outlined.QrCode2, "本机处理 · 不上传内容") }
        item {
            UtilityStep("01", "选择生成内容", Icons.Outlined.Edit) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !wifi, enabled = !task.busy, onClick = { wifi = false; changed() }, label = { Text("文字 / 链接") })
                    FilterChip(selected = wifi, enabled = !task.busy, onClick = { wifi = true; changed() }, label = { Text("Wi-Fi 网络") })
                }
                if (!wifi) {
                    OutlinedTextField(text, { text = it.take(3000); changed() }, enabled = !task.busy,
                        modifier = Modifier.fillMaxWidth(), label = { Text("文字或链接") }, minLines = 3, maxLines = 7,
                        supportingText = { Text("UTF-8 最多 ${UtilityEngine.MAX_QR_BYTES} 字节；链接请包含 https://") })
                } else {
                    OutlinedTextField(ssid, { ssid = it.take(64); changed() }, enabled = !task.busy,
                        modifier = Modifier.fillMaxWidth(), label = { Text("网络名称（SSID）") }, singleLine = true,
                        supportingText = { Text("保留原有大小写与空格，最多 32 个 UTF-8 字节") })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WifiQrSecurity.entries.forEach { choice ->
                            FilterChip(selected = security == choice, enabled = !task.busy,
                                onClick = { securityName = choice.name; changed() }, label = { Text(choice.label) })
                        }
                    }
                    if (security != WifiQrSecurity.OPEN) OutlinedTextField(password, { password = it.take(128); changed() },
                        enabled = !task.busy, modifier = Modifier.fillMaxWidth(), label = { Text("网络密码") }, singleLine = true,
                        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = { IconButton(onClick = { reveal = !reveal }) { Icon(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (reveal) "隐藏密码" else "显示密码") } })
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("隐藏网络", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(hidden, { hidden = it; changed() }, enabled = !task.busy)
                    }
                    Text("支持 WPA/WPA2、WEP 与开放网络；WPA3 专用或企业认证网络请使用系统设置连接。二维码内包含网络凭据。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(enabled = !task.busy && if (wifi) ssid.isNotBlank() else text.isNotBlank(), modifier = Modifier.fillMaxWidth(), onClick = {
                    task.start("正在生成二维码") {
                        output = null
                        val content = if (wifi) UtilityEngine.wifiPayload(ssid, password, security, hidden) else text
                        output = UtilityEngine.generateQr(context, content)
                        task.success("二维码已生成，可预览、另存或分享")
                    }
                }) { Icon(Icons.Outlined.QrCode2, null); Spacer(Modifier.width(8.dp)); Text("生成二维码") }
            }
        }
        item { UtilityTaskStatus(task) }
        output?.let { generated -> item { UtilityOutputCard(generated, task, image = true) } }
        item {
            UtilityStep("02", "从图片识别", Icons.Outlined.ImageSearch) {
                Text("支持二维码及 Code 128、EAN、UPC 等 ZXing 常见条码。可自动尝试旋转和反色；每次识别一个码。", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(enabled = !task.busy, modifier = Modifier.fillMaxWidth(), onClick = { picker.launch(arrayOf("image/*")) }) {
                    Icon(Icons.Outlined.Image, null); Spacer(Modifier.width(8.dp)); Text("选择含码图片")
                }
                Text("输入最多 64 MiB，识别时降采样至最多 400 万像素。密集小码请先裁剪，保留完整白边。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        decodedText?.let { value -> item {
            UtilityStep("03", "识别结果 · $decodedFormat", Icons.Outlined.CheckCircle) {
                SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium) }
                OutlinedButton(onClick = { copyUtilityText(context, "识别结果", value); task.success("已复制识别结果") }) {
                    Icon(Icons.Outlined.ContentCopy, null); Spacer(Modifier.width(8.dp)); Text("复制结果")
                }
                Text("识别内容可选择复制；应用不会自动打开其中的链接。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

private val UtilityDigestsSaver = listSaver<FileDigests?, String>(
    save = { result -> result?.let { listOf(it.bytes.toString(), it.sha256, it.md5, it.sha1) } ?: emptyList() },
    restore = { values -> if (values.size == 4) values[0].toLongOrNull()?.let { FileDigests(it, values[1], values[2], values[3]) } else null }
)

@Composable
internal fun FileHashContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var uri by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf<Long?>(null) }
    var result by rememberSaveable(stateSaver = UtilityDigestsSaver) { mutableStateOf<FileDigests?>(null) }
    var reference by rememberSaveable { mutableStateOf("") }
    val comparison = remember(reference, result) { result?.let { runCatching { UtilityEngine.compareHash(reference, it) } } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null && !task.busy) {
            retainUtilityReadPermission(context, selected)
            uri = selected; name = "所选文件"; size = null; result = null
            task.start("正在读取文件信息") {
                val info = UtilityEngine.fileInfo(context, selected)
                name = info.name; size = info.size
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ToolHero("文件校验", "一次读取文件，同时计算 SHA-256、MD5 和 SHA-1。可粘贴参考值，快速核对下载或传输后的文件是否一致。", Icons.Outlined.VerifiedUser, "流式读取 · 无需全盘权限") }
        item {
            UtilityStep("01", "选择需要核对的文件", Icons.Outlined.InsertDriveFile) {
                if (uri == null) UtilityEmpty("还没有选择文件", "安装包、压缩包、文档和视频均可；文件不会上传，也不会被修改。")
                else {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(size?.let(::utilityBytes) ?: "文件提供器未返回大小；仍可计算校验值", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(enabled = !task.busy, modifier = Modifier.fillMaxWidth(), onClick = { picker.launch(arrayOf("*/*")) }) {
                    Icon(Icons.Outlined.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text(if (uri == null) "选择文件" else "更换文件")
                }
                Button(enabled = !task.busy && uri != null, modifier = Modifier.fillMaxWidth(), onClick = {
                    val selected = uri ?: return@Button
                    task.start("正在计算三种校验值", bytesProgress = true) {
                        result = null
                        result = UtilityEngine.hashFile(context, selected) { task.progress.value = it }
                        task.success("计算完成，共读取 ${utilityBytes(result!!.bytes)}")
                    }
                }) { Icon(Icons.Outlined.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text(if (result == null) "计算校验值" else "重新计算") }
            }
        }
        item { UtilityTaskStatus(task) }
        result?.let { digests ->
            item {
                UtilityStep("02", "粘贴参考值比对", Icons.Outlined.FactCheck) {
                    OutlinedTextField(reference, { reference = it.take(512) }, modifier = Modifier.fillMaxWidth(), label = { Text("参考校验值（可选）") },
                        minLines = 2, maxLines = 4, isError = comparison?.isFailure == true,
                        supportingText = { Text("自动识别 32 位 MD5、40 位 SHA-1 或 64 位 SHA-256，忽略空白与大小写") })
                    comparison?.fold(onSuccess = { check ->
                        if (check != null) ToolNotice(if (check.matches) "${check.algorithm} 完全一致，文件校验通过" else "${check.algorithm} 不一致，请核对参考值和所选文件", error = !check.matches)
                    }, onFailure = { error -> ToolNotice(error.message ?: "参考值格式不正确", error = true) })
                    Text("摘要一致代表文件内容一致。需要防篡改时优先核对来源可信的 SHA-256；MD5 / SHA-1 用于兼容旧校验记录。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                UtilityStep("03", "计算结果", Icons.Outlined.CheckCircle) {
                    UtilityDigestRow("SHA-256", digests.sha256) { copyUtilityText(context, "SHA-256", digests.sha256); task.success("已复制 SHA-256") }
                    HorizontalDivider()
                    UtilityDigestRow("MD5", digests.md5) { copyUtilityText(context, "MD5", digests.md5); task.success("已复制 MD5") }
                    HorizontalDivider()
                    UtilityDigestRow("SHA-1", digests.sha1) { copyUtilityText(context, "SHA-1", digests.sha1); task.success("已复制 SHA-1") }
                    Text("实际读取 ${utilityBytes(digests.bytes)}（${digests.bytes} 字节）", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                        copyUtilityText(context, "文件校验", "$name\n${digests.bytes} bytes\nSHA-256: ${digests.sha256}\nMD5: ${digests.md5}\nSHA-1: ${digests.sha1}")
                        task.success("已复制全部校验结果")
                    }) { Text("复制全部") }
                }
            }
        }
        item { Text("系统文件提供器若尚未下载云端文件，读取可能需要等待。取消会停止后续读取并关闭输入流；文件大小未知时会显示实际已读字节。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
internal fun AudioExtractContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var uri by rememberSaveable(stateSaver = SelectedUriSaver) { mutableStateOf<Uri?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var tracks by remember { mutableStateOf<List<AudioTrackDetails>>(emptyList()) }
    var selectedIndex by rememberSaveable { mutableIntStateOf(-1) }
    var output by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    fun inspect(selected: Uri) {
        task.start("正在读取视频音轨") {
            tracks = emptyList()
            val info = UtilityEngine.fileInfo(context, selected)
            name = info.name
            val found = UtilityEngine.audioTracks(context, selected)
            tracks = found
            selectedIndex = found.firstOrNull { it.index == selectedIndex && it.supported }?.index
                ?: found.firstOrNull { it.supported }?.index ?: found.first().index
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null && !task.busy) {
            retainUtilityReadPermission(context, selected)
            uri = selected; name = "所选视频"; output = null; tracks = emptyList(); selectedIndex = -1
            inspect(selected)
        }
    }
    LaunchedEffect(uri) { uri?.let { if (tracks.isEmpty() && !task.busy) inspect(it) } }
    val selectedTrack = tracks.firstOrNull { it.index == selectedIndex }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ToolHero("视频提取音频", "从本机视频中读取 AAC 音轨，直接无损封装为 M4A；无需重新编码，保留原有音质。", Icons.Outlined.AudioFile, "选择视频 → 选择音轨 → 试听 / 导出") }
        item {
            UtilityStep("01", "选择本机视频", Icons.Outlined.VideoFile) {
                if (uri == null) UtilityEmpty("提取一段视频的声音", "选择录屏、相机视频或已下载的视频，原视频会完整保留。")
                else Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedButton(enabled = !task.busy, modifier = Modifier.fillMaxWidth(), onClick = { picker.launch(arrayOf("video/*")) }) {
                    Icon(Icons.Outlined.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text(if (uri == null) "选择视频" else "重新选择")
                }
                if (uri != null && tracks.isEmpty()) TextButton(enabled = !task.busy, onClick = { uri?.let(::inspect) }) { Text("重新读取音轨") }
            }
        }
        if (tracks.isNotEmpty()) item {
            UtilityStep("02", "选择音轨", Icons.Outlined.GraphicEq) {
                Text("共识别 ${tracks.size} 条音轨，优先选中可导出的第一条 AAC。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                tracks.forEach { track ->
                    Surface(color = if (selectedIndex == track.index) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f),
                        shape = MaterialTheme.shapes.medium) {
                        Row(Modifier.fillMaxWidth().selectable(selected = selectedIndex == track.index, enabled = !task.busy, role = Role.RadioButton,
                            onClick = { selectedIndex = track.index; output = null; task.clearMessage() }).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selectedIndex == track.index, onClick = null, enabled = !task.busy)
                            Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("音轨 ${track.index + 1} · ${if (track.supported) "AAC" else track.mime}", style = MaterialTheme.typography.titleSmall)
                                Text(listOfNotNull(track.sampleRate?.let { "$it Hz" }, track.channels?.let { "$it 声道" }, track.language,
                                    track.durationUs?.let { utilityDuration(it / 1000) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                if (!track.supported) Text("此编码暂不支持无损 M4A 导出", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                selectedTrack?.unsupportedReason?.let { ToolNotice(it, error = true) }
                Button(enabled = !task.busy && selectedTrack?.supported == true, modifier = Modifier.fillMaxWidth(), onClick = {
                    val source = uri ?: return@Button
                    val track = selectedTrack ?: return@Button
                    task.start("正在无损提取 AAC 音轨") {
                        output = null
                        output = UtilityEngine.extractAac(context, source, track.index) { task.progress.value = it }
                        task.success("提取完成，可在下方试听与保存")
                    }
                }) { Icon(Icons.Outlined.AudioFile, null); Spacer(Modifier.width(8.dp)); Text("提取为 M4A") }
            }
        }
        item { UtilityTaskStatus(task) }
        output?.let { generated -> item { UtilityOutputCard(generated, task, image = false) } }
        item { ToolNotice("此工具提取完整的一条 AAC 音轨，输出上限 512 MiB；暂不转码 MP3、裁剪或处理加密音轨。若原视频使用 Opus、AC-3 或 PCM，会显示具体原因。云盘文件请先下载到本机。") }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Stable
internal class UtilityTask(private val scope: CoroutineScope, private val waiting: MutableState<Boolean>) {
    var running by mutableStateOf(false); private set
    var label by mutableStateOf(""); private set
    var bytesProgress by mutableStateOf(false); private set
    var countProgress by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var error by mutableStateOf(false); private set
    val progress = MutableStateFlow<UtilityProgress?>(null)
    var choosingDestination: Boolean
        get() = waiting.value
        set(value) { waiting.value = value }
    val busy: Boolean get() = running || choosingDestination
    private var job: Job? = null
    fun start(label: String, bytesProgress: Boolean = false, countProgress: Boolean = false,
        cancellationMessage: String = "已取消；未完成的本次缓存结果会清理", block: suspend () -> Unit) {
        if (busy) return
        running = true; this.label = label; this.bytesProgress = bytesProgress; this.countProgress = countProgress; clearMessage(); progress.value = null
        job = scope.launch {
            try { withUtilityComponentErrors { block() } }
            catch (cancelled: CancellationException) { message = cancellationMessage; error = false; throw cancelled }
            catch (failure: Exception) { message = failure.message ?: "处理失败，请重新选择文件后重试"; error = true }
            catch (_: OutOfMemoryError) { message = "可用内存不足，请缩小输入或关闭其他页面后重试"; error = true }
            finally { running = false; job = null }
        }
    }
    fun cancel() { job?.cancel() }
    fun clearMessage() { message = null; error = false }
    fun success(text: String) { message = text; error = false }
    fun failure(text: String) { message = text; error = true }
}

@Composable
internal fun rememberUtilityTask(): UtilityTask {
    val scope = rememberCoroutineScope()
    val waiting = rememberSaveable { mutableStateOf(false) }
    return remember(scope) { UtilityTask(scope, waiting) }
}

@Composable
internal fun UtilityTaskStatus(task: UtilityTask) {
    val progress by task.progress.collectAsState()
    if (task.running) {
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(task.label, style = MaterialTheme.typography.titleSmall)
                val current = progress
                val total = current?.total
                if (current != null && total != null && total > 0) {
                    val fraction = (current.completed.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text(when { task.bytesProgress -> "${utilityBytes(current.completed)} / ${utilityBytes(total)} · ${(fraction * 100).toInt()}%"; task.countProgress -> "已处理 ${current.completed} / $total 项 · ${(fraction * 100).toInt()}%"; else -> "已处理 ${utilityDuration(current.completed / 1000)} · ${(fraction * 100).toInt()}%" }, style = MaterialTheme.typography.bodySmall)
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    current?.let { Text(when { task.bytesProgress -> "已读取 ${utilityBytes(it.completed)}"; task.countProgress -> "已处理 ${it.completed} 项"; else -> "正在准备媒体数据…" }, style = MaterialTheme.typography.bodySmall) }
                }
                OutlinedButton(onClick = task::cancel) { Text("取消任务") }
            }
        }
    }
    if (task.choosingDestination) ToolNotice("请选择系统另存位置，返回应用后会继续保存。")
    task.message?.let { ToolNotice(it, error = task.error) }
}

@Composable
internal fun UtilityStep(number: String, title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Text("$number  $title", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
internal fun UtilityEmpty(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun UtilityDigestRow(title: String, value: String, onCopy: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            IconButton(onClick = onCopy) { Icon(Icons.Outlined.ContentCopy, "复制 $title") }
        }
        SelectionContainer { Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
internal fun UtilityOutputCard(output: MediaOutput, task: UtilityTask, image: Boolean, imageTitle: String = "二维码预览") {
    val context = LocalContext.current
    var saving by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(output.mime)) { destination ->
        val pending = saving
        saving = null; task.choosingDestination = false
        if (destination != null && pending != null) task.start("正在保存到所选位置", bytesProgress = true,
            cancellationMessage = "已取消保存；所选位置可能留有不完整文件，请核对。本页结果仍可重新保存") {
            try { NativeFiles.save(context, pending, destination) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                throw IllegalArgumentException("${failure.message ?: "保存失败"}；所选位置可能留有不完整文件，请核对。本页结果仍可重新保存", failure)
            }
            task.success("已保存到所选位置")
        } else if (pending != null) task.success("已取消另存，生成结果仍保留在本页")
    }
    UtilityStep("完成", if (image) imageTitle else "提取结果", Icons.Outlined.CheckCircle) {
        if (image) UtilityImagePreview(output.file.absolutePath, imageTitle)
        else UtilityAudioPreview(output.file.absolutePath)
        Text(output.displayName, style = MaterialTheme.typography.titleSmall)
        Text(utilityBytes(output.file.length()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (output.note.isNotBlank()) Text(output.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = !task.busy, onClick = {
                if (task.busy) return@Button
                saving = output; task.choosingDestination = true
                try { saver.launch(output.displayName) }
                catch (failure: Exception) { saving = null; task.choosingDestination = false; task.failure(failure.message ?: "无法打开系统另存界面") }
            }) { Icon(Icons.Outlined.SaveAlt, null); Spacer(Modifier.width(8.dp)); Text("另存到文件") }
            OutlinedButton(enabled = !task.busy, onClick = {
                try { NativeFiles.share(context, output) }
                catch (failure: Exception) { task.failure(failure.message ?: "无法分享此文件") }
            }) { Icon(Icons.Outlined.Share, null); Spacer(Modifier.width(8.dp)); Text("分享") }
        }
        Text("结果暂存在应用缓存；需要长期保留，请另存到手机文件。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun UtilityImagePreview(path: String, description: String) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(path)
                require(file.canonicalFile.parentFile == File(context.cacheDir, "xingchen-media").canonicalFile && file.isFile)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, options)
                require(options.outWidth in 1..8192 && options.outHeight in 1..8192)
                var sample = 1
                while (maxOf(options.outWidth, options.outHeight) / sample > 1200) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
    bitmap?.let { Image(it.asImageBitmap(), description, Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 340.dp)) }
        ?: Text("预览暂不可用；若缓存已被系统清理，请重新生成。", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun UtilityAudioPreview(path: String) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var player by remember(path) { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember(path) { mutableStateOf(false) }
    var playing by remember(path) { mutableStateOf(false) }
    var duration by remember(path) { mutableLongStateOf(0L) }
    var position by remember(path) { mutableLongStateOf(0L) }
    var failure by remember(path) { mutableStateOf<String?>(null) }
    DisposableEffect(path, lifecycle) {
        var disposed = false
        var made: MediaPlayer? = null
        try {
            val file = File(path)
            require(file.canonicalFile.parentFile == File(context.cacheDir, "xingchen-media").canonicalFile && file.isFile) { "音频缓存已过期，请重新提取" }
            val audio = MediaPlayer()
            made = audio; player = audio
            audio.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).setUsage(AudioAttributes.USAGE_MEDIA).build())
            audio.setOnPreparedListener { if (!disposed) { ready = true; duration = it.duration.toLong().coerceAtLeast(0) } }
            audio.setOnCompletionListener { if (!disposed) { playing = false; position = 0; runCatching { it.seekTo(0) } } }
            audio.setOnErrorListener { _, _, _ -> if (!disposed) { ready = false; playing = false; failure = "系统暂时无法试听此 AAC 音轨，可另存后使用其他播放器打开" }; true }
            audio.setDataSource(path); audio.prepareAsync()
        } catch (error: Exception) { failure = error.message ?: "无法准备音频试听" }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && playing) { runCatching { made?.pause() }; playing = false }
        }
        lifecycle.addObserver(observer)
        onDispose {
            disposed = true; lifecycle.removeObserver(observer)
            runCatching { made?.setOnPreparedListener(null); made?.setOnCompletionListener(null); made?.setOnErrorListener(null); made?.release() }
            player = null
        }
    }
    LaunchedEffect(playing, path) {
        while (playing) { position = runCatching { player?.currentPosition?.toLong() ?: 0 }.getOrDefault(0); delay(250) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FilledTonalButton(enabled = ready, onClick = {
            try { if (playing) player?.pause() else player?.start(); playing = !playing }
            catch (_: Exception) { playing = false; failure = "试听失败，可重新提取或另存后播放" }
        }) { Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text(if (playing) "暂停试听" else "播放试听") }
        Text("${utilityDuration(position)} / ${utilityDuration(duration)}", Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.bodySmall)
    }
    failure?.let { ToolNotice(it, error = true) }
}

internal fun retainUtilityReadPermission(context: Context, uri: Uri) {
    runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
}
internal fun copyUtilityText(context: Context, label: String, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text))
}
internal fun utilityBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.2f MiB", bytes / (1024.0 * 1024))
    else -> String.format(Locale.ROOT, "%.2f GiB", bytes / (1024.0 * 1024 * 1024))
}
private fun utilityDuration(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
