package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Test

class MeasurementLogicTest {
    @Test fun northWrapsAcrossZeroAndDirectionsUseCardinalSectors() {
        assertEquals(359f, MeasurementLogic.normalizedDegrees(-1f), .001f)
        assertEquals(0f, MeasurementLogic.normalizedDegrees(720f), .001f)
        assertEquals("北", MeasurementLogic.direction(-1f))
        assertEquals("东北", MeasurementLogic.direction(45f))
        assertEquals("南", MeasurementLogic.direction(180f))
        assertEquals("北", MeasurementLogic.direction(350f))
    }
    @Test fun rulerUsesCalibratedPixelsAndAcceptsReversedCursors() {
        assertEquals(2.5f, MeasurementLogic.distanceCm(100f, 0f, 40f), .001f)
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsInvalidCalibration() {
        MeasurementLogic.distanceCm(0f, 10f, 0f)
    }
}
