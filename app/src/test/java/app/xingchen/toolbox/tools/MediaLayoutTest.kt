package app.xingchen.toolbox.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLayoutTest {
    private fun bad(block: () -> Unit) {
        try { block(); throw AssertionError("Expected IllegalArgumentException") }
        catch (error: IllegalArgumentException) { assertTrue(error.message?.isNotBlank() == true) }
    }

    @Test fun fitNeverUpscalesPhotosByDefault() {
        assertEquals(MediaLayout.Size(320, 200), MediaLayout.fit(MediaLayout.Size(320, 200), 2560))
        assertEquals(MediaLayout.Size(2560, 1920), MediaLayout.fit(MediaLayout.Size(8000, 6000), 2560))
    }

    @Test fun pdfFitCanUpscaleToReadablePageDimensions() {
        val result = MediaLayout.fit(MediaLayout.Size(595, 842), 1600, allowUpscale = true)
        assertEquals(1600, result.height)
        assertTrue(result.width in 1130..1131)
    }

    @Test fun fitHandlesOnePixelStripsAndHostileIntDimensions() {
        val sources = listOf(MediaLayout.Size(Int.MAX_VALUE, 1), MediaLayout.Size(1, Int.MAX_VALUE),
            MediaLayout.Size(Int.MAX_VALUE, Int.MAX_VALUE), MediaLayout.Size(999, 1000))
        sources.forEach { source ->
            val result = MediaLayout.fit(source, 4096, 1000)
            assertTrue(result.pixels <= 1000)
            assertTrue(result.width in 1..4096 && result.height in 1..4096)
        }
    }

    @Test fun fitHonorsTwelveMegapixelCeiling() {
        val result = MediaLayout.fit(MediaLayout.Size(12000, 12000), 8192)
        assertTrue(result.pixels <= 12_000_000L)
        assertTrue(result.width in 3463..3464)
    }

    @Test fun fitRejectsImpossibleOrUnboundedArguments() {
        bad { MediaLayout.Size(0, 5) }
        bad { MediaLayout.Size(1, -1) }
        bad { MediaLayout.fit(MediaLayout.Size(10, 10), 0) }
        bad { MediaLayout.fit(MediaLayout.Size(10, 10), 16385) }
        bad { MediaLayout.fit(MediaLayout.Size(10, 10), 10, 0) }
        bad { MediaLayout.fit(MediaLayout.Size(10, 10), 10, 12_000_001) }
    }

    @Test fun verticalStitchNormalizesWidthWithoutUpscaling() {
        val result = MediaLayout.stitch(listOf(MediaLayout.Size(100, 200), MediaLayout.Size(200, 200)), false, 10, 1024)
        assertEquals(MediaLayout.Size(100, 310), result.size)
        assertEquals(listOf(MediaLayout.Cell(0, 0, 100, 200), MediaLayout.Cell(0, 210, 100, 100)), result.cells)
        assertEquals(10, result.gap)
    }

    @Test fun horizontalStitchNormalizesHeightAndPreservesGap() {
        val result = MediaLayout.stitch(listOf(MediaLayout.Size(200, 100), MediaLayout.Size(200, 200)), true, 7, 1024)
        assertEquals(MediaLayout.Size(307, 100), result.size)
        assertEquals(listOf(MediaLayout.Cell(0, 0, 200, 100), MediaLayout.Cell(207, 0, 100, 100)), result.cells)
    }

    @Test fun largeStitchIsBoundedByBothAxesAndPixels() {
        listOf(false, true).forEach { horizontal ->
            val result = MediaLayout.stitch(List(8) { MediaLayout.Size(24000, 32000) }, horizontal, 48, 8192, 1_000_000)
            assertTrue(result.size.pixels <= 1_000_000)
            assertTrue(maxOf(result.size.width, result.size.height) <= 8192)
            assertEquals(8, result.cells.size)
            result.cells.forEach { assertTrue(it.right <= result.size.width && it.bottom <= result.size.height) }
            result.cells.zipWithNext().forEach { (a, b) ->
                assertEquals(48, if (horizontal) b.left - a.right else b.top - a.bottom)
            }
        }
    }

    @Test fun stitchDoesNotOverflowOnExtremeAspectRatios() {
        val result = MediaLayout.stitch(listOf(MediaLayout.Size(Int.MAX_VALUE, 1), MediaLayout.Size(1, Int.MAX_VALUE)), true, 0, 8192)
        assertTrue(result.size.width <= 8192)
        assertTrue(result.size.pixels <= MediaLayout.MAX_OUTPUT_PIXELS)
        assertEquals(1, result.size.height)
    }

    @Test fun stitchRejectsTooManyInputsAndGapOnlyOverflow() {
        val size = MediaLayout.Size(100, 100)
        bad { MediaLayout.stitch(listOf(size), false, 0, 1000) }
        bad { MediaLayout.stitch(List(9) { size }, false, 0, 1000) }
        bad { MediaLayout.stitch(List(8) { size }, false, 256, 64) }
        bad { MediaLayout.stitch(listOf(size, size), false, -1, 1000) }
        bad { MediaLayout.stitch(listOf(size, size), false, 257, 1000) }
    }

    @Test fun nineGridIncludesEveryPixelWithoutOverlap() {
        val source = MediaLayout.Size(1001, 1003)
        val grid = MediaLayout.grid(source)
        assertEquals(9, grid.size)
        assertEquals(source.pixels, grid.sumOf { it.width.toLong() * it.height })
        assertEquals(MediaLayout.Cell(0, 0, 333, 334), grid.first())
        assertEquals(1001, grid.last().right)
        assertEquals(1003, grid.last().bottom)
        val occupied = HashSet<Int>()
        grid.forEach { cell ->
            for (y in cell.top until cell.bottom) for (x in cell.left until cell.right) {
                assertTrue("overlap at $x,$y", occupied.add(y * source.width + x))
            }
        }
        assertEquals(source.pixels.toInt(), occupied.size)
    }

    @Test fun minimumNineGridHasNineSinglePixelCells() {
        val cells = MediaLayout.grid(MediaLayout.Size(3, 3))
        assertEquals(9, cells.size)
        assertTrue(cells.all { it.width == 1 && it.height == 1 })
        assertFalse(cells.distinct().size != 9)
    }

    @Test fun gridRejectsEmptyTilesAndHugeRowCounts() {
        bad { MediaLayout.grid(MediaLayout.Size(2, 3)) }
        bad { MediaLayout.grid(MediaLayout.Size(3, 2)) }
        bad { MediaLayout.grid(MediaLayout.Size(30, 30), 0, 3) }
        bad { MediaLayout.grid(MediaLayout.Size(1000, 1000), 101, 3) }
    }
}
