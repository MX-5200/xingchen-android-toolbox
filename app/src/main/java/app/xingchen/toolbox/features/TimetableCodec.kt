package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class Course(
    val id: String,
    val title: String,
    val location: String = "",
    val dayOfWeek: Int,
    val startMinute: Int,
    val endMinute: Int,
    val startWeek: Int = 1,
    val endWeek: Int = 30,
    val weekPattern: String = "all"
)

data class TimetableState(
    val termStart: LocalDate? = null,
    val courses: List<Course> = emptyList()
)

/** Timezone-free validation and the bounded version 1 timetable persistence format. */
object TimetableCodec {
    const val MAX_COURSES = 100
    const val MAX_TITLE_CHARS = 60
    const val MAX_LOCATION_CHARS = 100
    const val MAX_BYTES = 128 * 1024

    private const val VERSION = 1
    private val stateKeys = setOf("version", "termStart", "courses")
    private val courseKeys = setOf(
        "id", "title", "location", "dayOfWeek", "startMinute", "endMinute",
        "startWeek", "endWeek", "weekPattern"
    )
    private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    private val timePattern = Regex("[0-9]{2}:[0-9]{2}")

    fun normalizeTitle(text: String): String {
        require(!text.any(::isUnsafeTextCharacter)) { "课程名称不能包含控制字符或段落换行" }
        val title = text.trim()
        require(title.isNotBlank() && title.length <= MAX_TITLE_CHARS) {
            "课程名称须为 1–$MAX_TITLE_CHARS 个字符"
        }
        return title
    }

    fun normalizeLocation(text: String): String {
        require(!text.any(::isUnsafeTextCharacter)) { "上课地点不能包含控制字符或段落换行" }
        val location = text.trim()
        require(location.length <= MAX_LOCATION_CHARS) { "上课地点最多 $MAX_LOCATION_CHARS 个字符" }
        return location
    }

    fun parseDate(text: String): LocalDate {
        require(datePattern.matches(text)) { "日期格式应为 YYYY-MM-DD" }
        val date = try {
            LocalDate.parse(text)
        } catch (error: DateTimeException) {
            throw IllegalArgumentException("日期无效，请检查年月日", error)
        }
        require(date.year in 1900..9999) { "日期年份须为 1900–9999" }
        return date
    }

    /** Accepts 00:00–23:59 and the end-of-day value 24:00 (1440 minutes). */
    fun parseTime(text: String): Int {
        require(timePattern.matches(text)) { "时间格式应为 HH:mm" }
        val hour = text.substring(0, 2).toInt()
        val minute = text.substring(3, 5).toInt()
        require((hour in 0..23 && minute in 0..59) || (hour == 24 && minute == 0)) {
            "时间须为 00:00–23:59，结束时间也可使用 24:00"
        }
        return hour * 60 + minute
    }

    /** Formats 1440 as 24:00; course validation permits this value only for the end. */
    fun formatTime(minute: Int): String {
        require(minute in 0..1440) { "时间须在 0–1440 分钟内" }
        return "${(minute / 60).toString().padStart(2, '0')}:${(minute % 60).toString().padStart(2, '0')}"
    }

    fun validateCourse(course: Course): Course {
        require(course.id.isNotBlank() && course.id.length <= 80 && course.id == course.id.trim() &&
            !course.id.any(::isUnsafeTextCharacter)) { "课程编号无效" }
        require(normalizeTitle(course.title) == course.title) { "课程名称不能带首尾空格" }
        require(normalizeLocation(course.location) == course.location) { "上课地点不能带首尾空格" }
        require(course.dayOfWeek in 1..7) { "上课日须为周一至周日" }
        require(course.startMinute in 0..1439 && course.endMinute in 1..1440 &&
            course.startMinute < course.endMinute) { "课程开始时间须早于结束时间" }
        require(course.startWeek in 1..30 && course.endWeek in 1..30 && course.startWeek <= course.endWeek) {
            "课程周次须为 1–30 周，起始周不能晚于结束周"
        }
        require(course.weekPattern in setOf("all", "odd", "even")) { "未知的单双周规则" }
        require((course.startWeek..course.endWeek).any { occursInWeek(course, it) }) {
            "单双周规则在所选周次内没有课程"
        }
        return course
    }

    fun encode(state: TimetableState): String {
        validateFields(state)
        val courses = JSONArray().apply {
            state.courses.forEach { course ->
                put(JSONObject()
                    .put("id", course.id)
                    .put("title", course.title)
                    .put("location", course.location)
                    .put("dayOfWeek", course.dayOfWeek)
                    .put("startMinute", course.startMinute)
                    .put("endMinute", course.endMinute)
                    .put("startWeek", course.startWeek)
                    .put("endWeek", course.endWeek)
                    .put("weekPattern", course.weekPattern))
            }
        }
        val encoded = JSONObject()
            .put("version", VERSION)
            .put("termStart", state.termStart?.toString() ?: JSONObject.NULL)
            .put("courses", courses)
            .toString()
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "课程表数据最多 128 KiB" }
        return encoded
    }

    fun decode(text: String): TimetableState {
        require(text.length <= MAX_BYTES && text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) {
            "课程表数据最多 128 KiB"
        }
        require(text.none { it < ' ' && it != '\t' && it != '\n' && it != '\r' }) {
            "课程表 JSON 不能包含未转义的控制字符"
        }
        try {
            val tokener = JSONTokener(text)
            val json = tokener.nextValue() as? JSONObject
                ?: throw IllegalArgumentException("课程表数据必须是 JSON 对象")
            require(tokener.nextClean() == '\u0000') { "课程表数据末尾包含多余内容" }
            requireKeys(json, stateKeys, "课程表")
            require(exactInt(json, "version") == VERSION) { "不支持的课程表数据版本" }
            val rawTermStart = json.get("termStart")
            val termStart = when {
                rawTermStart === JSONObject.NULL -> null
                rawTermStart is String -> parseDate(rawTermStart)
                else -> throw IllegalArgumentException("学期开始日期须为日期文本或 null")
            }
            val array = json.get("courses") as? JSONArray
                ?: throw IllegalArgumentException("课程列表格式错误")
            require(array.length() <= MAX_COURSES) { "课程最多 $MAX_COURSES 门" }
            val courses = List(array.length()) { index ->
                val item = array.get(index) as? JSONObject
                    ?: throw IllegalArgumentException("第 ${index + 1} 门课程格式错误")
                requireKeys(item, courseKeys, "第 ${index + 1} 门课程")
                Course(
                    id = exactString(item, "id"),
                    title = exactString(item, "title"),
                    location = exactString(item, "location"),
                    dayOfWeek = exactInt(item, "dayOfWeek"),
                    startMinute = exactInt(item, "startMinute"),
                    endMinute = exactInt(item, "endMinute"),
                    startWeek = exactInt(item, "startWeek"),
                    endWeek = exactInt(item, "endWeek"),
                    weekPattern = exactString(item, "weekPattern")
                )
            }
            return TimetableState(termStart, courses).also(::validateState)
        } catch (error: JSONException) {
            throw IllegalArgumentException("课程表数据损坏，无法读取", error)
        }
    }

    /** Includes serialized byte bounds so engine mutations cannot produce unpersistable state. */
    fun validateState(state: TimetableState) {
        encode(state)
    }

    internal fun validateFields(state: TimetableState) {
        state.termStart?.let(::validateTermStart)
        require(state.courses.size <= MAX_COURSES) { "课程最多 $MAX_COURSES 门" }
        val ids = HashSet<String>()
        state.courses.forEach { course ->
            validateCourse(course)
            require(ids.add(course.id)) { "课程编号不能重复" }
        }
    }

    internal fun validateTermStart(date: LocalDate) {
        require(date.year in 1900..9999) { "学期开始年份须为 1900–9999" }
        require(date.dayOfWeek == DayOfWeek.MONDAY) { "学期开始日期必须是周一" }
    }

    private fun exactInt(json: JSONObject, key: String): Int {
        val value = json.get(key)
        require(value is Int || value is Long) { "$key 必须是整数" }
        val number = (value as Number).toLong()
        require(number in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "$key 超出整数范围" }
        return number.toInt()
    }

    private fun exactString(json: JSONObject, key: String): String = json.get(key) as? String
        ?: throw IllegalArgumentException("$key 必须是文本")

    private fun requireKeys(json: JSONObject, expected: Set<String>, label: String) {
        val keys = HashSet<String>()
        val iterator = json.keys()
        while (iterator.hasNext()) keys.add(iterator.next())
        require(keys == expected) { "$label 字段缺失或包含未知字段" }
    }

    private fun isUnsafeTextCharacter(char: Char): Boolean =
        Character.isISOControl(char) || char == '\u2028' || char == '\u2029'
}

/** Pure timetable edits and week/parity calculations; overlaps are permitted when saving. */
object TimetableEngine {
    fun saveCourse(state: TimetableState, course: Course): TimetableState {
        TimetableCodec.validateState(state)
        TimetableCodec.validateCourse(course)
        val index = state.courses.indexOfFirst { it.id == course.id }
        val courses = state.courses.toMutableList()
        if (index >= 0) courses[index] = course else courses.add(course)
        return state.copy(courses = courses.toList()).also(TimetableCodec::validateState)
    }

    fun deleteCourse(state: TimetableState, id: String): TimetableState {
        TimetableCodec.validateState(state)
        require(state.courses.any { it.id == id }) { "找不到要删除的课程" }
        return state.copy(courses = state.courses.filterNot { it.id == id }).also(TimetableCodec::validateState)
    }

    fun setTermStart(state: TimetableState, date: LocalDate): TimetableState {
        TimetableCodec.validateState(state)
        TimetableCodec.validateTermStart(date)
        return state.copy(termStart = date).also(TimetableCodec::validateState)
    }

    fun weekFor(state: TimetableState, date: LocalDate): Int? {
        TimetableCodec.validateFields(state)
        val termStart = state.termStart ?: return null
        if (date < termStart) return null
        val week = ChronoUnit.DAYS.between(termStart, date) / 7 + 1
        return if (week <= 30) week.toInt() else null
    }

    fun coursesFor(state: TimetableState, week: Int, dayOfWeek: Int): List<Course> {
        TimetableCodec.validateState(state)
        require(week in 1..30) { "课程周次须为 1–30 周" }
        require(dayOfWeek in 1..7) { "上课日须为周一至周日" }
        return state.courses.filter { it.dayOfWeek == dayOfWeek && occursInWeek(it, week) }
            .sortedWith(compareBy<Course> { it.startMinute }.thenBy { it.endMinute }.thenBy { it.title })
    }

    fun conflicts(state: TimetableState, course: Course): List<Course> {
        TimetableCodec.validateState(state)
        TimetableCodec.validateCourse(course)
        return state.courses.filter { existing ->
            existing.id != course.id && existing.dayOfWeek == course.dayOfWeek &&
                existing.startMinute < course.endMinute && course.startMinute < existing.endMinute &&
                (maxOf(existing.startWeek, course.startWeek)..minOf(existing.endWeek, course.endWeek)).any { week ->
                    occursInWeek(existing, week) && occursInWeek(course, week)
                }
        }
    }
}

private fun occursInWeek(course: Course, week: Int): Boolean =
    week in course.startWeek..course.endWeek && when (course.weekPattern) {
        "all" -> true
        "odd" -> week % 2 == 1
        "even" -> week % 2 == 0
        else -> false
    }
