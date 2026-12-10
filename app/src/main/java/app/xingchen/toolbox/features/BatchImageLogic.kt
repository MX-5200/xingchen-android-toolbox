package app.xingchen.toolbox.features

import java.text.Normalizer
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Output formats supported by the bounded batch image workflow. */
enum class BatchImageFormat(val extension: String, val mime: String, val lossy: Boolean, val label: String) {
    JPEG("jpg", "image/jpeg", true, "JPEG"),
    PNG("png", "image/png", false, "PNG"),
    WEBP("webp", "image/webp", true, "WebP")
}

data class BatchImageRequest(
    val format: BatchImageFormat = BatchImageFormat.JPEG,
    val quality: Int = 84,
    val maxEdge: Int = 2560,
    val targetKiB: Int? = null,
    val zipOutput: Boolean = true
)

data class BatchImageItemPlan(
    val index: Int,
    val inputName: String,
    val outputName: String,
    val sourceBytes: Long
)

data class BatchImageItemResult(
    val index: Int,
    val inputName: String,
    val outputName: String,
    val sourceBytes: Long,
    val output: MediaOutput? = null,
    val error: String? = null,
    val note: String = ""
) {
    val success: Boolean get() = output != null && error == null
}

data class BatchImageReport(
    val items: List<BatchImageItemResult>,
    val zip: MediaOutput? = null,
    val cancelled: Boolean = false,
    val zipError: String? = null
) {
    val succeeded: Int get() = items.count(BatchImageItemResult::success)
    val failed: Int get() = items.count { !it.success }
}

/** Pure bounds, naming and bounded-search helpers used by the Android engine and JVM tests. */
object BatchImageLogic {
    const val MAX_IMAGES = 30
    const val MAX_INPUT_BYTES_PER_IMAGE = 60L * 1024 * 1024
    const val MAX_TOTAL_INPUT_BYTES = 240L * 1024 * 1024
    const val MAX_OUTPUT_BYTES_PER_IMAGE = 128L * 1024 * 1024
    const val MAX_TOTAL_OUTPUT_BYTES = 384L * 1024 * 1024
    const val MIN_TARGET_KIB = 16
    const val MAX_TARGET_KIB = 10 * 1024
    const val MAX_EDGE = 4096
    const val MAX_OUTPUT_PIXELS = 12_000_000L

    fun validateRequest(request: BatchImageRequest) {
        require(request.quality in 1..100) { "质量应为 1–100" }
        require(request.maxEdge in 256..MAX_EDGE) { "最长边应为 256–$MAX_EDGE 像素" }
        request.targetKiB?.let { require(it in MIN_TARGET_KIB..MAX_TARGET_KIB) { "目标体积应为 $MIN_TARGET_KIB–$MAX_TARGET_KIB KiB" } }
    }

    fun validateSelection(count: Int, totalBytes: Long) {
        require(count in 1..MAX_IMAGES) { "每批最多选择 $MAX_IMAGES 张图片" }
        require(totalBytes in 1..MAX_TOTAL_INPUT_BYTES) { "所选图片总大小不能超过 240 MiB" }
    }

    private fun utf8PrefixWithinBytes(value: String, budget: Int): String {
        if (budget <= 0) return ""
        val output = StringBuilder()
        var used = 0
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val width = Character.charCount(codePoint)
            val chars = String(Character.toChars(codePoint))
            val bytes = chars.toByteArray(Charsets.UTF_8).size
            if (used + bytes > budget) break
            output.append(chars)
            used += bytes
            index += width
        }
        return output.toString()
    }


    fun fitSize(width: Int, height: Int, maxEdge: Int = MAX_EDGE, pixelBudget: Long = MAX_OUTPUT_PIXELS): Pair<Int, Int> {
        require(width in 1..65_535 && height in 1..65_535) { "图片尺寸无效或过大" }
        require(width.toLong() * height <= 200_000_000L) { "图片原尺寸超过 2 亿像素" }
        require(maxEdge in 256..MAX_EDGE && pixelBudget in 4096..MAX_OUTPUT_PIXELS) { "图片预算无效" }
        val scale = min(1.0, min(maxEdge.toDouble() / max(width, height), kotlin.math.sqrt(pixelBudget.toDouble() / (width.toLong() * height))))
        return ((width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1))
    }

    /** At most eight attempts, descending dimensions and quality; never an unbounded search. */
    fun searchAttempts(request: BatchImageRequest): List<Pair<Int, Int>> {
        validateRequest(request)
        val edges = listOf(request.maxEdge, (request.maxEdge * .88f).toInt(), (request.maxEdge * .76f).toInt(),
            (request.maxEdge * .64f).toInt()).map { it.coerceAtLeast(256) }.distinct()
        if (!request.format.lossy || request.targetKiB == null) return listOf(request.maxEdge to if (request.format.lossy) request.quality else 100)
        val qualities = listOf(request.quality, request.quality - 12, request.quality - 24, min(35, request.quality))
            .map { it.coerceIn(1, request.quality) }.distinct().sortedDescending()
        // Spend attempts on every size, rather than exhausting the budget at the largest sizes.
        return edges.flatMap { edge -> listOf(edge to qualities.first(), edge to qualities.last()) }.distinct().take(8)
    }

    fun safeOutputName(inputName: String, index: Int, format: BatchImageFormat): String {
        require(index in 0 until MAX_IMAGES) { "图片序号超出范围" }
        val normalized = Normalizer.normalize(inputName.ifBlank { "图片" }, Normalizer.Form.NFC)
            .substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F\\u007F\\/:*?\"<>|]"), "_")
            .trim().ifBlank { "图片" }
        val base = if (normalized.startsWith('.') && normalized.indexOf('.', startIndex = 1) < 0) {
            normalized
        } else normalized.substringBeforeLast('.', normalized)
        val prefix = "%02d-".format(Locale.ROOT, index + 1)
        val suffix = ".${format.extension}"
        val budget = 180 - prefix.toByteArray(Charsets.UTF_8).size - suffix.toByteArray(Charsets.UTF_8).size
        val clipped = utf8PrefixWithinBytes(base.ifBlank { "图片" }.take(90), budget).ifBlank { "图片" }
        return prefix + clipped + suffix
    }

    fun plan(names: List<String>, sizes: List<Long>, request: BatchImageRequest): List<BatchImageItemPlan> {
        require(names.size == sizes.size) { "图片名称和大小数量不一致" }
        validateSelection(names.size, sizes.sum())
        require(sizes.all { it in 1..MAX_INPUT_BYTES_PER_IMAGE }) { "单张图片不能超过 60 MiB" }
        validateRequest(request)
        val outputs = names.indices.map { safeOutputName(names[it], it, request.format) }
        require(outputs.map(String::lowercase).distinct().size == outputs.size) { "图片输出名称发生冲突" }
        return names.indices.map { BatchImageItemPlan(it, names[it], outputs[it], sizes[it]) }
    }

    fun remainingOutputBytes(retainedBytes: Long): Long {
        require(retainedBytes in 0..MAX_TOTAL_OUTPUT_BYTES) { "批量输出总大小不能超过 384 MiB" }
        return min(MAX_OUTPUT_BYTES_PER_IMAGE, MAX_TOTAL_OUTPUT_BYTES - retainedBytes)
    }

    fun reductionPercent(sourceBytes: Long, outputBytes: Long): Double {
        require(sourceBytes > 0 && outputBytes >= 0)
        return (sourceBytes - outputBytes).toDouble() * 100.0 / sourceBytes
    }
}
