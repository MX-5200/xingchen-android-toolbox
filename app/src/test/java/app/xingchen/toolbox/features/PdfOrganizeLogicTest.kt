package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Test

class PdfOrganizeLogicTest {
    private fun info(pages: Int = 6, bytes: Long = 1024) = PdfInputInfo("a.pdf", bytes, pages)

    @Test fun parsesAscendingRangesAndPreservesExplicitOrder() {
        assertEquals(listOf(0, 1, 2, 4, 3), PdfOrganizeLogic.parsePageRange("1-3,5,4", 6))
    }

    @Test fun rejectsRepeatedOrOutOfBoundsPages() {
        assertFails { PdfOrganizeLogic.parsePageRange("1,1", 3) }
        assertFails { PdfOrganizeLogic.parsePageRange("1-4", 3) }
        assertFails { PdfOrganizeLogic.parsePageRange("0", 3) }
    }

    @Test fun planCombinesInputsAndAppliesRotation() {
        val plan = PdfOrganizeLogic.plan(listOf(info(), info(2)), listOf("1-2", "2"), 90, "out")
        assertEquals(3, plan.pages.size)
        assertEquals(listOf(0, 1, 1), plan.pages.map(PdfPageRef::pageIndex))
        assertTrue(plan.pages.all { it.rotation == 90 })
        assertEquals("out.pdf", plan.outputName)
    }

    @Test fun validatesLimitsAndProtectedDocuments() {
        assertFails { PdfOrganizeLogic.validateInputs(listOf(info(bytes = PdfOrganizeLogic.MAX_INPUT_BYTES + 1))) }
        assertFails { PdfOrganizeLogic.validateInputs(listOf(info().copy(encrypted = true))) }
        assertFails { PdfOrganizeLogic.validateInputs(listOf(info().copy(signed = true))) }
        assertFails { PdfOrganizeLogic.validateInputs(List(PdfOrganizeLogic.MAX_INPUTS + 1) { info() }) }
    }

    @Test fun rotationNormalizesOnlyQuarterTurns() {
        assertEquals(270, PdfOrganizeLogic.normalizeRotation(-90))
        assertEquals(0, PdfOrganizeLogic.normalizeRotation(360))
        assertFails { PdfOrganizeLogic.normalizeRotation(45) }
    }

    @Test fun emptyAndTooManyPagesAreRejected() {
        assertFails { PdfOrganizeLogic.plan(listOf(info()), listOf(""), 0, "x") }
        assertFails { PdfOrganizeLogic.plan(listOf(info(501)), listOf("1"), 0, "x") }
        assertFails { PdfOrganizeLogic.plan(listOf(info(PdfOrganizeLogic.MAX_PAGES)), listOf("1-500,501"), 0, "x") }
    }

    @Test fun malformedRangesCannotSilentlySelectDifferentPages() {
        listOf("", "1,", ",1", "1,,2", "3-1", "1-2-3", "01", "-1", "+1", "1.0", "1;2", "1\n2").forEach { value ->
            assertFails { PdfOrganizeLogic.parsePageRange(value, 6) }
        }
        assertFails { PdfOrganizeLogic.parsePageRange("1-3,3-4", 6) }
    }

    @Test fun selectionCanDeletePagesAndReorderWithoutDuplicatingThem() {
        val plan = PdfOrganizeLogic.plan(listOf(info(6)), listOf("6,2,4"), 270, "selected.pdf")
        assertEquals(listOf(5, 1, 3), plan.pages.map { it.pageIndex })
        assertEquals(listOf(0, 0, 0), plan.pages.map { it.inputIndex })
        assertEquals("selected.pdf", plan.outputName)
    }

    @Test fun forgedPlansCannotEscapeInputPagesOrFileNameBoundary() {
        val valid = PdfOrganizeLogic.plan(listOf(info()), listOf("1-2"), 0, "ok")
        assertFails { PdfOrganizeLogic.validatePlan(valid.copy(pages = listOf(PdfPageRef(1, 0)))) }
        assertFails { PdfOrganizeLogic.validatePlan(valid.copy(pages = listOf(PdfPageRef(0, info().pages)))) }
        assertFails { PdfOrganizeLogic.validatePlan(valid.copy(pages = listOf(PdfPageRef(0, 0, 45)))) }
        assertFails { PdfOrganizeLogic.validatePlan(valid.copy(outputName = "../escape.pdf")) }
        assertFails { PdfOrganizeLogic.validatePlan(valid.copy(outputName = "x")) }
        PdfOrganizeLogic.validatePlan(valid)
    }

    @Test fun limitsApplyToAggregateBytesAndOutputPages() {
        val halfPlusOne = PdfOrganizeLogic.MAX_INPUT_BYTES / 2 + 1
        assertFails { PdfOrganizeLogic.validateInputs(listOf(info(bytes = halfPlusOne), info(bytes = halfPlusOne))) }
        assertFails { PdfOrganizeLogic.plan(listOf(info(300), info(300)), listOf("1-300", "1-300"), 0, "too-many") }
        assertFails { PdfOrganizeLogic.plan(listOf(info()), emptyList(), 0, "missing-range") }
    }

    private fun assertFails(block: () -> Unit) {
        try { block(); fail("expected failure") } catch (_: IllegalArgumentException) { }
    }
}
