package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject

internal enum class AiProtocol(val label: String) {
    OPENAI_CHAT("OpenAI Chat Completions"), OPENAI_RESPONSES("OpenAI Responses"),
    ANTHROPIC("Anthropic Messages"), GEMINI("Gemini generateContent")
}
internal data class AiTurn(val role: String, val text: String)
internal object AiWire {
    /** Keep recent complete exchanges within the server's UTF-8 content budget. */
    fun boundedContext(history: List<AiTurn>, prompt: String, maxBytes: Int = 12000): List<AiTurn> {
        require(prompt.isNotBlank() && prompt.toByteArray(Charsets.UTF_8).size <= maxBytes) { "问题过长，请缩短后发送" }
        var remaining = maxBytes - prompt.toByteArray(Charsets.UTF_8).size
        val pairs = mutableListOf<List<AiTurn>>()
        var index = history.size - 1
        while (index >= 1 && pairs.size < 5) {
            val user = history[index - 1]; val assistant = history[index]
            if (user.role != "user" || assistant.role != "assistant") break
            val size = user.text.toByteArray(Charsets.UTF_8).size + assistant.text.toByteArray(Charsets.UTF_8).size
            if (size > remaining) break
            remaining -= size; pairs.add(listOf(user, assistant)); index -= 2
        }
        return pairs.asReversed().flatten() + AiTurn("user", prompt)
    }
    fun payload(protocol: AiProtocol, model: String, turns: List<AiTurn>): JSONObject {
        require(model.isNotBlank() && model.length <= 200)
        require(turns.isNotEmpty() && turns.size <= 30 && turns.all { it.role in setOf("user", "assistant") && it.text.length <= 16000 })
        val messages = JSONArray().apply { turns.forEach { put(JSONObject().put("role", it.role).put("content", it.text)) } }
        return when (protocol) {
            AiProtocol.OPENAI_CHAT -> JSONObject().put("model", model).put("messages", messages).put("max_tokens", 1024).put("stream", false)
            AiProtocol.OPENAI_RESPONSES -> JSONObject().put("model", model).put("input", messages).put("max_output_tokens", 1024).put("stream", false)
            AiProtocol.ANTHROPIC -> JSONObject().put("model", model).put("messages", messages).put("max_tokens", 1024)
            AiProtocol.GEMINI -> JSONObject().put("contents", JSONArray().apply { turns.forEach {
                put(JSONObject().put("role", if (it.role == "assistant") "model" else "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", it.text))))
            } }).put("generationConfig", JSONObject().put("maxOutputTokens", 1024))
        }
    }
    fun answer(protocol: AiProtocol, root: JSONObject): String {
        require(!root.has("error") && root.optString("status") !in setOf("failed", "cancelled")) {
            "AI 服务未成功完成请求，请检查模型与配置"
        }
        val text = when (protocol) {
            AiProtocol.OPENAI_CHAT -> root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
            AiProtocol.OPENAI_RESPONSES -> buildString {
                val output = root.optJSONArray("output") ?: JSONArray()
                for (i in 0 until output.length()) {
                    val content = output.optJSONObject(i)?.optJSONArray("content") ?: continue
                    for (j in 0 until content.length()) {
                        val part = content.optJSONObject(j) ?: continue
                        if (part.optString("type") == "output_text") append(part.optString("text"))
                    }
                }
            }
            AiProtocol.ANTHROPIC -> buildString {
                val content = root.optJSONArray("content") ?: JSONArray()
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i) ?: continue
                    if (part.optString("type") == "text") append(part.optString("text"))
                }
            }
            AiProtocol.GEMINI -> buildString {
                val parts = root.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (!part.optBoolean("thought")) append(part.optString("text").orEmpty())
                }
            }
        }
        require(text.isNotBlank() && text.length <= 100000) { "AI 未返回可显示的文字，可能受限或响应格式不兼容" }
        return text
    }
    fun endpoint(raw: String): String {
        val uri = java.net.URI(raw.trim())
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.fragment == null && uri.rawQuery == null && uri.port in setOf(-1, 443)) { "请填写完整 HTTPS 接口地址，不含密钥或查询参数" }
        require(!uri.host.equals("localhost", true)) { "不支持本地接口" }
        return uri.toASCIIString()
    }
}
