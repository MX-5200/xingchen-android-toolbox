package app.xingchen.toolbox.features

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import app.xingchen.toolbox.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class XingchenApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        applicationContextRef = applicationContext
        // Diagnostics must never prevent application startup, including missing platform linkage.
        runCatching { CrashReportStore.install(this) }
    }

    companion object {
        @Volatile private var applicationContextRef: Context? = null
        fun appContext(): Context = applicationContextRef ?: error("应用尚未初始化")
    }
}

/** App-private, bounded reports; never uploads automatically or interferes with Android's crash handling. */
object CrashReportStore {
    private const val PREFS = "crash_report_state"
    private const val FATAL = "last-crash.txt"
    private const val DIAGNOSTIC = "last-diagnostic.txt"
    private val installed = AtomicBoolean(false)
    private val handling = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        runCatching {
            val app = context.applicationContext ?: context
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                if (handling.compareAndSet(false, true)) {
                    runCatching { save(app, FATAL, report("未捕获异常", thread.name, CrashReportCodec.throwable(error))) }
                }
                try {
                    previous?.uncaughtException(thread, error)
                } finally {
                    // An uncaught exception must not leave a partially broken process running.
                    runCatching { android.os.Process.killProcess(android.os.Process.myPid()) }
                    kotlin.system.exitProcess(10)
                }
            }
        }.onFailure { installed.set(false) }
    }

    fun recordDiagnostic(context: Context, operation: String, error: Throwable) {
        runCatching { save(context.applicationContext, DIAGNOSTIC, report(operation, Thread.currentThread().name, CrashReportCodec.throwable(error))) }
    }

    fun pending(context: Context): String? = runCatching {
        importSystemExit(context)
        val report = read(context, FATAL) ?: return@runCatching null
        report.takeIf { fingerprint(it) != context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("acknowledged", null) }
    }.getOrNull()

    fun latest(context: Context): String? = runCatching {
        listOf(FATAL, DIAGNOSTIC).map { File(context.filesDir, it) }.filter { it.isFile }
            .sortedByDescending { it.lastModified() }.firstNotNullOfOrNull { read(context, it.name) }
    }.getOrNull()

    /** Return success only when confirmation is durable; the UI retains an unconfirmed report. */
    fun acknowledge(context: Context, report: String): Boolean = runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("acknowledged", fingerprint(report)).commit()
    }.getOrDefault(false)

    private fun fingerprint(report: String): String = MessageDigest.getInstance("SHA-256")
        .digest(report.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun read(context: Context, name: String): String? = runCatching {
        val file = File(context.filesDir, name)
        if (!file.isFile) null else file.inputStream().bufferedReader().use { reader ->
            val buffer = CharArray(CrashReportCodec.MAX_REPORT_CHARS + 4096)
            var count = 0
            while (count < buffer.size) {
                val size = reader.read(buffer, count, buffer.size - count)
                if (size < 0) break
                count += size
            }
            // Re-sanitize legacy reports as well; never expose an older, less strict stored format.
            CrashReportCodec.sanitize(String(buffer, 0, count)).takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    @Synchronized
    private fun save(context: Context, name: String, text: String) {
        val file = android.util.AtomicFile(File(context.filesDir, name))
        val output = file.startWrite()
        try {
            output.write(CrashReportCodec.sanitize(text).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Throwable) {
            runCatching { file.failWrite(output) }
            throw error
        }
    }

    private fun report(kind: String, thread: String, detail: String, time: Long = System.currentTimeMillis()): String = buildString {
        appendLine("星辰故障报告")
        appendLine("版本：${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("发生时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date(time))}")
        appendLine("系统：Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
        appendLine("设备：${Build.MANUFACTURER} ${Build.MODEL} / ${Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("类型：$kind")
        appendLine("线程：$thread")
        appendLine("报告已尝试隐藏链接、邮箱、凭据和存储路径；分享前请检查内容。")
        appendLine()
        append(detail)
    }

    @Synchronized
    private fun importSystemExit(context: Context) {
        // API 30+ can describe native crashes and ANRs which Java's uncaught handler cannot catch.
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastChecked = prefs.getLong("system_exit_timestamp", 0)
            val manager = context.getSystemService(ActivityManager::class.java) ?: return@runCatching
            val exits = manager.getHistoricalProcessExitReasons(context.packageName, 0, 5)
            val latestTimestamp = exits.maxOfOrNull { it.timestamp } ?: return@runCatching
            // A repeated/older system snapshot must neither rewrite a report nor move the watermark back.
            if (latestTimestamp <= lastChecked) return@runCatching
            val exit = exits.filter {
                it.timestamp > lastChecked && it.reason in setOf(
                    android.app.ApplicationExitInfo.REASON_CRASH,
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
                    android.app.ApplicationExitInfo.REASON_ANR
                )
            }.maxByOrNull { it.timestamp }
            val fatal = File(context.filesDir, FATAL)
            // Java's handler may already have saved this crash with a more useful stack trace.
            if (exit != null && (!fatal.exists() || fatal.lastModified() + 5000 < exit.timestamp)) {
                val reason = when (exit.reason) {
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "原生崩溃"
                    android.app.ApplicationExitInfo.REASON_ANR -> "应用无响应"
                    else -> "系统记录的崩溃"
                }
                // System descriptions are useful even when Android does not retain a readable trace.
                val detail = buildString {
                    appendLine("系统退出原因：$reason (${exit.reason})")
                    appendLine("退出状态：${exit.status}")
                    appendLine(exit.description.orEmpty())
                    appendLine("完整调用栈可能不可用；应用内异常记录从安装此版本后开始保存。")
                }
                val imported = CrashReportCodec.sanitize(report(reason, exit.processName.orEmpty(), detail, exit.timestamp))
                // Also deduplicate if a prior save succeeded but writing its preference watermark failed.
                if (read(context, FATAL) != imported) save(context, FATAL, imported)
            }
            prefs.edit().putLong("system_exit_timestamp", latestTimestamp).commit()
        }
    }
}
