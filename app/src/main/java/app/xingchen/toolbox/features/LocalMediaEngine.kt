package app.xingchen.toolbox.features

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.OpenableColumns
import com.yausername.ffmpeg.FFmpeg
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Local, bounded SAF media work. Does not invoke YoutubeDL or evaluate shell commands.
 *
 * Runtime contract verified against youtubedl-android tag 0.18.1:
 * FFmpeg.init extracts nativeLibraryDir/libffmpeg.zip.so into
 * noBackupFilesDir/youtubedl-android/packages/ffmpeg; YoutubeDL's own LD_LIBRARY_PATH
 * explicitly includes that directory's usr/lib. The wrapper exposes init, not execute.
 * Sources:
 * https://github.com/yausername/youtubedl-android/blob/0.18.1/ffmpeg/src/main/java/com/yausername/ffmpeg/FFmpeg.kt
 * https://github.com/yausername/youtubedl-android/blob/0.18.1/library/src/main/java/com/yausername/youtubedl_android/YoutubeDL.kt
 *
 * We additionally verify the installed executable/library directory and encoder table
 * at runtime; static packaging or JVM tests cannot establish Android execution support.
 */
object LocalMediaEngine {
    private val operationMutex = Mutex()
    private const val OUTPUT_ROOT = "xingchen-media"
    private const val TASK_ROOT = "xingchen-local-media-tasks"

    suspend fun inspect(context: Context, uri: Uri, progress: (LocalMediaProgress) -> Unit = {}): LocalMediaInfo = translated(context) {
        withWork(context) { work ->
            val name = sourceName(context, uri)
            stage(context, uri, work, progress)
            progress(LocalMediaProgress("正在检查时长与轨道"))
            val info = readInfo(work.input, name)
            LocalMediaLogic.validateSource(info)
            currentCoroutineContext().ensureActive()
            info
        }
    }

    suspend fun generate(context: Context, uri: Uri, request: LocalMediaRequest,
                         progress: (LocalMediaProgress) -> Unit = {}): MediaOutput = translated(context) {
        var published: File? = null
        var delivered = false
        try {
            val output = withWork(context) { work ->
                val name = sourceName(context, uri)
                stage(context, uri, work, progress)
                // Reinspect the actual copy: the selected provider file may have changed since preview.
                progress(LocalMediaProgress("正在检查输入文件"))
                val source = readInfo(work.input, name)
                val plan = LocalMediaLogic.plan(source, request)
                progress(LocalMediaProgress("正在初始化本机 FFmpeg"))
                val runtime = runtime(context)
                val encoders = runProcess(runtime, listOf("-hide_banner", "-encoders"), work.directory, timeoutMs = 20_000).text
                val missing = LocalMediaLogic.requiredEncoders(plan) - LocalMediaLogic.encoders(encoders)
                require(missing.isEmpty()) { "当前 FFmpeg 不含所需编码器：${missing.joinToString()}；本次未生成结果" }
                if (request.operation == LocalMediaOperation.VIDEO_GIF) {
                    val filters = runProcess(runtime, listOf("-hide_banner", "-filters"), work.directory, timeoutMs = 20_000).text
                    val available = filters.lineSequence().mapNotNull {
                        Regex("^\\s*[TSC.]{3}\\s+([a-z0-9_]+)\\s+.*$").matchEntire(it)?.groupValues?.get(1)
                    }.toSet()
                    require(available.containsAll(setOf("fps", "scale", "split", "palettegen", "paletteuse"))) { "当前 FFmpeg 缺少 GIF 调色或缩放组件，未生成结果" }
                }
                val temporary = work.output(plan.extension)
                progress(LocalMediaProgress("正在${request.operation.label}", 0, plan.durationMs))
                val encoded = runProcess(runtime, LocalMediaLogic.arguments(plan, work.input.absolutePath, temporary.absolutePath),
                    work.directory, output = temporary, outputLimit = plan.maxOutputBytes) { line ->
                    LocalMediaLogic.progressTime(line)?.let {
                        progress(LocalMediaProgress("正在${request.operation.label}", it.coerceAtMost(plan.durationMs), plan.durationMs))
                    }
                }
                require(encoded.finished) { "FFmpeg 未报告任务正常结束，未交付输出文件" }
                LocalMediaLogic.validateOutputBytes(temporary.length(), plan.maxOutputBytes)
                currentCoroutineContext().ensureActive()
                progress(LocalMediaProgress("正在完整解码校验，请稍候"))
                // A zero exit from the encoder or merely nonempty bytes is insufficient (e.g. -fs cutoff).
                runProcess(runtime, LocalMediaLogic.verificationArguments(temporary.absolutePath), work.directory,
                    output = temporary, outputLimit = plan.maxOutputBytes)
                var resultWidth = plan.width
                var resultHeight = plan.height
                if (request.operation == LocalMediaOperation.VIDEO_GIF) {
                    validateGif(temporary, plan)
                } else {
                    val verified = readInfo(temporary, "输出文件")
                    LocalMediaLogic.validateDuration(verified.durationMs, plan.durationMs)
                    if (request.operation.needsVideo) {
                        require(verified.hasVideo && verified.width == plan.width && verified.height == plan.height) { "输出视频尺寸或轨道不符合参数，未交付结果" }
                        require(!plan.hasAudio || verified.hasAudio) { "输出音轨不完整，未交付结果" }
                        resultWidth = verified.width; resultHeight = verified.height
                    } else require(verified.hasAudio && !verified.hasVideo) { "输出音频轨道不符合参数，未交付结果" }
                }
                currentCoroutineContext().ensureActive()
                val target = work.publish(context, temporary)
                published = target
                val comparison = if (target.length() < source.bytes) "体积比原文件减少 ${((source.bytes - target.length()) * 100.0 / source.bytes).toInt()}%" else "输出可能比原文件更大"
                val note = "片段 ${LocalMediaLogic.formatTime(request.startMs)}–${LocalMediaLogic.formatTime(request.startMs + plan.durationMs)}；" +
                    "输入 ${source.bytes} 字节 → 输出 ${target.length()} 字节，$comparison。" +
                    if (request.operation == LocalMediaOperation.VIDEO_GIF) "${plan.width}×${plan.height}，${request.gifFps} fps，无声音；已完成解码和 GIF 结构校验。"
                    else "已重新编码并完整解码校验，不保留原章节和私有元数据；原文件未修改。"
                progress(LocalMediaProgress("处理完成", plan.durationMs, plan.durationMs))
                MediaOutput(target, plan.mime, "星辰-${request.operation.label}.${plan.extension}", resultWidth, resultHeight, note)
            }
            currentCoroutineContext().ensureActive()
            delivered = true
            output
        } finally {
            // Includes prompt cancellation while returning from Dispatchers.IO after publication.
            if (!delivered) published?.let { deletePublished(context, it) }
        }
    }

    private data class Runtime(val binary: File, val libraries: File)

    private suspend fun runtime(context: Context): Runtime {
        require(app.xingchen.toolbox.BuildConfig.BUNDLED_MEDIA_ENGINE) { "精简版不含 FFmpeg 转码组件，请安装标准版使用本地影音处理；音频无损提取仍可使用。" }
        currentCoroutineContext().ensureActive()
        runInterruptible(Dispatchers.IO) { FFmpeg.init(context.applicationContext) }
        currentCoroutineContext().ensureActive()
        val native = File(context.applicationInfo.nativeLibraryDir).canonicalFile
        val binary = File(native, "libffmpeg.so").canonicalFile
        require(binary.parentFile == native && binary.isFile && binary.length() > 0 && binary.canExecute()) {
            "安装包中的本机 FFmpeg 可执行组件缺失或不可执行，请保留故障报告"
        }
        val noBackup = context.noBackupFilesDir.canonicalFile
        val expected = File(noBackup, "youtubedl-android/packages/ffmpeg/usr/lib")
        val libs = expected.canonicalFile
        require(libs.path.startsWith(noBackup.path + File.separator) && libs.isDirectory &&
            libs.listFiles().orEmpty().any { it.isFile && it.name.contains(".so") && it.length() > 0 }) {
            "本机 FFmpeg 动态库未完整初始化，请保留故障报告；未清除其他应用数据"
        }
        return Runtime(binary, libs)
    }

    private data class ProcessResult(val text: String, val finished: Boolean)

    /** Cancellation kills and reaps this exact process before any task files are removed. */
    private suspend fun runProcess(runtime: Runtime, args: List<String>, directory: File,
                                   output: File? = null, outputLimit: Long = LocalMediaLogic.MAX_OUTPUT_BYTES,
                                   timeoutMs: Long = LocalMediaLogic.MAX_PROCESS_MS,
                                   onLine: (String) -> Unit = {}): ProcessResult = coroutineScope {
        currentCoroutineContext().ensureActive()
        val builder = ProcessBuilder(listOf(runtime.binary.absolutePath) + args).directory(directory).redirectErrorStream(true)
        builder.environment().apply {
            this["LD_LIBRARY_PATH"] = runtime.libraries.absolutePath + ":" + runtime.binary.parentFile!!.absolutePath
            this["TMPDIR"] = directory.absolutePath
            this["HOME"] = directory.absolutePath
            // FFmpeg receives local inputs only; no inherited network proxy or shell configuration is needed.
            remove("http_proxy"); remove("https_proxy"); remove("HTTP_PROXY"); remove("HTTPS_PROXY")
        }
        val process = builder.start()
        val started = SystemClock.elapsedRealtime()
        try {
            process.outputStream.close()
            val reader = async(Dispatchers.IO) {
                val task = currentCoroutineContext()
                runInterruptible(Dispatchers.IO) {
                    val text = StringBuilder()
                    val line = StringBuilder()
                    var finished = false
                    fun consumeLine() {
                        val value = line.toString().trimEnd('\r')
                        if (value == "progress=end") finished = true
                        onLine(value)
                        text.append(value).append('\n')
                        if (text.length > 96 * 1024) text.delete(0, text.length - 96 * 1024)
                        line.setLength(0)
                    }
                    process.inputStream.use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            task.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            // Progress/capability keys are ASCII; a bounded diagnostic tail may replace split UTF-8.
                            String(buffer, 0, count, Charsets.UTF_8).forEach { ch ->
                                if (ch == '\n') consumeLine() else if (line.length < 2048) line.append(ch)
                            }
                        }
                    }
                    if (line.isNotEmpty()) consumeLine()
                    ProcessResult(text.toString(), finished)
                }
            }
            val monitor = launch {
                while (true) {
                    delay(200)
                    require(SystemClock.elapsedRealtime() - started <= timeoutMs) { "本机影音任务超时，请缩短片段或降低尺寸" }
                    require(output == null || output.length() < outputLimit) { "输出超过体积上限，请缩短片段或降低参数" }
                    require(directory.usableSpace > 4L * 1024 * 1024) { "缓存空间不足，任务已停止；请释放空间后重试" }
                }
            }
            try {
                val code = runInterruptible(Dispatchers.IO) { process.waitFor() }
                val result = reader.await()
                require(code == 0) { "FFmpeg 处理失败（退出码 $code）：${safeProcessError(result.text)}" }
                currentCoroutineContext().ensureActive()
                result
            } finally {
                monitor.cancel()
            }
        } finally {
            // Executed within coroutineScope, before it waits for the pipe reader's cancellation.
            withContext(NonCancellable + Dispatchers.IO) {
                if (process.isAlive) {
                    process.destroy()
                    if (!process.waitFor(350, TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly()
                        process.waitFor(5, TimeUnit.SECONDS)
                    }
                }
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
                runCatching { process.outputStream.close() }
                check(!process.isAlive) { "无法停止本机 FFmpeg 进程；本次结果未交付" }
            }
        }
    }

    private fun safeProcessError(text: String): String = text.lineSequence()
        .filterNot { it.startsWith("out_time") || it.startsWith("progress=") || it.startsWith("total_size=") }
        .filter { it.isNotBlank() }.takeLastLines(4).joinToString(" · ")
        .replace(Regex("(?:https?|file|content)://\\S+"), "[地址]")
        .replace(Regex("/[A-Za-z0-9_./%+-]+"), "[任务路径]").take(500)
        .ifBlank { "当前文件、轨道或编码格式不受支持" }

    private fun Sequence<String>.takeLastLines(count: Int): List<String> {
        val result = ArrayDeque<String>()
        forEach { line -> if (result.size == count) result.removeFirst(); result.addLast(line) }
        return result.toList()
    }

    private suspend fun sourceName(context: Context, uri: Uri): String {
        currentCoroutineContext().ensureActive()
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0)?.take(240) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "所选媒体"
    }

    private suspend fun stage(context: Context, uri: Uri, work: Work, progress: (LocalMediaProgress) -> Unit) = coroutineScope {
        require(uri.scheme == "content") { "请通过系统文件选择器选择本机媒体文件，不支持网络链接" }
        currentCoroutineContext().ensureActive()
        progress(LocalMediaProgress("正在复制只读输入", bytes = true))
        val signal = CancellationSignal()
        val descriptor = context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
            ?: throw IllegalArgumentException("无法打开所选文件，请重新授权")
        try {
            val declaredSize = descriptor.length.takeIf { it >= 0 }
            require(declaredSize == null || declaredSize <= LocalMediaLogic.MAX_INPUT_BYTES) { "输入超过 512 MiB，请先选择较小的文件" }
            val copier = async(Dispatchers.IO) {
                val task = currentCoroutineContext()
                runInterruptible(Dispatchers.IO) {
                    descriptor.createInputStream().use { input ->
                        work.input.outputStream().use { output ->
                            LocalMediaLogic.copyInput(input, output, { task.ensureActive() }) { read ->
                                progress(LocalMediaProgress("正在复制只读输入", read, declaredSize?.takeIf { it > 0 }, bytes = true))
                            }
                        }
                    }
                }
            }
            try { copier.await() }
            finally {
                if (!isActive) {
                    signal.cancel()
                    runCatching { descriptor.close() }
                }
            }
            currentCoroutineContext().ensureActive()
        } finally { runCatching { descriptor.close() } }
    }

    private suspend fun readInfo(file: File, name: String): LocalMediaInfo {
        currentCoroutineContext().ensureActive()
        val metadata = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        try {
            metadata.setDataSource(file.absolutePath)
            extractor.setDataSource(file.absolutePath)
            require(extractor.trackCount in 1..32) { "文件轨道数量无效或过多" }
            var videoMime = ""
            var audioMime = ""
            var width = 0
            var height = 0
            var trackDurationUs = 0L
            for (index in 0 until extractor.trackCount) {
                currentCoroutineContext().ensureActive()
                val format = extractor.getTrackFormat(index)
                require(!format.containsKey("crypto-default-iv-size") && !format.containsKey("crypto-key")) { "不支持加密媒体轨道" }
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && videoMime.isEmpty()) {
                    videoMime = mime
                    width = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else 0
                    height = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else 0
                }
                if (mime.startsWith("audio/") && audioMime.isEmpty()) audioMime = mime
                if (format.containsKey(MediaFormat.KEY_DURATION)) trackDurationUs = maxOf(trackDurationUs, format.getLong(MediaFormat.KEY_DURATION))
            }
            val duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: (trackDurationUs / 1000)
            val rotation = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (videoMime.isNotEmpty()) {
                if (width <= 0) width = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                if (height <= 0) height = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            }
            currentCoroutineContext().ensureActive()
            return LocalMediaInfo(name, file.length(), duration, width, height, rotation, videoMime.isNotEmpty(), audioMime.isNotEmpty(), videoMime, audioMime)
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { throw IllegalArgumentException("无法读取媒体信息：文件可能损坏、加密或不受系统支持", error) }
        finally { runCatching { extractor.release() }; runCatching { metadata.release() } }
    }

    /** Structural completeness plus frame/duration checks, following a successful full FFmpeg decode. */
    private suspend fun validateGif(file: File, plan: LocalMediaPlan) {
        val task = currentCoroutineContext()
        file.inputStream().buffered().use { input ->
            fun byte(): Int { task.ensureActive(); return input.read().also { require(it >= 0) { "GIF 数据不完整" } } }
            fun word(): Int = byte() or (byte() shl 8)
            fun skip(length: Int) { repeat(length) { byte() } }
            fun subBlocks(): Int {
                var total = 0
                while (true) {
                    val size = byte(); if (size == 0) return total
                    skip(size); total += size
                }
            }
            val header = ByteArray(6) { byte().toByte() }.toString(Charsets.US_ASCII)
            require(header in setOf("GIF87a", "GIF89a")) { "输出不是有效 GIF" }
            require(word() == plan.width && word() == plan.height) { "GIF 尺寸与参数不一致" }
            val packed = byte(); skip(2)
            if (packed and 0x80 != 0) skip(3 * (1 shl ((packed and 7) + 1)))
            var frames = 0
            var centiseconds = 0L
            var delay = 0
            while (true) {
                when (byte()) {
                    0x3B -> break
                    0x21 -> {
                        if (byte() == 0xF9) {
                            require(byte() == 4) { "GIF 控制块无效" }
                            byte(); delay = word(); byte(); require(byte() == 0) { "GIF 控制块不完整" }
                        } else subBlocks()
                    }
                    0x2C -> {
                        val left = word(); val top = word(); val width = word(); val height = word()
                        require(width > 0 && height > 0 && left + width <= plan.width && top + height <= plan.height) { "GIF 帧尺寸无效" }
                        val flags = byte()
                        if (flags and 0x80 != 0) skip(3 * (1 shl ((flags and 7) + 1)))
                        require(byte() in 2..8 && subBlocks() > 0) { "GIF 帧缺少有效图像数据" }
                        frames++; centiseconds += delay; delay = 0
                        require(frames <= LocalMediaLogic.MAX_GIF_FRAMES + 2) { "GIF 帧数量超过安全上限" }
                    }
                    else -> throw IllegalArgumentException("GIF 包含未识别或损坏的数据块")
                }
            }
            require(input.read() == -1 && frames > 0) { "GIF 不完整或含异常尾部数据" }
            LocalMediaLogic.validateDuration(centiseconds * 10, plan.durationMs)
        }
    }

    private suspend fun <T> withWork(context: Context, block: suspend (Work) -> T): T = withContext(Dispatchers.IO) {
        check(operationMutex.tryLock()) { "已有本机影音任务在运行，请先完成或取消" }
        try {
            currentCoroutineContext().ensureActive()
            val work = Work(context.applicationContext)
            try { block(work) } finally { work.cleanup() }
        } finally { operationMutex.unlock() }
    }

    private class Work(context: Context) {
        private val cache = context.cacheDir.canonicalFile
        private val root = File(cache, TASK_ROOT).also {
            require(it.canonicalFile.parentFile == cache) { "任务缓存目录异常" }
            check(it.isDirectory || it.mkdirs()) { "无法创建任务缓存目录" }
        }.canonicalFile
        val directory: File = File(root, UUID.randomUUID().toString()).also {
            require(it.canonicalFile.parentFile == root && !it.exists()) { "任务目录异常" }
            check(it.mkdir()) { "无法创建独立任务目录" }
        }.canonicalFile
        val input = File(directory, "input.bin").also { check(it.createNewFile()) { "无法建立输入副本" } }
        private var result: File? = null

        fun output(extension: String): File {
            require(extension in setOf("mp4", "gif", "mp3", "m4a"))
            check(result == null)
            return File(directory, "output.$extension").also {
                require(it.canonicalFile.parentFile == directory && !it.exists()) { "输出任务路径异常" }
                result = it
            }
        }

        fun publish(context: Context, file: File): File {
            require(file == result && file.canonicalFile.parentFile == directory && file.isFile) { "任务输出位置异常" }
            val root = File(context.cacheDir.canonicalFile, OUTPUT_ROOT)
            require(root.canonicalFile.parentFile == cache) { "结果缓存目录异常" }
            check(root.isDirectory || root.mkdirs()) { "无法创建结果缓存目录" }
            val target = File(root.canonicalFile, "${UUID.randomUUID()}.${file.extension}")
            require(target.canonicalFile.parentFile == root.canonicalFile && !target.exists()) { "结果文件路径异常" }
            check(file.renameTo(target)) { "无法保留已完成结果，请检查缓存空间" }
            return target
        }

        fun cleanup() {
            // Only exact files this task created. Never recursively scan/delete user media or other tasks.
            listOfNotNull(input, result).forEach { file ->
                if (runCatching { file.canonicalFile.parentFile == directory && file.isFile }.getOrDefault(false)) runCatching { file.delete() }
            }
            if (runCatching { directory.canonicalFile.parentFile == root && directory.name.matches(Regex("[a-f0-9-]{36}")) }.getOrDefault(false)) runCatching { directory.delete() }
        }
    }

    private fun deletePublished(context: Context, file: File) {
        if (runCatching { file.canonicalFile.parentFile == File(context.cacheDir, OUTPUT_ROOT).canonicalFile && file.isFile }.getOrDefault(false)) runCatching { file.delete() }
    }

    private suspend fun <T> translated(context: Context, block: suspend () -> T): T = try { block() }
    catch (cancel: CancellationException) { throw cancel }
    catch (error: LinkageError) {
        CrashReportStore.recordDiagnostic(context, "本机影音组件加载", error)
        throw IllegalArgumentException("本机 FFmpeg 组件无法加载，已保存脱敏故障报告；没有交付不完整结果", error)
    } catch (error: SecurityException) {
        throw IllegalArgumentException("文件授权已失效，请通过系统选择器重新选择", error)
    } catch (error: IOException) {
        CrashReportStore.recordDiagnostic(context, "本机影音读写或进程启动", error)
        throw IllegalArgumentException("影音文件读写或 FFmpeg 启动失败，请检查可用空间与组件状态", error)
    }
}
