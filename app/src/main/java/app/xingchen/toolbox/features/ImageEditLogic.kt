package app.xingchen.toolbox.features

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Normalized image geometry. Values are relative to the currently displayed, oriented bitmap. */
data class ImageEditRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    fun normalized(): ImageEditRect = ImageEditLogic.clampRect(this)
}

data class ImageEditPoint(val x: Float, val y: Float)

data class ImageEditQuad(
    val topLeft: ImageEditPoint,
    val topRight: ImageEditPoint,
    val bottomRight: ImageEditPoint,
    val bottomLeft: ImageEditPoint
) {
    fun points(): List<ImageEditPoint> = listOf(topLeft, topRight, bottomRight, bottomLeft)
}

enum class ImageEditOutput(val extension: String, val mime: String, val label: String) {
    JPEG("jpg", "image/jpeg", "JPEG"), PNG("png", "image/png", "PNG"), PDF("pdf", "application/pdf", "单页 PDF")
}

data class ImageEditRequest(
    val crop: ImageEditRect = ImageEditRect(0f, 0f, 1f, 1f),
    val rotateQuarterTurns: Int = 0,
    val mask: ImageEditRect? = null,
    val maskBlock: Int = 18,
    val perspective: ImageEditQuad? = null,
    val grayscale: Boolean = false,
    val contrast: Float = 1f,
    val output: ImageEditOutput = ImageEditOutput.JPEG
)

/** Pure geometry and parameter checks used by the Android image editor and JVM tests. */
object ImageEditLogic {
    const val MAX_PIXELS = 12_000_000L
    const val MAX_INPUT_BYTES = 60L * 1024 * 1024
    const val MAX_OUTPUT_BYTES = 128L * 1024 * 1024

    val FULL_RECT = ImageEditRect(0f, 0f, 1f, 1f)

    fun clampRect(rect: ImageEditRect): ImageEditRect {
        val l = rect.left.coerceIn(0f, 1f)
        val t = rect.top.coerceIn(0f, 1f)
        val r = rect.right.coerceIn(0f, 1f)
        val b = rect.bottom.coerceIn(0f, 1f)
        return ImageEditRect(min(l, r), min(t, b), max(l, r), max(t, b))
    }

    fun validateRect(rect: ImageEditRect, minimum: Float = 0.01f) {
        require(minimum in 0.0001f..0.5f) { "裁剪最小边界无效" }
        val value = clampRect(rect)
        require(value.width >= minimum && value.height >= minimum) { "选择区域太小，请扩大裁剪范围" }
    }

    fun moveRect(rect: ImageEditRect, dx: Float, dy: Float): ImageEditRect {
        validateRect(rect)
        val r = clampRect(rect)
        val x = dx.coerceIn(-r.left, 1f - r.right)
        val y = dy.coerceIn(-r.top, 1f - r.bottom)
        return ImageEditRect(r.left + x, r.top + y, r.right + x, r.bottom + y)
    }

    fun resizeRect(rect: ImageEditRect, corner: Int, dx: Float, dy: Float): ImageEditRect {
        val r = clampRect(rect)
        // Keep a small epsilon so strict float comparisons cannot produce a zero-sized sliver.
        val minSize = 0.0301f
        var l = r.left; var t = r.top; var right = r.right; var bottom = r.bottom
        when (corner) {
            0 -> { l = (l + dx).coerceIn(0f, right - minSize); t = (t + dy).coerceIn(0f, bottom - minSize) }
            1 -> { right = (right + dx).coerceIn(l + minSize, 1f); t = (t + dy).coerceIn(0f, bottom - minSize) }
            2 -> { right = (right + dx).coerceIn(l + minSize, 1f); bottom = (bottom + dy).coerceIn(t + minSize, 1f) }
            3 -> { l = (l + dx).coerceIn(0f, right - minSize); bottom = (bottom + dy).coerceIn(t + minSize, 1f) }
            else -> return r
        }
        return ImageEditRect(l, t, right, bottom)
    }

    fun validateQuad(quad: ImageEditQuad, minimumArea: Float = 0.01f) {
        val p = quad.points()
        require(p.all { it.x in 0f..1f && it.y in 0f..1f }) { "四角点必须位于图片范围内" }
        val signs = p.indices.map { i ->
            val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
            cross(a, b, c)
        }
        require(signs.all { abs(it) > 0.00001f } && (signs.all { it > 0 } || signs.all { it < 0 })) {
            "四角点必须按左上、右上、右下、左下组成合法凸四边形"
        }
        require(abs(signedArea(p)) >= minimumArea) { "四角区域过小，无法校正" }
    }

    fun quadIsUsable(quad: ImageEditQuad): Boolean = runCatching { validateQuad(quad); true }.getOrDefault(false)

    fun rotateTurns(value: Int): Int = ((value % 4) + 4) % 4

    fun contrast(value: Float): Float = value.coerceIn(0.5f, 2f)

    fun maskBlock(value: Int): Int = value.coerceIn(4, 64)

    fun cropPixels(rect: ImageEditRect, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0) { "图片尺寸无效" }
        val r = clampRect(rect)
        require(r.width > 0f && r.height > 0f) { "裁剪区域不能为空" }
        val left = (r.left * width).toInt().coerceIn(0, width - 1)
        val top = (r.top * height).toInt().coerceIn(0, height - 1)
        val right = (r.right * width).toInt().coerceIn(left + 1, width)
        val bottom = (r.bottom * height).toInt().coerceIn(top + 1, height)
        return intArrayOf(left, top, right, bottom)
    }

    fun pointPixels(point: ImageEditPoint, width: Int, height: Int): FloatArray {
        require(point.x in 0f..1f && point.y in 0f..1f && width > 0 && height > 0) { "四角点或图片尺寸无效" }
        return floatArrayOf(point.x * width, point.y * height)
    }

    private fun cross(a: ImageEditPoint, b: ImageEditPoint, c: ImageEditPoint): Float =
        (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)

    private fun signedArea(points: List<ImageEditPoint>): Float = points.indices.sumOf { i ->
        val a = points[i]; val b = points[(i + 1) % points.size]
        (a.x * b.y - b.x * a.y).toDouble()
    }.toFloat() / 2f
}
