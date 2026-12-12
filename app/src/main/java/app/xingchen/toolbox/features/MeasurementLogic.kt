package app.xingchen.toolbox.features

import kotlin.math.abs

internal object MeasurementLogic {
    fun normalizedDegrees(value: Float): Float = ((value % 360f) + 360f) % 360f
    fun direction(value: Float): String = listOf("北", "东北", "东", "东南", "南", "西南", "西", "西北")[((normalizedDegrees(value) + 22.5f) / 45f).toInt() % 8]
    fun distanceCm(first: Float, second: Float, pixelsPerCm: Float): Float {
        require(pixelsPerCm.isFinite() && pixelsPerCm > 0)
        require(first.isFinite() && second.isFinite())
        return abs(second - first) / pixelsPerCm
    }
}
