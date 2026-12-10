package app.xingchen.toolbox.features

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.database.sqlite.transaction
import app.xingchen.toolbox.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID

/**
 * Dedicated database: never reads or migrates any existing tool's records. Clock changes, receiver
 * callbacks and UI actions share one lock/transaction. Commit precedes alarm and notification effects.
 * AlarmManager is deliberately inexact. Doze/ROM restrictions may delay reminders; no exact-alarm
 * permission, foreground service, wake lock, automatic sound loop or background polling is used.
 */
internal class FocusTimerStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "focus-timer.db", null, 1) {
    private val app = context.applicationContext
    private val lock = Any()
    private val mutableState = MutableStateFlow<FocusTimerState?>(null)
    val state = mutableState.asStateFlow()
    private val mutableReminderIssue = MutableStateFlow<String?>(null)
    val reminderIssue = mutableReminderIssue.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE snapshot (id INTEGER PRIMARY KEY CHECK (id=1), payload TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("暂不支持此专注计时数据版本，请保留记录并更新应用")
    }

    private val bootCount by lazy { runCatching { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT) }.getOrDefault(-1) }
    fun clock(): FocusTimerClock = FocusTimerClock(System.currentTimeMillis(), SystemClock.elapsedRealtime(), bootCount)

    suspend fun refresh(reschedule: Boolean = false): FocusTimerState = mutate(reschedule = reschedule) { state, _ -> state }
    suspend fun configure(config: FocusTimerConfig): FocusTimerState = mutate { state, _ -> FocusTimerLogic.configure(state, config) }
    suspend fun setNotifications(enabled: Boolean): FocusTimerState = mutate { state, _ ->
        state.copy(config = state.config.copy(notificationsEnabled = enabled))
    }
    suspend fun start(kind: FocusTimerKind): FocusTimerState = mutate { state, clock -> FocusTimerLogic.start(state, kind, clock, UUID.randomUUID().toString()) }
    suspend fun pause(kind: FocusTimerKind): FocusTimerState = mutate { state, clock -> FocusTimerLogic.pause(state, kind, clock) }
    suspend fun resume(kind: FocusTimerKind): FocusTimerState = mutate { state, clock -> FocusTimerLogic.resume(state, kind, clock, UUID.randomUUID().toString()) }
    suspend fun reset(kind: FocusTimerKind): FocusTimerState = mutate { state, _ -> FocusTimerLogic.reset(state, kind) }
    suspend fun saveDay(id: String, title: String, date: LocalDate): FocusTimerState = mutate { state, _ -> FocusTimerLogic.saveDay(state, id, title, date) }
    suspend fun deleteDay(id: String): FocusTimerState = mutate { state, _ -> FocusTimerLogic.deleteDay(state, id) }

    suspend fun onAlarm(kind: FocusTimerKind, key: String): FocusTimerState = mutate(
        reschedule = true, expectedAlarm = kind to key
    ) { state, _ -> state }

    private suspend fun mutate(
        reschedule: Boolean = true,
        expectedAlarm: Pair<FocusTimerKind, String>? = null,
        transform: (FocusTimerState, FocusTimerClock) -> FocusTimerState
    ): FocusTimerState = withContext(NonCancellable + Dispatchers.IO) {
        synchronized(lock) {
            val now = clock()
            var before: FocusTimerState? = null
            var notices = emptyList<FocusTimerNotice>()
            var staleAlarm = false
            val next = writableDatabase.transaction {
                val previous = read(this)
                before = previous
                if (expectedAlarm != null && !FocusTimerLogic.acceptsAlarm(previous.timer(expectedAlarm.first), expectedAlarm.second)) {
                    staleAlarm = true
                    return@transaction previous
                }
                val reconciled = FocusTimerLogic.reconcile(previous, now)
                notices = reconciled.notices
                val updated = transform(reconciled.state, now)
                if (updated != previous) {
                    val values = ContentValues().apply { put("id", 1); put("payload", FocusTimerCodec.encode(updated)) }
                    check(insertWithOnConflict("snapshot", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                        "专注计时保存失败，请检查可用空间后重试"
                    }
                }
                updated
            }
            val firstLoad = mutableState.value == null
            mutableState.value = next
            if (!staleAlarm && (reschedule || next != before || firstLoad)) synchronizeAlarms(next, now)
            if (reschedule || next != before || firstLoad) {
                FocusTimerKind.entries.filter { kind ->
                    !next.config.notificationsEnabled || next.timer(kind).status in setOf(FocusTimerStatus.IDLE, FocusTimerStatus.PAUSED) ||
                        before?.timer(kind)?.runId != next.timer(kind).runId
                }.forEach { kind -> runCatching { NotificationManagerCompat.from(app).cancel(7400 + kind.ordinal) } }
            }
            if (!staleAlarm && next.config.notificationsEnabled) notices.forEach(::notify)
            next
        }
    }

    private fun read(db: SQLiteDatabase): FocusTimerState =
        db.query("snapshot", arrayOf("payload"), "id=1", null, null, null, null).use { cursor ->
            if (cursor.moveToFirst()) FocusTimerCodec.decode(cursor.getString(0)) else FocusTimerState()
        }

    private fun synchronizeAlarms(state: FocusTimerState, now: FocusTimerClock) {
        val manager = app.getSystemService(AlarmManager::class.java)
        var issue: String? = null
        FocusTimerKind.entries.forEach { kind ->
            val pending = alarmIntent(kind, null, PendingIntent.FLAG_NO_CREATE)
            try { pending?.let(manager::cancel) } catch (_: RuntimeException) { issue = "旧提醒未能取消；旧回调会核对计时状态，不会触发已取消任务。" }
            val timer = state.timer(kind)
            if (state.config.notificationsEnabled && timer.status == FocusTimerStatus.RUNNING) {
                try {
                    val operation = alarmIntent(kind, timer.alarmKey, PendingIntent.FLAG_UPDATE_CURRENT)!!
                    // ELAPSED_REALTIME survives wall-clock changes during this boot, never use setExact.
                    manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        now.elapsedMs + FocusTimerLogic.remaining(timer, now).coerceAtLeast(1), operation)
                } catch (_: RuntimeException) {
                    issue = "系统未能安排后台提醒。计时已保存，返回页面会按截止时间校正。"
                }
            }
        }
        mutableReminderIssue.value = issue
    }

    private fun alarmIntent(kind: FocusTimerKind, key: String?, flags: Int): PendingIntent? {
        val intent = Intent(app, FocusTimerAlarmReceiver::class.java).setAction(ALARM_ACTION)
            .putExtra("kind", kind.name)
        if (key != null) intent.putExtra("key", key)
        return PendingIntent.getBroadcast(app, kind.ordinal + 7400, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun notify(notice: FocusTimerNotice) {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        runCatching {
            val manager = app.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "专注计时提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "番茄钟阶段与倒计时完成提醒；系统省电策略可能延迟"
            })
            val launch = PendingIntent.getActivity(app, 7400, Intent(app, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("tool_id", "focus_timer")
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            NotificationManagerCompat.from(app).notify(7400 + notice.kind.ordinal,
                NotificationCompat.Builder(app, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle(notice.title).setContentText(notice.text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text)).setContentIntent(launch)
                    .setAutoCancel(true).setOnlyAlertOnce(false).build())
        }.onFailure { mutableReminderIssue.value = "计时已完成，但通知未能显示；请检查系统通知设置。" }
    }

    companion object {
        internal const val ALARM_ACTION = "app.xingchen.toolbox.FOCUS_TIMER_ALARM"
        private const val CHANNEL = "focus_timer_reminders"
        @Volatile private var instance: FocusTimerStore? = null
        fun get(context: Context): FocusTimerStore = instance ?: synchronized(this) {
            instance ?: FocusTimerStore(context.applicationContext).also { instance = it }
        }
    }
}

/** Explicit-only receiver. Stale/cancelled alarms cannot advance a replacement or paused timer. */
class FocusTimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != FocusTimerStore.ALARM_ACTION) return
        val kind = runCatching { FocusTimerKind.valueOf(intent.getStringExtra("kind").orEmpty()) }.getOrNull() ?: return
        val key = intent.getStringExtra("key")?.takeIf { it.length <= 140 } ?: return
        val pending = goAsync()
        FocusTimerReceiverScope.scope.launch {
            try { FocusTimerStore.get(context).onAlarm(kind, key) }
            catch (_: Exception) { /* Preserve database contents; page provides retry and error feedback. */ }
            finally { pending.finish() }
        }
    }
}

/** No polling: re-anchor once after reboot, clock/time-zone changes or an application update. */
class FocusTimerRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED)) return
        val pending = goAsync()
        FocusTimerReceiverScope.scope.launch {
            try { FocusTimerStore.get(context).refresh(reschedule = true) }
            catch (_: Exception) { /* Never reset unreadable records automatically. */ }
            finally { pending.finish() }
        }
    }
}

private object FocusTimerReceiverScope {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
