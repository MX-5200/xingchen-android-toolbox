package app.xingchen.toolbox.features

import java.io.InputStream
import java.io.OutputStream
import kotlin.math.min
import kotlin.math.sqrt

/** Translate unavailable native/framework components without catching cancellation or unrelated fatal errors. */
internal inline fun <T> withUtilityComponentErrors(block: () -> T): T = try { block() }
catch (error: LinkageError) {
    throw IllegalArgumentException("当前设备无法加载所需处理组件，请更新系统或重新安装应用后重试", error)
}

/** Platform-free contracts used by the native image page and JVM boundary tests. */
enum class UtilityImageFormat(val label: String, val mime: String, val extension: String, val lossy: Boolean) {
    JPEG("JPEG", "image/jpeg", "jpg", true),
    PNG("PNG", "image/png", "png", false),
    WEBP("WebP", "image/webp", "webp", true)
}

data class UtilityImagePlan(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height
}

data class UtilitySourceImage(val name: String, val bytes: Long, val width: Int, val height: Int, val mime: String)

object UtilityImageLogic {
    const val MAX_PIXELS = 12_000_000L
    const val MAX_INPUT_BYTES = 64L * 1024 * 1024
    const val MAX_OUTPUT_BYTES = 64L * 1024 * 1024

    /** Bound actual bytes, make progress after a zero-byte read, and leave stream ownership to the caller. */
    fun copyInput(input: InputStream, output: OutputStream, checkCancelled: () -> Unit = {}): Long {
        val buffer = ByteArray(64 * 1024)
        var bytes = 0L
        while (true) {
            checkCancelled()
            var count = input.read(buffer)
            if (count < 0) break
            if (count == 0) {
                checkCancelled()
                val next = input.read()
                if (next < 0) break
                buffer[0] = next.toByte(); count = 1
            }
            checkCancelled()
            require(bytes <= MAX_INPUT_BYTES - count) { "输入图片最多 64 MiB，请先缩小或裁剪图片" }
            output.write(buffer, 0, count); bytes += count
        }
        checkCancelled()
        require(bytes > 0) { "所选图片为空" }
        return bytes
    }

    /** Orientation-corrected dimensions; fit within both constraints without enlarging. */
    fun plan(width: Int, height: Int, maxEdge: Int, pixelBudget: Long = MAX_PIXELS): UtilityImagePlan {
        require(width in 1..65_535 && height in 1..65_535 && width.toLong() * height <= 200_000_000L) {
            "原图最多 2 亿像素、单边最多 65535 像素，请换用较小图片"
        }
        require(maxEdge in 64..8192) { "最长边须为 64–8192 的整数像素" }
        require(pixelBudget in 4096..MAX_PIXELS) { "可用内存不足，请关闭其他页面后重试" }
        val longest = maxOf(width, height)
        // The extra edge bound covers extremely thin images whose short edge rounds up to 1.
        val scale = min(1.0, min(min(maxEdge.toDouble() / longest, pixelBudget.toDouble() / longest),
            sqrt(pixelBudget.toDouble() / (width.toLong() * height))))
        return UtilityImagePlan((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
    }

    fun validateQuality(quality: Int) {
        require(quality in 1..100) { "有损编码质量须为 1–100 的整数" }
    }

    /** Positive means reduced, negative means larger. Never promise compression before encoding. */
    fun reductionPercent(inputBytes: Long, outputBytes: Long): Double {
        require(inputBytes > 0 && outputBytes > 0) { "输入和输出文件都须包含有效数据" }
        return (1.0 - outputBytes.toDouble() / inputBytes.toDouble()) * 100.0
    }
}

enum class TextChange { SAME, REMOVED, ADDED }
data class TextComparisonLine(val change: TextChange, val oldNumber: Int?, val newNumber: Int?, val text: String)
data class TextComparisonResult(
    val lines: List<TextComparisonLine>, val added: Int, val removed: Int, val unchanged: Int,
    val ignored: Int, val oldLineCount: Int, val newLineCount: Int,
    val ignoreCase: Boolean, val trimLineEdges: Boolean
) {
    val equal: Boolean get() = added == 0 && removed == 0
}

/** Bounded exact line LCS: at most ~4 MiB for the matrix, cancellation at every row. */
object TextComparisonEngine {
    const val MAX_CHARS = 60_000
    const val MAX_LINES = 1000

    fun compare(original: String, revised: String, ignoreCase: Boolean = false, trimLineEdges: Boolean = false,
        checkCancelled: () -> Unit = {}): TextComparisonResult {
        require(original.length <= MAX_CHARS && revised.length <= MAX_CHARS) { "每份文本最多 $MAX_CHARS 个 UTF-16 字符，请分段比较" }
        checkCancelled()
        val old = splitLines(original)
        val new = splitLines(revised)
        require(old.size <= MAX_LINES && new.size <= MAX_LINES) { "每份文本最多 $MAX_LINES 行（含末尾空行），请分段比较" }
        fun key(line: String) = if (trimLineEdges) line.trim() else line
        fun equivalent(left: String, right: String) = if (ignoreCase) left.equals(right, ignoreCase = true) else left == right
        val a = old.map(::key)
        val b = new.map(::key)
        val columns = b.size + 1
        val lcs = IntArray((a.size + 1) * columns)
        for (i in a.lastIndex downTo 0) {
            checkCancelled()
            val row = i * columns
            val next = row + columns
            for (j in b.lastIndex downTo 0) {
                lcs[row + j] = if (equivalent(a[i], b[j])) lcs[next + j + 1] + 1 else maxOf(lcs[next + j], lcs[row + j + 1])
            }
        }
        val lines = ArrayList<TextComparisonLine>(old.size + new.size)
        var i = 0; var j = 0; var added = 0; var removed = 0; var same = 0; var ignored = 0
        while (i < a.size || j < b.size) {
            checkCancelled()
            when {
                i < a.size && j < b.size && equivalent(a[i], b[j]) -> {
                    if (old[i] != new[j]) ignored++
                    lines += TextComparisonLine(TextChange.SAME, i + 1, j + 1, new[j]); same++; i++; j++
                }
                i < a.size && (j >= b.size || lcs[(i + 1) * columns + j] >= lcs[i * columns + j + 1]) -> {
                    lines += TextComparisonLine(TextChange.REMOVED, i + 1, null, old[i]); removed++; i++
                }
                else -> { lines += TextComparisonLine(TextChange.ADDED, null, j + 1, new[j]); added++; j++ }
            }
        }
        checkCancelled()
        return TextComparisonResult(lines, added, removed, same, ignored, old.size, new.size, ignoreCase, trimLineEdges)
    }

    /** Treat CRLF / CR as line endings, but retain a meaningful final empty line. */
    private fun splitLines(value: String): List<String> = if (value.isEmpty()) emptyList()
        else value.replace("\r\n", "\n").replace('\r', '\n').split('\n')

    fun report(result: TextComparisonResult, changesOnly: Boolean = false): String = buildString {
        append("文本比较：新增 ${result.added} 行，删除 ${result.removed} 行，相同 ${result.unchanged} 行\n")
        append("规则：换行统一；忽略大小写=${result.ignoreCase}；忽略行首尾空白=${result.trimLineEdges}\n")
        if (result.ignored > 0) append("其中 ${result.ignored} 行按忽略选项视为相同，显示新文内容。\n")
        append("格式：[原文行号 → 新文行号]；+ 新增，- 删除，= 相同\n\n")
        result.lines.forEach { line ->
            if (!changesOnly || line.change != TextChange.SAME) {
                append(when (line.change) { TextChange.ADDED -> '+'; TextChange.REMOVED -> '-'; TextChange.SAME -> '=' })
                append(" [${line.oldNumber ?: "—"} → ${line.newNumber ?: "—"}] ")
                append(line.text); append('\n')
            }
        }
    }
}
