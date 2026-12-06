package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.time.DateTimeException
import java.time.LocalDate

data class Habit(
    val id: String,
    val name: String,
    val dates: List<LocalDate> = emptyList()
)

data class HabitState(val habits: List<Habit> = emptyList())

data class HabitStats(val totalDays: Int, val currentStreak: Int, val longestStreak: Int)

/** Timeless validation and JSON storage: a changed device clock never discards check-ins. */
object HabitCodec {
    const val MAX_HABITS = 50
    const val MAX_NAME_CHARS = 60
    const val MAX_DATES_PER_HABIT = 3660
    const val MAX_TOTAL_DATES = 20000
    const val MAX_BYTES = 512 * 1024
    private const val VERSION = 1
    private const val MAX_ID_CHARS = 80
    private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    fun normalizeName(input: String): String {
        require(!input.any(::isUnsafeCharacter)) { "习惯名称不能包含控制字符或段落换行" }
        val name = input.trim()
        require(name.isNotBlank()) { "习惯名称不能为空" }
        require(name.length <= MAX_NAME_CHARS) { "习惯名称最多 $MAX_NAME_CHARS 个字符" }
        return name
    }

    fun parseDate(text: String): LocalDate {
        require(datePattern.matches(text)) { "打卡日期必须使用 YYYY-MM-DD 格式" }
        val date = try {
            LocalDate.parse(text)
        } catch (error: DateTimeException) {
            throw IllegalArgumentException("打卡日期无效", error)
        }
        validateDate(date)
        return date
    }

    fun encode(state: HabitState): String = encodeCanonical(canonicalize(state))

    fun decode(text: String): HabitState {
        validateBytes(text)
        require(text.none { it < ' ' && it != '\t' && it != '\n' && it != '\r' }) {
            "习惯 JSON 不能包含未转义的控制字符"
        }
        try {
            val tokener = JSONTokener(text)
            val root = tokener.nextValue() as? JSONObject
                ?: throw IllegalArgumentException("习惯数据必须是 JSON 对象")
            require(tokener.nextClean() == '\u0000') { "习惯数据结尾包含多余内容" }
            requireKeys(root, setOf("version", "habits"))
            val version = root.get("version")
            require((version is Int || version is Long) && (version as Number).toLong() == VERSION.toLong()) {
                "不支持的习惯数据版本"
            }
            val items = root.get("habits") as? JSONArray
                ?: throw IllegalArgumentException("习惯列表格式错误")
            require(items.length() <= MAX_HABITS) { "最多保存 $MAX_HABITS 个习惯" }
            var totalDates = 0
            val habits = List(items.length()) { index ->
                val item = items.get(index) as? JSONObject
                    ?: throw IllegalArgumentException("习惯记录必须是 JSON 对象")
                requireKeys(item, setOf("id", "name", "dates"))
                val id = item.get("id") as? String
                    ?: throw IllegalArgumentException("习惯编号必须是文本")
                val name = item.get("name") as? String
                    ?: throw IllegalArgumentException("习惯名称必须是文本")
                val dates = item.get("dates") as? JSONArray
                    ?: throw IllegalArgumentException("打卡日期列表格式错误")
                require(dates.length() <= MAX_DATES_PER_HABIT) { "每个习惯最多保存 $MAX_DATES_PER_HABIT 个打卡日期" }
                totalDates += dates.length()
                require(totalDates <= MAX_TOTAL_DATES) { "打卡日期总数最多 $MAX_TOTAL_DATES 个" }
                Habit(id, name, List(dates.length()) { dateIndex ->
                    val textDate = dates.get(dateIndex) as? String
                        ?: throw IllegalArgumentException("打卡日期必须是文本")
                    parseDate(textDate)
                })
            }
            return canonicalize(HabitState(habits)).also { encodeCanonical(it) }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: JSONException) {
            throw IllegalArgumentException("习惯数据损坏，无法读取", error)
        }
    }

    internal fun canonicalize(state: HabitState): HabitState {
        require(state.habits.size <= MAX_HABITS) { "最多保存 $MAX_HABITS 个习惯" }
        val ids = HashSet<String>()
        val names = ArrayList<String>()
        var totalDates = 0
        val habits = state.habits.map { habit ->
            require(habit.id.isNotBlank() && habit.id.length <= MAX_ID_CHARS && !habit.id.any(::isUnsafeCharacter)) {
                "习惯编号无效"
            }
            require(ids.add(habit.id)) { "习惯编号重复" }
            require(normalizeName(habit.name) == habit.name) { "习惯名称不能带首尾空格" }
            require(names.none { it.equals(habit.name, ignoreCase = true) }) { "习惯名称不能重复（忽略大小写）" }
            names.add(habit.name)
            require(habit.dates.size <= MAX_DATES_PER_HABIT) { "每个习惯最多保存 $MAX_DATES_PER_HABIT 个打卡日期" }
            totalDates += habit.dates.size
            require(totalDates <= MAX_TOTAL_DATES) { "打卡日期总数最多 $MAX_TOTAL_DATES 个" }
            val seen = HashSet<LocalDate>()
            habit.dates.forEach { date ->
                validateDate(date)
                require(seen.add(date)) { "同一习惯的打卡日期不能重复" }
            }
            habit.copy(dates = habit.dates.sorted())
        }
        return HabitState(habits)
    }

    internal fun validateDate(date: LocalDate) {
        require(date.year in 1900..9999) { "打卡年份必须在 1900 至 9999 之间" }
    }

    private fun encodeCanonical(state: HabitState): String {
        val habits = JSONArray().apply {
            state.habits.forEach { habit ->
                val dates = JSONArray().apply { habit.dates.forEach { put(it.toString()) } }
                put(JSONObject().put("id", habit.id).put("name", habit.name).put("dates", dates))
            }
        }
        return JSONObject().put("version", VERSION).put("habits", habits).toString().also(::validateBytes)
    }

    private fun validateBytes(text: String) {
        require(text.length <= MAX_BYTES && text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) {
            "习惯数据不能超过 $MAX_BYTES 字节"
        }
    }

    private fun requireKeys(json: JSONObject, expected: Set<String>) {
        require(json.keys().asSequence().toSet() == expected) { "习惯数据字段不完整或包含未知字段" }
    }

    private fun isUnsafeCharacter(char: Char): Boolean =
        Character.isISOControl(char) || char == '\u2028' || char == '\u2029'
}

/** Pure updates and streak calculations with an explicit date for deterministic behavior. */
object HabitEngine {
    fun add(state: HabitState, id: String, name: String): HabitState {
        val current = HabitCodec.canonicalize(state)
        return validated(current.copy(habits = current.habits + Habit(id, HabitCodec.normalizeName(name))))
    }

    fun rename(state: HabitState, id: String, name: String): HabitState {
        val current = HabitCodec.canonicalize(state)
        val index = indexOf(current, id)
        val renamed = current.habits[index].copy(name = HabitCodec.normalizeName(name))
        return validated(current.copy(habits = current.habits.mapIndexed { i, habit -> if (i == index) renamed else habit }))
    }

    fun delete(state: HabitState, id: String): HabitState {
        val current = HabitCodec.canonicalize(state)
        val index = indexOf(current, id)
        return validated(current.copy(habits = current.habits.filterIndexed { i, _ -> i != index }))
    }

    fun setChecked(state: HabitState, id: String, date: LocalDate, checked: Boolean, today: LocalDate): HabitState {
        HabitCodec.validateDate(date)
        require(!checked || date <= today) { "不能提前打卡未来日期" }
        val current = HabitCodec.canonicalize(state)
        val index = indexOf(current, id)
        val habit = current.habits[index]
        val dates = if (checked) {
            if (date in habit.dates) habit.dates else habit.dates + date
        } else {
            habit.dates.filterNot { it == date }
        }
        val updated = habit.copy(dates = dates)
        return validated(current.copy(habits = current.habits.mapIndexed { i, item -> if (i == index) updated else item }))
    }

    fun stats(habit: Habit, today: LocalDate): HabitStats {
        val dates = HabitCodec.canonicalize(HabitState(listOf(habit))).habits.single().dates
            .filter { it <= today }.map { it.toEpochDay() }
        var longest = 0
        var run = 0
        var previous: Long? = null
        dates.forEach { day ->
            run = if (previous?.plus(1L) == day) run + 1 else 1
            longest = maxOf(longest, run)
            previous = day
        }
        val recorded = dates.toHashSet()
        val todayDay = today.toEpochDay()
        var expected = if (todayDay in recorded) todayDay else todayDay - 1L
        var current = 0
        while (expected in recorded) {
            current++
            expected--
        }
        return HabitStats(dates.size, current, longest)
    }

    private fun indexOf(state: HabitState, id: String): Int {
        val index = state.habits.indexOfFirst { it.id == id }
        require(index >= 0) { "找不到这个习惯" }
        return index
    }

    private fun validated(state: HabitState): HabitState = HabitCodec.canonicalize(state).also { HabitCodec.encode(it) }
}
