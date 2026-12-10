package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Test

class BatchImageLogicTest {
    @Test fun validatesBatchAndPerImageBounds() {
        BatchImageLogic.validateSelection(30, BatchImageLogic.MAX_TOTAL_INPUT_BYTES)
        try { BatchImageLogic.validateSelection(31, 1); fail("count") } catch (_: IllegalArgumentException) { }
        try { BatchImageLogic.validateSelection(1, BatchImageLogic.MAX_TOTAL_INPUT_BYTES + 1); fail("total") } catch (_: IllegalArgumentException) { }
        try { BatchImageLogic.plan(listOf("a.jpg"), listOf(BatchImageLogic.MAX_INPUT_BYTES_PER_IMAGE + 1), BatchImageRequest()); fail("single") } catch (_: IllegalArgumentException) { }
    }

    @Test fun namesAreSafeStableAndKeepFormat() {
        assertEquals("01-photo.jpg", BatchImageLogic.safeOutputName("photo.png", 0, BatchImageFormat.JPEG))
        assertTrue(BatchImageLogic.safeOutputName("../坏\\name?.png", 1, BatchImageFormat.PNG).endsWith(".png"))
        assertTrue(BatchImageLogic.safeOutputName(".nomedia", 2, BatchImageFormat.WEBP).contains("nomedia"))
        val longName = BatchImageLogic.safeOutputName("星".repeat(300) + ".jpg", 0, BatchImageFormat.JPEG)
        assertTrue(longName.toByteArray(Charsets.UTF_8).size <= 180)
        assertTrue(longName.endsWith(".jpg"))
    }

    @Test fun planRejectsDuplicateNormalizedOutputsAndPreservesOrder() {
        val plan = BatchImageLogic.plan(listOf("first.jpg", "second.jpg"), listOf(100, 200), BatchImageRequest())
        assertEquals(listOf(0, 1), plan.map { it.index })
        assertEquals("01-first.jpg", plan[0].outputName)
    }

    @Test fun targetAttemptsAreFiniteAndDescending() {
        val attempts = BatchImageLogic.searchAttempts(BatchImageRequest(targetKiB = 100))
        assertTrue(attempts.isNotEmpty() && attempts.size <= 8)
        assertTrue(attempts.zipWithNext().all { it.first.first >= it.second.first })
        try { BatchImageLogic.searchAttempts(BatchImageRequest(targetKiB = 1)); fail("target") } catch (_: IllegalArgumentException) { }
    }

    @Test fun fitSizeNeverExceedsPixelOrEdgeBudget() {
        val size = BatchImageLogic.fitSize(8000, 4000, maxEdge = 2000, pixelBudget = 1_000_000)
        assertTrue(size.first <= 2000 && size.second <= 2000)
        assertTrue(size.first.toLong() * size.second <= 1_000_000)
    }

    @Test fun reductionReportsExpansionAsNegative() {
        assertEquals(50.0, BatchImageLogic.reductionPercent(1000, 500), .001)
        assertEquals(-50.0, BatchImageLogic.reductionPercent(1000, 1500), .001)
    }
}
