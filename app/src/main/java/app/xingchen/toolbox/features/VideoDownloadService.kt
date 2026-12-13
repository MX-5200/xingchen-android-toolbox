package app.xingchen.toolbox.features

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Foreground task and retained results; URL signatures are never written to history or notifications. */
data class VideoDownloadFile(val path: String, val title: String, val mime: String, val bytes: Long)
data class VideoDownloadState(val busy: Boolean = false, val title: String = "", val progress: Float = 0f,
    val status: String = "", val files: List<VideoDownloadFile> = emptyList())

data class VideoDownloadSpec(val url: String, val title: String, val selector: String,
    val direct: Boolean, val extension: String, val headers: Map<String, String>, val audioOnly: Boolean = false,
    val subtitles: Boolean = false) {
    fun json(): String = JSONObject().put("url", url).put("title", title).put("selector", selector).put("direct", direct)
        .put("extension", extension).put("headers", JSONObject(headers)).put("audioOnly", audioOnly).put("subtitles", subtitles).toString()
    companion object {
        fun fromJson(raw: String): VideoDownloadSpec {
            val obj = JSONObject(raw)
            val selector = obj.optString("selector", "bv*+ba/b")
            require(selector.length <= 200 && selector.matches(Regex("[A-Za-z0-9_*+./:()\\[\\]=<>!?-]+"))) { "画质选择无效" }
            val ext = obj.optString("extension", "mp4").lowercase().takeIf { Regex("[a-z0-9]{1,8}").matches(it) } ?: "mp4"
            return VideoDownloadSpec(VideoParseCodec.checkedUrl(obj.getString("url")), obj.optString("title", "媒体").take(300), selector,
                obj.optBoolean("direct"), ext, VideoParseCodec.headers(obj.optJSONObject("headers")), obj.optBoolean("audioOnly"), obj.optBoolean("subtitles"))
        }
    }
}

object VideoDownloads {
    private val mutableState = MutableStateFlow(VideoDownloadState())
    val state = mutableState.asStateFlow()
    internal fun publish(state: VideoDownloadState) { mutableState.value = state }
    fun start(context: Context, spec: VideoDownloadSpec) {
        check(!mutableState.value.busy) { "请先完成或取消当前下载" }
        ContextCompat.startForegroundService(context, Intent(context, VideoDownloadService::class.java).putExtra("spec", spec.json()))
    }
    fun cancel(context: Context) { context.startService(Intent(context, VideoDownloadService::class.java).setAction("cancel")) }

    fun history(context: Context): List<VideoDownloadFile> = runCatching {
        val array = JSONArray(context.getSharedPreferences("xingchen-downloads", Context.MODE_PRIVATE).getString("files", "[]"))
        (0 until array.length()).mapNotNull { index ->
            val obj = array.getJSONObject(index); val path = obj.getString("path")
            val file = ownedFile(context, path) ?: return@mapNotNull null
            VideoDownloadFile(file.absolutePath, obj.optString("title"), obj.optString("mime", "application/octet-stream"), file.length())
        }
    }.getOrDefault(emptyList())

    internal fun remember(context: Context, added: List<VideoDownloadFile>) {
        val files = (added + history(context)).distinctBy { it.path }.take(100)
        val data = JSONArray().apply { files.forEach { put(JSONObject().put("path", it.path).put("title", it.title).put("mime", it.mime)) } }
        context.getSharedPreferences("xingchen-downloads", Context.MODE_PRIVATE).edit().putString("files", data.toString()).apply()
    }
    suspend fun delete(context: Context, result: VideoDownloadFile) = withContext(Dispatchers.IO) {
        val file = ownedFile(context, result.path) ?: error("下载文件已不存在")
        require(file.delete()) { "无法删除应用内下载文件" }
        val remaining = history(context).filter { it.path != result.path }
        val data = JSONArray().apply { remaining.forEach { put(JSONObject().put("path", it.path).put("title", it.title).put("mime", it.mime)) } }
        check(context.getSharedPreferences("xingchen-downloads", Context.MODE_PRIVATE).edit().putString("files", data.toString()).commit()) { "文件已删除，记录更新失败；重新进入会过滤失效记录" }
    }

    fun ownedFile(context: Context, path: String): File? = runCatching {
        val root = File(context.filesDir, "xingchen-downloads").canonicalFile
        File(path).canonicalFile.takeIf { it.isFile && it.parentFile?.parentFile == root && it.parentFile?.name?.matches(Regex("[a-f0-9-]{36}")) == true }
    }.getOrNull()

    suspend fun save(context: Context, file: VideoDownloadFile, destination: Uri) = withContext(Dispatchers.IO) {
        val source = ownedFile(context, file.path) ?: error("下载文件已不存在")
        require(destination.scheme == "content") { "请选择系统保存位置" }
        context.contentResolver.openOutputStream(destination, "w")?.use { output -> source.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { ensureActive(); val n = input.read(buffer); if (n < 0) break; output.write(buffer, 0, n) }
        } } ?: error("无法写入所选位置")
    }
    fun share(context: Context, result: VideoDownloadFile) {
        val file = ownedFile(context, result.path) ?: error("下载文件已不存在")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = result.mime; putExtra(Intent.EXTRA_STREAM, uri); clipData = android.content.ClipData.newRawUri(result.title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "分享下载文件"))
    }
}

class VideoDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null
    private var processId: String? = null
    private var lastNotice = 0L
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "媒体下载", NotificationManager.IMPORTANCE_LOW))
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "cancel") { work?.cancel(); if (work == null) stopSelf(); return START_NOT_STICKY }
        if (work?.isActive == true) return START_NOT_STICKY
        val spec = runCatching { VideoDownloadSpec.fromJson(intent?.getStringExtra("spec") ?: "") }.getOrElse {
            VideoDownloads.publish(VideoDownloadState(status = it.message ?: "下载参数无效")); stopSelf(); return START_NOT_STICKY
        }
        startForeground(NOTICE, notification(spec.title, "准备下载", 0))
        VideoDownloads.publish(VideoDownloadState(true, spec.title, status = "准备下载"))
        work = scope.launch {
            var directory: File? = null
            try {
                XingchenBackend.requireOnlineAllowed(applicationContext)
                val id = UUID.randomUUID().toString(); processId = id
                val root = File(filesDir, "xingchen-downloads").canonicalFile.apply { mkdirs() }
                val taskDir = File(root, id).canonicalFile
                require(taskDir.parentFile == root && taskDir.name == id && !taskDir.exists()) { "下载目录无效" }
                check(taskDir.mkdirs()) { "无法创建下载目录，请检查剩余空间" }; directory = taskDir
                if (spec.direct) withTimeout(30 * 60 * 1000L) { directDownload(spec, taskDir) }
                else {
                    VideoParseEngine.initialize(applicationContext)
                    val request = YoutubeDLRequest(spec.url).addOption("--ignore-config").addOption("--no-playlist")
                        .addOption("--socket-timeout", 25).addOption("--retries", 2).addOption("--fragment-retries", 2)
                        .addOption("--max-filesize", "2G").addOption("--no-mtime").addOption("--newline")
                        .addOption("-o", File(taskDir, "media.%(ext)s").absolutePath)
                    spec.headers.forEach { (k, v) -> request.addOption("--add-header", "$k:$v") }
                    if (spec.audioOnly) request.addOption("-f", "ba/b").addOption("-x").addOption("--audio-format", "mp3")
                    else request.addOption("-f", spec.selector).addOption("--merge-output-format", "mkv")
                    if (spec.subtitles) request.addOption("--write-subs").addOption("--sub-langs", "zh.*,en.*").addOption("--sub-format", "vtt/best")
                    VideoParseEngine.engineStage(applicationContext, "FFmpeg.init") {
                        runInterruptible(Dispatchers.IO) { FFmpeg.init(applicationContext) }
                    }
                    VideoParseEngine.engineStage(applicationContext, "YoutubeDL.execute · 下载") {
                        runInterruptible(Dispatchers.IO) {
                            YoutubeDL.execute(request, id) { progress, eta, _ -> update(spec.title, progress, if (eta > 0) "下载中 · 剩余约 ${eta} 秒" else "下载 / 合并中") }
                        }
                    }
                }
                ensureActive()
                val files = withContext(Dispatchers.IO) {
                    val candidates = taskDir.listFiles().orEmpty().filter {
                        it.isFile && it.length() > 0 && it.canonicalFile.parentFile == taskDir
                    }
                    val completed = VideoDownloadRules.completedNames(candidates.map { it.name },
                        imageDownload = spec.direct && VideoDownloadRules.imageExtension(spec.extension), audioOnly = spec.audioOnly)
                    candidates.filter { it.name in completed }.map {
                        VideoDownloadFile(it.absolutePath, "${spec.title.take(100).replace(Regex("[\\/:*?\"<>|]"), "_")}.${it.name.substringAfter("media.", it.extension)}", mime(it.extension), it.length())
                    }
                }
                require(files.all { it.bytes <= VideoDownloadRules.MAX_FILE_BYTES }) { "生成的单个文件超过 2 GB 上限，请选择较低画质" }
                VideoDownloads.remember(applicationContext, files)
                VideoDownloads.publish(VideoDownloadState(title = spec.title, progress = 100f, status = "下载完成，可另存或分享", files = files))
                directory = null // Completed files belong to the user's retained download history.
            } catch (e: CancellationException) {
                VideoDownloads.publish(VideoDownloadState(title = spec.title, status = "下载已取消")); throw e
            } catch (e: LinkageError) {
                VideoDownloads.publish(VideoDownloadState(title = spec.title, status = VideoParseEngine.errorMessage(e)))
            } catch (e: Exception) {
                VideoDownloads.publish(VideoDownloadState(title = spec.title, status = VideoParseEngine.errorMessage(e)))
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    try { if (!spec.direct) processId?.let { YoutubeDL.destroyProcessById(it) } }
                    catch (_: LinkageError) { /* Cleanup must not trigger a second native-library crash. */ }
                    catch (_: Exception) { /* Preserve the original task result if process cleanup fails. */ }
                    try {
                        directory?.let { dir ->
                            val root = File(filesDir, "xingchen-downloads").canonicalFile
                            if (dir.canonicalFile.parentFile == root && dir.name.matches(Regex("[a-f0-9-]{36}"))) dir.deleteRecursively()
                        }
                    } catch (_: LinkageError) { /* The owned-path check remains mandatory before deletion. */ }
                    catch (_: Exception) { /* Never replace the task result with a cleanup failure. */ }
                }
                processId = null; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun directDownload(spec: VideoDownloadSpec, directory: File) = coroutineScope {
        val active = AtomicReference<HttpURLConnection?>()
        val transfer = async(Dispatchers.IO) {
            val target = File(directory, "media.${spec.extension}.part")
            val completed = File(directory, "media.${spec.extension}")
            var address = spec.url
            repeat(6) {
                ensureActive()
                val checked = VideoParseCodec.checkedPublicUrl(address)
                require(java.net.InetAddress.getAllByName(java.net.URI(checked).host).all { !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isSiteLocalAddress && !it.isMulticastAddress }) { "拒绝本地或私网下载目标" }
                val conn = URL(checked).openConnection() as HttpURLConnection
                active.set(conn)
                try {
                    ensureActive()
                    conn.instanceFollowRedirects = false; conn.connectTimeout = 20_000; conn.readTimeout = 25_000
                    spec.headers.forEach(conn::setRequestProperty)
                    if (conn.responseCode in setOf(301, 302, 303, 307, 308)) {
                        val next = java.net.URI(address).resolve(conn.getHeaderField("Location") ?: error("下载重定向缺少地址"))
                        require(!(java.net.URI(address).scheme == "https" && next.scheme != "https")) { "拒绝 HTTPS 降级重定向" }
                        address = next.toString(); return@repeat
                    }
                    require(conn.responseCode == 200) { "下载来源返回 HTTP ${conn.responseCode}；单文件下载需要完整响应" }
                    require(!conn.contentType.orEmpty().contains("text/html", true) && !conn.contentType.orEmpty().contains("application/json", true)) {
                        "来源返回了网页或错误信息，请重新解析作品链接"
                    }
                    val size = conn.contentLengthLong; val limit = VideoDownloadRules.MAX_FILE_BYTES
                    VideoDownloadRules.validateDirectResponse(conn.contentType, size)
                    var count = 0L
                    conn.inputStream.buffered().use { input -> target.outputStream().use { output ->
                        input.mark(512)
                        val prefix = ByteArray(512)
                        var prefixBytes = 0
                        while (prefixBytes < prefix.size) {
                            ensureActive()
                            val read = input.read(prefix, prefixBytes, prefix.size - prefixBytes)
                            if (read < 0) break
                            if (read > 0) prefixBytes += read
                        }
                        VideoDownloadRules.validatePrefix(prefix.copyOf(prefixBytes))
                        input.reset()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive(); val n = input.read(buffer); if (n < 0) break
                            if (n == 0) continue
                            count += n; require(count <= limit) { "单个文件最多 2 GB" }; output.write(buffer, 0, n)
                            update(spec.title, if (size > 0) count * 100f / size else 0f, "已下载 ${count / 1024} KB")
                        }
                    } }
                    require(count > 0 && (size < 0 || count == size)) { "下载为空或未完整，请重试" }
                    ensureActive()
                    require(target.renameTo(completed)) { "无法完成下载文件" }
                    return@async
                } finally { active.compareAndSet(conn, null); conn.disconnect() }
            }
            error("下载重定向次数过多")
        }
        try { transfer.await() }
        finally {
            // await is cancellable even while the IO child is blocked in read; disconnect before joining it.
            if (!isActive) withContext(NonCancellable + Dispatchers.IO) { active.getAndSet(null)?.disconnect() }
        }
    }
    private fun update(title: String, progress: Float, text: String) {
        VideoDownloads.publish(VideoDownloadState(true, title, progress.coerceIn(0f, 100f), text))
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastNotice > 1000) {
            lastNotice = now
            getSystemService(NotificationManager::class.java).notify(NOTICE, notification(title, text, progress.toInt()))
        }
    }
    private fun notification(title: String, text: String, progress: Int): Notification {
        val cancel = PendingIntent.getService(this, 1, Intent(this, VideoDownloadService::class.java).setAction("cancel"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(title.take(80))
            .setContentText(text).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(100, progress, progress <= 0).addAction(Notification.Action.Builder(null, "取消", cancel).build()).build()
    }
    override fun onTimeout(startId: Int, fgsType: Int) { work?.cancel(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    companion object {
        private const val CHANNEL = "xingchen-video-download"
        private const val NOTICE = 401
        private fun mime(extension: String): String = when (extension.lowercase()) {
            "mp4", "m4v", "mov" -> "video/mp4"; "mkv" -> "video/x-matroska"; "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"; "flv" -> "video/x-flv"; "3gp" -> "video/3gpp"; "ts" -> "video/mp2t"
            "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"; "flac" -> "audio/flac"; "ogg", "opus", "oga" -> "audio/ogg"
            "aac" -> "audio/aac"; "wav" -> "audio/wav"
            "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"
            "heic" -> "image/heic"; "avif" -> "image/avif"; "gif" -> "image/gif"; "bmp" -> "image/bmp"
            "vtt" -> "text/vtt"; "srt" -> "application/x-subrip"; "ass" -> "text/x-ssa"; "lrc" -> "text/plain"; else -> "application/octet-stream"
        }
    }
}
