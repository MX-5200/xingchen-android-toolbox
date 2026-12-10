package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.time.DateTimeException
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** No Android APIs: callers supply both clocks and the Android boot counter. */
data class FocusTimerClock(val wallMs: Long, val elapsedMs: Long, val bootCount: Int = -1)
enum class FocusTimerKind { POMODORO, COUNTDOWN }
enum class FocusTimerStatus { IDLE, RUNNING, PAUSED, FINISHED }
enum class FocusTimerPhase { WORK, BREAK, COUNTDOWN }
enum class FocusDaySort { UPCOMING, DATE, TITLE }

data class FocusTimerConfig(
    val workMinutes: Int = 25,
    val breakMinutes: Int = 5,
    val rounds: Int = 4,
    val countdownSeconds: Int = 300,
    val notificationsEnabled: Boolean = false
)

data class FocusTimerSession(
    val kind: FocusTimerKind,
    val status: FocusTimerStatus = FocusTimerStatus.IDLE,
    val phase: FocusTimerPhase = if (kind == FocusTimerKind.POMODORO) FocusTimerPhase.WORK else FocusTimerPhase.COUNTDOWN,
    val round: Int = 1,
    val completedRounds: Int = 0,
    val durationMs: Long = if (kind == FocusTimerKind.POMODORO) 25 * 60_000L else 300_000L,
    val remainingMs: Long = durationMs,
    val wallDeadlineMs: Long = 0,
    val elapsedDeadlineMs: Long = 0,
    val anchorElapsedMs: Long = 0,
    val bootCount: Int = -1,
    val runId: String = ""
) {
    val active: Boolean get() = status == FocusTimerStatus.RUNNING || status == FocusTimerStatus.PAUSED
    val alarmKey: String get() = "$runId:${phase.name}:$round"
}

data class FocusCountdownDay(val id: String, val title: String, val date: LocalDate)
data class FocusTimerState(
    val config: FocusTimerConfig = FocusTimerConfig(),
    val pomodoro: FocusTimerSession = FocusTimerSession(FocusTimerKind.POMODORO),
    val countdown: FocusTimerSession = FocusTimerSession(FocusTimerKind.COUNTDOWN),
    val days: List<FocusCountdownDay> = emptyList()
) {
    fun timer(kind: FocusTimerKind): FocusTimerSession = if (kind == FocusTimerKind.POMODORO) pomodoro else countdown
    fun withTimer(timer: FocusTimerSession): FocusTimerState =
        if (timer.kind == FocusTimerKind.POMODORO) copy(pomodoro = timer) else copy(countdown = timer)
}

data class FocusTimerNotice(val kind: FocusTimerKind, val title: String, val text: String)
data class FocusTimerReconciliation(val state: FocusTimerState, val notices: List<FocusTimerNotice>)

/**
 * Same boot: elapsedRealtime is authoritative, even if the wall clock/time zone changes.
 * After reboot (or when BOOT_COUNT is unavailable): persisted wall deadline is the best available
 * estimate. A backward clock change may not extend the current phase beyond its saved remaining
 * duration. The first reconciliation anchors the timer to the new monotonic clock again.
 * Missed Pomodoro phases advance on the original timeline, with one combined notice per timer.
 */
object FocusTimerLogic {
    const val MAX_DAYS = 200
    const val MAX_TITLE_CHARS = 60
    const val MAX_COUNTDOWN_SECONDS = 86_400
    private const val MAX_CLOCK_MS = 253_402_300_799_000L

    fun validateConfig(config: FocusTimerConfig) {
        require(config.workMinutes in 1..180) { "工作时长须为 1–180 分钟" }
        require(config.breakMinutes in 1..60) { "休息时长须为 1–60 分钟" }
        require(config.rounds in 1..12) { "番茄钟须为 1–12 轮" }
        require(config.countdownSeconds in 1..MAX_COUNTDOWN_SECONDS) { "倒计时须为 1 秒至 24 小时" }
    }

    fun normalizeTitle(input: String): String {
        require(input.none(::unsafe)) { "标题不能包含控制字符或换行" }
        val title = input.trim()
        require(title.isNotBlank() && title.length <= MAX_TITLE_CHARS) { "标题须为 1–$MAX_TITLE_CHARS 个字符" }
        return title
    }

    fun parseDate(text: String): LocalDate {
        require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(text)) { "日期请使用 YYYY-MM-DD 格式" }
        val date = try { LocalDate.parse(text) } catch (error: DateTimeException) {
            throw IllegalArgumentException("日期无效", error)
        }
        require(date.year in 1900..9999) { "年份须为 1900–9999" }
        return date
    }

    fun configure(state: FocusTimerState, config: FocusTimerConfig): FocusTimerState {
        validateConfig(config)
        val changedPomodoro = state.config.workMinutes != config.workMinutes ||
            state.config.breakMinutes != config.breakMinutes || state.config.rounds != config.rounds
        val changedCountdown = state.config.countdownSeconds != config.countdownSeconds
        require(!changedPomodoro || !state.pomodoro.active) { "请先重置番茄钟，再修改工作、休息与轮数" }
        require(!changedCountdown || !state.countdown.active) { "请先重置倒计时，再修改时长" }
        return state.copy(config = config,
            pomodoro = if (changedPomodoro) idle(FocusTimerKind.POMODORO, config) else state.pomodoro,
            countdown = if (changedCountdown) idle(FocusTimerKind.COUNTDOWN, config) else state.countdown)
    }

    fun start(state: FocusTimerState, kind: FocusTimerKind, clock: FocusTimerClock, runId: String): FocusTimerState {
        require(!state.timer(kind).active) { "计时已在运行或暂停，请继续或重置" }
        validId(runId)
        return state.withTimer(anchor(idle(kind, state.config).copy(status = FocusTimerStatus.RUNNING, runId = runId), clock))
    }

    fun pause(state: FocusTimerState, kind: FocusTimerKind, clock: FocusTimerClock): FocusTimerState {
        val reconciled = reconcile(state, clock).state
        val timer = reconciled.timer(kind)
        if (timer.status != FocusTimerStatus.RUNNING) return reconciled
        return reconciled.withTimer(timer.copy(status = FocusTimerStatus.PAUSED,
            remainingMs = remaining(timer, clock), wallDeadlineMs = 0, elapsedDeadlineMs = 0,
            anchorElapsedMs = 0, bootCount = -1))
    }

    fun resume(state: FocusTimerState, kind: FocusTimerKind, clock: FocusTimerClock, runId: String): FocusTimerState {
        val timer = state.timer(kind)
        require(timer.status == FocusTimerStatus.PAUSED) { "只有暂停的计时可以继续" }
        validId(runId)
        return state.withTimer(anchor(timer.copy(status = FocusTimerStatus.RUNNING, runId = runId), clock))
    }

    fun reset(state: FocusTimerState, kind: FocusTimerKind): FocusTimerState = state.withTimer(idle(kind, state.config))

    fun remaining(timer: FocusTimerSession, clock: FocusTimerClock): Long = when (timer.status) {
        FocusTimerStatus.RUNNING -> rawRemaining(timer, clock).coerceIn(0, timer.durationMs)
        FocusTimerStatus.FINISHED -> 0
        else -> timer.remainingMs
    }

    fun progress(timer: FocusTimerSession, clock: FocusTimerClock): Float =
        (1.0 - remaining(timer, clock).toDouble() / timer.durationMs).coerceIn(0.0, 1.0).toFloat()

    fun formatRemaining(milliseconds: Long): String {
        val safe = milliseconds.coerceAtLeast(0)
        val seconds = safe / 1000L + if (safe % 1000L == 0L) 0L else 1L
        return if (seconds >= 3600) String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    }

    fun reconcile(state: FocusTimerState, clock: FocusTimerClock): FocusTimerReconciliation {
        validateConfig(state.config)
        validateClock(clock)
        var updated = state
        val notices = mutableListOf<FocusTimerNotice>()
        FocusTimerKind.entries.forEach { kind ->
            val original = updated.timer(kind)
            if (original.status != FocusTimerStatus.RUNNING) return@forEach
            var timer = original
            var left = rawRemaining(timer, clock)
            var passed = 0
            // At most 23 phases for 12 rounds; never loop proportional to time spent away.
            while (left <= 0 && timer.status == FocusTimerStatus.RUNNING) {
                passed++
                if (kind == FocusTimerKind.COUNTDOWN ||
                    (timer.phase == FocusTimerPhase.WORK && timer.round >= state.config.rounds)) {
                    timer = timer.copy(status = FocusTimerStatus.FINISHED, remainingMs = 0,
                        completedRounds = if (kind == FocusTimerKind.POMODORO) state.config.rounds else 0,
                        wallDeadlineMs = 0, elapsedDeadlineMs = 0, anchorElapsedMs = 0, bootCount = -1)
                } else {
                    val nextPhase = if (timer.phase == FocusTimerPhase.WORK) FocusTimerPhase.BREAK else FocusTimerPhase.WORK
                    val duration = if (nextPhase == FocusTimerPhase.BREAK) state.config.breakMinutes * 60_000L else state.config.workMinutes * 60_000L
                    timer = timer.copy(phase = nextPhase,
                        round = timer.round + if (nextPhase == FocusTimerPhase.WORK) 1 else 0,
                        completedRounds = if (nextPhase == FocusTimerPhase.BREAK) timer.round else timer.completedRounds,
                        durationMs = duration, remainingMs = duration)
                    left += duration
                }
            }
            val wallClockChanged = sameBoot(original, clock) &&
                kotlin.math.abs((original.wallDeadlineMs - clock.wallMs) - rawRemaining(original, clock)) > 2_000L
            if (timer.status == FocusTimerStatus.RUNNING && (passed > 0 || !sameBoot(original, clock) || wallClockChanged)) {
                timer = anchor(timer.copy(remainingMs = left.coerceIn(1, timer.durationMs)), clock)
            }
            updated = updated.withTimer(timer)
            if (passed > 0) {
                val title = if (kind == FocusTimerKind.COUNTDOWN) "倒计时结束" else if (timer.status == FocusTimerStatus.FINISHED) "番茄钟已完成" else "番茄钟进入下一阶段"
                val text = if (kind == FocusTimerKind.COUNTDOWN) "设定的时间已到。"
                else if (timer.status == FocusTimerStatus.FINISHED) "已完成 ${state.config.rounds} 轮专注。"
                else "第 ${timer.round}/${state.config.rounds} 轮 · ${if (timer.phase == FocusTimerPhase.BREAK) "休息" else "专注"} ${formatRemaining(left)}"
                notices += FocusTimerNotice(kind, title, if (passed > 1) "离开期间已经过 $passed 个阶段。$text" else text)
            }
        }
        return FocusTimerReconciliation(updated, notices)
    }

    fun acceptsAlarm(timer: FocusTimerSession, key: String): Boolean =
        timer.status == FocusTimerStatus.RUNNING && timer.alarmKey == key

    fun saveDay(state: FocusTimerState, id: String, title: String, date: LocalDate): FocusTimerState {
        validId(id)
        val item = FocusCountdownDay(id, normalizeTitle(title), parseDate(date.toString()))
        require(state.days.size < MAX_DAYS || state.days.any { it.id == id }) { "最多保存 $MAX_DAYS 个倒数日" }
        return state.copy(days = if (state.days.any { it.id == id }) state.days.map { if (it.id == id) item else it } else state.days + item)
    }

    fun deleteDay(state: FocusTimerState, id: String): FocusTimerState = state.copy(days = state.days.filterNot { it.id == id })
    fun daysUntil(day: FocusCountdownDay, today: LocalDate): Long = ChronoUnit.DAYS.between(today, day.date)
    fun sortedDays(days: List<FocusCountdownDay>, today: LocalDate, sort: FocusDaySort): List<FocusCountdownDay> = when (sort) {
        FocusDaySort.DATE -> days.sortedWith(compareBy<FocusCountdownDay> { it.date }.thenBy { it.id })
        FocusDaySort.TITLE -> days.sortedWith(compareBy<FocusCountdownDay> { it.title.lowercase(Locale.ROOT) }.thenBy { it.date }.thenBy { it.id })
        FocusDaySort.UPCOMING -> days.sortedWith(compareBy<FocusCountdownDay> { it.date < today }
            .thenBy { if (it.date < today) -it.date.toEpochDay() else it.date.toEpochDay() }.thenBy { it.id })
    }

    internal fun validateState(state: FocusTimerState) {
        validateConfig(state.config)
        require(state.days.size <= MAX_DAYS && state.days.map { it.id }.distinct().size == state.days.size) { "倒数日数量超限或编号重复" }
        state.days.forEach { day -> validId(day.id); require(normalizeTitle(day.title) == day.title) { "倒数日标题格式错误" }; parseDate(day.date.toString()) }
        listOf(FocusTimerKind.POMODORO to state.pomodoro, FocusTimerKind.COUNTDOWN to state.countdown).forEach { (kind, timer) ->
            require(timer.kind == kind) { "计时类型错误" }
            require(timer.round in 1..state.config.rounds && timer.completedRounds in 0..state.config.rounds) { "番茄钟轮数错误" }
            require(timer.durationMs in 1000..MAX_COUNTDOWN_SECONDS * 1000L && timer.remainingMs in 0..timer.durationMs) { "剩余时间错误" }
            require((timer.phase == FocusTimerPhase.COUNTDOWN) == (timer.kind == FocusTimerKind.COUNTDOWN)) { "计时阶段错误" }
            if (timer.kind == FocusTimerKind.POMODORO && timer.phase == FocusTimerPhase.WORK) {
                require(timer.completedRounds == if (timer.status == FocusTimerStatus.FINISHED) timer.round else timer.round - 1) { "已完成工作轮数错误" }
                if (timer.status == FocusTimerStatus.FINISHED) require(timer.round == state.config.rounds) { "番茄钟未完成全部轮次" }
            }
            if (timer.phase == FocusTimerPhase.BREAK) require(timer.status != FocusTimerStatus.FINISHED) { "休息阶段不能直接完成计时" }
            val expectedDuration = when (timer.phase) {
                FocusTimerPhase.WORK -> state.config.workMinutes * 60_000L
                FocusTimerPhase.BREAK -> state.config.breakMinutes * 60_000L
                FocusTimerPhase.COUNTDOWN -> state.config.countdownSeconds * 1000L
            }
            require(timer.durationMs == expectedDuration) { "计时配置与阶段不一致" }
            if (timer.kind == FocusTimerKind.COUNTDOWN) require(timer.round == 1 && timer.completedRounds == 0) { "倒计时轮数错误" }
            if (timer.phase == FocusTimerPhase.BREAK) require(timer.round < state.config.rounds && timer.completedRounds == timer.round) { "休息阶段轮数错误" }
            if (timer.status == FocusTimerStatus.IDLE) require(timer == idle(timer.kind, state.config)) { "空闲计时状态错误" }
            else {
                validId(timer.runId)
                if (timer.status == FocusTimerStatus.RUNNING) {
                    require(timer.remainingMs > 0 && timer.wallDeadlineMs in 1..MAX_CLOCK_MS && timer.anchorElapsedMs >= 0 && timer.elapsedDeadlineMs > timer.anchorElapsedMs && timer.bootCount >= -1) { "计时截止状态错误" }
                    require(timer.elapsedDeadlineMs - timer.anchorElapsedMs == timer.remainingMs) { "计时锚点错误" }
                } else {
                    require(timer.wallDeadlineMs == 0L && timer.elapsedDeadlineMs == 0L && timer.anchorElapsedMs == 0L && timer.bootCount == -1) { "暂停或完成状态不应保留闹钟" }
                    require((timer.status == FocusTimerStatus.FINISHED) == (timer.remainingMs == 0L)) { "计时完成状态错误" }
                }
            }
        }
    }

    private fun idle(kind: FocusTimerKind, config: FocusTimerConfig): FocusTimerSession = FocusTimerSession(kind,
        durationMs = if (kind == FocusTimerKind.POMODORO) config.workMinutes * 60_000L else config.countdownSeconds * 1000L)

    private fun anchor(timer: FocusTimerSession, clock: FocusTimerClock): FocusTimerSession {
        validateClock(clock)
        require(clock.wallMs <= MAX_CLOCK_MS - timer.remainingMs && clock.elapsedMs <= Long.MAX_VALUE - timer.remainingMs) { "系统时间超出可计时范围" }
        return timer.copy(wallDeadlineMs = clock.wallMs + timer.remainingMs,
            elapsedDeadlineMs = clock.elapsedMs + timer.remainingMs, anchorElapsedMs = clock.elapsedMs, bootCount = clock.bootCount)
    }

    private fun sameBoot(timer: FocusTimerSession, clock: FocusTimerClock): Boolean =
        timer.bootCount >= 0 && timer.bootCount == clock.bootCount && clock.elapsedMs >= timer.anchorElapsedMs

    private fun rawRemaining(timer: FocusTimerSession, clock: FocusTimerClock): Long {
        validateClock(clock)
        return if (sameBoot(timer, clock)) timer.elapsedDeadlineMs - clock.elapsedMs
        else minOf(timer.wallDeadlineMs - clock.wallMs, timer.remainingMs)
    }

    private fun validateClock(clock: FocusTimerClock) {
        require(clock.wallMs in 0..MAX_CLOCK_MS && clock.elapsedMs >= 0 && clock.bootCount >= -1) { "系统时钟无效" }
    }

    private fun validId(id: String) { require(id.isNotBlank() && id.length <= 80 && id.none(::unsafe)) { "记录编号无效" } }
    private fun unsafe(char: Char): Boolean = Character.isISOControl(char) || char == '\u2028' || char == '\u2029'
}

/** Strict, bounded schema; invalid data is surfaced without silently replacing the user's database. */
object FocusTimerCodec {
    private const val MAX_BYTES = 192 * 1024
    private val rootKeys = setOf("version", "config", "pomodoro", "countdown", "days")
    private val configKeys = setOf("workMinutes", "breakMinutes", "rounds", "countdownSeconds", "notificationsEnabled")
    private val timerKeys = setOf("kind", "status", "phase", "round", "completedRounds", "durationMs", "remainingMs", "wallDeadlineMs", "elapsedDeadlineMs", "anchorElapsedMs", "bootCount", "runId")

    fun encode(state: FocusTimerState): String {
        FocusTimerLogic.validateState(state)
        val config = JSONObject().put("workMinutes", state.config.workMinutes).put("breakMinutes", state.config.breakMinutes)
            .put("rounds", state.config.rounds).put("countdownSeconds", state.config.countdownSeconds).put("notificationsEnabled", state.config.notificationsEnabled)
        val days = JSONArray().apply { state.days.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("date", it.date.toString())) } }
        return JSONObject().put("version", 1).put("config", config).put("pomodoro", timerJson(state.pomodoro))
            .put("countdown", timerJson(state.countdown)).put("days", days).toString().also(::checkSize)
    }

    fun decode(text: String): FocusTimerState {
        checkSize(text)
        require(text.none { it < ' ' && it !in listOf('\t', '\n', '\r') }) { "计时数据包含无效控制字符" }
        try {
            val tokener = JSONTokener(text)
            val root = tokener.nextValue() as? JSONObject ?: throw IllegalArgumentException("计时数据必须为对象")
            require(tokener.nextClean() == '\u0000') { "计时数据末尾有多余内容" }
            keys(root, rootKeys)
            require(number(root, "version") == 1L) { "不支持此计时数据版本，请保留数据并更新应用" }
            val config = root.get("config") as? JSONObject ?: throw IllegalArgumentException("计时配置错误")
            keys(config, configKeys)
            val enabled = config.get("notificationsEnabled") as? Boolean ?: throw IllegalArgumentException("提醒设置错误")
            val items = root.get("days") as? JSONArray ?: throw IllegalArgumentException("倒数日列表错误")
            require(items.length() <= FocusTimerLogic.MAX_DAYS) { "倒数日数量超限" }
            val state = FocusTimerState(
                FocusTimerConfig(integer(config, "workMinutes"), integer(config, "breakMinutes"), integer(config, "rounds"), integer(config, "countdownSeconds"), enabled),
                timer(root.get("pomodoro")), timer(root.get("countdown")),
                List(items.length()) { index ->
                    val item = items.get(index) as? JSONObject ?: throw IllegalArgumentException("倒数日记录错误")
                    keys(item, setOf("id", "title", "date"))
                    FocusCountdownDay(string(item, "id"), string(item, "title"), FocusTimerLogic.parseDate(string(item, "date")))
                }
            )
            FocusTimerLogic.validateState(state)
            return state
        } catch (error: IllegalArgumentException) { throw error }
        catch (error: JSONException) { throw IllegalArgumentException("计时数据损坏，请保留记录后重试", error) }
    }

    private fun timerJson(t: FocusTimerSession): JSONObject = JSONObject().put("kind", t.kind.name).put("status", t.status.name)
        .put("phase", t.phase.name).put("round", t.round).put("completedRounds", t.completedRounds).put("durationMs", t.durationMs)
        .put("remainingMs", t.remainingMs).put("wallDeadlineMs", t.wallDeadlineMs).put("elapsedDeadlineMs", t.elapsedDeadlineMs)
        .put("anchorElapsedMs", t.anchorElapsedMs).put("bootCount", t.bootCount).put("runId", t.runId)

    private fun timer(value: Any?): FocusTimerSession {
        val item = value as? JSONObject ?: throw IllegalArgumentException("计时记录错误")
        keys(item, timerKeys)
        return FocusTimerSession(FocusTimerKind.valueOf(string(item, "kind")), FocusTimerStatus.valueOf(string(item, "status")),
            FocusTimerPhase.valueOf(string(item, "phase")), integer(item, "round"), integer(item, "completedRounds"),
            number(item, "durationMs"), number(item, "remainingMs"), number(item, "wallDeadlineMs"), number(item, "elapsedDeadlineMs"),
            number(item, "anchorElapsedMs"), integer(item, "bootCount"), string(item, "runId"))
    }

    private fun checkSize(text: String) { require(text.length <= MAX_BYTES && text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "计时数据超过大小限制" } }
    private fun keys(json: JSONObject, expected: Set<String>) { require(json.keys().asSequence().toSet() == expected) { "计时数据字段不完整或未知" } }
    private fun string(json: JSONObject, key: String): String = json.get(key) as? String ?: throw IllegalArgumentException("$key 必须是文本")
    private fun number(json: JSONObject, key: String): Long {
        val value = json.get(key)
        require(value is Int || value is Long) { "$key 必须是整数" }
        return (value as Number).toLong()
    }
    private fun integer(json: JSONObject, key: String): Int {
        val value = number(json, key)
        require(value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "$key 超出整数范围" }
        return value.toInt()
    }
}
