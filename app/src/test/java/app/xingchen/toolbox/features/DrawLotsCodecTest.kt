package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DrawLotsCodecTest {
    private fun rejects(block: () -> Unit) {
        try {
            block()
            fail("Expected a readable validation error")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message?.isNotBlank() == true)
        }
    }

    @Test fun parsesTrimmedLinesAndIgnoresBlankLines() {
        assertEquals(listOf("甲", "乙 丙", "😀"), DrawLotsCodec.parseCandidates(" 甲 \n\n乙 丙\r\n😀 "))
        assertEquals(emptyList<String>(), DrawLotsCodec.parseCandidates("\n \n"))
    }

    @Test fun rejectsDuplicateNamesIgnoringCaseAndInvalidLimits() {
        rejects { DrawLotsCodec.parseCandidates("Alice\nalice") }
        rejects { DrawLotsCodec.parseCandidates("甲\n${"乙".repeat(DrawLotsCodec.MAX_CANDIDATE_CHARS + 1)}") }
        rejects { DrawLotsCodec.parseCandidates(List(DrawLotsCodec.MAX_CANDIDATES + 1) { "候选$it" }.joinToString("\n")) }
        rejects { DrawLotsCodec.parseCandidates("甲\n坏\u0001项") }
        rejects { DrawLotsCodec.parseCandidates("甲".repeat(DrawLotsCodec.MAX_INPUT_CHARS + 1)) }
    }

    @Test fun stateRoundTripPreservesUnicodeCandidatesAndHistory() {
        val state = DrawLotsState(
            candidates = listOf("早班", "晚班 😀", "午餐 · 面") ,
            history = listOf(
                DrawLotsRecord("draw-1", "晚班 😀", 1_800_000_000_123L),
                DrawLotsRecord("draw-2", "午餐 · 面", 1_800_000_000_456L)
            )
        )
        assertEquals(state, DrawLotsCodec.decode(DrawLotsCodec.encode(state)))
    }

    @Test fun rejectsMalformedFormatVersionAndFieldTypes() {
        val valid = DrawLotsCodec.encode(DrawLotsState(listOf("甲", "乙")))
        rejects { DrawLotsCodec.decode("not json") }
        rejects { DrawLotsCodec.decode(JSONObject(valid).put("format", "other").toString()) }
        rejects { DrawLotsCodec.decode(JSONObject(valid).put("version", 2).toString()) }
        rejects { DrawLotsCodec.decode(JSONObject(valid).put("candidates", JSONArray().put(7)).toString()) }
        rejects { DrawLotsCodec.decode(JSONObject(valid).apply { remove("history") }.toString()) }
    }

    @Test fun rejectsInvalidAndDuplicateHistoryRecords() {
        val valid = DrawLotsCodec.encode(DrawLotsState(listOf("甲", "乙")))
        val brokenTime = JSONObject(valid)
        brokenTime.getJSONArray("history").put(JSONObject()
            .put("id", "draw-1")
            .put("candidate", "甲")
            .put("drawnAtMillis", -1))
        rejects { DrawLotsCodec.decode(brokenTime.toString()) }

        val duplicateIds = JSONObject(valid)
        duplicateIds.getJSONArray("history")
            .put(JSONObject().put("id", "same").put("candidate", "甲").put("drawnAtMillis", 10))
            .put(JSONObject().put("id", "same").put("candidate", "乙").put("drawnAtMillis", 11))
        rejects { DrawLotsCodec.decode(duplicateIds.toString()) }
    }

    @Test fun selectionUsesTheProvidedBoundAndReturnsTheIndexedCandidate() {
        var requestedBound = 0
        val selected = DrawLotsEngine.choose(listOf("甲", "乙", "丙")) { bound ->
            requestedBound = bound
            1
        }
        assertEquals(3, requestedBound)
        assertEquals("乙", selected)
    }

    @Test fun selectionRequiresAtLeastTwoCandidatesAndChecksRandomIndex() {
        rejects { DrawLotsEngine.choose(listOf("唯一")) { 0 } }
        rejects { DrawLotsEngine.choose(listOf("甲", "乙")) { 2 } }
    }

    @Test fun timeDecodingRejectsFractionsWrongTypesAndOverflowWithoutRounding() {
        fun payload(time: String) = """{"format":"xingchen-draw-lots","version":1,"candidates":["甲","乙"],"history":[{"id":"time","candidate":"甲","drawnAtMillis":$time}]}"""
        assertEquals(Long.MAX_VALUE, DrawLotsCodec.decode(payload(Long.MAX_VALUE.toString())).history.single().drawnAtMillis)
        assertEquals(0L, DrawLotsCodec.decode(payload("0")).history.single().drawnAtMillis)
        listOf("9223372036854775808", "1.5", "1.0", "1e0", "-1", "\"1\"", "true", "null").forEach { invalid ->
            rejects { DrawLotsCodec.decode(payload(invalid)) }
        }
    }

    @Test fun decodeRejectsDuplicatesAndOverLimitHistoryEvenInOtherwiseValidJson() {
        val duplicate = JSONObject(DrawLotsCodec.encode(DrawLotsState()))
            .put("candidates", JSONArray().put("Alice").put("alice"))
        rejects { DrawLotsCodec.decode(duplicate.toString()) }
        val tooMany = DrawLotsState(history = List(DrawLotsCodec.MAX_HISTORY + 1) { DrawLotsRecord("r$it", "甲", it.toLong()) })
        rejects { DrawLotsCodec.encode(tooMany) }
    }

    @Test fun prependingHistoryKeepsNewestOneHundredRecords() {
        val oldHistory = List(DrawLotsCodec.MAX_HISTORY) { index ->
            DrawLotsRecord("id-$index", "候选$index", index.toLong())
        }
        val updated = DrawLotsEngine.prepend(
            DrawLotsState(listOf("甲", "乙"), oldHistory),
            DrawLotsRecord("newest", "甲", 999L)
        )
        assertEquals(DrawLotsCodec.MAX_HISTORY, updated.history.size)
        assertEquals("newest", updated.history.first().id)
        assertFalse(updated.history.any { it.id == "id-${DrawLotsCodec.MAX_HISTORY - 1}" })
    }
}
