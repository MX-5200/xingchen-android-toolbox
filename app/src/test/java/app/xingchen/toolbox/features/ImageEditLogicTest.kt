package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Test

class ImageEditLogicTest {
    private fun assertRectEquals(expected: ImageEditRect, actual: ImageEditRect) {
        assertEquals(expected.left, actual.left, .0001f)
        assertEquals(expected.top, actual.top, .0001f)
        assertEquals(expected.right, actual.right, .0001f)
        assertEquals(expected.bottom, actual.bottom, .0001f)
    }

    @Test fun clampAndMoveKeepRectInsideImage() {
        val original = ImageEditRect(.2f, .25f, .7f, .8f)
        assertRectEquals(ImageEditRect(0f, .35f, .5f, .9f), ImageEditLogic.moveRect(original, -.4f, .1f))
        assertRectEquals(ImageEditRect(.5f, .2f, 1f, .75f), ImageEditLogic.moveRect(original, .4f, -.05f))
    }

    @Test fun resizeCornersRespectMinimumAndBounds() {
        val original = ImageEditRect(.2f, .2f, .8f, .8f)
        val topLeft = ImageEditLogic.resizeRect(original, 0, -.5f, -.5f)
        assertEquals(0f, topLeft.left, .0001f)
        assertEquals(0f, topLeft.top, .0001f)
        assertTrue(topLeft.width >= .03f && topLeft.height >= .03f)
        val bottomRight = ImageEditLogic.resizeRect(original, 2, .5f, .5f)
        assertEquals(1f, bottomRight.right, .0001f)
        assertEquals(1f, bottomRight.bottom, .0001f)
        val constrained = ImageEditLogic.resizeRect(original, 0, 1f, 1f)
        assertTrue(constrained.width >= .03f && constrained.height >= .03f)
    }

    @Test fun cropPixelsUsesIntegerBoundsWithoutZeroSizedOutput() {
        assertArrayEquals(intArrayOf(100, 200, 900, 800), ImageEditLogic.cropPixels(ImageEditRect(.1f, .2f, .9f, .8f), 1000, 1000))
        assertTrue(ImageEditLogic.cropPixels(ImageEditRect(.999f, .999f, 1f, 1f), 1000, 1000).let { it[2] > it[0] && it[3] > it[1] })
    }

    @Test fun convexQuadValidationRejectsCrossingOrDegeneratePoints() {
        val valid = ImageEditQuad(ImageEditPoint(.1f, .1f), ImageEditPoint(.9f, .1f), ImageEditPoint(.9f, .9f), ImageEditPoint(.1f, .9f))
        ImageEditLogic.validateQuad(valid)
        assertTrue(ImageEditLogic.quadIsUsable(valid))
        val crossing = ImageEditQuad(ImageEditPoint(.1f, .1f), ImageEditPoint(.9f, .9f), ImageEditPoint(.9f, .1f), ImageEditPoint(.1f, .9f))
        assertFalse(ImageEditLogic.quadIsUsable(crossing))
        val flat = ImageEditQuad(ImageEditPoint(.1f, .1f), ImageEditPoint(.5f, .1f), ImageEditPoint(.9f, .1f), ImageEditPoint(.1f, .9f))
        assertFalse(ImageEditLogic.quadIsUsable(flat))
    }

    @Test fun quadPointPixelMappingAndRotationAreDeterministic() {
        assertArrayEquals(floatArrayOf(250f, 500f), ImageEditLogic.pointPixels(ImageEditPoint(.25f, .5f), 1000, 1000), .0001f)
        assertEquals(0, ImageEditLogic.rotateTurns(0))
        assertEquals(3, ImageEditLogic.rotateTurns(-1))
        assertEquals(1, ImageEditLogic.rotateTurns(5))
        assertEquals(.5f, ImageEditLogic.contrast(.1f), .0001f)
        assertEquals(2f, ImageEditLogic.contrast(4f), .0001f)
        assertEquals(4, ImageEditLogic.maskBlock(1))
        assertEquals(64, ImageEditLogic.maskBlock(100))
    }

    @Test fun invalidRectAndPointAreRejected() {
        try { ImageEditLogic.validateRect(ImageEditRect(.1f, .1f, .105f, .8f)); fail("small rect") }
        catch (_: IllegalArgumentException) { }
        try { ImageEditLogic.pointPixels(ImageEditPoint(-.1f, .5f), 10, 10); fail("outside point") }
        catch (_: IllegalArgumentException) { }
    }
}
