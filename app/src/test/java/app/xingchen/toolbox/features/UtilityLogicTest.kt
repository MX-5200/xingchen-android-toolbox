package app.xingchen.toolbox.features

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

/** No Android classes: deterministic boundaries for the new native utility workflows. */
class UtilityLogicTest {
    private fun bad(block: () -> Unit) {
        try { block(); fail("Expected IllegalArgumentException") }
        catch (error: IllegalArgumentException) { assertTrue(error.message?.isNotBlank() == true) }
    }

    @Test fun nativeComponentLinkageFailuresBecomeReadableErrorsWithTheirCause() {
        val failures = listOf<LinkageError>(UnsatisfiedLinkError("codec"), NoClassDefFoundError("media class"),
            VerifyError("framework method"), ExceptionInInitializerError(IllegalStateException("native init")))
        failures.forEach { expected ->
            try {
                withUtilityComponentErrors { throw expected }
                fail("Component failure must be translated")
            } catch (actual: IllegalArgumentException) {
                assertSame(expected, actual.cause)
                assertTrue(actual.message.orEmpty().contains("处理组件"))
            }
        }
    }

    @Test fun componentGuardPreservesCancellationOrdinaryExceptionsAndOtherFatalErrors() {
        val failures = listOf(CancellationException("cancel"), IllegalStateException("ordinary failure"),
            OutOfMemoryError("memory failure"), StackOverflowError("unrelated fatal failure"))
        failures.forEach { expected ->
            val actual = try { withUtilityComponentErrors { throw expected } }
                catch (error: Throwable) { error }
            assertSame(expected, actual)
        }
    }

    @Test fun componentGuardReturnsNormalResults() {
        assertEquals("ready", withUtilityComponentErrors { "ready" })
    }

    private class SizedInput(private var remaining: Long) : InputStream() {
        var closed = false
        override fun read(): Int = if (remaining == 0L) -1 else { remaining--; 0 }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining == 0L) return -1
            val count = minOf(remaining, length.toLong()).toInt()
            remaining -= count
            return count
        }
        override fun close() { closed = true }
    }

    private class CountingOutput : OutputStream() {
        var bytes = 0L
        var closed = false
        override fun write(value: Int) { bytes++ }
        override fun write(buffer: ByteArray, offset: Int, length: Int) { bytes += length }
        override fun close() { closed = true }
    }

    @Test fun imageCopyMakesProgressAfterZeroByteReadsWithoutOwningStreams() {
        val expected = "星辰😀 image".toByteArray(Charsets.UTF_8)
        val content = ByteArrayInputStream(expected)
        var closed = false
        val source = object : InputStream() {
            override fun read(): Int = content.read()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = 0
            override fun close() { closed = true }
        }
        val target = object : ByteArrayOutputStream() {
            var closed = false
            override fun close() { closed = true; super.close() }
        }
        assertEquals(expected.size.toLong(), UtilityImageLogic.copyInput(source, target))
        assertArrayEquals(expected, target.toByteArray())
        assertFalse(closed)
        assertFalse(target.closed)
    }

    @Test fun imageCopyAcceptsExactByteLimitWithABoundedBuffer() {
        val source = SizedInput(UtilityImageLogic.MAX_INPUT_BYTES)
        val target = CountingOutput()
        assertEquals(UtilityImageLogic.MAX_INPUT_BYTES, UtilityImageLogic.copyInput(source, target))
        assertEquals(UtilityImageLogic.MAX_INPUT_BYTES, target.bytes)
        assertFalse(source.closed)
        assertFalse(target.closed)
    }

    @Test fun imageCopyRejectsOversizeBeforeWritingBeyondLimit() {
        val source = SizedInput(UtilityImageLogic.MAX_INPUT_BYTES + 1)
        val target = CountingOutput()
        bad { UtilityImageLogic.copyInput(source, target) }
        assertEquals(UtilityImageLogic.MAX_INPUT_BYTES, target.bytes)
        assertFalse(source.closed)
        assertFalse(target.closed)
    }

    @Test fun imageCopyRejectsEmptyInputWithoutWriting() {
        val target = CountingOutput()
        bad { UtilityImageLogic.copyInput(ByteArrayInputStream(byteArrayOf()), target) }
        assertEquals(0L, target.bytes)
    }

    @Test fun imageCopyCancellationDuringReadStopsBeforeWritingThatChunk() {
        var cancelled = false
        val source = object : InputStream() {
            override fun read(): Int = error("Bulk read should be used")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                cancelled = true
                return 1
            }
        }
        val target = CountingOutput()
        try {
            UtilityImageLogic.copyInput(source, target) { if (cancelled) throw CancellationException("cancel read") }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { assertEquals(0L, target.bytes) }
    }

    @Test fun imageCopyCancellationAtEndOfInputCannotReturnSuccess() {
        var reads = 0
        val source = object : InputStream() {
            override fun read(): Int = error("Bulk read should be used")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = if (++reads == 1) 1 else -1
        }
        val target = CountingOutput()
        try {
            UtilityImageLogic.copyInput(source, target) { if (reads > 1) throw CancellationException("cancel at EOF") }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { assertEquals(1L, target.bytes) }
    }

    @Test fun imagePlanNeverEnlargesOrLosesThinEdges() {
        assertEquals(UtilityImagePlan(640, 480), UtilityImageLogic.plan(640, 480, 8192))
        assertEquals(UtilityImagePlan(1920, 1080), UtilityImageLogic.plan(3840, 2160, 1920))
        assertEquals(UtilityImagePlan(8192, 1), UtilityImageLogic.plan(65535, 1, 8192))
        assertEquals(UtilityImagePlan(1, 64), UtilityImageLogic.plan(1, 65535, 64))
        assertEquals(UtilityImagePlan(4096, 1), UtilityImageLogic.plan(65535, 1, 8192, 4096))
        assertEquals(UtilityImagePlan(1, 4096), UtilityImageLogic.plan(1, 65535, 8192, 4096))
    }

    @Test fun imagePlanEnforcesPixelBudgetAndAspectRatio() {
        val large = UtilityImageLogic.plan(12000, 9000, 8192)
        assertTrue(large.pixels <= UtilityImageLogic.MAX_PIXELS)
        assertTrue(kotlin.math.abs(large.width.toDouble() / large.height - 4.0 / 3) < .01)
        val constrained = UtilityImageLogic.plan(8000, 6000, 8192, 4096)
        assertTrue(constrained.pixels <= 4096)
        assertTrue(constrained.width > 0 && constrained.height > 0)
    }

    @Test fun imagePlanRejectsInvalidSizesBombsAndBudgets() {
        bad { UtilityImageLogic.plan(0, 12, 2560) }
        bad { UtilityImageLogic.plan(12, -1, 2560) }
        bad { UtilityImageLogic.plan(Int.MAX_VALUE, Int.MAX_VALUE, 2560) }
        bad { UtilityImageLogic.plan(65535, 65535, 2560) }
        bad { UtilityImageLogic.plan(8000, 6000, 63) }
        bad { UtilityImageLogic.plan(8000, 6000, 8193) }
        bad { UtilityImageLogic.plan(8000, 6000, 2560, 4095) }
        bad { UtilityImageLogic.plan(8000, 6000, 2560, UtilityImageLogic.MAX_PIXELS + 1) }
    }

    @Test fun imageQualityAndMimeContractsAreExplicit() {
        UtilityImageLogic.validateQuality(1)
        UtilityImageLogic.validateQuality(100)
        bad { UtilityImageLogic.validateQuality(0) }
        bad { UtilityImageLogic.validateQuality(101) }
        assertEquals("image/jpeg", UtilityImageFormat.JPEG.mime)
        assertEquals("jpg", UtilityImageFormat.JPEG.extension)
        assertEquals("image/png", UtilityImageFormat.PNG.mime)
        assertFalse(UtilityImageFormat.PNG.lossy)
        assertEquals("image/webp", UtilityImageFormat.WEBP.mime)
        assertTrue(UtilityImageFormat.WEBP.lossy)
    }

    @Test fun measuredSizeCanIncreaseAndNeverPromisesAQualityRatio() {
        assertEquals(50.0, UtilityImageLogic.reductionPercent(200, 100), .0001)
        assertEquals(-50.0, UtilityImageLogic.reductionPercent(200, 300), .0001)
        assertEquals(0.0, UtilityImageLogic.reductionPercent(Long.MAX_VALUE, Long.MAX_VALUE), .0001)
        bad { UtilityImageLogic.reductionPercent(0, 1) }
        bad { UtilityImageLogic.reductionPercent(1, 0) }
        bad { UtilityImageLogic.reductionPercent(-1, 1) }
    }

    @Test fun emptyTextsHaveNoPhantomLines() {
        val result = TextComparisonEngine.compare("", "")
        assertTrue(result.equal)
        assertEquals(0, result.oldLineCount)
        assertEquals(0, result.newLineCount)
        assertTrue(result.lines.isEmpty())
    }

    @Test fun comparisonNormalizesAllLineEndingsButKeepsFinalEmptyLine() {
        val same = TextComparisonEngine.compare("甲\r\n乙\r丙\r\n", "甲\n乙\n丙\n")
        assertTrue(same.equal)
        assertEquals(4, same.unchanged)
        val newline = TextComparisonEngine.compare("甲", "甲\n")
        assertEquals(1, newline.added)
        assertEquals("", newline.lines.last().text)
        assertEquals(2, newline.lines.last().newNumber)
    }

    @Test fun replacementIsDeterministicDeletionThenAdditionWithBothLineNumbers() {
        val result = TextComparisonEngine.compare("甲\n乙\n丙", "甲\n新乙\n丙")
        assertEquals(listOf(TextChange.SAME, TextChange.REMOVED, TextChange.ADDED, TextChange.SAME), result.lines.map { it.change })
        assertEquals(1, result.added)
        assertEquals(1, result.removed)
        assertEquals(2, result.unchanged)
        assertEquals(TextComparisonLine(TextChange.REMOVED, 2, null, "乙"), result.lines[1])
        assertEquals(TextComparisonLine(TextChange.ADDED, null, 2, "新乙"), result.lines[2])
        assertEquals(TextComparisonLine(TextChange.SAME, 3, 3, "丙"), result.lines.last())
    }

    @Test fun eitherSideCanBeEmptyWithoutInventedReplacementLines() {
        val added = TextComparisonEngine.compare("", "a\n\nb")
        assertEquals(3, added.added)
        assertEquals(0, added.removed)
        assertTrue(added.lines.all { it.oldNumber == null && it.change == TextChange.ADDED })
        val removed = TextComparisonEngine.compare("a\n\nb", "")
        assertEquals(3, removed.removed)
        assertEquals(0, removed.added)
        assertTrue(removed.lines.all { it.newNumber == null && it.change == TextChange.REMOVED })
    }

    @Test fun ignoreOptionsAreExplicitAndPreserveInternalWhitespace() {
        val strict = TextComparisonEngine.compare("  HELLO  \n星辰", "hello\n星辰")
        assertFalse(strict.equal)
        val ignored = TextComparisonEngine.compare("  HELLO  \n星辰", "hello\n星辰", ignoreCase = true, trimLineEdges = true)
        assertTrue(ignored.equal)
        assertEquals(1, ignored.ignored)
        assertEquals("hello", ignored.lines.first().text)
        assertFalse(TextComparisonEngine.compare("a  b", "a b", trimLineEdges = true).equal)
        assertFalse(TextComparisonEngine.compare("a\nb", "b\na").equal)
    }

    @Test fun caseRulesDoNotDependOnPhoneLocale() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertTrue(TextComparisonEngine.compare("FILE", "file", ignoreCase = true).equal)
        } finally { Locale.setDefault(originalLocale) }
    }

    @Test fun unicodeCaseComparisonHandlesGreekFinalSigma() {
        val standalone = TextComparisonEngine.compare("Σ", "ς", ignoreCase = true)
        assertTrue(standalone.equal)
        assertEquals(1, standalone.unchanged)
        assertEquals("ς", standalone.lines.single().text)

        val contextual = TextComparisonEngine.compare("ΟΣ", "οσ", ignoreCase = true)
        assertTrue(contextual.equal)
        assertEquals(1, contextual.unchanged)
    }

    @Test fun repeatedLinesProduceAnExactMinimalEditScript() {
        val original = "a\na\nb\n中😀\na"
        val revised = "a\nb\na\n中😀\na\n"
        val result = TextComparisonEngine.compare(original, revised)
        assertEquals(original, result.lines.filter { it.change != TextChange.ADDED }.joinToString("\n") { it.text })
        assertEquals(revised, result.lines.filter { it.change != TextChange.REMOVED }.joinToString("\n") { it.text })
        assertEquals(2, result.added)
        assertEquals(1, result.removed)
    }

    @Test fun limitsRejectInsteadOfTruncatingAndExactLineLimitWorks() {
        assertTrue(TextComparisonEngine.compare("x".repeat(TextComparisonEngine.MAX_CHARS), "x").removed == 1)
        bad { TextComparisonEngine.compare("x".repeat(TextComparisonEngine.MAX_CHARS + 1), "") }
        bad { TextComparisonEngine.compare("", "x".repeat(TextComparisonEngine.MAX_CHARS + 1)) }
        val thousand = List(TextComparisonEngine.MAX_LINES) { "line $it" }.joinToString("\n")
        assertEquals(1000, TextComparisonEngine.compare(thousand, "").removed)
        bad { TextComparisonEngine.compare(thousand + "\n", "") }
        bad { TextComparisonEngine.compare("", thousand + "\n") }
    }

    @Test fun fullMatrixAtBothLimitsRetainsAnExactMinimalEditScript() {
        val rows = List(TextComparisonEngine.MAX_LINES) { "x".repeat(55) + it.toString().padStart(4, '0') }
        val original = rows.joinToString("\n")
        val revised = rows.asReversed().joinToString("\n")
        assertEquals(TextComparisonEngine.MAX_CHARS - 1, original.length)
        val result = TextComparisonEngine.compare(original, revised)
        assertEquals(999, result.added)
        assertEquals(999, result.removed)
        assertEquals(1, result.unchanged)
        assertEquals(original, result.lines.filter { it.change != TextChange.ADDED }.joinToString("\n") { it.text })
        assertEquals(revised, result.lines.filter { it.change != TextChange.REMOVED }.joinToString("\n") { it.text })
    }

    @Test fun cancellationEscapesBeforeReturningPartialComparison() {
        var checks = 0
        try {
            TextComparisonEngine.compare(List(500) { "old $it" }.joinToString("\n"), List(500) { "new $it" }.joinToString("\n"), checkCancelled = {
                if (++checks == 5) throw CancellationException("cancel comparison")
            })
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { assertEquals(5, checks) }
    }

    @Test fun reportsCarryRulesLineNumbersAndOptionalUnchangedContext() {
        val result = TextComparisonEngine.compare("same\nold", "same\nnew")
        val full = TextComparisonEngine.report(result)
        assertTrue(full.contains("= [1 → 1] same"))
        assertTrue(full.contains("- [2 → —] old"))
        assertTrue(full.contains("+ [— → 2] new"))
        assertTrue(full.contains("忽略大小写=false"))
        val changes = TextComparisonEngine.report(result, changesOnly = true)
        assertFalse(changes.contains("= [1 → 1] same"))
        assertTrue(changes.contains("old") && changes.contains("new"))
    }
}
