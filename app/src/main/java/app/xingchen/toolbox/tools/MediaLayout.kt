package app.xingchen.toolbox.tools

import kotlin.math.floor
import kotlin.math.min

/** Pure layout arithmetic shared by Android media work and JVM safety tests. */
object MediaLayout {
    const val MAX_OUTPUT_PIXELS = 12_000_000L

    data class Size(val width: Int, val height: Int) {
        init { require(width > 0 && height > 0) { "图片宽高必须大于 0" } }
        val pixels: Long get() = width.toLong() * height
    }

    data class Cell(val left: Int, val top: Int, val width: Int, val height: Int) {
        init {
            require(left >= 0 && top >= 0 && width > 0 && height > 0) { "布局范围无效" }
            require(left.toLong() + width <= Int.MAX_VALUE && top.toLong() + height <= Int.MAX_VALUE) { "布局范围过大" }
        }
        val right: Int get() = left + width
        val bottom: Int get() = top + height
    }

    data class Stitch(val size: Size, val cells: List<Cell>, val gap: Int)

    /** Largest bounded proportional size. Raster inputs are never enlarged by default. */
    fun fit(source: Size, maxEdge: Int, maxPixels: Long = MAX_OUTPUT_PIXELS, allowUpscale: Boolean = false): Size {
        require(maxEdge in 1..16_384) { "最大边长应在 1–16384 像素之间" }
        require(maxPixels in 1..MAX_OUTPUT_PIXELS) { "输出像素预算应在 1–12000000 之间" }
        val edgeScale = maxEdge.toDouble() / maxOf(source.width, source.height)
        val high = if (allowUpscale) edgeScale else min(1.0, edgeScale)
        fun at(scale: Double) = Size(
            floor(source.width * scale).toInt().coerceIn(1, maxEdge),
            floor(source.height * scale).toInt().coerceIn(1, maxEdge)
        )
        val full = at(high)
        if (full.pixels <= maxPixels) return full
        var lo = 0.0
        var hi = high
        repeat(64) {
            val mid = (lo + hi) / 2
            if (at(mid).pixels <= maxPixels) lo = mid else hi = mid
        }
        return at(lo).also { require(it.pixels <= maxPixels) { "无法满足输出像素预算" } }
    }

    /**
     * Normalize the cross axis to the smallest source to avoid upscaling photos.
     * Gap is measured in final output pixels and is not silently scaled away.
     */
    fun stitch(
        sources: List<Size>, horizontal: Boolean, gap: Int,
        maxEdge: Int, maxPixels: Long = MAX_OUTPUT_PIXELS
    ): Stitch {
        require(sources.size in 2..8) { "拼接需要选择 2–8 张图片" }
        require(gap in 0..256) { "拼接间隙应在 0–256 像素之间" }
        require(maxEdge in 1..16_384) { "最大边长应在 1–16384 像素之间" }
        require(maxPixels in 1..MAX_OUTPUT_PIXELS) { "输出像素预算应在 1–12000000 之间" }
        val cross = sources.minOf { if (horizontal) it.height else it.width }
        val main = sources.map {
            val originalMain = if (horizontal) it.width else it.height
            val originalCross = if (horizontal) it.height else it.width
            originalMain.toDouble() * cross / originalCross
        }
        fun at(scale: Double): Stitch {
            val scaledCross = floor(cross * scale).toInt().coerceAtLeast(1)
            var cursor = 0L
            val cells = main.mapIndexed { index, value ->
                if (index > 0) cursor += gap
                val length = floor(value * scale).toLong().coerceAtLeast(1)
                require(cursor + length <= Int.MAX_VALUE) { "拼接尺寸过大，请缩小图片" }
                val cell = if (horizontal) Cell(cursor.toInt(), 0, length.toInt(), scaledCross)
                    else Cell(0, cursor.toInt(), scaledCross, length.toInt())
                cursor += length
                cell
            }
            val size = if (horizontal) Size(cursor.toInt(), scaledCross) else Size(scaledCross, cursor.toInt())
            return Stitch(size, cells, gap)
        }
        fun fits(layout: Stitch) = maxOf(layout.size.width, layout.size.height) <= maxEdge && layout.size.pixels <= maxPixels
        require(fits(at(0.0))) { "间隙相对最大边长过大，请减小间隙或增大边长" }
        // Bound each cross/main length before conversion, even for hostile Int dimensions.
        val high = min(1.0, min(maxEdge.toDouble() / cross, maxEdge.toDouble() / main.max()))
        val full = at(high)
        if (fits(full)) return full
        var lo = 0.0
        var hi = high
        repeat(64) {
            val mid = (lo + hi) / 2
            if (fits(at(mid))) lo = mid else hi = mid
        }
        return at(lo).also { require(fits(it)) { "无法满足拼接输出预算" } }
    }

    /** Row-major, disjoint cells; includes all edge pixels for nonmultiples of three. */
    fun grid(source: Size, rows: Int = 3, columns: Int = 3): List<Cell> {
        require(rows in 1..100 && columns in 1..100) { "切图行列数应在 1–100 之间" }
        require(source.width >= columns && source.height >= rows) { "图片太小，无法按指定行列切分" }
        return (0 until rows).flatMap { row ->
            (0 until columns).map { column ->
                val left = (source.width.toLong() * column / columns).toInt()
                val top = (source.height.toLong() * row / rows).toInt()
                val right = (source.width.toLong() * (column + 1) / columns).toInt()
                val bottom = (source.height.toLong() * (row + 1) / rows).toInt()
                Cell(left, top, right - left, bottom - top)
            }
        }
    }
}
