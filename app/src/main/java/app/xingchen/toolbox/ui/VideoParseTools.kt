package app.xingchen.toolbox.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI

@Composable
internal fun VideoParseContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var modeName by rememberSaveable { mutableStateOf(VideoParseEngine.Mode.AUTO.name) }
    val mode = VideoParseEngine.Mode.valueOf(modeName)
    var parsed by remember { mutableStateOf<ParsedVideo?>(null) }
    var selected by remember { mutableStateOf("best") }
    var audio by rememberSaveable { mutableStateOf(false) }
    var subtitles by rememberSaveable { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var attempts by remember { mutableStateOf(emptyList<VideoBackendAttempt>()) }
    var showApi by rememberSaveable { mutableStateOf(false) }
    val initialConfig = remember { VideoParserSettings.load(context) }
    var apiTemplate by rememberSaveable { mutableStateOf(initialConfig.template) }
    var mediaPath by rememberSaveable { mutableStateOf(initialConfig.mediaPath) }
    var imagePath by rememberSaveable { mutableStateOf(initialConfig.imagesPath) }
    var titlePath by rememberSaveable { mutableStateOf(initialConfig.titlePath) }
    val downloading by VideoDownloads.state.collectAsState()
    var history by remember { mutableStateOf(emptyList<VideoDownloadFile>()) }
    var deleting by remember { mutableStateOf<VideoDownloadFile?>(null) }
    var saving by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val data = saving; saving = emptyList()
        if (uri != null && data.size == 4) scope.launch {
            try { VideoDownloads.save(context, VideoDownloadFile(data[0], data[1], data[2], data[3].toLong()), uri); notice = "已保存到所选位置" }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "保存失败" }
        }
    }
    LaunchedEffect(downloading.busy, downloading.files) { history = withContext(Dispatchers.IO) { VideoDownloads.history(context) } }
    fun copy(value: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("媒体信息", value)); notice = "已复制"
    }
    fun start(spec: VideoDownloadSpec) {
        try {
            VideoDownloads.start(context, spec); error = null
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (e: LinkageError) { error = VideoParseEngine.errorMessage(e) }
        catch (e: Exception) { error = e.message ?: "下载无法启动" }
    }
    deleting?.let { file -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除应用内下载？") }, text = { Text("将删除 ${file.title} 的应用内文件；已另存到系统目录的副本保留。此操作不可撤销。") }, confirmButton = { TextButton(onClick = {
        deleting = null
        scope.launch {
            try { VideoDownloads.delete(context, file); history = withContext(Dispatchers.IO) { VideoDownloads.history(context) }; notice = "已删除应用内下载文件" }
            catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { error = failure.message }
        }
    }) { Text("确认删除") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ToolHero("把喜欢的内容保存下来", "粘贴分享文字或媒体链接，解析后选择画质，再下载到本机。", Icons.Outlined.VideoLibrary, "视频 · 短视频 · 图集 · 音频") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("01  添加作品", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoParseEngine.Mode.entries.forEach { engine -> FilterChip(selected = mode == engine, enabled = !busy,
                            onClick = { modeName = engine.name; parsed = null; playing = false }, label = { Text(engine.label) }) }
                    }
                    OutlinedTextField(text, { text = it.take(6000); parsed = null; playing = false }, modifier = Modifier.fillMaxWidth(), enabled = !busy,
                        minLines = 3, maxLines = 6, label = { Text("链接或整段分享文字") }, placeholder = { Text("https://…") })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = !busy, onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.take(6000).orEmpty()
                            parsed = null; playing = false
                        }) { Icon(Icons.Outlined.ContentPaste, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("粘贴") }
                        Button(enabled = !busy && text.isNotBlank(), onClick = {
                            busy = true; error = null; notice = null; parsed = null; playing = false
                            job = scope.launch {
                                try { attempts = emptyList(); parsed = VideoParseEngine.parse(context, text, mode); attempts = parsed?.attempts.orEmpty(); selected = "best" }
                                catch (e: VideoParseFailure) { attempts = e.attempts; error = "所有已选解析方式均失败，请查看逐路结果" }
                                catch (e: kotlinx.coroutines.TimeoutCancellationException) { error = "解析超时，请稍后重试或切换解析方式" }
                                catch (e: CancellationException) { notice = "已取消解析"; throw e }
                                catch (e: LinkageError) { error = VideoParseEngine.errorMessage(e) }
                                catch (e: Exception) { error = VideoParseEngine.errorMessage(e) }
                                finally { busy = false }
                            }
                        }) { Text("解析作品") }
                        if (busy) TextButton(onClick = { job?.cancel() }) { Text("取消") }
                         if (!busy && text.isNotBlank()) TextButton(onClick = { text = ""; parsed = null; attempts = emptyList(); error = null; notice = null; playing = false }) { Text("清除") }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(when (mode) {
                        VideoParseEngine.Mode.AUTO -> "按本机公开页 → Kit9 → 已配置 API → yt-dlp 回退；前面成功便不启动 Python。"
                        VideoParseEngine.Mode.SHORT -> "只读公开网页/平台 JSON，不启动 Python；平台登录、挑战或结构变化会失败。"
                        VideoParseEngine.Mode.YTDLP -> if (app.xingchen.toolbox.BuildConfig.BUNDLED_MEDIA_ENGINE) "使用标准版内置 yt-dlp。" else "精简版不含 Python/FFmpeg，请选择本机公开页或 API。"
                        VideoParseEngine.Mode.AGGREGATE -> "逐路合并真实结果并去重，同时显示各路失败；标准版可能启动 Python。"
                        VideoParseEngine.Mode.KIT9 -> "将分享链接传给 apis.kit9.cn；第三方可能记录链接和网络信息。"
                        VideoParseEngine.Mode.CUSTOM -> "将分享链接传给你配置的 HTTPS JSON API；不会发送应用 Cookie 或账号。"
                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            TextButton(onClick = { showApi = !showApi }) { Text(if (showApi) "收起 API 配置" else "自配聚合 JSON API") }
            if (showApi) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(apiTemplate, { apiTemplate = it.take(6000) }, enabled = !busy, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS 模板，包含 {link}") })
                OutlinedTextField(mediaPath, { mediaPath = it.take(120) }, enabled = !busy, label = { Text("视频 URL 字段，如 data.url") })
                OutlinedTextField(imagePath, { imagePath = it.take(120) }, enabled = !busy, label = { Text("图集字段，如 data.images") })
                OutlinedTextField(titlePath, { titlePath = it.take(120) }, enabled = !busy, label = { Text("标题字段，如 data.title") })
                Button(enabled = !busy, onClick = {
                    runCatching { VideoParserSettings.save(context, VideoParserConfig(apiTemplate, mediaPath, imagePath, titlePath)); notice = "已保存 API 配置" }.onFailure { error = it.message }
                }) { Text("保存配置（留空地址可关闭）") }
            }
            Text("智能回退/聚合可能向 Kit9 或自配服务器传输作品分享链接；本机公开页只请求原始来源。仅提交你愿意交给该服务的公开链接。", style = MaterialTheme.typography.bodySmall)
        }
        items(attempts) { attempt -> ToolNotice("${attempt.backend} · ${if (attempt.success) "成功" else "失败"}：${attempt.message}", error = !attempt.success) }
        error?.let { item { ToolNotice(it, error = true) } }
        notice?.let { item { ToolNotice(it) } }
        parsed?.let { result ->
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("02  选择内容", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(result.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (result.author.isNotBlank()) Text(result.author, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("来源：${result.provider}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        if (result.formats.isNotEmpty()) {
                            Box {
                                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (selected == "best") "最佳可用画质" else result.formats.firstOrNull { it.id == selected }?.label ?: "最佳可用画质", Modifier.weight(1f), maxLines = 2)
                                    Text("⌄")
                                }
                                DropdownMenu(menu, { menu = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                                    DropdownMenuItem(text = { Text("最佳可用画质") }, onClick = { selected = "best"; menu = false })
                                    result.formats.asReversed().forEach { format -> DropdownMenuItem(text = { Column { Text(format.label); if (format.bytes > 0) Text("约 ${format.bytes / (1024 * 1024)} MB", style = MaterialTheme.typography.labelSmall) } },
                                        onClick = { selected = format.id; menu = false }) }
                                }
                            }
                            if (result.formats.any { it.engineRequired }) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(audio, { audio = it }); Text("只提取音频（MP3）", Modifier.weight(1f)) }
                                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(subtitles, { subtitles = it }); Text("同时保存来源提供的中英文字幕", Modifier.weight(1f)) }
                            }
                            val chosenFormat = result.formats.firstOrNull { it.id == selected } ?: result.preview ?: result.formats.last()
                            val standardRequired = !app.xingchen.toolbox.BuildConfig.BUNDLED_MEDIA_ENGINE && VideoDownloadRules.needsEngine(chosenFormat)
                            if (standardRequired) ToolNotice("此格式为 HLS/DASH、分轨或引擎格式，需要标准版 Python/FFmpeg；精简版可下载普通单文件媒体。")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !downloading.busy && !standardRequired, onClick = {
                                    val format = result.formats.firstOrNull { it.id == selected } ?: result.preview ?: result.formats.last()
                                    val upstream = format.engineRequired
                                    val id = format.id.replace(Regex("^b[0-9]+:"), "").removePrefix("yt:")
                                    val selector = if (selected == "best") "bv*+ba/b" else if (format.hasVideo && !format.hasAudio) "$id+ba/b" else id
                                    start(VideoDownloadSpec(if (upstream) result.pageUrl else format.url, result.title,
                                        if (upstream) selector else "best", !VideoDownloadRules.needsEngine(format), format.extension,
                                        format.headers.ifEmpty { result.headers }, audio && upstream, subtitles && upstream))
                                }) { Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("下载") }
                                if (result.preview != null) OutlinedButton(onClick = { playing = !playing }) { Text(if (playing) "关闭预览" else "播放预览") }
                                TextButton(onClick = { copy(result.pageUrl) }) { Text("复制作品链接") }
                            }
                            if (playing) result.preview?.let { preview -> StreamPlayer(preview.url, result.title, preview.headers.ifEmpty { result.headers }, Modifier.fillMaxWidth().height(230.dp)) }
                        }
                        if (result.images.isNotEmpty()) Text("图集共 ${result.images.size} 张 · 点击下方项目逐张下载", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            items(result.images.withIndex().toList(), key = { "image-${it.index}" }) { (index, url) ->
                OutlinedButton(enabled = !downloading.busy, modifier = Modifier.fillMaxWidth(), onClick = {
                    val ext = URI(url).path.substringAfterLast('.', "jpg").lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "webp", "heic") } ?: "jpg"
                    start(VideoDownloadSpec(url, "${result.title} · 图片${index + 1}", "best", true, ext, result.headers))
                }) { Text("下载图片 ${index + 1}") }
            }
        }
        if (downloading.busy || downloading.status.isNotBlank()) item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("03  下载任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(downloading.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(downloading.status, style = MaterialTheme.typography.bodyMedium)
                    if (downloading.busy) {
                        if (downloading.progress > 0) LinearProgressIndicator(progress = { downloading.progress / 100 }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = { VideoDownloads.cancel(context) }) { Text("取消下载") }
                    }
                }
            }
        }
        if (history.isNotEmpty()) item { Text("已下载 · 另存或分享", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(history, key = { it.path }) { file ->
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(file.title, fontWeight = FontWeight.SemiBold, maxLines = 3)
                    Text("${file.bytes / 1024} KB · ${file.mime}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { saving = listOf(file.path, file.title, file.mime, file.bytes.toString()); exporter.launch(file.title) }) { Text("另存为") }
                        TextButton(onClick = { try { VideoDownloads.share(context, file) } catch (e: Exception) { error = e.message } }) { Text("分享") }
                        TextButton(enabled = !downloading.busy, onClick = { deleting = file }) { Text("从应用删除") }
                    }
                }
            }
        }
        item {
            OutlinedButton(enabled = app.xingchen.toolbox.BuildConfig.BUNDLED_MEDIA_ENGINE && !busy && !downloading.busy, onClick = {
                busy = true; error = null; notice = null
                job = scope.launch {
                    try { notice = VideoParseEngine.selfTest(context) }
                    catch (e: kotlinx.coroutines.TimeoutCancellationException) { error = "引擎自检超时，具体阶段已记录" }
                    catch (e: CancellationException) { throw e }
                    catch (e: LinkageError) { error = VideoParseEngine.errorMessage(e) }
                    catch (e: Exception) { error = VideoParseEngine.errorMessage(e) }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("检查视频引擎") }
            Text("自检直接启动本机 Python / yt-dlp，不请求视频站点。失败时可到「我的 → 故障报告」查看具体阶段。",
                Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(enabled = app.xingchen.toolbox.BuildConfig.BUNDLED_MEDIA_ENGINE && !busy && !downloading.busy, onClick = {
                busy = true; error = null
                job = scope.launch {
                    try { notice = VideoParseEngine.update(context) }
                    catch (e: kotlinx.coroutines.TimeoutCancellationException) { error = "引擎更新超时，请检查网络后重试" }
                    catch (e: CancellationException) { notice = "已取消更新"; throw e }
                    catch (e: LinkageError) { error = VideoParseEngine.errorMessage(e) }
                    catch (e: Exception) { error = VideoParseEngine.errorMessage(e) }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("更新 yt-dlp 引擎") }
            Text("下载在前台通知中运行；结果保留在应用内，卸载前请另存。单文件最多 2 GB。来源可能要求登录、限制地区或更改规则；仅下载你有权保存的内容。",
                Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
