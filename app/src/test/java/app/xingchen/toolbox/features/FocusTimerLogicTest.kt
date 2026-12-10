package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class FocusTimerLogicTest {
    private val origin = FocusTimerClock(wallMs = 1_800_000_000_000, elapsedMs = 500_000, bootCount = 7)
    private fun later(milliseconds: Long) = origin.copy(wallMs = origin.wallMs + milliseconds, elapsedMs = origin.elapsedMs + milliseconds)
    private fun configured(work: Int = 1, rest: Int = 1, rounds: Int = 3, countdown: Int = 60) =
        FocusTimerLogic.configure(FocusTimerState(), FocusTimerConfig(work, rest, rounds, countdown))
    private fun start(kind: FocusTimerKind = FocusTimerKind.POMODORO, state: FocusTimerState = configured()) =
        FocusTimerLogic.start(state, kind, origin, "run-1")
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected validation failure") }
        catch (error: IllegalArgumentException) { assertTrue(error.message?.isNotBlank() == true) }
    }
    private fun canonical(state: FocusTimerState): FocusTimerState = FocusTimerCodec.decode(FocusTimerCodec.encode(state))

    @Test fun defaultStateRoundTripsWithoutTouchingAnyClock() {
        val state = FocusTimerState()
        assertEquals(state, canonical(state))
        assertFalse(state.config.notificationsEnabled)
        assertEquals("25:00", FocusTimerLogic.formatRemaining(state.pomodoro.remainingMs))
        assertEquals("05:00", FocusTimerLogic.formatRemaining(state.countdown.remainingMs))
    }

    @Test fun startPersistsTwoDeadlinesAndABootAnchor() {
        val state = canonical(start())
        val timer = state.pomodoro
        assertEquals(FocusTimerStatus.RUNNING, timer.status)
        assertEquals(origin.wallMs + 60_000, timer.wallDeadlineMs)
        assertEquals(origin.elapsedMs + 60_000, timer.elapsedDeadlineMs)
        assertEquals(origin.elapsedMs, timer.anchorElapsedMs)
        assertEquals(7, timer.bootCount)
        assertEquals(59_000L, FocusTimerLogic.remaining(timer, later(1_000)))
        assertEquals(FocusTimerStatus.IDLE, state.countdown.status)
    }

    @Test fun sameBootWallClockJumpDoesNotChangeRemainingTime() {
        val state = start()
        val changed = later(15_000).copy(wallMs = origin.wallMs + 3_600_000)
        assertEquals(45_000L, FocusTimerLogic.remaining(state.pomodoro, changed))
        val reconciled = FocusTimerLogic.reconcile(state, changed)
        assertTrue(reconciled.notices.isEmpty())
        assertEquals(45_000L, FocusTimerLogic.remaining(reconciled.state.pomodoro, changed))
        assertEquals(changed.wallMs + 45_000, reconciled.state.pomodoro.wallDeadlineMs)
        assertEquals(reconciled.state, canonical(reconciled.state))
    }

    @Test fun sameBootWallClockBackwardsAlsoRetainsMonotonicCountdown() {
        val state = start(FocusTimerKind.COUNTDOWN)
        val changed = later(15_000).copy(wallMs = origin.wallMs - 86_400_000)
        assertEquals(45_000L, FocusTimerLogic.remaining(state.countdown, changed))
        assertEquals(changed.wallMs + 45_000, FocusTimerLogic.reconcile(state, changed).state.countdown.wallDeadlineMs)
    }

    @Test fun phaseBoundaryStartsBreakAndCountsCompletedWork() {
        val result = FocusTimerLogic.reconcile(start(), later(60_000))
        val timer = canonical(result.state).pomodoro
        assertEquals(FocusTimerStatus.RUNNING, timer.status)
        assertEquals(FocusTimerPhase.BREAK, timer.phase)
        assertEquals(1, timer.completedRounds)
        assertEquals(1, timer.round)
        assertEquals(60_000L, timer.remainingMs)
        assertEquals(1, result.notices.size)
    }

    @Test fun lateReceiverPreservesOriginalTimelineInsteadOfRestartingFullBreak() {
        val result = FocusTimerLogic.reconcile(start(), later(75_000))
        assertEquals(FocusTimerPhase.BREAK, result.state.pomodoro.phase)
        assertEquals(45_000L, result.state.pomodoro.remainingMs)
        assertEquals(origin.wallMs + 120_000, result.state.pomodoro.wallDeadlineMs)
    }

    @Test fun missedWorkAndBreakPhasesCatchUpWithOneCombinedNotice() {
        val result = FocusTimerLogic.reconcile(start(), later(150_000))
        assertEquals(FocusTimerPhase.WORK, result.state.pomodoro.phase)
        assertEquals(2, result.state.pomodoro.round)
        assertEquals(1, result.state.pomodoro.completedRounds)
        assertEquals(30_000L, result.state.pomodoro.remainingMs)
        assertEquals(1, result.notices.size)
        assertTrue(result.notices.single().text.contains("2 个阶段"))
        canonical(result.state)
    }

    @Test fun lastWorkCompletesWithoutAnExtraBreak() {
        val result = FocusTimerLogic.reconcile(start(), later(300_000))
        val timer = result.state.pomodoro
        assertEquals(FocusTimerStatus.FINISHED, timer.status)
        assertEquals(FocusTimerPhase.WORK, timer.phase)
        assertEquals(3, timer.completedRounds)
        assertEquals(0L, FocusTimerLogic.remaining(timer, later(300_000)))
        assertEquals(0L, timer.elapsedDeadlineMs)
        assertEquals(0L, timer.wallDeadlineMs)
        assertEquals(1, result.notices.size)
        assertEquals(result.state, canonical(result.state))
        assertTrue(FocusTimerLogic.reconcile(result.state, later(600_000)).notices.isEmpty())
    }

    @Test fun oneRoundCompletesImmediatelyAfterItsOnlyWorkPhase() {
        val result = FocusTimerLogic.reconcile(start(state = configured(rounds = 1)), later(60_000))
        assertEquals(FocusTimerStatus.FINISHED, result.state.pomodoro.status)
        assertEquals(1, result.state.pomodoro.completedRounds)
        canonical(result.state)
    }

    @Test fun veryLateRefreshCompletesBoundedTwelveRoundsWithoutRepeatedNotices() {
        val state = start(state = configured(rounds = 12))
        val result = FocusTimerLogic.reconcile(state, later(365L * 86_400_000))
        assertEquals(FocusTimerStatus.FINISHED, result.state.pomodoro.status)
        assertEquals(12, result.state.pomodoro.completedRounds)
        assertEquals(1, result.notices.size)
        canonical(result.state)
    }

    @Test fun countdownHasOneCompletionAndNoPomodoroTransitions() {
        val result = FocusTimerLogic.reconcile(start(FocusTimerKind.COUNTDOWN), later(65_000))
        assertEquals(FocusTimerStatus.FINISHED, result.state.countdown.status)
        assertEquals(FocusTimerStatus.IDLE, result.state.pomodoro.status)
        assertEquals(FocusTimerKind.COUNTDOWN, result.notices.single().kind)
        assertTrue(FocusTimerLogic.reconcile(result.state, later(66_000)).notices.isEmpty())
    }

    @Test fun pauseRetainsExactRemainderAndClearsEveryAlarmAnchor() {
        val paused = canonical(FocusTimerLogic.pause(start(), FocusTimerKind.POMODORO, later(12_345)))
        val timer = paused.pomodoro
        assertEquals(FocusTimerStatus.PAUSED, timer.status)
        assertEquals(47_655L, timer.remainingMs)
        assertEquals(0L, timer.wallDeadlineMs)
        assertEquals(0L, timer.elapsedDeadlineMs)
        assertEquals(-1, timer.bootCount)
        assertEquals(47_655L, FocusTimerLogic.remaining(timer, later(12_000_000)))
    }

    @Test fun resumeReanchorsAndRejectsAnOldAlarmKey() {
        val running = start()
        val paused = FocusTimerLogic.pause(running, FocusTimerKind.POMODORO, later(20_000))
        val resumedAt = later(200_000)
        val resumed = canonical(FocusTimerLogic.resume(paused, FocusTimerKind.POMODORO, resumedAt, "run-2"))
        assertEquals(resumedAt.wallMs + 40_000, resumed.pomodoro.wallDeadlineMs)
        assertFalse(FocusTimerLogic.acceptsAlarm(resumed.pomodoro, running.pomodoro.alarmKey))
        assertTrue(FocusTimerLogic.acceptsAlarm(resumed.pomodoro, resumed.pomodoro.alarmKey))
        assertFalse(FocusTimerLogic.acceptsAlarm(paused.pomodoro, paused.pomodoro.alarmKey))
    }

    @Test fun stalePreviousPhaseCannotFireForNextPhase() {
        val state = start()
        val next = FocusTimerLogic.reconcile(state, later(60_000)).state
        assertFalse(FocusTimerLogic.acceptsAlarm(next.pomodoro, state.pomodoro.alarmKey))
        assertTrue(FocusTimerLogic.acceptsAlarm(next.pomodoro, next.pomodoro.alarmKey))
    }

    @Test fun pausingAfterDeadlineFirstCatchesUpToCurrentPhase() {
        val paused = FocusTimerLogic.pause(start(), FocusTimerKind.POMODORO, later(150_000))
        assertEquals(FocusTimerStatus.PAUSED, paused.pomodoro.status)
        assertEquals(FocusTimerPhase.WORK, paused.pomodoro.phase)
        assertEquals(2, paused.pomodoro.round)
        assertEquals(30_000L, paused.pomodoro.remainingMs)
        canonical(paused)
    }

    @Test fun resetClearsRunIdentityAndReusesCurrentConfiguration() {
        val result = FocusTimerLogic.reset(start(state = configured(work = 3)), FocusTimerKind.POMODORO)
        assertEquals(FocusTimerStatus.IDLE, result.pomodoro.status)
        assertEquals(180_000L, result.pomodoro.remainingMs)
        assertEquals("", result.pomodoro.runId)
        canonical(result)
    }

    @Test fun rebootRestoresFromWallDeadlineThenUsesNewMonotonicAnchor() {
        val rebooted = origin.copy(wallMs = origin.wallMs + 20_000, elapsedMs = 5_000, bootCount = 8)
        val result = FocusTimerLogic.reconcile(canonical(start()), rebooted)
        assertEquals(40_000L, result.state.pomodoro.remainingMs)
        assertEquals(45_000L, result.state.pomodoro.elapsedDeadlineMs)
        assertEquals(8, result.state.pomodoro.bootCount)
        assertEquals(30_000L, FocusTimerLogic.remaining(result.state.pomodoro, rebooted.copy(elapsedMs = 15_000, wallMs = rebooted.wallMs - 3_600_000)))
        canonical(result.state)
    }

    @Test fun rebootWithClockRollbackNeverExtendsPastSavedPhaseRemainder() {
        val state = FocusTimerLogic.resume(FocusTimerLogic.pause(start(), FocusTimerKind.POMODORO, later(20_000)),
            FocusTimerKind.POMODORO, later(40_000), "resume")
        val rebooted = origin.copy(wallMs = origin.wallMs - 86_400_000, elapsedMs = 1_000, bootCount = 8)
        val result = FocusTimerLogic.reconcile(state, rebooted)
        assertEquals(40_000L, result.state.pomodoro.remainingMs)
        assertEquals(FocusTimerPhase.WORK, result.state.pomodoro.phase)
        assertTrue(result.notices.isEmpty())
    }

    @Test fun rebootAfterDeadlineAdvancesPhasesAndUnknownBootCounterUsesWallFallback() {
        val rebooted = origin.copy(wallMs = origin.wallMs + 150_000, elapsedMs = 2_000, bootCount = 8)
        val result = FocusTimerLogic.reconcile(start(), rebooted)
        assertEquals(2, result.state.pomodoro.round)
        assertEquals(30_000L, result.state.pomodoro.remainingMs)
        val unknown = FocusTimerLogic.start(configured(), FocusTimerKind.COUNTDOWN, origin.copy(bootCount = -1), "unknown")
        assertEquals(50_000L, FocusTimerLogic.remaining(unknown.countdown, origin.copy(wallMs = origin.wallMs + 10_000, elapsedMs = 1_000, bootCount = -1)))
    }

    @Test fun twoTimersRunIndependentlyAndCanCompleteTogether() {
        val both = FocusTimerLogic.start(start(state = configured(rounds = 1)), FocusTimerKind.COUNTDOWN, origin, "countdown")
        val pausedOne = FocusTimerLogic.pause(both, FocusTimerKind.POMODORO, later(10_000))
        assertEquals(FocusTimerStatus.RUNNING, pausedOne.countdown.status)
        assertEquals(FocusTimerStatus.PAUSED, pausedOne.pomodoro.status)
        assertEquals(2, FocusTimerLogic.reconcile(both, later(60_000)).notices.size)
        canonical(pausedOne)
    }

    @Test fun cannotSilentlyReconfigureAnActiveOrPausedTimer() {
        val running = start()
        rejects { FocusTimerLogic.configure(running, running.config.copy(workMinutes = 2)) }
        val paused = FocusTimerLogic.pause(running, FocusTimerKind.POMODORO, later(1_000))
        rejects { FocusTimerLogic.configure(paused, paused.config.copy(rounds = 4)) }
        // Independent countdown settings and notification choice remain editable.
        val changed = FocusTimerLogic.configure(running, running.config.copy(countdownSeconds = 5, notificationsEnabled = true))
        assertEquals(running.pomodoro, changed.pomodoro)
        assertEquals(5_000L, changed.countdown.remainingMs)
        canonical(changed)
    }

    @Test fun validatesConfigurationAndActionPreconditions() {
        listOf(FocusTimerConfig(workMinutes = 0), FocusTimerConfig(workMinutes = 181), FocusTimerConfig(breakMinutes = 0),
            FocusTimerConfig(breakMinutes = 61), FocusTimerConfig(rounds = 0), FocusTimerConfig(rounds = 13),
            FocusTimerConfig(countdownSeconds = 0), FocusTimerConfig(countdownSeconds = 86_401)).forEach { config ->
            rejects { FocusTimerLogic.validateConfig(config) }
        }
        rejects { FocusTimerLogic.start(start(), FocusTimerKind.POMODORO, origin, "second") }
        rejects { FocusTimerLogic.resume(configured(), FocusTimerKind.POMODORO, origin, "resume") }
        rejects { FocusTimerLogic.start(configured(), FocusTimerKind.POMODORO, origin, "bad\nidentity") }
    }

    @Test fun formatRoundsUpSubsecondsSupportsTwentyFourHoursAndClampsNegatives() {
        assertEquals("00:00", FocusTimerLogic.formatRemaining(-1))
        assertEquals("00:01", FocusTimerLogic.formatRemaining(1))
        assertEquals("01:00", FocusTimerLogic.formatRemaining(59_001))
        assertEquals("01:00:00", FocusTimerLogic.formatRemaining(3_600_000))
        assertEquals("24:00:00", FocusTimerLogic.formatRemaining(86_400_000))
        assertEquals(0f, FocusTimerLogic.progress(configured().pomodoro, origin), 0f)
        assertEquals(.5f, FocusTimerLogic.progress(start().pomodoro, later(30_000)), .0001f)
    }

    @Test fun daysCrudUsesStableIdsAllowsSameTitleAndPreservesOtherTimers() {
        val running = start()
        val first = FocusTimerLogic.saveDay(running, "trip", "  旅行 ✈️  ", LocalDate.of(2027, 1, 1))
        val second = FocusTimerLogic.saveDay(first, "trip", "新旅行", LocalDate.of(2027, 2, 1))
        val third = FocusTimerLogic.saveDay(second, "trip2", "新旅行", LocalDate.of(2027, 2, 1))
        assertEquals(1, second.days.size)
        assertEquals("trip", second.days.single().id)
        assertEquals(2, third.days.size)
        assertEquals(running.pomodoro, third.pomodoro)
        assertEquals(listOf("trip2"), FocusTimerLogic.deleteDay(third, "trip").days.map { it.id })
        assertEquals(third, FocusTimerLogic.deleteDay(third, "missing"))
        canonical(third)
    }

    @Test fun daysUseCalendarDatesAcrossLeapDayRatherThanTwentyFourHourDurations() {
        val event = FocusCountdownDay("leap", "闰日", LocalDate.of(2024, 2, 29))
        assertEquals(1L, FocusTimerLogic.daysUntil(event, LocalDate.of(2024, 2, 28)))
        assertEquals(0L, FocusTimerLogic.daysUntil(event, LocalDate.of(2024, 2, 29)))
        assertEquals(-1L, FocusTimerLogic.daysUntil(event, LocalDate.of(2024, 3, 1)))
    }

    @Test fun upcomingSortPutsTodayFirstThenFutureThenMostRecentPast() {
        val today = LocalDate.of(2026, 12, 9)
        val days = listOf(FocusCountdownDay("far", "b", today.plusDays(5)), FocusCountdownDay("old", "z", today.minusDays(4)),
            FocusCountdownDay("today", "c", today), FocusCountdownDay("past", "d", today.minusDays(1)), FocusCountdownDay("soon", "A", today.plusDays(1)))
        assertEquals(listOf("today", "soon", "far", "past", "old"), FocusTimerLogic.sortedDays(days, today, FocusDaySort.UPCOMING).map { it.id })
        assertEquals(listOf("old", "past", "today", "soon", "far"), FocusTimerLogic.sortedDays(days, today, FocusDaySort.DATE).map { it.id })
        assertEquals(listOf("soon", "far", "today", "past", "old"), FocusTimerLogic.sortedDays(days, today, FocusDaySort.TITLE).map { it.id })
        assertEquals("far", days.first().id) // Sorting never mutates the caller's list.
    }

    @Test fun titlesDatesAndCapacityAreBoundedBeforeSaving() {
        listOf("", " ", "a".repeat(61), "bad\nname", "x\u0085", "x\u2028").forEach { rejects { FocusTimerLogic.normalizeTitle(it) } }
        listOf("2023-02-29", "2024-2-29", "2024-02-29 ", "1899-12-31", "0000-01-01").forEach { rejects { FocusTimerLogic.parseDate(it) } }
        assertEquals(LocalDate.of(2024, 2, 29), FocusTimerLogic.parseDate("2024-02-29"))
        val full = FocusTimerState(days = List(FocusTimerLogic.MAX_DAYS) { FocusCountdownDay("d$it", "日期 $it", LocalDate.of(2027, 1, 1)) })
        rejects { FocusTimerLogic.saveDay(full, "extra", "多一个", LocalDate.of(2027, 1, 1)) }
        assertEquals(FocusTimerLogic.MAX_DAYS, FocusTimerLogic.saveDay(full, "d0", "可编辑", LocalDate.of(2027, 2, 1)).days.size)
        canonical(full)
    }

    @Test fun strictCodecRejectsUnknownFieldsWrongTypesTrailingInputAndVersions() {
        val text = FocusTimerCodec.encode(configured())
        rejects { FocusTimerCodec.decode("$text trailing") }
        rejects { FocusTimerCodec.decode("null") }
        rejects { FocusTimerCodec.decode(JSONObject(text).put("unknown", 1).toString()) }
        listOf("2", "\"1\"", "1.0", "true").forEach { version ->
            rejects { FocusTimerCodec.decode(text.replace("\"version\":1", "\"version\":$version")) }
        }
        val config = JSONObject(text)
        config.getJSONObject("config").put("workMinutes", "25")
        rejects { FocusTimerCodec.decode(config.toString()) }
        val enabled = JSONObject(text)
        enabled.getJSONObject("config").put("notificationsEnabled", "true")
        rejects { FocusTimerCodec.decode(enabled.toString()) }
        rejects { FocusTimerCodec.decode("x".repeat(192 * 1024 + 1)) }
    }

    @Test fun strictCodecRejectsImpossibleRunAnchorsAndStageCombinations() {
        val text = FocusTimerCodec.encode(start())
        val fields = mapOf<String, Any>("elapsedDeadlineMs" to 0, "remainingMs" to 0, "bootCount" to -2,
            "completedRounds" to 2, "phase" to "COUNTDOWN", "round" to 99, "durationMs" to 1234)
        fields.forEach { (field, bad) ->
            val root = JSONObject(text); root.getJSONObject("pomodoro").put(field, bad)
            rejects { FocusTimerCodec.decode(root.toString()) }
        }
        val duplicate = JSONObject(FocusTimerCodec.encode(configured()))
        duplicate.put("days", JSONArray().put(JSONObject().put("id", "a").put("title", "a").put("date", "2027-01-01"))
            .put(JSONObject().put("id", "a").put("title", "b").put("date", "2027-01-01")))
        rejects { FocusTimerCodec.decode(duplicate.toString()) }
        rejects { FocusTimerCodec.encode(FocusTimerState(countdown = FocusTimerSession(FocusTimerKind.POMODORO))) }
    }
}
