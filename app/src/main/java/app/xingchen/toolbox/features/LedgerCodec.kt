package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth

data class LedgerEntry(
    val id: String,
    val kind: String,
    val amountCents: Long,
    val category: String,
    val note: String = "",
    val date: LocalDate
)

data class LedgerState(val entries: List<LedgerEntry> = emptyList())

data class LedgerSummary(val incomeCents: Long, val expenseCents: Long) {
    val balanceCents: Long get() = incomeCents - expenseCents
}

data class LedgerCategoryTotal(val category: String, val amountCents: Long)

/** Exact cents, single-line text validation, and versioned local ledger storage. */
object LedgerCodec {
    const val MAX_ENTRIES = 3000
    const val MAX_CATEGORY_CHARS = 30
    const val MAX_NOTE_CHARS = 200
    const val MAX_AMOUNT_CENTS = 99999999999L
    const val MAX_BYTES = 2 * 1024 * 1024
    private const val VERSION = 1
    private const val MAX_ID_CHARS = 80
    private val amountPattern = Regex("[0-9]+(?:\\.[0-9]{1,2})?")
    private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    fun parseAmount(text: String): Long {
        val value = text.trim()
        require(amountPattern.matches(value)) { "金额必须是不带正负号、最多两位小数的数字" }
        val point = value.indexOf('.')
        val wholeEnd = if (point >= 0) point else value.length
        val maxWhole = MAX_AMOUNT_CENTS / 100L
        var whole = 0L
        for (index in 0 until wholeEnd) {
            val digit = value[index] - '0'
            require(whole <= (maxWhole - digit) / 10L) { "单笔金额超出可保存范围" }
            whole = whole * 10L + digit
        }
        val fraction = if (point < 0) 0 else {
            (value[point + 1] - '0') * 10 + if (point + 2 < value.length) value[point + 2] - '0' else 0
        }
        val cents = whole * 100L + fraction
        require(cents in 1L..MAX_AMOUNT_CENTS) { "金额必须大于零且不超过 999999999.99" }
        return cents
    }

    fun formatAmount(cents: Long): String = BigDecimal.valueOf(cents, 2).toPlainString()

    fun normalizeCategory(text: String): String {
        require(!text.any(::isUnsafeCharacter)) { "分类不能包含控制字符或段落换行" }
        val category = text.trim()
        require(category.isNotBlank()) { "分类不能为空" }
        require(category.length <= MAX_CATEGORY_CHARS) { "分类最多 $MAX_CATEGORY_CHARS 个字符" }
        return category
    }

    fun normalizeNote(text: String): String {
        require(!text.any(::isUnsafeCharacter)) { "备注不能包含控制字符或段落换行" }
        val note = text.trim()
        require(note.length <= MAX_NOTE_CHARS) { "备注最多 $MAX_NOTE_CHARS 个字符" }
        return note
    }

    fun parseDate(text: String): LocalDate {
        require(datePattern.matches(text)) { "账目日期必须使用 YYYY-MM-DD 格式" }
        val date = try {
            LocalDate.parse(text)
        } catch (error: DateTimeException) {
            throw IllegalArgumentException("账目日期无效", error)
        }
        require(date.year in 1900..9999) { "账目年份必须在 1900 至 9999 之间" }
        return date
    }

    fun validateEntry(entry: LedgerEntry): LedgerEntry {
        require(entry.id.isNotBlank() && entry.id.length <= MAX_ID_CHARS && !entry.id.any(::isUnsafeCharacter)) {
            "账目编号无效"
        }
        validateKind(entry.kind)
        require(entry.amountCents in 1L..MAX_AMOUNT_CENTS) { "单笔金额必须大于零且不超过 999999999.99" }
        require(normalizeCategory(entry.category) == entry.category) { "分类不能带首尾空格" }
        require(normalizeNote(entry.note) == entry.note) { "备注不能带首尾空格" }
        require(entry.date.year in 1900..9999) { "账目年份必须在 1900 至 9999 之间" }
        return entry
    }

    fun encode(state: LedgerState): String {
        validateState(state)
        val entries = JSONArray().apply {
            state.entries.forEach { entry ->
                put(JSONObject().put("id", entry.id).put("kind", entry.kind)
                    .put("amountCents", entry.amountCents).put("category", entry.category)
                    .put("note", entry.note).put("date", entry.date.toString()))
            }
        }
        return JSONObject().put("version", VERSION).put("entries", entries).toString().also(::validateBytes)
    }

    fun decode(text: String): LedgerState {
        validateBytes(text)
        require(text.none { it < ' ' && it != '\t' && it != '\n' && it != '\r' }) {
            "账本 JSON 不能包含未转义的控制字符"
        }
        try {
            val tokener = JSONTokener(text)
            val root = tokener.nextValue() as? JSONObject
                ?: throw IllegalArgumentException("账本数据必须是 JSON 对象")
            require(tokener.nextClean() == '\u0000') { "账本数据结尾包含多余内容" }
            requireKeys(root, setOf("version", "entries"))
            val version = root.get("version")
            require((version is Int || version is Long) && (version as Number).toLong() == VERSION.toLong()) {
                "不支持的账本数据版本"
            }
            val entries = root.get("entries") as? JSONArray
                ?: throw IllegalArgumentException("账目列表格式错误")
            require(entries.length() <= MAX_ENTRIES) { "最多保存 $MAX_ENTRIES 笔账目" }
            val state = LedgerState(List(entries.length()) { index ->
                val item = entries.get(index) as? JSONObject
                    ?: throw IllegalArgumentException("账目记录必须是 JSON 对象")
                requireKeys(item, setOf("id", "kind", "amountCents", "category", "note", "date"))
                val amount = item.get("amountCents")
                require(amount is Int || amount is Long) { "金额分值必须是 64 位以内的整数" }
                LedgerEntry(
                    id = string(item, "id", "账目编号"),
                    kind = string(item, "kind", "收支类型"),
                    amountCents = (amount as Number).toLong(),
                    category = string(item, "category", "分类"),
                    note = string(item, "note", "备注"),
                    date = parseDate(string(item, "date", "账目日期"))
                )
            })
            return state.also { encode(it) }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: JSONException) {
            throw IllegalArgumentException("账本数据损坏，无法读取", error)
        }
    }

    internal fun validateState(state: LedgerState) {
        require(state.entries.size <= MAX_ENTRIES) { "最多保存 $MAX_ENTRIES 笔账目" }
        val ids = HashSet<String>()
        state.entries.forEach { entry ->
            validateEntry(entry)
            require(ids.add(entry.id)) { "账目编号重复" }
        }
    }

    internal fun validateKind(kind: String) {
        require(kind == "income" || kind == "expense") { "收支类型必须是 income 或 expense" }
    }

    private fun string(json: JSONObject, key: String, label: String): String =
        json.get(key) as? String ?: throw IllegalArgumentException("${label}必须是文本")

    private fun requireKeys(json: JSONObject, expected: Set<String>) {
        require(json.keys().asSequence().toSet() == expected) { "账本数据字段不完整或包含未知字段" }
    }

    private fun validateBytes(text: String) {
        require(text.length <= MAX_BYTES && text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) {
            "账本数据不能超过 $MAX_BYTES 字节"
        }
    }

    private fun isUnsafeCharacter(char: Char): Boolean =
        Character.isISOControl(char) || char == '\u2028' || char == '\u2029'
}

/** Ordered local updates and calendar-month views. Every stored amount is positive cents. */
object LedgerEngine {
    fun save(state: LedgerState, entry: LedgerEntry): LedgerState {
        LedgerCodec.validateState(state)
        LedgerCodec.validateEntry(entry)
        val index = state.entries.indexOfFirst { it.id == entry.id }
        val entries = if (index < 0) state.entries + entry else {
            state.entries.mapIndexed { i, existing -> if (i == index) entry else existing }
        }
        return LedgerState(entries).also { LedgerCodec.encode(it) }
    }

    fun delete(state: LedgerState, id: String): LedgerState {
        LedgerCodec.validateState(state)
        require(state.entries.any { it.id == id }) { "找不到这笔账目" }
        return LedgerState(state.entries.filterNot { it.id == id }).also { LedgerCodec.encode(it) }
    }

    fun entriesForMonth(state: LedgerState, month: YearMonth): List<LedgerEntry> {
        LedgerCodec.validateState(state)
        return state.entries.filter { YearMonth.from(it.date) == month }.sortedByDescending { it.date }
    }

    fun summary(state: LedgerState, month: YearMonth): LedgerSummary {
        val entries = entriesForMonth(state, month)
        val income = entries.filter { it.kind == "income" }.sumOf { it.amountCents }
        val expense = entries.filter { it.kind == "expense" }.sumOf { it.amountCents }
        return LedgerSummary(income, expense)
    }

    fun categoryTotals(state: LedgerState, month: YearMonth, kind: String): List<LedgerCategoryTotal> {
        LedgerCodec.validateKind(kind)
        val totals = LinkedHashMap<String, Long>()
        entriesForMonth(state, month).filter { it.kind == kind }.forEach { entry ->
            totals[entry.category] = (totals[entry.category] ?: 0L) + entry.amountCents
        }
        return totals.map { LedgerCategoryTotal(it.key, it.value) }
            .sortedWith(compareByDescending<LedgerCategoryTotal> { it.amountCents }.thenBy { it.category })
    }
}
