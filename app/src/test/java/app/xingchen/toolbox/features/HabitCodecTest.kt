package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

class HabitCodecTest {
    private val today = LocalDate.of(2026, 12, 6)

    private fun rejects(block: () -> Unit) {
        try {
            block()
            fail("Expected a readable validation error")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message?.isNotBlank() == true)
        }
    }

    private fun dates(vararg values: String): List<LocalDate> = values.map { LocalDate.parse(it) }

    private fun days(count: Int, start: LocalDate = LocalDate.of(2000, 1, 1)): List<LocalDate> =
        List(count) { start.plusDays(it.toLong()) }

    /** Builds unchecked input so decode validation is tested independently of encode validation. */
    private fun raw(state: HabitState): String {
        val habits = JSONArray().apply {
            state.habits.forEach { habit ->
                put(JSONObject().put("id", habit.id).put("name", habit.name)
                    .put("dates", JSONArray().apply { habit.dates.forEach { put(it.toString()) } }))
            }
        }
        return JSONObject().put("version", 1).put("habits", habits).toString()
    }

    private fun rejectsState(state: HabitState) {
        rejects { HabitCodec.encode(state) }
        rejects { HabitCodec.decode(raw(state)) }
    }

    private fun totalState(count: Int): HabitState = HabitState(
        days(count).chunked(HabitCodec.MAX_DATES_PER_HABIT).mapIndexed { index, dates ->
            Habit("h$index", "习惯$index", dates)
        }
    )

    @Test fun normalizesNamesWithoutLosingUnicodeOrInternalSpaces() {
        assertEquals("喝水 🥛", HabitCodec.normalizeName("  \u3000喝水 🥛\u3000 "))
        assertEquals("café ·  阅读", HabitCodec.normalizeName(" café ·  阅读 "))
        assertEquals("名".repeat(HabitCodec.MAX_NAME_CHARS), HabitCodec.normalizeName("名".repeat(HabitCodec.MAX_NAME_CHARS)))
    }

    @Test fun rejectsBlankLongAndUnsafeNamesIncludingControlsAtTheirEdges() {
        listOf("", "   ", "\u3000", "a".repeat(HabitCodec.MAX_NAME_CHARS + 1),
            "坏\u0000名", "坏\u001f名", "坏\u0085名", "坏\u007f名", "坏\u2028名", "坏\u2029名",
            "\n阅读", "阅读\t", "阅读\r").forEach { name ->
            rejects { HabitCodec.normalizeName(name) }
        }
    }

    @Test fun parsesStrictDatesIncludingLeapDaysAndSupportedYearEdges() {
        listOf("1900-01-01", "2000-02-29", "2024-02-29", "9999-12-31").forEach { text ->
            assertEquals(LocalDate.parse(text), HabitCodec.parseDate(text))
        }
    }

    @Test fun rejectsInvalidDatesAndNonIsoSpellingsWithoutTrimmingOrRollover() {
        listOf("", "2024-2-29", "2024-02-9", "24-02-29", "+2024-02-29", "02024-02-29",
            "２０２４-02-29", "2024/02/29", " 2024-02-29", "2024-02-29 ", "2024-02-29T00:00:00",
            "2023-02-29", "1900-02-29", "2100-02-29", "2024-04-31", "2024-13-01", "2024-00-01",
            "2024-01-00", "0000-01-01", "1899-12-31", "10000-01-01").forEach { text ->
            rejects { HabitCodec.parseDate(text) }
        }
    }

    @Test fun emptyStateUsesVersionOneAndAnExplicitHabitArray() {
        val encoded = HabitCodec.encode(HabitState())
        val json = JSONObject(encoded)
        assertEquals(setOf("version", "habits"), json.keys().asSequence().toSet())
        assertEquals(1, json.get("version"))
        assertEquals(0, json.getJSONArray("habits").length())
        assertEquals(HabitState(), HabitCodec.decode(encoded))
    }

    @Test fun unicodeRoundTripSortsDatesKeepsHabitOrderAndRetainsFutureDates() {
        val state = HabitState(listOf(
            Habit("阅读-😀", "阅读 · café 😀 \"书\" \\ 画", dates("9999-12-31", "2024-02-29", "1900-01-01")),
            Habit("water", "喝水 🥛", dates("2026-12-06"))
        ))
        val encoded = HabitCodec.encode(state)
        val decoded = HabitCodec.decode(encoded)
        assertEquals(state.habits.map { it.id }, decoded.habits.map { it.id })
        assertEquals(state.habits[0].name, decoded.habits[0].name)
        assertEquals(state.habits[0].dates.sorted(), decoded.habits[0].dates)
        assertEquals(LocalDate.of(9999, 12, 31), decoded.habits[0].dates.last())
        assertEquals(encoded, HabitCodec.encode(decoded))
        assertEquals(decoded, HabitCodec.decode(raw(state)))
    }

    @Test fun encodingCanonicalDatesDoesNotMutateTheSourceList() {
        val unsorted = dates("2026-12-06", "2026-01-01", "2026-06-01").toMutableList()
        val original = unsorted.toList()
        val state = HabitState(listOf(Habit("read", "阅读", unsorted)))
        val decoded = HabitCodec.decode(HabitCodec.encode(state))
        assertEquals(original, unsorted)
        assertEquals(original.sorted(), decoded.habits.single().dates)
    }

    @Test fun rejectsMalformedRootsAndTrailingInput() {
        listOf("", "not json", "[", "null", "true", "[]", "\"text\"", "{\"version\":1",
            "{\"version\":1,\"habits\":[]} trailing", "{\"version\":1,\"habits\":[]} {}",
            "{\"version\":1,\"habits\":[]}\u0000trailing", "{\"version\":1,\"habits\":[]}\u000b").forEach { text ->
            rejects { HabitCodec.decode(text) }
        }
    }

    @Test fun versionMustBeAnExactIntegerOneWithoutCoercionOrRounding() {
        fun payload(version: String) = """{"version":$version,"habits":[]}"""
        assertEquals(HabitState(), HabitCodec.decode(payload("1")))
        listOf("0", "2", "-1", "1.0", "1.5", "1e0", "\"1\"", "true", "null",
            "2147483648", "9223372036854775808").forEach { version ->
            rejects { HabitCodec.decode(payload(version)) }
        }
    }

    @Test fun rejectsMissingUnknownAndWrongTypedRootFields() {
        listOf("{}", """{"version":1}""", """{"habits":[]}""",
            """{"version":1,"habits":[],"extra":true}""").forEach { text -> rejects { HabitCodec.decode(text) } }
        listOf("null", "true", "1", "{}", "\"[]\"").forEach { habits ->
            rejects { HabitCodec.decode("""{"version":1,"habits":$habits}""") }
        }
    }

    @Test fun habitFieldsAndElementsMustHaveTheirExactSchemaTypes() {
        val valid = JSONObject(raw(HabitState(listOf(Habit("read", "阅读")))))
        listOf("id", "name", "dates").forEach { key ->
            val missing = JSONObject(valid.toString())
            missing.getJSONArray("habits").getJSONObject(0).remove(key)
            rejects { HabitCodec.decode(missing.toString()) }
        }
        val extra = JSONObject(valid.toString())
        extra.getJSONArray("habits").getJSONObject(0).put("extra", 1)
        rejects { HabitCodec.decode(extra.toString()) }
        listOf<Any>(JSONObject.NULL, 1, true, JSONArray(), JSONObject()).forEach { wrong ->
            listOf("id", "name").forEach { key ->
                val json = JSONObject(valid.toString())
                json.getJSONArray("habits").getJSONObject(0).put(key, wrong)
                rejects { HabitCodec.decode(json.toString()) }
            }
        }
        listOf<Any>(JSONObject.NULL, 1, true, "[]", JSONObject()).forEach { wrong ->
            val json = JSONObject(valid.toString())
            json.getJSONArray("habits").getJSONObject(0).put("dates", wrong)
            rejects { HabitCodec.decode(json.toString()) }
        }
        listOf<Any>(JSONObject.NULL, 1, true, "habit", JSONArray()).forEach { wrong ->
            val json = JSONObject(valid.toString()).put("habits", JSONArray().put(wrong))
            rejects { HabitCodec.decode(json.toString()) }
        }
    }

    @Test fun decodeRejectsNonStringAndInvalidDateElements() {
        listOf<Any>(JSONObject.NULL, true, 20240229, JSONObject(), JSONArray(), "2023-02-29", "2024-2-29").forEach { wrong ->
            val item = JSONObject().put("id", "read").put("name", "阅读").put("dates", JSONArray().put(wrong))
            rejects { HabitCodec.decode(JSONObject().put("version", 1).put("habits", JSONArray().put(item)).toString()) }
        }
    }

    @Test fun encodeAndDecodeRejectUnsafeIdsNoncanonicalNamesAndUnsupportedYears() {
        listOf("", "  ", "x".repeat(81), "bad\u0000id", "bad\u0085id", "bad\u2028id", "bad\u2029id").forEach { id ->
            rejectsState(HabitState(listOf(Habit(id, "阅读"))))
        }
        listOf("", " ", " 阅读", "阅读 ", "名".repeat(61), "坏\n名", "坏\u2028名").forEach { name ->
            rejectsState(HabitState(listOf(Habit("read", name))))
        }
        listOf(LocalDate.of(1899, 12, 31), LocalDate.of(10000, 1, 1)).forEach { date ->
            rejectsState(HabitState(listOf(Habit("read", "阅读", listOf(date)))))
        }
    }

    @Test fun duplicateIdsAreRejectedEvenWithDifferentNamesAndDates() {
        rejectsState(HabitState(listOf(Habit("same", "阅读"), Habit("same", "喝水", listOf(today)))))
    }

    @Test fun duplicateNamesAreRejectedIgnoringCaseIncludingUnicode() {
        listOf("Read" to "READ", "Σ" to "σ", "I" to "ı").forEach { (first, second) ->
            rejectsState(HabitState(listOf(Habit("first", first), Habit("second", second))))
        }
    }

    @Test fun duplicateDatesAreRejectedRatherThanSilentlyRemoved() {
        rejectsState(HabitState(listOf(Habit("read", "阅读", listOf(today, today.minusDays(1), today)))))
    }

    @Test fun habitCountIdLengthAndNameLengthBoundsAreInclusive() {
        val state = HabitState(List(HabitCodec.MAX_HABITS) { index ->
            val suffix = index.toString().padStart(2, '0')
            Habit("i".repeat(78) + suffix, "名".repeat(58) + suffix)
        })
        assertEquals(state, HabitCodec.decode(HabitCodec.encode(state)))
        rejectsState(state.copy(habits = state.habits + Habit("overflow", "过量")))
    }

    @Test fun perHabitDateLimitIsInclusiveForEncodeAndDecode() {
        val state = HabitState(listOf(Habit("read", "阅读", days(HabitCodec.MAX_DATES_PER_HABIT))))
        assertEquals(state, HabitCodec.decode(HabitCodec.encode(state)))
        rejectsState(HabitState(listOf(Habit("read", "阅读", days(HabitCodec.MAX_DATES_PER_HABIT + 1)))))
    }

    @Test fun aggregateDateLimitIsCheckedAcrossOtherwiseValidHabits() {
        val state = totalState(HabitCodec.MAX_TOTAL_DATES)
        assertEquals(state, HabitCodec.decode(HabitCodec.encode(state)))
        val overflow = totalState(HabitCodec.MAX_TOTAL_DATES + 1)
        assertTrue(overflow.habits.all { it.dates.size <= HabitCodec.MAX_DATES_PER_HABIT })
        rejectsState(overflow)
    }

    @Test fun utf8ByteLimitIncludesMultibyteCharactersAndIsInclusive() {
        val state = HabitState(listOf(Habit("水", "喝水")))
        val json = raw(state)
        val exact = json + " ".repeat(HabitCodec.MAX_BYTES - json.toByteArray(Charsets.UTF_8).size)
        assertEquals(HabitCodec.MAX_BYTES, exact.toByteArray(Charsets.UTF_8).size)
        assertEquals(state, HabitCodec.decode(exact))
        val tooManyBytes = exact + " "
        assertTrue(tooManyBytes.length <= HabitCodec.MAX_BYTES)
        rejects { HabitCodec.decode(tooManyBytes) }
        rejects { HabitCodec.decode(" ".repeat(HabitCodec.MAX_BYTES + 1)) }
    }

    @Test fun aMaximumCountUnicodeStateStaysWithinTheEncodedByteBound() {
        val perHabit = days(HabitCodec.MAX_TOTAL_DATES / HabitCodec.MAX_HABITS)
        val state = HabitState(List(HabitCodec.MAX_HABITS) { index ->
            val suffix = index.toString().padStart(2, '0')
            Habit("号".repeat(78) + suffix, "名".repeat(58) + suffix, perHabit)
        })
        val encoded = HabitCodec.encode(state)
        assertTrue(encoded.toByteArray(Charsets.UTF_8).size <= HabitCodec.MAX_BYTES)
        assertEquals(state, HabitCodec.decode(encoded))
    }

    @Test fun addingTrimsNamesKeepsOrderAndRejectsDuplicateNamesAndIds() {
        val initial = HabitState(listOf(Habit("read", "阅读", listOf(today))))
        val added = HabitEngine.add(initial, "walk", "  Walk  ")
        assertEquals(listOf(initial.habits.single(), Habit("walk", "Walk")), added.habits)
        assertEquals(listOf("read"), initial.habits.map { it.id })
        rejects { HabitEngine.add(added, "other", "walk") }
        rejects { HabitEngine.add(added, "read", "新习惯") }
        rejects { HabitEngine.add(added, "", "新习惯") }
        rejects { HabitEngine.add(added, "blank", " ") }
    }

    @Test fun renamingKeepsIdsDatesAndOrderWhileAllowingTheSameHabitsOwnCaseChange() {
        val initial = HabitState(listOf(Habit("read", "Read", listOf(today)), Habit("walk", "Walk")))
        val renamed = HabitEngine.rename(initial, "read", "  READ  ")
        assertEquals(listOf(initial.habits[0].copy(name = "READ"), initial.habits[1]), renamed.habits)
        assertEquals("Read", initial.habits[0].name)
        rejects { HabitEngine.rename(initial, "read", " walk ") }
        rejects { HabitEngine.rename(initial, "read", " ") }
    }

    @Test fun deletingOneHabitPreservesAllOtherHistoryAndRelativeOrder() {
        val first = Habit("read", "阅读", dates("2024-02-29", "2026-12-06"))
        val middle = Habit("walk", "步行", listOf(today))
        val last = Habit("water", "喝水", dates("9999-12-31"))
        val initial = HabitState(listOf(first, middle, last))
        assertEquals(HabitState(listOf(first, last)), HabitEngine.delete(initial, "walk"))
        assertEquals(3, initial.habits.size)
        assertEquals(HabitState(), HabitEngine.delete(HabitState(listOf(first)), "read"))
    }

    @Test fun mutationsRejectUnknownIdsEvenForAnUncheckedNoop() {
        val state = HabitState(listOf(Habit("read", "阅读")))
        rejects { HabitEngine.rename(state, "missing", "步行") }
        rejects { HabitEngine.delete(state, "missing") }
        rejects { HabitEngine.setChecked(state, "missing", today, true, today) }
        rejects { HabitEngine.setChecked(state, "missing", today, false, today) }
    }

    @Test fun checkingAndUncheckingSortDatesAndPreserveOtherHabits() {
        val other = Habit("water", "喝水", dates("2024-01-01", "9999-12-31"))
        val initial = HabitState(listOf(Habit("read", "阅读", dates("2024-02-28", "2024-03-01")), other))
        val updated = HabitEngine.setChecked(initial, "read", LocalDate.of(2024, 2, 29), true, today)
        assertEquals(dates("2024-02-28", "2024-02-29", "2024-03-01"), updated.habits[0].dates)
        assertEquals(other, updated.habits[1])
        assertEquals(initial, HabitEngine.setChecked(updated, "read", LocalDate.of(2024, 2, 29), false, today))
    }

    @Test fun repeatedChecksAndUnchecksAreIdempotentAndDoNotMutateTheirInput() {
        val initial = HabitState(listOf(Habit("read", "阅读")))
        val checked = HabitEngine.setChecked(initial, "read", today, true, today)
        assertEquals(checked, HabitEngine.setChecked(checked, "read", today, true, today))
        assertEquals(initial, HabitEngine.setChecked(checked, "read", today, false, today))
        assertEquals(initial, HabitEngine.setChecked(initial, "read", today, false, today))
        assertTrue(initial.habits.single().dates.isEmpty())
    }

    @Test fun futureChecksAreRejectedButPreservedFutureDatesCanBeUncheckedAfterClockChanges() {
        val future = today.plusDays(1)
        val initial = HabitState(listOf(Habit("read", "阅读", listOf(today, future))))
        rejects { HabitEngine.setChecked(initial, "read", future, true, today) }
        rejects { HabitEngine.setChecked(initial, "read", future.plusDays(1), true, today) }
        val removed = HabitEngine.setChecked(initial, "read", future, false, today)
        assertEquals(listOf(today), removed.habits.single().dates)
        assertEquals(initial, HabitEngine.setChecked(initial, "read", future.plusDays(1), false, today))
        assertEquals(initial, HabitCodec.decode(HabitCodec.encode(initial)))
    }

    @Test fun checkingAndUncheckingBothRejectUnsupportedYears() {
        val state = HabitState(listOf(Habit("read", "阅读")))
        listOf(LocalDate.of(1899, 12, 31), LocalDate.of(10000, 1, 1)).forEach { date ->
            rejects { HabitEngine.setChecked(state, "read", date, true, LocalDate.of(10000, 1, 2)) }
            rejects { HabitEngine.setChecked(state, "read", date, false, today) }
        }
    }

    @Test fun engineEnforcesHabitAndPerHabitDateLimitsWithoutBreakingIdempotencyOrRemoval() {
        val full = HabitState(List(HabitCodec.MAX_HABITS) { Habit("h$it", "习惯$it") })
        rejects { HabitEngine.add(full, "extra", "多余") }
        val dates = days(HabitCodec.MAX_DATES_PER_HABIT)
        val state = HabitState(listOf(Habit("read", "阅读", dates)))
        val next = dates.last().plusDays(1)
        rejects { HabitEngine.setChecked(state, "read", next, true, today) }
        assertEquals(state, HabitEngine.setChecked(state, "read", dates.last(), true, today))
        val removed = HabitEngine.setChecked(state, "read", dates.first(), false, today)
        val replaced = HabitEngine.setChecked(removed, "read", next, true, today)
        assertEquals(HabitCodec.MAX_DATES_PER_HABIT, replaced.habits.single().dates.size)
        assertFalse(dates.first() in replaced.habits.single().dates)
        assertTrue(next in replaced.habits.single().dates)
    }

    @Test fun engineEnforcesAggregateDatesAndAllowsRemovingThenAddingAtTheLimit() {
        val state = totalState(HabitCodec.MAX_TOTAL_DATES)
        val last = state.habits.last()
        val next = last.dates.last().plusDays(1)
        val distantToday = LocalDate.of(2100, 1, 1)
        rejects { HabitEngine.setChecked(state, last.id, next, true, distantToday) }
        assertEquals(state, HabitEngine.setChecked(state, last.id, last.dates.last(), true, distantToday))
        val removed = HabitEngine.setChecked(state, last.id, last.dates.first(), false, distantToday)
        val replaced = HabitEngine.setChecked(removed, last.id, next, true, distantToday)
        assertEquals(HabitCodec.MAX_TOTAL_DATES, replaced.habits.sumOf { it.dates.size })
        assertEquals(state.habits.dropLast(1), replaced.habits.dropLast(1))
        assertEquals(state.habits.size + 1, HabitEngine.add(state, "empty", "空白习惯").habits.size)
    }

    @Test fun emptyAndFutureOnlyStatsHaveNoRecordedDaysOrStreaks() {
        assertEquals(HabitStats(0, 0, 0), HabitEngine.stats(Habit("read", "阅读"), today))
        assertEquals(HabitStats(0, 0, 0), HabitEngine.stats(Habit("read", "阅读", listOf(today.plusDays(1))), today))
    }

    @Test fun currentStreakStartsTodayAndIsIndependentOfInputOrder() {
        val unsorted = listOf(today.minusDays(1), today.minusDays(3), today, today.minusDays(2))
        val habit = Habit("read", "阅读", unsorted)
        assertEquals(HabitStats(4, 4, 4), HabitEngine.stats(habit, today))
        assertEquals(unsorted, habit.dates)
    }

    @Test fun currentStreakStartsYesterdayWhenTodayIsNotChecked() {
        val habit = Habit("read", "阅读", listOf(today.minusDays(3), today.minusDays(1), today.minusDays(2)))
        assertEquals(HabitStats(3, 3, 3), HabitEngine.stats(habit, today))
    }

    @Test fun gapsResetCurrentStreakWhileLongestCountsAnEarlierRun() {
        val habit = Habit("read", "阅读", listOf(today.minusDays(10), today.minusDays(9), today.minusDays(8), today.minusDays(3)))
        assertEquals(HabitStats(4, 0, 3), HabitEngine.stats(habit, today))
        assertEquals(HabitStats(5, 1, 3), HabitEngine.stats(habit.copy(dates = habit.dates + today), today))
    }

    @Test fun streaksCrossYearBoundariesAndLeapDaysWithoutCountingFutureDates() {
        val yearEnd = Habit("read", "阅读", dates("2025-12-31", "2026-01-02", "2025-12-30", "2026-01-01", "2026-01-03"))
        assertEquals(HabitStats(4, 4, 4), HabitEngine.stats(yearEnd, LocalDate.of(2026, 1, 2)))
        val leap = Habit("read", "阅读", dates("2024-03-01", "2024-02-28", "2024-02-29"))
        assertEquals(HabitStats(3, 3, 3), HabitEngine.stats(leap, LocalDate.of(2024, 3, 1)))
        val ordinary = Habit("read", "阅读", dates("2023-03-01", "2023-02-28"))
        assertEquals(HabitStats(2, 2, 2), HabitEngine.stats(ordinary, LocalDate.of(2023, 3, 1)))
    }

    @Test fun statsHandleBothSupportedYearEdgesWithoutDateOverflow() {
        val first = LocalDate.of(1900, 1, 1)
        val last = LocalDate.of(9999, 12, 31)
        assertEquals(HabitStats(1, 1, 1), HabitEngine.stats(Habit("read", "阅读", listOf(first)), first))
        assertEquals(HabitStats(2, 2, 2), HabitEngine.stats(Habit("read", "阅读", listOf(last, last.minusDays(1))), last))
        assertEquals(HabitStats(0, 0, 0), HabitEngine.stats(Habit("read", "阅读"), LocalDate.MIN))
    }
}
