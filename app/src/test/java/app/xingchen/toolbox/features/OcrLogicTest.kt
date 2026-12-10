package app.xingchen.toolbox.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrLogicTest {
    @Test
    fun targetSizePreservesAspectRatioAndBudget() {
        val size = OcrLogic.targetSize(8000, 4000)
        assertEquals(4096, size.first)
        assertEquals(2048, size.second)
        assertTrue(size.first.toLong() * size.second <= OcrLogic.MAX_PIXELS)
    }

    @Test
    fun targetSizeRejectsInvalidAndHugeDimensions() {
        assertThrows(IllegalArgumentException::class.java) { OcrLogic.targetSize(0, 100) }
        assertThrows(IllegalArgumentException::class.java) { OcrLogic.targetSize(20_000, 20_000) }
    }

    @Test
    fun boundedTextMarksOnlyTheCallerResultAsLimited() {
        val text = "abcdef"
        assertEquals("abcdef", OcrLogic.boundedText(text, 6))
        assertEquals(3, OcrLogic.lineCount("一\n二\n三"))
        assertEquals(0, OcrLogic.lineCount(""))
    }

    @Test
    fun boundedTextRejectsAnUnsafeOutputLimit() {
        assertThrows(IllegalArgumentException::class.java) { OcrLogic.boundedText("x", 0) }
        assertThrows(IllegalArgumentException::class.java) { OcrLogic.boundedText("x", OcrLogic.MAX_OUTPUT_CHARS + 1) }
    }
}
