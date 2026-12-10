package app.xingchen.toolbox.features

import java.text.Normalizer

/** PDF page selection and safety rules; this module never rasterizes or mutates an input. */
data class PdfInputInfo(
    val name: String,
    val bytes: Long,
    val pages: Int,
    val encrypted: Boolean = false,
    val signed: Boolean = false
)

data class PdfPageRef(
    val inputIndex: Int,
    val pageIndex: Int,
    val rotation: Int = 0
)

data class PdfOrganizePlan(
    val inputs: List<PdfInputInfo>,
    val pages: List<PdfPageRef>,
    val outputName: String = "星辰整理.pdf"
)

object PdfOrganizeLogic {
    const val MAX_INPUTS = 8
    const val MAX_INPUT_BYTES = 512L * 1024 * 1024
    const val MAX_OUTPUT_BYTES = 512L * 1024 * 1024
    const val MAX_PAGES = 500
    const val MAX_RANGE_CHARS = 1_000
    // All simultaneously open source/result scratch stores share these partitions.
    const val MAX_SCRATCH_BYTES = 512L * 1024 * 1024
    const val MAX_SCRATCH_MEMORY_BYTES = 16L * 1024 * 1024
    const val MAX_NAME_BYTES = 180

    fun scratchBudget(stores: Int): Pair<Long, Long> {
        require(stores in 1..MAX_INPUTS + 1)
        return MAX_SCRATCH_MEMORY_BYTES / stores to MAX_SCRATCH_BYTES / stores
    }

    fun outputName(value: String): String {
        val cleaned = Normalizer.normalize(value, Normalizer.Form.NFC)
            .map { if (Character.isISOControl(it) || it in "/\\:*?\"<>|") '_' else it }
            .joinToString("").trim()
        val base = cleaned.let { if (it.endsWith(".pdf", true)) it.dropLast(4) else it }
            .trim().ifBlank { "星辰整理" }
        val clipped = StringBuilder()
        var bytes = 0
        var index = 0
        while (index < base.length) {
            val codePoint = base.codePointAt(index)
            val piece = String(Character.toChars(codePoint))
            val length = piece.toByteArray(Charsets.UTF_8).size
            if (bytes + length > MAX_NAME_BYTES - 4) break
            clipped.append(piece)
            bytes += length
            index += Character.charCount(codePoint)
        }
        return "$clipped.pdf"
    }

    fun parsePageRange(text: String, pageCount: Int): List<Int> {
        require(pageCount in 1..MAX_PAGES) { "PDF 页数须在 1–$MAX_PAGES 页以内" }
        val source = text.trim()
        require(source.isNotEmpty()) { "请输入页码，例如 1-3,5" }
        require(source.length <= MAX_RANGE_CHARS) { "页码范围过长" }
        val result = ArrayList<Int>()
        val seen = HashSet<Int>()
        source.split(',').forEach { token0 ->
            val token = token0.trim()
            require(token.isNotEmpty()) { "页码范围中存在空项" }
            val parts = token.split('-').map(String::trim)
            require(parts.size <= 2 && parts.all { it.matches(Regex("[1-9][0-9]{0,3}")) }) {
                "页码须使用正整数或范围，例如 1-3,5"
            }
            val start = parts[0].toInt()
            val end = parts.getOrNull(1)?.toInt() ?: start
            require(start <= end && end <= pageCount) { "页码超出当前 PDF 范围（1–$pageCount）" }
            for (page in start..end) {
                require(seen.add(page)) { "页码不能重复；请检查范围与顺序" }
                result += page - 1
                require(result.size <= MAX_PAGES) { "输出页数最多 $MAX_PAGES 页" }
            }
        }
        return result
    }

    fun normalizeRotation(value: Int): Int {
        require(value % 90 == 0) { "旋转角度必须是 90 度的倍数" }
        return ((value % 360) + 360) % 360
    }

    fun validateInputs(inputs: List<PdfInputInfo>) {
        require(inputs.isNotEmpty() && inputs.size <= MAX_INPUTS) { "每次请选择 1–$MAX_INPUTS 个 PDF" }
        require(inputs.all { it.bytes in 1..MAX_INPUT_BYTES }) { "单个 PDF 不能为空且最多 512 MiB" }
        require(inputs.sumOf { it.bytes } <= MAX_INPUT_BYTES) { "本次 PDF 总大小最多 512 MiB" }
        require(inputs.none { it.encrypted }) { "不支持加密或需要密码的 PDF；不会尝试破解" }
        require(inputs.none { it.signed }) { "检测到数字签名 PDF；为避免破坏签名，请先另存未签名副本" }
        require(inputs.all { it.pages in 1..MAX_PAGES }) { "单个 PDF 页数须在 1–$MAX_PAGES 页以内" }
    }

    fun validatePlan(plan: PdfOrganizePlan) {
        validateInputs(plan.inputs)
        require(plan.pages.isNotEmpty() && plan.pages.size <= MAX_PAGES) { "输出页数须在 1–$MAX_PAGES 页以内" }
        require(plan.pages.all { ref ->
            ref.inputIndex in plan.inputs.indices && ref.rotation in setOf(0, 90, 180, 270) &&
                ref.pageIndex in 0 until plan.inputs[ref.inputIndex].pages
        }) { "PDF 页选择计划无效，请重新选择页面" }
        val name = plan.outputName
        require(name.length >= 5 && name.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES &&
            name.endsWith(".pdf", ignoreCase = true) &&
            name.none { Character.isISOControl(it) || it in "/\\:*?\"<>|" }) {
            "输出文件名无效"
        }
    }

    fun plan(inputs: List<PdfInputInfo>, ranges: List<String>, rotation: Int, outputName: String): PdfOrganizePlan {
        validateInputs(inputs)
        require(ranges.size == inputs.size) { "每个 PDF 都需要一个页码范围" }
        val angle = normalizeRotation(rotation)
        val pages = buildList {
            inputs.forEachIndexed { index, input ->
                parsePageRange(ranges[index], input.pages).forEach { page ->
                    add(PdfPageRef(index, page, angle))
                }
            }
        }
        require(pages.isNotEmpty() && pages.size <= MAX_PAGES) { "输出页数须在 1–$MAX_PAGES 页以内" }
        return PdfOrganizePlan(inputs, pages, outputName(outputName)).also(::validatePlan)
    }

    fun pageSummary(plan: PdfOrganizePlan): String = buildString {
        append("${plan.inputs.size} 个 PDF · ${plan.pages.size} 页")
        val rotations = plan.pages.map(PdfPageRef::rotation).distinct()
        if (rotations.size == 1 && rotations.single() != 0) append(" · 旋转 ${rotations.single()}°")
    }
}
