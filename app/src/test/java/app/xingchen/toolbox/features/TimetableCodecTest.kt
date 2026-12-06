package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

class TimetableCodecTest {
    private val monday = LocalDate.of(2026, 12, 7)

    private fun course(
        id: String = "course-1",
        title: String = "数学",
        location: String = "教学楼 101",
        dayOfWeek: Int = 1,
        startMinute: Int = 540,
        endMinute: Int = 600,
        startWeek: Int = 1,
        endWeek: Int = 30,
        weekPattern: String = "all"
    ) = Course(id, title, location, dayOfWeek, startMinute, endMinute, startWeek, endWeek, weekPattern)

    private fun rejects(block: () -> Unit): IllegalArgumentException {
        try {
            block()
            fail("Expected a readable validation error")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message?.isNotBlank() == true)
            return error
        }
        throw AssertionError("Validation should have failed")
    }

    private fun jsonWithCourse() = JSONObject(TimetableCodec.encode(TimetableState(monday, listOf(course()))))

    private fun integerPayload(field: String, raw: String): String {
        val json = jsonWithCourse()
        val target = if (field == "version") json else json.getJSONArray("courses").getJSONObject(0)
        target.put(field, "__RAW_INTEGER__")
        return json.toString().replace("\"__RAW_INTEGER__\"", raw)
    }

    @Test fun datesRequireCanonicalIsoFormatAndRealGregorianDays() {
        listOf("1900-01-01", "2000-02-29", "2024-02-29", "9999-12-31").forEach { text ->
            assertEquals(text, TimetableCodec.parseDate(text).toString())
        }
        listOf(
            "", "2026-2-01", "26-02-01", "2026-02-1", "2026/02/01", " 2026-02-01",
            "2026-02-01 ", "+2026-02-01", "１８９９-01-01", "1899-12-31", "0000-01-01",
            "10000-01-01", "1900-02-29", "2100-02-29", "2026-02-29", "2026-04-31",
            "2026-00-01", "2026-13-01", "2026-01-00", "2026-12-32", "2026-02-01T00:00:00"
        ).forEach { invalid -> rejects { TimetableCodec.parseDate(invalid) } }
    }

    @Test fun allTimeValuesRoundTripIncludingEndOfDay() {
        for (minute in 0..1440) {
            assertEquals(minute, TimetableCodec.parseTime(TimetableCodec.formatTime(minute)))
        }
        assertEquals("00:00", TimetableCodec.formatTime(0))
        assertEquals("09:05", TimetableCodec.formatTime(545))
        assertEquals("23:59", TimetableCodec.formatTime(1439))
        assertEquals("24:00", TimetableCodec.formatTime(1440))
    }

    @Test fun timeInputDoesNotTrimCoerceOrAcceptOutOfRangeComponents() {
        listOf(
            "", "9:00", "09:0", "009:00", "09:000", " 09:00", "09:00 ", "09.00", "09:00:00",
            "24:01", "24:59", "25:00", "23:60", "00:60", "-1:00", "+9:00", "０９:００", "09:\n0"
        ).forEach { invalid -> rejects { TimetableCodec.parseTime(invalid) } }
        listOf(-1, 1441, Int.MIN_VALUE, Int.MAX_VALUE).forEach { invalid ->
            rejects { TimetableCodec.formatTime(invalid) }
        }
    }

    @Test fun titleAndLocationNormalizationPreservesUnicodeAndEnforcesLimits() {
        assertEquals("高等数学 🌙", TimetableCodec.normalizeTitle("  高等数学 🌙  "))
        assertEquals("东楼 · 301", TimetableCodec.normalizeLocation("  东楼 · 301  "))
        assertEquals("", TimetableCodec.normalizeLocation("   "))
        assertEquals("题".repeat(60), TimetableCodec.normalizeTitle("题".repeat(60)))
        assertEquals("楼".repeat(100), TimetableCodec.normalizeLocation("楼".repeat(100)))
        rejects { TimetableCodec.normalizeTitle(" \t ") }
        rejects { TimetableCodec.normalizeTitle("题".repeat(61)) }
        rejects { TimetableCodec.normalizeLocation("楼".repeat(101)) }
        listOf('\u0000', '\u0001', '\n', '\r', '\t', '\u007f', '\u0085', '\u2028', '\u2029').forEach { char ->
            rejects { TimetableCodec.normalizeTitle("前${char}后") }
        }
        listOf('\u0000', '\n', '\t', '\u007f', '\u0085').forEach { char ->
            rejects { TimetableCodec.normalizeLocation("东${char}楼") }
        }
    }

    @Test fun courseValidationRequiresCanonicalStringsAndSafeBoundedIds() {
        val valid = course(id = "课程-🌙", title = "高等数学 🌙", location = "")
        assertEquals(valid, TimetableCodec.validateCourse(valid))
        assertEquals("i".repeat(80), TimetableCodec.validateCourse(course(id = "i".repeat(80))).id)
        listOf("", " ", " id", "id ", "x".repeat(81), "bad\nkey", "bad\u0000key", "bad\u2028key", "bad\u2029key").forEach { id ->
            rejects { TimetableCodec.validateCourse(course(id = id)) }
        }
        rejects { TimetableCodec.validateCourse(course(title = " 数学")) }
        rejects { TimetableCodec.validateCourse(course(title = "数学 ")) }
        rejects { TimetableCodec.validateCourse(course(location = " 教室")) }
        rejects { TimetableCodec.validateCourse(course(location = "教室 ")) }
    }

    @Test fun courseValidationEnforcesDayTimeAndWeekBounds() {
        listOf(
            course(dayOfWeek = 0), course(dayOfWeek = 8), course(startMinute = -1),
            course(startMinute = 1440, endMinute = 1440), course(endMinute = 0),
            course(endMinute = 1441), course(startMinute = 600, endMinute = 600),
            course(startMinute = 601, endMinute = 600), course(startWeek = 0),
            course(endWeek = 31), course(startWeek = 4, endWeek = 3)
        ).forEach { invalid -> rejects { TimetableCodec.validateCourse(invalid) } }
        listOf(
            course(dayOfWeek = 7, startMinute = 0, endMinute = 1, startWeek = 1, endWeek = 1),
            course(startMinute = 1439, endMinute = 1440, startWeek = 30, endWeek = 30)
        ).forEach { valid -> assertEquals(valid, TimetableCodec.validateCourse(valid)) }
    }

    @Test fun parityMustBeKnownAndHaveAnOccurrenceWithinTheSelectedRange() {
        listOf("", "ALL", "Odd", " all", "weekly").forEach { pattern ->
            rejects { TimetableCodec.validateCourse(course(weekPattern = pattern)) }
        }
        rejects { TimetableCodec.validateCourse(course(startWeek = 1, endWeek = 1, weekPattern = "even")) }
        rejects { TimetableCodec.validateCourse(course(startWeek = 2, endWeek = 2, weekPattern = "odd")) }
        val odd = course(startWeek = 29, endWeek = 29, weekPattern = "odd")
        val even = course(startWeek = 30, endWeek = 30, weekPattern = "even")
        assertEquals(odd, TimetableCodec.validateCourse(odd))
        assertEquals(even, TimetableCodec.validateCourse(even))
    }

    @Test fun unicodeStateRoundTripPreservesEveryCourseFieldAndAllowsOverlaps() {
        val state = TimetableState(monday, listOf(
            course(id = "课程-🌙", title = "高等数学 🌙", location = "东楼 · 301", dayOfWeek = 7,
                startMinute = 1320, endMinute = 1440, startWeek = 2, endWeek = 28, weekPattern = "even"),
            course(id = "课程-☀", title = "物理", location = "", dayOfWeek = 7,
                startMinute = 1350, endMinute = 1440, startWeek = 1, endWeek = 30, weekPattern = "all")
        ))
        assertEquals(state, TimetableCodec.decode(TimetableCodec.encode(state)))
        val empty = TimetableCodec.encode(TimetableState())
        assertTrue(JSONObject(empty).get("termStart") === JSONObject.NULL)
        assertEquals(TimetableState(), TimetableCodec.decode(empty))
    }

    @Test fun rootSchemaRequiresAllFieldsAndRejectsUnknownFieldsAndTrailingContent() {
        listOf("version", "termStart", "courses").forEach { key ->
            val json = jsonWithCourse().apply { remove(key) }
            rejects { TimetableCodec.decode(json.toString()) }
        }
        rejects { TimetableCodec.decode(jsonWithCourse().put("format", "other").toString()) }
        listOf("", "not json", "[]", "null", "7", "true", "\"text\"", "{", "{} {} ").forEach { text ->
            rejects { TimetableCodec.decode(text) }
        }
        rejects { TimetableCodec.decode(TimetableCodec.encode(TimetableState()) + " false") }
    }

    @Test fun courseSchemaRequiresExactlyAllNineFields() {
        val fields = listOf("id", "title", "location", "dayOfWeek", "startMinute", "endMinute", "startWeek", "endWeek", "weekPattern")
        fields.forEach { key ->
            val json = jsonWithCourse()
            json.getJSONArray("courses").getJSONObject(0).remove(key)
            rejects { TimetableCodec.decode(json.toString()) }
        }
        val unknown = jsonWithCourse()
        unknown.getJSONArray("courses").getJSONObject(0).put("extra", "ignored?")
        rejects { TimetableCodec.decode(unknown.toString()) }
        listOf<Any>(7, "course", true, JSONObject.NULL, JSONArray()).forEach { item ->
            rejects { TimetableCodec.decode(jsonWithCourse().put("courses", JSONArray().put(item)).toString()) }
        }
    }

    @Test fun schemaDoesNotCoerceWrongStringArrayOrTermDateTypes() {
        listOf<Any>(JSONObject.NULL, "[]", 1, false, JSONObject()).forEach { value ->
            rejects { TimetableCodec.decode(jsonWithCourse().put("courses", value).toString()) }
        }
        listOf<Any>(false, 20261207, JSONArray(), JSONObject()).forEach { value ->
            rejects { TimetableCodec.decode(jsonWithCourse().put("termStart", value).toString()) }
        }
        listOf("id", "title", "location", "weekPattern").forEach { field ->
            listOf<Any>(1, false, JSONObject.NULL, JSONArray(), JSONObject()).forEach { value ->
                val json = jsonWithCourse()
                json.getJSONArray("courses").getJSONObject(0).put(field, value)
                rejects { TimetableCodec.decode(json.toString()) }
            }
        }
    }

    @Test fun versionAndNumericFieldsRejectFractionsExponentStringsBooleansAndOverflow() {
        val fields = listOf("version", "dayOfWeek", "startMinute", "endMinute", "startWeek", "endWeek")
        val invalidNumbers = listOf("1.0", "1.5", "1e0", "2147483648", "-2147483649", "9223372036854775807",
            "9223372036854775808", "\"1\"", "true", "null", "{}", "[]")
        fields.forEach { field ->
            invalidNumbers.forEach { raw -> rejects { TimetableCodec.decode(integerPayload(field, raw)) } }
        }
        listOf("0", "2", "-1").forEach { version ->
            rejects { TimetableCodec.decode(integerPayload("version", version)) }
        }
        assertEquals(1, TimetableCodec.decode(integerPayload("dayOfWeek", "1")).courses.single().dayOfWeek)
        assertEquals(1440, TimetableCodec.decode(integerPayload("endMinute", "1440")).courses.single().endMinute)
    }

    @Test fun decodingValidatesCanonicalStringsAndCourseSemantics() {
        listOf("title" to " 数学", "location" to "教室 ", "id" to " id", "title" to "坏\u2028标题").forEach { (key, value) ->
            val json = jsonWithCourse()
            json.getJSONArray("courses").getJSONObject(0).put(key, value)
            rejects { TimetableCodec.decode(json.toString()) }
        }
        listOf("dayOfWeek" to 8, "startMinute" to 600, "endMinute" to 0, "startWeek" to 31, "endWeek" to 0).forEach { (key, value) ->
            val json = jsonWithCourse()
            json.getJSONArray("courses").getJSONObject(0).put(key, value)
            rejects { TimetableCodec.decode(json.toString()) }
        }
        val json = jsonWithCourse()
        json.getJSONArray("courses").getJSONObject(0).put("weekPattern", "EVEN")
        rejects { TimetableCodec.decode(json.toString()) }
    }

    @Test fun termStartRequiresMondayWithinSupportedYearsInBothDirections() {
        val validDates = listOf(LocalDate.of(1900, 1, 1), LocalDate.of(2024, 2, 26), monday)
        validDates.forEach { date ->
            val state = TimetableState(date)
            assertEquals(state, TimetableCodec.decode(TimetableCodec.encode(state)))
        }
        rejects { TimetableCodec.encode(TimetableState(monday.plusDays(1))) }
        rejects { TimetableCodec.encode(TimetableState(LocalDate.of(1899, 12, 25))) }
        rejects { TimetableCodec.encode(TimetableState(LocalDate.of(10000, 1, 3))) }
        listOf("2026-12-08", "2026-02-29", "1900-02-29", "1899-12-25", "10000-01-03", "2026-12-7").forEach { text ->
            rejects { TimetableCodec.decode(jsonWithCourse().put("termStart", text).toString()) }
        }
    }

    @Test fun duplicateCourseIdsAreRejectedByEncodeAndDecode() {
        val first = course()
        rejects { TimetableCodec.encode(TimetableState(courses = listOf(first, first.copy(title = "物理")))) }
        val json = jsonWithCourse()
        json.getJSONArray("courses").put(JSONObject(json.getJSONArray("courses").getJSONObject(0).toString()).put("title", "物理"))
        rejects { TimetableCodec.decode(json.toString()) }
    }

    @Test fun courseCountBoundIsEnforcedWithoutTruncation() {
        val full = TimetableState(courses = List(TimetableCodec.MAX_COURSES) { course(id = "id-$it") })
        assertEquals(full, TimetableCodec.decode(TimetableCodec.encode(full)))
        rejects { TimetableCodec.encode(full.copy(courses = full.courses + course(id = "overflow"))) }
        val json = JSONObject(TimetableCodec.encode(full))
        json.getJSONArray("courses").put(JSONObject(json.getJSONArray("courses").getJSONObject(0).toString()).put("id", "overflow"))
        rejects { TimetableCodec.decode(json.toString()) }
    }

    @Test fun byteLimitUsesUtf8BytesAndAcceptsTheExactBoundary() {
        val encoded = TimetableCodec.encode(TimetableState(courses = listOf(course(title = "中文课程", location = "中文教室"))))
        val bytes = encoded.toByteArray(Charsets.UTF_8).size
        assertTrue(bytes > encoded.length)
        val atLimit = encoded + " ".repeat(TimetableCodec.MAX_BYTES - bytes)
        assertEquals(TimetableCodec.MAX_BYTES, atLimit.toByteArray(Charsets.UTF_8).size)
        assertEquals(TimetableCodec.decode(encoded), TimetableCodec.decode(atLimit))
        rejects { TimetableCodec.decode(atLimit + " ") }
        val overBytesWithinCharLimit = encoded + " ".repeat(TimetableCodec.MAX_BYTES - encoded.length)
        assertEquals(TimetableCodec.MAX_BYTES, overBytesWithinCharLimit.length)
        assertTrue(rejects { TimetableCodec.decode(overBytesWithinCharLimit) }.message!!.contains("128"))
    }

    @Test fun savingUpdatingAndDeletingPreservesOrderTermAndOriginalState() {
        val a = course(id = "a")
        val b = course(id = "b")
        val c = course(id = "c")
        val original = TimetableState(monday, listOf(a, b))
        val editedA = a.copy(title = "新课程", location = "另一间教室", endMinute = 660)
        val updated = TimetableEngine.saveCourse(original, editedA)
        assertEquals(listOf(editedA, b), updated.courses)
        assertEquals(monday, updated.termStart)
        val appended = TimetableEngine.saveCourse(updated, c)
        assertEquals(listOf(editedA, b, c), appended.courses)
        val deleted = TimetableEngine.deleteCourse(appended, "b")
        assertEquals(listOf(editedA, c), deleted.courses)
        assertEquals(monday, deleted.termStart)
        assertEquals(listOf(a, b), original.courses)
        rejects { TimetableEngine.deleteCourse(deleted, "missing") }
    }

    @Test fun savingAllowsOverlapsButRejectsInvalidCoursesAndCapacityOverflow() {
        val full = TimetableState(monday, List(TimetableCodec.MAX_COURSES) { course(id = "id-$it") })
        val edited = TimetableEngine.saveCourse(full, full.courses.first().copy(title = "更新"))
        assertEquals(100, edited.courses.size)
        assertEquals("更新", edited.courses.first().title)
        rejects { TimetableEngine.saveCourse(full, course(id = "overflow")) }
        rejects { TimetableEngine.saveCourse(TimetableState(), course(title = "")) }
        val overlap = TimetableEngine.saveCourse(TimetableState(courses = listOf(course(id = "a"))), course(id = "b"))
        assertEquals(2, overlap.courses.size)
        assertEquals(overlap, TimetableCodec.decode(TimetableCodec.encode(overlap)))
    }

    @Test fun settingTermStartPreservesCoursesAndRejectsNonMondaysAndYearOverflow() {
        val original = TimetableState(courses = listOf(course()))
        val updated = TimetableEngine.setTermStart(original, monday)
        assertEquals(TimetableState(monday, original.courses), updated)
        assertNull(original.termStart)
        rejects { TimetableEngine.setTermStart(original, monday.plusDays(1)) }
        rejects { TimetableEngine.setTermStart(original, LocalDate.of(1899, 12, 25)) }
        rejects { TimetableEngine.setTermStart(original, LocalDate.of(10000, 1, 3)) }
    }

    @Test fun weekForUsesMondayBoundariesAndStopsAfterThirtyWeeks() {
        val state = TimetableState(monday)
        assertNull(TimetableEngine.weekFor(TimetableState(), monday))
        assertNull(TimetableEngine.weekFor(state, monday.minusDays(1)))
        assertNull(TimetableEngine.weekFor(state, LocalDate.MIN))
        assertEquals(1, TimetableEngine.weekFor(state, monday))
        assertEquals(1, TimetableEngine.weekFor(state, monday.plusDays(6)))
        assertEquals(2, TimetableEngine.weekFor(state, monday.plusDays(7)))
        assertEquals(30, TimetableEngine.weekFor(state, monday.plusDays(203)))
        assertEquals(30, TimetableEngine.weekFor(state, monday.plusDays(209)))
        assertNull(TimetableEngine.weekFor(state, monday.plusDays(210)))
        assertNull(TimetableEngine.weekFor(state, LocalDate.MAX))
    }

    @Test fun weekForHandlesYearAndLeapDayTransitionsWithoutTimezoneAssumptions() {
        val yearBoundary = TimetableState(LocalDate.of(2026, 12, 28))
        assertEquals(1, TimetableEngine.weekFor(yearBoundary, LocalDate.of(2027, 1, 3)))
        assertEquals(2, TimetableEngine.weekFor(yearBoundary, LocalDate.of(2027, 1, 4)))
        val leapBoundary = TimetableState(LocalDate.of(2024, 2, 26))
        assertEquals(1, TimetableEngine.weekFor(leapBoundary, LocalDate.of(2024, 2, 29)))
        assertEquals(1, TimetableEngine.weekFor(leapBoundary, LocalDate.of(2024, 3, 3)))
        assertEquals(2, TimetableEngine.weekFor(leapBoundary, LocalDate.of(2024, 3, 4)))
    }

    @Test fun courseFilteringHonorsDayRangeParityAndAllThreeSortKeys() {
        val state = TimetableState(courses = listOf(
            course(id = "z", title = "Zulu", startMinute = 600, endMinute = 660),
            course(id = "a", title = "Alpha", startMinute = 600, endMinute = 660),
            course(id = "short", title = "Short", startMinute = 600, endMinute = 630),
            course(id = "early", startMinute = 540, endMinute = 600),
            course(id = "odd", startMinute = 700, endMinute = 760, startWeek = 2, endWeek = 5, weekPattern = "odd"),
            course(id = "even", startMinute = 800, endMinute = 860, startWeek = 2, endWeek = 4, weekPattern = "even"),
            course(id = "ended", startMinute = 900, endMinute = 960, endWeek = 2),
            course(id = "other-day", dayOfWeek = 2)
        ))
        assertEquals(listOf("early", "short", "a", "z", "odd"), TimetableEngine.coursesFor(state, 3, 1).map { it.id })
        assertEquals(listOf("early", "short", "a", "z", "even", "ended"), TimetableEngine.coursesFor(state, 2, 1).map { it.id })
        assertEquals(listOf("early", "short", "a", "z", "ended"), TimetableEngine.coursesFor(state, 1, 1).map { it.id })
        assertEquals(listOf("early", "short", "a", "z", "odd"), TimetableEngine.coursesFor(state, 5, 1).map { it.id })
        assertEquals(listOf("early", "short", "a", "z"), TimetableEngine.coursesFor(state, 30, 1).map { it.id })
        assertEquals(listOf("other-day"), TimetableEngine.coursesFor(state, 3, 2).map { it.id })
        assertTrue(TimetableEngine.coursesFor(state, 3, 7).isEmpty())
        assertEquals("z", state.courses.first().id)
    }

    @Test fun courseFilteringRejectsOutOfRangeQueries() {
        listOf(0, 31, Int.MIN_VALUE, Int.MAX_VALUE).forEach { week ->
            rejects { TimetableEngine.coursesFor(TimetableState(), week, 1) }
        }
        listOf(0, 8).forEach { day -> rejects { TimetableEngine.coursesFor(TimetableState(), 1, day) } }
    }

    @Test fun conflictsIgnoreSelfAdjacencyOtherDaysOppositeParityAndDisjointWeekRanges() {
        val target = course(id = "target", startWeek = 1, endWeek = 5, weekPattern = "odd")
        val state = TimetableState(courses = listOf(
            target,
            course(id = "adjacent-before", startMinute = 480, endMinute = 540),
            course(id = "adjacent-after", startMinute = 600, endMinute = 660),
            course(id = "other-day", dayOfWeek = 2),
            course(id = "opposite-parity", weekPattern = "even"),
            course(id = "different-weeks", startWeek = 7, endWeek = 9, weekPattern = "odd"),
            course(id = "only-common-even-week", startWeek = 4, endWeek = 4)
        ))
        assertTrue(TimetableEngine.conflicts(state, target).isEmpty())
        assertTrue(TimetableEngine.conflicts(TimetableState(), target).isEmpty())
    }

    @Test fun conflictsRequireAnActualCommonWeekAndStrictTimeOverlap() {
        val target = course(id = "target", startWeek = 1, endWeek = 5, weekPattern = "odd")
        val overlapStart = course(id = "overlap-start", startMinute = 500, endMinute = 560, startWeek = 2, endWeek = 3)
        val overlapEnd = course(id = "overlap-end", startMinute = 550, endMinute = 650, startWeek = 3, endWeek = 7, weekPattern = "odd")
        val contained = course(id = "contained", startMinute = 550, endMinute = 580, startWeek = 5, endWeek = 5)
        val state = TimetableState(courses = listOf(overlapEnd, course(id = "next-week", startWeek = 6, endWeek = 6), overlapStart, contained))
        assertEquals(listOf(overlapEnd, overlapStart, contained), TimetableEngine.conflicts(state, target))
        assertEquals(listOf(target), TimetableEngine.conflicts(TimetableState(courses = listOf(target)), overlapStart))
        val updatedSelf = target.copy(startMinute = 500, endMinute = 700)
        assertFalse(TimetableEngine.conflicts(TimetableState(courses = listOf(target)), updatedSelf).any())
    }

    @Test fun everyEngineEntryPointRejectsMalformedInputState() {
        val invalid = TimetableState(monday.plusDays(1), listOf(course()))
        rejects { TimetableEngine.saveCourse(invalid, course(id = "new")) }
        rejects { TimetableEngine.deleteCourse(invalid, "course-1") }
        rejects { TimetableEngine.setTermStart(invalid, monday) }
        rejects { TimetableEngine.weekFor(invalid, monday) }
        rejects { TimetableEngine.coursesFor(invalid, 1, 1) }
        rejects { TimetableEngine.conflicts(invalid, course(id = "new")) }
        rejects { TimetableEngine.conflicts(TimetableState(), course(weekPattern = "unknown")) }
    }
}
