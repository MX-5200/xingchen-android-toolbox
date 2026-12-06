package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale

data class DrawLotsRecord(
    val id: String,
    val candidate: String,
    val drawnAtMillis: Long
)

data class DrawLotsState(
    val candidates: List<String> = emptyList(),
    val history: List<DrawLotsRecord> = emptyList()
)

/** Pure validation and persistence format for the local draw-lots workflow. */
object DrawLotsCodec {
    const val MAX_CANDIDATES = 200
    const val MAX_CANDIDATE_CHARS = 60
    const val MAX_CANDIDATE_BYTES = 64_000
    const val MAX_INPUT_CHARS = 20_000
    const val MAX_HISTORY = 100
    private const val MAX_STATE_CHARS = 200_000
    private const val FORMAT = "xingchen-draw-lots"
    private const val VERSION = 1

    fun parseCandidates(text: String): List<String> {
        require(text.length <= MAX_INPUT_CHARS) { "候选名单最多 $MAX_INPUT_CHARS 个字符" }
        val candidates = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        validateCandidates(candidates)
        return candidates
    }

    fun encode(state: DrawLotsState): String {
        validateState(state)
        val candidates = JSONArray().apply { state.candidates.forEach(::put) }
        val history = JSONArray().apply {
            state.history.forEach { record ->
                put(JSONObject()
                    .put("id", record.id)
                    .put("candidate", record.candidate)
                    .put("drawnAtMillis", record.drawnAtMillis))
            }
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("candidates", candidates)
            .put("history", history)
            .toString()
    }

    fun decode(text: String): DrawLotsState {
        require(text.length <= MAX_STATE_CHARS) { "本机抽签数据超出可读取范围" }
        try {
            val json = JSONObject(text)
            require(json.get("format") == FORMAT) { "不支持的抽签数据格式" }
            val version = json.get("version")
            require((version is Int || version is Long) && (version as Number).toLong() == VERSION.toLong()) {
                "不支持的抽签数据版本"
            }
            val candidateJson = json.get("candidates") as? JSONArray
                ?: throw IllegalArgumentException("抽签候选名单格式错误")
            require(candidateJson.length() <= MAX_CANDIDATES) { "候选项超过 $MAX_CANDIDATES 项" }
            val candidates = List(candidateJson.length()) { index ->
                candidateJson.get(index) as? String
                    ?: throw IllegalArgumentException("抽签候选项必须是文本")
            }
            val historyJson = json.get("history") as? JSONArray
                ?: throw IllegalArgumentException("抽签历史格式错误")
            require(historyJson.length() <= MAX_HISTORY) { "抽签历史超过保存上限" }
            val history = List(historyJson.length()) { index ->
                val item = historyJson.get(index) as? JSONObject
                    ?: throw IllegalArgumentException("抽签历史记录格式错误")
                val id = item.get("id") as? String
                    ?: throw IllegalArgumentException("抽签记录编号格式错误")
                val candidate = item.get("candidate") as? String
                    ?: throw IllegalArgumentException("抽签结果格式错误")
                val rawTime = item.get("drawnAtMillis")
                require(rawTime is Int || rawTime is Long) { "抽签时间必须是 64 位以内的整数" }
                val time = (rawTime as Number).toLong()
                require(time >= 0L) { "抽签时间不能为负数" }
                DrawLotsRecord(id, candidate, time)
            }
            return DrawLotsState(candidates, history).also(::validateState)
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: JSONException) {
            throw IllegalArgumentException("本机抽签数据损坏，无法读取", error)
        }
    }

    fun validateState(state: DrawLotsState) {
        validateCandidates(state.candidates)
        require(state.history.size <= MAX_HISTORY) { "抽签历史最多保留 $MAX_HISTORY 条" }
        val ids = HashSet<String>()
        state.history.forEach { record ->
            require(record.id.isNotBlank() && record.id.length <= 80 && !record.id.any(Character::isISOControl)) {
                "抽签记录编号无效"
            }
            require(ids.add(record.id)) { "抽签记录编号重复" }
            validateCandidate(record.candidate)
            require(record.drawnAtMillis >= 0L) { "抽签时间无效" }
        }
    }

    private fun validateCandidates(candidates: List<String>) {
        require(candidates.size <= MAX_CANDIDATES) { "候选名单最多 $MAX_CANDIDATES 项" }
        val names = HashSet<String>()
        var totalBytes = 0
        candidates.forEach { candidate ->
            validateCandidate(candidate)
            val key = candidate.lowercase(Locale.ROOT)
            require(names.add(key)) { "候选项不能重复（忽略大小写）" }
            totalBytes += candidate.toByteArray(Charsets.UTF_8).size
        }
        require(totalBytes <= MAX_CANDIDATE_BYTES) { "候选名单内容过长，请精简后再保存" }
    }

    private fun validateCandidate(candidate: String) {
        require(candidate.isNotBlank() && candidate == candidate.trim()) { "候选项不能为空或带首尾空格" }
        require(candidate.length <= MAX_CANDIDATE_CHARS) { "每个候选项最多 $MAX_CANDIDATE_CHARS 个字符" }
        require(!candidate.any { Character.isISOControl(it) || it == '\u2028' || it == '\u2029' }) { "候选项不能包含控制字符或段落换行" }
    }
}

/** Random selection and bounded history handling, kept deterministic in unit tests. */
object DrawLotsEngine {
    private val secureRandom = SecureRandom()

    fun choose(candidates: List<String>, nextIndex: (Int) -> Int = { bound -> secureRandom.nextInt(bound) }): String {
        require(candidates.size >= 2) { "至少添加 2 个候选项再抽签" }
        val index = nextIndex(candidates.size)
        require(index in candidates.indices) { "随机索引超出候选范围" }
        return candidates[index]
    }

    fun prepend(state: DrawLotsState, record: DrawLotsRecord): DrawLotsState {
        require(record.id.isNotBlank()) { "抽签记录编号不能为空" }
        require(record.drawnAtMillis >= 0L) { "抽签时间无效" }
        val updated = state.copy(history = (listOf(record) + state.history.filterNot { it.id == record.id }).take(DrawLotsCodec.MAX_HISTORY))
        DrawLotsCodec.validateState(updated)
        return updated
    }
}
