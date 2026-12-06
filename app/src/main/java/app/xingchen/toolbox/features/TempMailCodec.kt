package app.xingchen.toolbox.features

import java.net.IDN
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Independent data models for public mail services; no original application code or credentials. */
enum class TempMailProvider(val title: String) {
    ORIGINAL("Temp-mail.io"), YM("云梦邮箱")
}

enum class TempMailMode(val title: String) {
    GENERATED("生成邮箱"), CUSTOM("自定义收件"), EXISTING("已生成邮箱")
}

/** Credentials never belong in a saveable Compose state, URL log or plaintext preference. */
class TempMailbox(
    val key: String,
    val provider: TempMailProvider,
    val address: String,
    val token: String = "",
    val mode: TempMailMode = TempMailMode.GENERATED,
    val createdAt: Long = System.currentTimeMillis(),
    val watch: Boolean = true
) {
    fun watching(enabled: Boolean) = TempMailbox(key, provider, address, token, mode, createdAt, enabled)
    override fun toString() = "TempMailbox(provider=$provider, credentials=[redacted])"
}

data class TempMailMessage(
    val id: String,
    val sender: String,
    val recipient: String,
    val subject: String,
    val text: String,
    val receivedAt: String,
    val timestamp: Long,
    val codes: List<String>,
    val attachments: List<String> = emptyList()
)

/** Strict, bounded service parsing. Mail HTML is always rendered as text, never executed. */
object TempMailCodec {
    const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    const val MAX_HISTORY = 30
    const val MAX_WATCH = 10
    const val MAX_MESSAGES = 200
    const val MAX_BODY = 150_000

    fun address(input: String): String {
        val text = input.trim()
        require(text.length in 3..254 && text.none { it.isWhitespace() || Character.isISOControl(it) }) { "请输入完整邮箱地址" }
        val parts = text.split('@')
        require(parts.size == 2 && parts[0].length in 1..64) { "请输入完整邮箱地址" }
        require(Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+").matches(parts[0])) { "邮箱前缀包含不支持的字符" }
        require(!parts[0].startsWith('.') && !parts[0].endsWith('.') && ".." !in parts[0]) { "邮箱前缀格式不正确" }
        val host = runCatching { IDN.toASCII(parts[1]).lowercase(Locale.ROOT) }.getOrNull().orEmpty()
        require(host.length in 3..253 && host.contains('.') && host.split('.').all {
            it.length in 1..63 && Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?").matches(it)
        }) { "邮箱域名格式不正确" }
        return parts[0] + "@" + host
    }

    fun prefix(input: String): String {
        val text = input.trim().substringBefore('@')
        require(text.length in 1..64 && Regex("[A-Za-z0-9][A-Za-z0-9._-]*").matches(text) && ".." !in text) {
            "前缀请用 1–64 位英文字母、数字、点、下划线或短横线，以字母或数字开头"
        }
        return text
    }

    fun verificationCodes(subject: String, body: String): List<String> {
        val input = (subject.take(1000) + "\n" + body.take(MAX_BODY)).take(MAX_BODY)
        val context = Regex("(?i)(?:验证码|校验码|动态码|确认码|驗證碼|verification\\s*code|security\\s*code|one[ -]time\\s*(?:code|password)|\\botp\\b|\\bcode\\b)[^A-Za-z0-9\\r\\n]{0,32}([A-Za-z0-9]{4,8})(?![A-Za-z0-9])")
        val contextual = context.findAll(input).map { it.groupValues[1] }.filter {
            it.any(Char::isDigit) && it.lowercase(Locale.ROOT) !in setOf("seconds", "minutes")
        }.distinct().take(6).toList()
        if (contextual.isNotEmpty()) return contextual
        return Regex("(?<![A-Za-z0-9])([0-9]{4,8})(?![A-Za-z0-9])").findAll(input)
            .map { it.groupValues[1] }.distinct().take(6).toList()
    }

    fun plainText(html: String): String {
        val stripped = html.take(MAX_BODY * 3)
            .replace(Regex("(?is)<!--.*?-->"), "")
            .replace(Regex("(?is)<(script|style|head|iframe|object)\\b[^>]*>.*?</\\1\\s*>"), "")
            .replace(Regex("(?i)<(?:br\\s*/?|/p|/div|/li|/tr|/h[1-6])\\s*>"), "\n")
            .replace(Regex("(?s)<[^>]{0,4096}>"), "")
        return decodeEntities(stripped).replace('\u0000', ' ').replace(Regex("[ \\t]+\\n"), "\n")
            .replace(Regex("\\n{4,}"), "\n\n\n").trim().take(MAX_BODY)
    }

    private fun decodeEntities(text: String): String = Regex("&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,8});").replace(text) {
        val entity = it.groupValues[1]
        val point = when {
            entity.startsWith("#x", true) -> entity.substring(2).toIntOrNull(16)
            entity.startsWith('#') -> entity.substring(1).toIntOrNull()
            else -> null
        }
        if (point != null) {
            if (point in 1..0x10FFFF && point !in 0xD800..0xDFFF && !Character.isISOControl(point)) String(Character.toChars(point)) else " "
        } else when (entity) {
            "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
            else -> it.value
        }
    }

    fun originalDomains(json: String): List<String> {
        val root = objectJson(json)
        val list = root.optJSONArray("domains") ?: throw IllegalArgumentException("邮箱服务未返回域名列表")
        return (0 until list.length()).mapNotNull { index ->
            val obj = list.optJSONObject(index) ?: return@mapNotNull null
            if (obj.optString("type", "public") != "public") return@mapNotNull null
            domainOrNull(obj.optString("name"))
        }.distinct().take(40).also { require(it.isNotEmpty()) { "暂无可用邮箱域名" } }
    }

    fun originalCreated(json: String): Pair<String, String> {
        val root = objectJson(json)
        val email = address(root.getString("email"))
        val token = root.optString("token")
        require(token.isNotBlank() && token.length <= 4096) { "服务未返回有效邮箱访问凭据，请重试" }
        return email to token
    }

    fun originalMessages(json: String): List<TempMailMessage> {
        val array = arrayJson(json)
        return parseMessages(array) { obj ->
            message(obj, idKey = "id", sender = textValue(obj.opt("from")), recipient = textValue(obj.opt("to")),
                subject = obj.optString("subject"), body = obj.optString("body_text").takeIf(String::isNotBlank)
                    ?: plainText(obj.optString("body_html")), date = obj.optString("created_at"))
        }
    }

    fun ymDomains(html: String): List<String> {
        val select = Regex("(?is)<select\\b[^>]*\\bid\\s*=\\s*[\"']domain[\"'][^>]*>(.*?)</select>")
            .find(html.take(MAX_RESPONSE_BYTES))?.groupValues?.get(1)
            ?: throw IllegalArgumentException("云梦邮箱域名列表已变化，请稍后重试")
        return Regex("(?is)<option\\b[^>]*\\bvalue\\s*=\\s*[\"']([^\"']+)[\"']")
            .findAll(select).mapNotNull { domainOrNull(it.groupValues[1]) }.distinct().take(40).toList()
            .also { require(it.isNotEmpty()) { "云梦邮箱暂无可用域名" } }
    }

    fun ymCreated(json: String): String {
        val root = ymSuccess(json)
        return address(root.getJSONObject("mailbox").getString("fullAddress"))
    }

    fun ymMessages(json: String, generatedInbox: Boolean = false): List<TempMailMessage> {
        val root = if (generatedInbox) objectJson(json).also {
            if (it.has("success") && !it.optBoolean("success")) ymSuccess(json)
        } else ymSuccess(json)
        val array = root.optJSONArray("emails") ?: throw IllegalArgumentException("云梦邮箱未返回收件箱")
        return parseMessages(array, ::ymMessage)
    }

    fun ymDetail(json: String): TempMailMessage {
        val obj = ymSuccess(json).getJSONObject("email")
        return ymMessage(obj) ?: throw IllegalArgumentException("邮件不存在或已过期，请刷新收件箱")
    }

    fun ymMonitorSession(html: String): String =
        Regex("\\bconst\\s+sessionId\\s*=\\s*['\"]([A-Za-z0-9_-]{16,128})['\"]")
            .find(html.take(MAX_RESPONSE_BYTES))?.groupValues?.get(1)
            ?: throw IllegalArgumentException("无法建立云梦批量监控会话，请重试")

    fun ymSuccess(json: String): JSONObject {
        val root = objectJson(json)
        if (root.optBoolean("success", false)) return root
        val error = root.optString("error")
        val safe = when {
            error.contains("未激活") || error.contains("未生成") -> "此邮箱尚未在云梦首页生成，请先生成后再使用已生成邮箱模式"
            error.contains("不存在") -> "邮箱或邮件不存在，可能已过期"
            error.contains("邮箱") && (error.contains("格式") || error.contains("无效")) -> "云梦邮箱不接受此地址，请核对邮箱域名与拼写"
            error.contains("频繁") || error.contains("限制") -> "云梦邮箱请求过于频繁，请稍后手动重试"
            else -> "云梦邮箱暂时未能完成请求，请稍后重试"
        }
        throw IllegalArgumentException(safe)
    }

    private fun ymMessage(obj: JSONObject): TempMailMessage? = message(obj, idKey = "_id",
        sender = textValue(obj.opt("from")), recipient = textValue(obj.opt("to")),
        subject = obj.optString("subject"), body = obj.optString("text").takeIf(String::isNotBlank)
            ?: plainText(obj.optString("html")), date = obj.optString("receivedAt"))

    internal fun message(
        obj: JSONObject, idKey: String = "id", sender: String, recipient: String,
        subject: String, body: String, date: String
    ): TempMailMessage? {
        val id = obj.opt(idKey)?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
        if (id.isBlank() || id.length > 256 || id.any(Character::isISOControl)) return null
        val title = subject.take(1000).ifBlank { "（无主题）" }
        val text = body.take(MAX_BODY)
        val attachments = obj.optJSONArray("attachments")?.let { list ->
            (0 until minOf(list.length(), 30)).mapNotNull { i ->
                list.optJSONObject(i)?.let { file ->
                    file.optString("name", file.optString("filename")).take(180).takeIf(String::isNotBlank)
                }
            }
        }.orEmpty()
        return TempMailMessage(id, sender.take(500), recipient.take(500), title, text,
            date.take(80), timestamp(date), verificationCodes(title, text), attachments)
    }

    internal fun parseMessages(array: JSONArray, parse: (JSONObject) -> TempMailMessage?): List<TempMailMessage> =
        (0 until minOf(array.length(), MAX_MESSAGES)).mapNotNull { index ->
            array.optJSONObject(index)?.let(parse)
        }.distinctBy(TempMailMessage::id).sortedByDescending(TempMailMessage::timestamp)

    internal fun textValue(value: Any?): String = when (value) {
        null, JSONObject.NULL -> ""
        is JSONArray -> (0 until minOf(value.length(), 20)).joinToString(", ") { textValue(value.opt(it)) }
        is JSONObject -> value.optString("address", value.optString("email", value.optString("name")))
        else -> value.toString()
    }

    internal fun objectJson(text: String): JSONObject {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_RESPONSE_BYTES) { "邮箱响应过大，请稍后重试" }
        return try { JSONObject(text) } catch (_: Exception) { throw IllegalArgumentException("邮箱服务返回格式异常，请稍后重试") }
    }

    internal fun arrayJson(text: String): JSONArray {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_RESPONSE_BYTES) { "邮箱响应过大，请稍后重试" }
        return try { JSONArray(text) } catch (_: Exception) { throw IllegalArgumentException("邮箱服务返回格式异常，请稍后重试") }
    }

    internal fun domainOrNull(raw: String): String? = runCatching { address("check@" + raw.trim()).substringAfter('@') }.getOrNull()

    internal fun timestamp(raw: String): Long {
        raw.toLongOrNull()?.let { return if (it in 1..9_999_999_999L) it * 1000 else it }
        runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
        return runCatching { LocalDateTime.parse(raw.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            .toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrDefault(0L)
    }
}
