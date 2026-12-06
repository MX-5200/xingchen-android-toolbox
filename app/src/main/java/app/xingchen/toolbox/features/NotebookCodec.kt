package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

data class LocalEntry(
    val id: String = UUID.randomUUID().toString(),
    val kind: String,
    val title: String,
    val body: String = "",
    val done: Boolean = false,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val due: String = "",
    val updated: Long = System.currentTimeMillis()
)

object NotebookCodec {
    const val MAX_ENTRIES = 500
    const val MAX_CONTENT_BYTES = 1_000_000
    const val MAX_BACKUP_CHARACTERS = 8_000_000
    fun contentBytes(entry: LocalEntry): Int =
        entry.title.toByteArray(Charsets.UTF_8).size + entry.body.toByteArray(Charsets.UTF_8).size + entry.due.toByteArray(Charsets.UTF_8).size

    fun validate(entry: LocalEntry): LocalEntry {
        require(entry.kind in setOf("notes", "todo")) { "未知记录类型" }
        require(entry.title.isNotBlank() && entry.title.length <= 120) { "标题须为 1–120 个字符" }
        require(entry.body.length <= 16000) { "正文最多 16000 个字符" }
        require(entry.due.isEmpty() || runCatching { LocalDate.parse(entry.due) }.isSuccess) { "日期格式应为 yyyy-MM-dd" }
        return entry
    }

    fun encode(kind: String, entries: List<LocalEntry>): String {
        require(kind in setOf("notes", "todo"))
        require(entries.size <= MAX_ENTRIES) { "单份备份最多 500 条" }
        require(entries.sumOf { contentBytes(it).toLong() } <= MAX_CONTENT_BYTES) { "内容总量最多 1 MB" }
        val items = JSONArray()
        entries.forEach { e ->
            validate(e)
            require(e.kind == kind)
            items.put(JSONObject().put("title", e.title).put("body", e.body).put("done", e.done)
                .put("pinned", e.pinned).put("archived", e.archived).put("due", e.due))
        }
        return JSONObject().put("format", "xingchen-notebook").put("version", 1)
            .put("kind", kind).put("entries", items).toString(2)
    }

    /** Validate the entire backup before any database write; imported objects get new IDs. */
    fun decode(text: String, expectedKind: String): List<LocalEntry> {
        require(text.length <= MAX_BACKUP_CHARACTERS) { "备份文件过大，最多 800 万字符" }
        val json = try { JSONObject(text) } catch (_: Exception) { throw IllegalArgumentException("不是有效的星辰备份 JSON") }
        require(json.optString("format") == "xingchen-notebook" && json.optInt("version") == 1) { "不支持的备份格式或版本" }
        require(expectedKind in setOf("notes", "todo") && json.optString("kind") == expectedKind) { "备份类型与当前工具不一致" }
        val array = json.optJSONArray("entries") ?: throw IllegalArgumentException("备份缺少记录列表")
        require(array.length() <= 500) { "单次最多导入 500 条" }
        val decoded = (0 until array.length()).map { i ->
            val value = array.optJSONObject(i) ?: throw IllegalArgumentException("第 ${i + 1} 条记录格式错误")
            require(value.opt("title") is String && (value.opt("body") == null || value.opt("body") is String)) { "第 ${i + 1} 条标题或正文类型错误" }
            for (key in listOf("done", "pinned", "archived")) {
                require(!value.has(key) || value.opt(key) is Boolean) { "第 ${i + 1} 条状态类型错误" }
            }
            require(!value.has("due") || value.opt("due") is String) { "日期必须是文本" }
            validate(LocalEntry(kind = expectedKind, title = value.getString("title").trim(), body = value.optString("body"),
                done = value.optBoolean("done"), pinned = value.optBoolean("pinned"), archived = value.optBoolean("archived"), due = value.optString("due")))
        }
        require(decoded.sumOf { contentBytes(it).toLong() } <= MAX_CONTENT_BYTES) { "导入内容总量最多 1 MB" }
        return decoded
    }

    fun markdown(entries: List<LocalEntry>): String = entries.joinToString("\n\n") { e ->
        if (e.kind == "todo") "- [${if (e.done) "x" else " "}] ${e.title}${if (e.due.isNotEmpty()) " (${e.due})" else ""}\n${e.body}"
        else "## ${e.title}\n\n${e.body}"
    }
}
