package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class LedgerCodecTest {
    private val date = LocalDate.of(2026, 12, 6)
    private val month = YearMonth.of(2026, 12)

    private fun rejects(block: () -> Unit) {
        try {
            block()
            fail("Expected a readable validation error")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message?.isNotBlank() == true)
        }
    }

    private fun entry(
        id: String = "e1",
        kind: String = "expense",
        cents: Long = 123L,
        category: String = "餐饮",
        note: String = "",
        date: LocalDate = this.date
    ): LedgerEntry = LedgerEntry(id, kind, cents, category, note, date)

    /** Unchecked JSON keeps decode validation independent of encode validation. */
    private fun raw(state: LedgerState): String {
        val entries = JSONArray().apply {
            state.entries.forEach { entry ->
                put(JSONObject().put("id", entry.id).put("kind", entry.kind)
                    .put("amountCents", entry.amountCents).put("category", entry.category)
                    .put("note", entry.note).put("date", entry.date.toString()))
            }
        }
        return JSONObject().put("version", 1).put("entries", entries).toString()
    }

    private fun payload(version: String = "1", amount: String = "1"): String =
        """{"version":$version,"entries":[{"id":"e1","kind":"expense","amountCents":$amount,"category":"餐饮","note":"","date":"2026-12-06"}]}"""

    private fun rejectsEntry(value: LedgerEntry) {
        rejects { LedgerCodec.validateEntry(value) }
        rejects { LedgerCodec.encode(LedgerState(listOf(value))) }
        rejects { LedgerCodec.decode(raw(LedgerState(listOf(value)))) }
    }

    private fun fullState(): LedgerState = LedgerState(List(LedgerCodec.MAX_ENTRIES) { index ->
        entry(id = "e$index", cents = LedgerCodec.MAX_AMOUNT_CENTS)
    })

    @Test fun parsesCentsExactlyWithWhitespaceLeadingZerosAndAtTheMaximum() {
        mapOf("0.01" to 1L, "0.1" to 10L, "0.29" to 29L, "1" to 100L, "1.01" to 101L,
            "1.10" to 110L, " 00012.30 " to 1230L, "\t100\n" to 10000L,
            "999999999.99" to LedgerCodec.MAX_AMOUNT_CENTS).forEach { (text, expected) ->
            assertEquals(expected, LedgerCodec.parseAmount(text))
        }
        assertEquals(1L, LedgerCodec.parseAmount("0".repeat(1000) + ".01"))
    }

    @Test fun rejectsZeroSignsExponentsGroupingFractionsAndOverflowWithoutRounding() {
        listOf("", " ", "0", "0.0", "000.00", "+1", "-1", "-0.00", "1e2", "1E-2", "1,000.00",
            ".5", "1.", "1.001", "1 2", "1\n2", "NaN", "Infinity", "１２.３４", "١٢.٣٤",
            "1000000000", "1000000000.00", "9223372036854775807", "9".repeat(1000)).forEach { text ->
            rejects { LedgerCodec.parseAmount(text) }
        }
    }

    @Test fun formatsPositiveNegativeAndExtremeLongValuesWithExactlyTwoDecimalPlaces() {
        mapOf(0L to "0.00", 1L to "0.01", 10L to "0.10", 100L to "1.00", 123456L to "1234.56",
            -1L to "-0.01", -10L to "-0.10", -123456L to "-1234.56",
            LedgerCodec.MAX_AMOUNT_CENTS to "999999999.99", Long.MAX_VALUE to "92233720368547758.07",
            Long.MIN_VALUE to "-92233720368547758.08").forEach { (cents, expected) ->
            assertEquals(expected, LedgerCodec.formatAmount(cents))
        }
    }

    @Test fun normalizesSingleLineUnicodeCategoriesAndOptionalNotesAtInclusiveLimits() {
        assertEquals("餐饮 · café 🍜", LedgerCodec.normalizeCategory(" \u3000餐饮 · café 🍜\u3000 "))
        assertEquals("午饭  与朋友", LedgerCodec.normalizeNote(" 午饭  与朋友 "))
        assertEquals("", LedgerCodec.normalizeNote("  \u3000 "))
        assertEquals("类".repeat(LedgerCodec.MAX_CATEGORY_CHARS), LedgerCodec.normalizeCategory("类".repeat(LedgerCodec.MAX_CATEGORY_CHARS)))
        assertEquals("注".repeat(LedgerCodec.MAX_NOTE_CHARS), LedgerCodec.normalizeNote("注".repeat(LedgerCodec.MAX_NOTE_CHARS)))
        rejects { LedgerCodec.normalizeCategory(" ") }
        rejects { LedgerCodec.normalizeCategory("类".repeat(LedgerCodec.MAX_CATEGORY_CHARS + 1)) }
        rejects { LedgerCodec.normalizeNote("注".repeat(LedgerCodec.MAX_NOTE_CHARS + 1)) }
    }

    @Test fun rejectsControlsAndUnicodeSeparatorsBeforeTrimmingText() {
        listOf('\u0000', '\u001f', '\u007f', '\u0085', '\n', '\r', '\t', '\u2028', '\u2029').forEach { char ->
            rejects { LedgerCodec.normalizeCategory("分类$char") }
            rejects { LedgerCodec.normalizeNote("${char}备注") }
        }
    }

    @Test fun validatesCanonicalEntryTextKindsIdsAmountsAndSupportedYears() {
        val valid = entry(id = "号".repeat(80), category = "类".repeat(30), note = "注".repeat(200), cents = LedgerCodec.MAX_AMOUNT_CENTS)
        assertEquals(valid, LedgerCodec.validateEntry(valid))
        listOf("", "  ", "x".repeat(81), "bad\u0000id", "bad\u2028id").forEach { id -> rejectsEntry(entry(id = id)) }
        listOf("", "refund", "Income", "income ").forEach { kind -> rejectsEntry(entry(kind = kind)) }
        listOf(0L, -1L, LedgerCodec.MAX_AMOUNT_CENTS + 1L, Long.MAX_VALUE).forEach { cents -> rejectsEntry(entry(cents = cents)) }
        listOf("", " 分类", "分类 ", "坏\n类").forEach { category -> rejectsEntry(entry(category = category)) }
        listOf(" 备注", "备注 ", "坏\u2029注").forEach { note -> rejectsEntry(entry(note = note)) }
        listOf(LocalDate.of(1899, 12, 31), LocalDate.of(10000, 1, 1)).forEach { date -> rejectsEntry(entry(date = date)) }
    }

    @Test fun datesUseAnExactIsoSpellingAndActualCalendarDays() {
        listOf("1900-01-01", "2000-02-29", "2024-02-29", "9999-12-31").forEach { text ->
            assertEquals(LocalDate.parse(text), LedgerCodec.parseDate(text))
        }
        listOf("2024-2-29", "2024-02-9", " 2024-02-29", "2024-02-29 ", "2024/02/29", "+2024-02-29",
            "２０２４-02-29", "2024-02-29T00:00:00", "1900-02-29", "2100-02-29", "2023-02-29",
            "2024-04-31", "2024-00-01", "2024-13-01", "2024-01-00", "1899-12-31", "10000-01-01").forEach { text ->
            rejects { LedgerCodec.parseDate(text) }
        }
    }

    @Test fun roundTripPreservesUnicodeNotesEntryOrderAndExactLongCents() {
        val state = LedgerState(listOf(
            entry(id = "收-😀", kind = "income", cents = LedgerCodec.MAX_AMOUNT_CENTS, category = "工资 · café", note = "奖金 \"十二月\" \\ 😀", date = LocalDate.of(9999, 12, 31)),
            entry(id = "expense", cents = 1L, note = "🍜", date = LocalDate.of(1900, 1, 1))
        ))
        val encoded = LedgerCodec.encode(state)
        val json = JSONObject(encoded)
        assertEquals(setOf("version", "entries"), json.keys().asSequence().toSet())
        assertEquals(1, json.get("version"))
        assertEquals(setOf("id", "kind", "amountCents", "category", "note", "date"),
            json.getJSONArray("entries").getJSONObject(0).keys().asSequence().toSet())
        assertEquals(state, LedgerCodec.decode(encoded))
        assertEquals(LedgerState(), LedgerCodec.decode(LedgerCodec.encode(LedgerState())))
    }

    @Test fun jsonVersionAndAmountRequireExactIntOrLongTypes() {
        assertEquals(1L, LedgerCodec.decode(payload()).entries.single().amountCents)
        assertEquals(2147483648L, LedgerCodec.decode(payload(amount = "2147483648")).entries.single().amountCents)
        listOf("0", "2", "1.0", "1e0", "\"1\"", "true", "null", "9223372036854775808").forEach { version ->
            rejects { LedgerCodec.decode(payload(version = version)) }
        }
        listOf("0", "-1", "1.0", "1.5", "1e0", "\"1\"", "true", "null", "{}", "[]",
            "100000000000", "9223372036854775808").forEach { amount ->
            rejects { LedgerCodec.decode(payload(amount = amount)) }
        }
    }

    @Test fun rejectsMalformedRootsTrailingDataAndWrongEntryArrayTypes() {
        listOf("", "not json", "[", "null", "true", "[]", "{}", "{\"version\":1", payload() + " trailing",
            payload() + " {}", payload() + "\u0000trailing", payload() + "\u000b").forEach { text ->
            rejects { LedgerCodec.decode(text) }
        }
        listOf<Any>(JSONObject.NULL, 1, true, "[]", JSONObject()).forEach { wrong ->
            rejects { LedgerCodec.decode(JSONObject().put("version", 1).put("entries", wrong).toString()) }
        }
        listOf<Any>(JSONObject.NULL, 1, true, "entry", JSONArray()).forEach { wrong ->
            rejects { LedgerCodec.decode(JSONObject().put("version", 1).put("entries", JSONArray().put(wrong)).toString()) }
        }
    }

    @Test fun rejectsMissingUnknownAndWrongTypedEntryFields() {
        val valid = JSONObject(payload())
        listOf("version", "entries").forEach { key ->
            rejects { LedgerCodec.decode(JSONObject(valid.toString()).apply { remove(key) }.toString()) }
        }
        rejects { LedgerCodec.decode(JSONObject(valid.toString()).put("extra", 1).toString()) }
        val fields = listOf("id", "kind", "amountCents", "category", "note", "date")
        fields.forEach { key ->
            val missing = JSONObject(valid.toString())
            missing.getJSONArray("entries").getJSONObject(0).remove(key)
            rejects { LedgerCodec.decode(missing.toString()) }
        }
        val extra = JSONObject(valid.toString())
        extra.getJSONArray("entries").getJSONObject(0).put("extra", 1)
        rejects { LedgerCodec.decode(extra.toString()) }
        (fields - "amountCents").forEach { key ->
            listOf<Any>(JSONObject.NULL, 1, true, JSONArray(), JSONObject()).forEach { wrong ->
                val json = JSONObject(valid.toString())
                json.getJSONArray("entries").getJSONObject(0).put(key, wrong)
                rejects { LedgerCodec.decode(json.toString()) }
            }
        }
        val invalidDate = JSONObject(valid.toString())
        invalidDate.getJSONArray("entries").getJSONObject(0).put("date", "2023-02-29")
        rejects { LedgerCodec.decode(invalidDate.toString()) }
    }

    @Test fun duplicateIdsAreRejectedRatherThanLosingAnEntry() {
        val state = LedgerState(listOf(entry(), entry(kind = "income", cents = 500L, category = "工资")))
        rejects { LedgerCodec.encode(state) }
        rejects { LedgerCodec.decode(raw(state)) }
        rejects { LedgerEngine.save(state, entry(cents = 1000L)) }
    }

    @Test fun entryCountLimitIsInclusiveForStorageAndRejectsTheNextRecord() {
        val state = fullState()
        assertEquals(state, LedgerCodec.decode(LedgerCodec.encode(state)))
        val overflow = state.copy(entries = state.entries + entry(id = "overflow"))
        rejects { LedgerCodec.encode(overflow) }
        rejects { LedgerCodec.decode(raw(overflow)) }
    }

    @Test fun encodedUtf8BoundIsEnforcedForValidEntriesBelowTheCharacterAndCountBounds() {
        val state = LedgerState(List(LedgerCodec.MAX_ENTRIES) { index ->
            entry(id = "号".repeat(76) + index.toString().padStart(4, '0'), category = "类".repeat(30), note = "注".repeat(200))
        })
        val json = raw(state)
        assertTrue(json.length < LedgerCodec.MAX_BYTES)
        assertTrue(json.toByteArray(Charsets.UTF_8).size > LedgerCodec.MAX_BYTES)
        assertTrue(state.entries.all { LedgerCodec.validateEntry(it) == it })
        rejects { LedgerCodec.encode(state) }
        rejects { LedgerCodec.decode(json) }
        rejects { LedgerEngine.save(state.copy(entries = state.entries.dropLast(1)), state.entries.last()) }
    }

    @Test fun decodeUtf8ByteLimitIsInclusiveAndCountsMultibyteText() {
        val state = LedgerState(listOf(entry(category = "餐饮")))
        val json = raw(state)
        val exact = json + " ".repeat(LedgerCodec.MAX_BYTES - json.toByteArray(Charsets.UTF_8).size)
        assertEquals(LedgerCodec.MAX_BYTES, exact.toByteArray(Charsets.UTF_8).size)
        assertEquals(state, LedgerCodec.decode(exact))
        val overflow = exact + " "
        assertTrue(overflow.length <= LedgerCodec.MAX_BYTES)
        rejects { LedgerCodec.decode(overflow) }
    }

    @Test fun savingAppendsNewIdsAndReplacesExistingIdsWithoutReorderingOrMutatingState() {
        val first = entry(id = "first")
        val second = entry(id = "second", cents = 99L)
        val initial = LedgerState(listOf(first, second))
        val added = entry(id = "new", kind = "income", cents = 500L)
        val appended = LedgerEngine.save(initial, added)
        assertEquals(listOf(first, second, added), appended.entries)
        val updated = first.copy(kind = "income", amountCents = 2L, category = "退款", note = "餐费退回", date = date.minusMonths(1))
        val replaced = LedgerEngine.save(appended, updated)
        assertEquals(listOf(updated, second, added), replaced.entries)
        assertEquals(replaced, LedgerEngine.save(replaced, updated))
        assertEquals(listOf(first, second), initial.entries)
        rejects { LedgerEngine.save(initial, added.copy(amountCents = -1L)) }
        rejects { LedgerEngine.save(initial, added.copy(category = " 餐饮 ")) }
    }

    @Test fun deletingPreservesOtherRecordsAndRejectsAnUnknownId() {
        val initial = LedgerState(listOf(entry(id = "first"), entry(id = "middle"), entry(id = "last")))
        assertEquals(initial.entries.filterNot { it.id == "middle" }, LedgerEngine.delete(initial, "middle").entries)
        assertEquals(3, initial.entries.size)
        assertEquals(LedgerState(), LedgerEngine.delete(LedgerState(listOf(entry())), "e1"))
        rejects { LedgerEngine.delete(initial, "missing") }
        rejects { LedgerEngine.delete(LedgerState(), "missing") }
    }

    @Test fun upsertsAtTheCountLimitAreAllowedButNewIdsRequireSpace() {
        val state = fullState()
        val updated = state.entries[100].copy(amountCents = 1L)
        val saved = LedgerEngine.save(state, updated)
        assertEquals(LedgerCodec.MAX_ENTRIES, saved.entries.size)
        assertEquals(updated, saved.entries[100])
        assertEquals(state.entries.take(100), saved.entries.take(100))
        rejects { LedgerEngine.save(state, entry(id = "extra")) }
        val removed = LedgerEngine.delete(state, "e100")
        val appended = LedgerEngine.save(removed, entry(id = "extra"))
        assertEquals(LedgerCodec.MAX_ENTRIES, appended.entries.size)
        assertEquals("extra", appended.entries.last().id)
    }

    @Test fun monthlyEntriesFilterByYearAndMonthAndSortStablyByDescendingDate() {
        val initial = LedgerState(listOf(
            entry(id = "equal-first", date = LocalDate.of(2026, 12, 6)),
            entry(id = "previous-year", date = LocalDate.of(2025, 12, 6)),
            entry(id = "last-day", date = LocalDate.of(2026, 12, 31)),
            entry(id = "previous-month", date = LocalDate.of(2026, 11, 6)),
            entry(id = "equal-second", date = LocalDate.of(2026, 12, 6)),
            entry(id = "first-day", date = LocalDate.of(2026, 12, 1)),
            entry(id = "next-year", date = LocalDate.of(2027, 1, 6))
        ))
        assertEquals(listOf("last-day", "equal-first", "equal-second", "first-day"),
            LedgerEngine.entriesForMonth(initial, month).map { it.id })
        assertEquals(listOf("previous-year"), LedgerEngine.entriesForMonth(initial, YearMonth.of(2025, 12)).map { it.id })
        assertEquals("equal-first", initial.entries.first().id)
        assertEquals(emptyList<LedgerEntry>(), LedgerEngine.entriesForMonth(initial, YearMonth.of(2026, 10)))
    }

    @Test fun summaryKeepsRefundIncomeSeparateAndProducesANegativeBalanceWithoutNegativeEntries() {
        val state = LedgerState(listOf(
            entry(id = "expense", cents = 1000L),
            entry(id = "refund", kind = "income", cents = 101L, category = "餐饮", note = "退款"),
            entry(id = "income", kind = "income", cents = 99L, category = "工资"),
            entry(id = "cent", cents = 1L),
            entry(id = "other-month", kind = "income", cents = 999999L, date = date.minusMonths(1)),
            entry(id = "other-year", cents = 999999L, date = date.minusYears(1))
        ))
        val summary = LedgerEngine.summary(state, month)
        assertEquals(LedgerSummary(200L, 1001L), summary)
        assertEquals(-801L, summary.balanceCents)
        assertEquals("-8.01", LedgerCodec.formatAmount(summary.balanceCents))
        assertEquals(LedgerSummary(0L, 0L), LedgerEngine.summary(state, YearMonth.of(2027, 1)))
    }

    @Test fun largestAllowedAggregateAmountsStayExactInLongTotalsAndBalance() {
        val expenses = fullState()
        val expected = LedgerCodec.MAX_ENTRIES.toLong() * LedgerCodec.MAX_AMOUNT_CENTS
        assertTrue(expected > Int.MAX_VALUE.toLong())
        val expenseSummary = LedgerEngine.summary(expenses, month)
        assertEquals(LedgerSummary(0L, expected), expenseSummary)
        assertEquals(-expected, expenseSummary.balanceCents)
        val incomes = LedgerState(expenses.entries.map { it.copy(kind = "income") })
        assertEquals(LedgerSummary(expected, 0L), LedgerEngine.summary(incomes, month))
        assertEquals(listOf(LedgerCategoryTotal("餐饮", expected)), LedgerEngine.categoryTotals(expenses, month, "expense"))
    }

    @Test fun categoryTotalsSeparateKindsAndExactNamesThenSortByAmountAndCategory() {
        val state = LedgerState(listOf(
            entry(id = "food1", cents = 120L, category = "Food"),
            entry(id = "food2", cents = 80L, category = "Food"),
            entry(id = "case", cents = 200L, category = "food"),
            entry(id = "transport", cents = 300L, category = "Bus"),
            entry(id = "tie", cents = 200L, category = "Books"),
            entry(id = "income", kind = "income", cents = 999L, category = "Food"),
            entry(id = "last-month", cents = 999L, category = "Food", date = date.minusMonths(1)),
            entry(id = "last-year", cents = 999L, category = "Bus", date = date.minusYears(1))
        ))
        assertEquals(listOf(LedgerCategoryTotal("Bus", 300L), LedgerCategoryTotal("Books", 200L),
            LedgerCategoryTotal("Food", 200L), LedgerCategoryTotal("food", 200L)),
            LedgerEngine.categoryTotals(state, month, "expense"))
        assertEquals(listOf(LedgerCategoryTotal("Food", 999L)), LedgerEngine.categoryTotals(state, month, "income"))
        assertEquals(emptyList<LedgerCategoryTotal>(), LedgerEngine.categoryTotals(state, YearMonth.of(2027, 1), "expense"))
    }

    @Test fun categoryQueriesRejectUnknownKindsEvenWhenNoEntriesMatch() {
        listOf("", "refund", "Income", "expense ").forEach { kind ->
            rejects { LedgerEngine.categoryTotals(LedgerState(), month, kind) }
        }
    }
}
