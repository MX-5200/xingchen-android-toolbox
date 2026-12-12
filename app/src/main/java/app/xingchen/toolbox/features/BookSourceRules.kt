package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/** Declarative data only. A rule set never supplies request headers, cookies, code or POST bodies. */
internal data class BookSourceRuleSet(
    val sourceId: String,
    val baseUrl: String,
    val searchUrl: String,
    val search: Map<String, String>,
    val info: Map<String, String>,
    val toc: Map<String, String>,
    val content: Map<String, String>,
    val charset: String = "UTF-8",
    val searchMethod: String = "GET",
    val searchBody: String = ""
) {
    fun incompatibility(): String? = runCatching {
        require(ContentSourceCodec.isCustomId(sourceId)) { "书源 ID 无效" }
        BookSourceRules.publicUrl(baseUrl)
        require(charset.uppercase() in setOf("UTF-8", "GBK", "GB2312", "GB18030")) { "字符编码不受支持" }
        require(searchMethod == "GET" && searchBody.isBlank()) { "仅支持无额外请求选项的公开 GET 搜索" }
        BookSourceRules.checkTemplate(searchUrl)
        require(search["bookList"].orEmpty().isNotBlank() && search["name"].orEmpty().isNotBlank() && search["bookUrl"].orEmpty().isNotBlank()) { "缺少搜索列表、书名或详情规则" }
        require(toc["chapterList"].orEmpty().isNotBlank() && toc["chapterName"].orEmpty().isNotBlank() && toc["chapterUrl"].orEmpty().isNotBlank()) { "缺少章节目录规则" }
        require(content["content"].orEmpty().isNotBlank()) { "缺少正文规则" }
        // Do not collapse maps: the same field name in two stages can contain different rules.
        listOf(search, info, toc, content).forEach { stage -> stage.values.forEach(BookSourceRules::checkRule) }
        BookSourceRules.searchUrl(this, "test", 1)
    }.exceptionOrNull()?.message
}

internal data class BookSourceDocument(val value: Any, val url: String)
internal data class BookSourceBookInfo(val book: ContentBook, val tocUrl: String)
internal data class BookSourceImport(val source: ContentSource, val rules: BookSourceRuleSet?, val normalizedJson: String)

/** A bounded Reading-format subset; importing does not make network requests or activate a source. */
internal object BookSourceRules {
    const val MAX_IMPORT_BYTES = 256 * 1024
    const val MAX_SOURCES = 50
    const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    const val MAX_RULE_CHARS = 2000
    const val MAX_NODES = 20000
    private const val MAX_STEPS = 16
    private const val MAX_JSON_DEPTH = 40
    private const val MAX_JSON_VALUES = 100000
    private val template = Regex("\\{\\{([^{}]+)}}")
    private val script = Regex("(?i)@js\\s*:|<\\s*/?js\\s*>|javascript\\s*:|\\bjava\\s*\\.|\\beval\\s*\\(|\\bfunction\\s*\\(|=>")
    private val sensitiveParameters = setOf("token", "access_token", "accesstoken", "sign", "signature", "auth", "authorization", "password", "passwd", "secret", "key", "access", "api_key", "apikey", "x-api-key", "api-token", "client_secret", "appsecret", "app_secret", "cookie", "session", "sessionid", "ticket")
    private val extractionAttributes = setOf("text", "ownText", "html", "href", "src", "content", "title", "alt", "data-src", "data-original", "value")
    private val stageKeys = mapOf(
        "ruleSearch" to setOf("bookList", "name", "author", "intro", "coverUrl", "bookUrl", "nextPage"),
        "ruleBookInfo" to setOf("init", "name", "author", "intro", "tocUrl"),
        "ruleToc" to setOf("chapterList", "chapterName", "chapterUrl", "isVip"),
        "ruleContent" to setOf("content")
    )
    private val ignoredMetadata = setOf("kind", "lastChapter", "wordCount")

    fun parseImport(raw: String): List<BookSourceImport> {
        val root = parseJson(raw, MAX_IMPORT_BYTES)
        val list = when (root) {
            is JSONArray -> root
            is JSONObject -> if (root.has("sources")) {
                val version = root.opt("version")
                require(!root.has("version") || version is Number && version.toString() == "1") { "不支持该书源配置版本" }
                root.optJSONArray("sources") ?: error("sources 必须是 JSON 数组")
            } else JSONArray().put(root)
            else -> error("书源需为对象、数组或 sources 配置")
        }
        require(list.length() in 1..MAX_SOURCES) { "每次导入 1–50 个书源" }
        val result = (0 until list.length()).map { index ->
            val item = list.optJSONObject(index) ?: error("第 ${index + 1} 项不是书源对象")
            importOne(item, index)
        }
        require(result.distinctBy { it.source.id }.size == result.size) { "书源配置含重复 ID 或地址，请移除重复项后重试" }
        return result
    }

    fun parseStored(raw: String): BookSourceRuleSet = parseImport(raw).also { require(it.size == 1) { "书源记录需为单个对象" } }
        .single().let { it.rules ?: error(it.source.supportReason.ifBlank { "书源规则不兼容" }) }

    fun normalize(rules: BookSourceRuleSet, name: String, description: String = ""): String {
        require(rules.incompatibility() == null) { "不兼容规则不能导出为可用书源" }
        require(name.isNotBlank() && name.length <= 60 && name.none { it < ' ' }) { "书源名称无效" }
        require(description.length <= 500) { "书源说明过长" }
        fun stage(values: Map<String, String>) = JSONObject().apply { values.toSortedMap().forEach { (key, value) -> if (value.isNotBlank()) put(key, value) } }
        return JSONObject().put("id", rules.sourceId).put("bookSourceName", name).put("bookSourceUrl", rules.baseUrl)
            .put("bookSourceComment", description).put("searchUrl", rules.searchUrl).put("charset", rules.charset)
            .put("ruleSearch", stage(rules.search)).put("ruleBookInfo", stage(rules.info)).put("ruleToc", stage(rules.toc))
            .put("ruleContent", stage(rules.content)).put("enabled", false).toString()
    }

    private fun importOne(item: JSONObject, index: Int): BookSourceImport {
        fun field(key: String) = item.opt(key)?.takeUnless { it === JSONObject.NULL }?.let { value ->
            require(value is String) { "书源字段应为字符串" }; value
        }.orEmpty()
        val name = runCatching { ContentCodec.plain(field("bookSourceName")).filterNot { it < ' ' }.take(60) }.getOrDefault("")
            .ifBlank { "未命名书源 ${index + 1}" }
        val rawBase = runCatching { field("bookSourceUrl").trim() }.getOrDefault("")
        val rawSearch = runCatching { field("searchUrl").trim() }.getOrDefault("")
        val providedId = runCatching { field("id") }.getOrDefault("")
        val id = providedId.takeIf(ContentSourceCodec::isCustomId)
            ?: "user-${UUID.nameUUIDFromBytes((rawBase.trimEnd('/') + "\n" + rawSearch).toByteArray(Charsets.UTF_8))}"
        val base = runCatching { publicUrl(rawBase) }.getOrDefault("")
        fun rejected(support: ContentSourceSupport, reason: String) = BookSourceImport(
            ContentSource(id, name, base, protocol = ContentProtocol.BOOK_SOURCE_RULES, enabled = false, builtIn = false,
                support = support, supportReason = reason, defaultEnabled = false), null, "")
        val finding = forbiddenConfiguration(item)
        if (finding != null) return rejected(finding.first, finding.second)
        if (providedId.isNotBlank() && !ContentSourceCodec.isCustomId(providedId)) return rejected(ContentSourceSupport.UNSUPPORTED_RULES, "自定义书源 ID 无效；不会覆盖内置来源")
        return try {
            require(base.isNotBlank()) { "缺少有效公开书源域名" }
            require(rawSearch.isNotBlank()) { "缺少搜索地址规则" }
            val kind = item.opt("bookSourceType")
            require(kind == null || kind === JSONObject.NULL || kind is Number && kind.toString() == "0") { "仅支持文字书源" }
            fun stage(key: String): Map<String, String> {
                val value = item.opt(key)
                if (value == null || value === JSONObject.NULL) return emptyMap()
                require(value is JSONObject && value.length() <= 30) { "书源阶段规则需为有限 JSON 对象" }
                val result = linkedMapOf<String, String>()
                value.keys().forEach { name ->
                    val rule = value.opt(name)
                    require(rule == null || rule === JSONObject.NULL || rule is String) { "规则值必须是字符串" }
                    val text = (rule as? String).orEmpty()
                    if (text.isBlank()) return@forEach
                    if (key in setOf("ruleSearch", "ruleBookInfo") && name in ignoredMetadata) return@forEach
                    require(name in stageKeys.getValue(key)) { "包含尚不支持的阶段规则（如翻页、解码或网页处理）" }
                    require(text.length <= MAX_RULE_CHARS) { "单条规则超过 2000 字符" }
                    result[name] = text
                }
                return result
            }
            val rules = BookSourceRuleSet(id, base, rawSearch, stage("ruleSearch"), stage("ruleBookInfo"), stage("ruleToc"), stage("ruleContent"),
                field("charset").ifBlank { "UTF-8" }.uppercase())
            val reason = rules.incompatibility()
            if (reason != null) return rejected(if (reason.startsWith("缺少")) ContentSourceSupport.INCOMPLETE else ContentSourceSupport.UNSUPPORTED_RULES, reason)
            val description = ContentCodec.plain(field("bookSourceComment")).take(500)
            val source = ContentSource(id, name, base, description, ContentProtocol.BOOK_SOURCE_RULES, enabled = false, builtIn = false, defaultEnabled = false)
            BookSourceImport(source, rules, normalize(rules, name, description))
        } catch (failure: Exception) {
            val message = failure.message.orEmpty()
            rejected(if (message.startsWith("缺少")) ContentSourceSupport.INCOMPLETE else ContentSourceSupport.UNSUPPORTED_RULES,
                message.takeIf { it.startsWith("缺少") || it.startsWith("仅支持") || it.startsWith("包含尚不支持") || it.startsWith("单条规则") || it.startsWith("规则值") || it.startsWith("书源阶段") }.orEmpty().ifBlank { "配置含不支持的地址或规则语法" })
        }
    }

    private fun forbiddenConfiguration(root: JSONObject): Pair<ContentSourceSupport, String>? {
        var finding: Pair<ContentSourceSupport, String>? = null
        fun meaningful(value: Any?) = value != null && value !== JSONObject.NULL && value != false && value.toString().trim() !in setOf("", "{}", "[]", "false", "0")
        fun visit(value: Any, depth: Int) {
            require(depth <= MAX_JSON_DEPTH) { "书源配置嵌套过深" }
            when (value) {
                is JSONObject -> value.keys().forEach { key ->
                    val child = value.opt(key) ?: return@forEach
                    val name = key.lowercase()
                    if (meaningful(child)) {
                        if (name.contains("login") || name in setOf("checkkey", "logintype")) finding = ContentSourceSupport.NEEDS_LOGIN to "来源包含登录或授权流程"
                        else if (name in setOf("header", "headers", "cookie", "cookies", "authorization", "token", "password", "enabledcookiejar") || name in sensitiveParameters) {
                            finding = ContentSourceSupport.PRIVATE_CONFIGURATION to "来源包含请求头、Cookie 或私有鉴权配置"
                        } else if (name in setOf("jslib", "webjs", "javascript", "webview")) {
                            if (finding == null) finding = ContentSourceSupport.NEEDS_SCRIPT to "来源需要 JavaScript 或网页执行环境"
                        } else if (name in setOf("method", "searchmethod") && child.toString().uppercase() != "GET" || name in setOf("body", "searchbody", "requestbody") && meaningful(child)) {
                            if (finding == null) finding = ContentSourceSupport.UNSUPPORTED_RULES to "仅支持无请求体的公开 GET 请求"
                        }
                    }
                    if (child !== JSONObject.NULL) visit(child, depth + 1)
                }
                is JSONArray -> (0 until value.length()).forEach { value.opt(it)?.takeUnless { it === JSONObject.NULL }?.let { child -> visit(child, depth + 1) } }
                is String -> {
                    if (script.containsMatchIn(value) && finding == null) finding = ContentSourceSupport.NEEDS_SCRIPT to "来源需要 JavaScript 或宿主脚本接口"
                    val query = value.substringAfter('?', "").substringBefore('#').split('&')
                    val hasPrivateQuery = query.any { part -> runCatching { URLDecoder.decode(part.substringBefore('='), "UTF-8").lowercase() in sensitiveParameters }.getOrDefault(true) }
                    if (hasPrivateQuery || Regex("(?i)\\b(?:authorization|cookie)\\s*[:=]|androidId").containsMatchIn(value)) finding = ContentSourceSupport.PRIVATE_CONFIGURATION to "来源包含 Cookie、鉴权或设备身份配置"
                }
            }
        }
        visit(root, 0)
        return finding
    }

    fun publicUrl(value: String): String {
        val clean = ContentCodec.webUrl(value)
        val uri = URI(clean)
        val host = uri.host.lowercase()
        require(uri.rawFragment == null && uri.port in setOf(-1, 80, 443)) { "书源地址不能包含片段或非标准端口" }
        require(host.contains('.') && host.length <= 253 && host.split('.').all { part -> part.isNotBlank() && part.length <= 63 && part.first() != '-' && part.last() != '-' && part.all { it.isLetterOrDigit() || it == '-' } } &&
            host != "localhost.localdomain" && !host.endsWith(".local") && !host.endsWith(".localhost") && !host.endsWith(".internal") && !host.endsWith(".lan") &&
            !host.matches(Regex("[0-9.]+"))) { "书源需使用公开域名" }
        uri.rawQuery.orEmpty().split('&').forEach { parameter ->
            val key = URLDecoder.decode(parameter.substringBefore('='), "UTF-8").lowercase()
            require(key !in sensitiveParameters) { "不支持私有鉴权或签名地址" }
        }
        return clean
    }

    fun checkTemplate(value: String) {
        require(value.length in 1..MAX_RULE_CHARS && !script.containsMatchIn(value)) { "地址规则需要脚本或过长" }
        require(!value.contains(Regex(",[\\t ]*\\{")) && !value.contains('\n') && !value.contains('\r')) { "不支持 POST、请求体或额外请求选项" }
        template.findAll(value).forEach { match ->
            val expression = match.groupValues[1].trim()
            require(expression in setOf("key", "page", "baseUrl") || isJsonPath(expression)) { "地址模板含不支持的表达式" }
            if (isJsonPath(expression)) pathTokens(expression)
        }
        require(!template.replace(value, "").contains(Regex("[{}]"))) { "不支持该地址模板语法" }
    }

    fun checkRule(value: String) {
        require(value.length <= MAX_RULE_CHARS && !script.containsMatchIn(value)) { "规则需要脚本或过长" }
        if (value.isBlank()) return
        val alternatives = value.split("||")
        require(alternatives.size <= 4) { "备选规则过多" }
        alternatives.forEach { alternative ->
            val parts = alternative.split("&&")
            require(parts.size <= 4) { "合并规则过多" }
            parts.forEach { part ->
                require(!part.contains("##")) { "不支持正则替换规则；正文会统一剥标签并清理首尾空白" }
                val selector = part.trim()
                require(selector.isNotBlank()) { "规则选择器为空" }
                when {
                    selector.contains("{{") -> checkTemplate(selector)
                    isJsonPath(selector) -> pathTokens(selector)
                    selector.startsWith("http://") || selector.startsWith("https://") || selector.startsWith('/') -> checkTemplate(selector)
                    else -> checkCss(selector)
                }
            }
        }
    }

    private fun isJsonPath(value: String) = value.startsWith('$') || value.startsWith("@json:") || value.startsWith("json:")
    private sealed interface PathStep {
        data class Key(val name: String, val recursive: Boolean = false) : PathStep
        data class Index(val index: Int) : PathStep
        data object Wildcard : PathStep
    }
    private fun pathTokens(expression: String): List<PathStep> {
        var path = expression.removePrefix("@json:").removePrefix("json:")
        if (!path.startsWith('$')) path = "$." + path
        var index = 1
        val result = mutableListOf<PathStep>()
        while (index < path.length) {
            require(result.size < MAX_STEPS) { "JSONPath 过深" }
            when (path[index]) {
                '.' -> {
                    index++
                    val recursive = index < path.length && path[index] == '.'
                    if (recursive) index++
                    val start = index
                    while (index < path.length && (path[index].isLetterOrDigit() || path[index] in "_-")) index++
                    require(index > start) { "仅支持 JSONPath 字段、下标和通配符" }
                    result += PathStep.Key(path.substring(start, index), recursive)
                }
                '[' -> {
                    val end = path.indexOf(']', index + 1)
                    require(end > index && end - index <= 160) { "JSONPath 下标无效" }
                    val key = path.substring(index + 1, end)
                    result += when {
                        key == "*" -> PathStep.Wildcard
                        key.matches(Regex("[0-9]{1,5}")) -> PathStep.Index(key.toInt())
                        key.length >= 2 && key.first() in "\"'" && key.last() == key.first() && key.substring(1, key.lastIndex).matches(Regex("[\\p{L}\\p{N}_-]{1,150}")) -> PathStep.Key(key.substring(1, key.lastIndex))
                        else -> error("不支持 JSONPath 过滤、脚本或切片")
                    }
                    index = end + 1
                }
                else -> error("仅支持声明式 JSONPath")
            }
        }
        return result
    }

    private fun children(value: Any): List<Any> = when (value) {
        is JSONArray -> { require(value.length() <= MAX_NODES) { "JSON 列表过大" }; (0 until value.length()).mapNotNull { value.opt(it)?.takeUnless { it === JSONObject.NULL } } }
        is JSONObject -> { require(value.length() <= MAX_NODES) { "JSON 对象过大" }; value.keys().asSequence().mapNotNull { value.opt(it)?.takeUnless { it === JSONObject.NULL } }.toList() }
        else -> emptyList()
    }
    private fun jsonSelect(root: Any, expression: String): List<Any> {
        var nodes = listOf(root)
        var visited = 0
        pathTokens(expression).forEach { step ->
            val output = mutableListOf<Any>()
            fun add(value: Any?) {
                if (value != null && value !== JSONObject.NULL) {
                    require(output.size < MAX_NODES) { "JSONPath 结果过多" }
                    output += value
                }
            }
            fun walk(value: Any, key: String, depth: Int) {
                require(depth <= MAX_JSON_DEPTH && ++visited <= MAX_JSON_VALUES) { "JSONPath 遍历超过限制" }
                if (value is JSONObject) add(value.opt(key))
                children(value).forEach { walk(it, key, depth + 1) }
            }
            nodes.forEach { node -> when (step) {
                is PathStep.Key -> if (step.recursive) walk(node, step.name, 0) else if (node is JSONObject) add(node.opt(step.name))
                is PathStep.Index -> if (node is JSONArray) add(node.opt(step.index))
                PathStep.Wildcard -> children(node).forEach(::add)
            } }
            nodes = output
        }
        return nodes
    }

    private fun checkCss(value: String) {
        val selector = value.removePrefix("@css:").removePrefix("css:")
        val parts = selector.split('@').filter(String::isNotBlank)
        require(selector.length <= 1000 && parts.size <= 8 && selector.count { it == ',' } <= 7) { "CSS 规则过长或过深" }
        require(!selector.contains(Regex("[\\\\${'$'}{}]|~=|//"))) { "不支持 CSS 正则、转义或 XPath 表达式" }
        parts.forEachIndexed { index, part ->
            if (index == parts.lastIndex && part in extractionAttributes) return@forEachIndexed
            val normalized = cssPart(part).first
            val pseudos = Regex(":([A-Za-z-]+)(?:\\(([^)]*)\\))?").findAll(normalized)
            pseudos.forEach { pseudo ->
                require(pseudo.groupValues[1] in setOf("first-child", "last-child", "first-of-type", "last-of-type", "nth-child", "nth-of-type", "eq")) { "不支持 CSS 脚本、正则或复杂伪类" }
                if (pseudo.groupValues[1] in setOf("nth-child", "nth-of-type", "eq")) require(pseudo.groupValues[2].matches(Regex("[0-9]{1,5}"))) { "仅支持固定数字的 CSS 下标" }
            }
            require(!normalized.startsWith(":") || normalized.startsWith(":eq(")) { "CSS 选择器需指定元素" }
            if (normalized.isNotBlank()) Jsoup.parse("<div></div>").select(normalized)
        }
    }
    private fun cssPart(raw: String): Pair<String, Int?> {
        var value = raw.trim()
        var index: Int? = null
        val indexed = Regex("^(.*)\\.(-?[0-9]{1,5})$").matchEntire(value)
        if (indexed != null && (value.startsWith("class.") || value.startsWith("tag.") || value.startsWith("id."))) {
            value = indexed.groupValues[1]; index = indexed.groupValues[2].toInt()
        }
        value = when {
            value.startsWith("class.") -> "." + value.removePrefix("class.")
            value.startsWith("id.") -> "#" + value.removePrefix("id.")
            value.startsWith("tag.") -> value.removePrefix("tag.")
            else -> value
        }
        return value to index
    }
    private fun cssSelect(root: Any, expression: String): List<Any> {
        val element = root as? Element ?: return emptyList()
        val tokens = expression.removePrefix("@css:").removePrefix("css:").split('@').filter(String::isNotBlank)
        var nodes: List<Any> = listOf(element)
        var traversed = 0L
        tokens.forEachIndexed { index, token ->
            if (index == tokens.lastIndex && token in extractionAttributes) {
                nodes = nodes.mapNotNull { node -> (node as? Element)?.let { element -> when (token) {
                    "text" -> element.text()
                    "ownText" -> element.ownText()
                    "html" -> element.html()
                    else -> element.attr(token)
                } } }
            } else {
                val (selector, selectedIndex) = cssPart(token)
                val output = mutableListOf<Any>()
                nodes.forEach { node ->
                    if (node is Element) {
                        traversed += node.getAllElements().size
                        require(traversed <= 1_000_000) { "CSS 查询遍历超过限制" }
                        val found = if (selector.isBlank()) listOf(node) else node.select(selector).toList()
                        require(found.size <= MAX_NODES) { "CSS 结果过多" }
                        val selected = if (selectedIndex == null) found else listOfNotNull(found.getOrNull(if (selectedIndex < 0) found.size + selectedIndex else selectedIndex))
                        require(output.size + selected.size <= MAX_NODES) { "CSS 结果过多" }
                        output.addAll(selected)
                    }
                }
                nodes = output
            }
        }
        return nodes
    }

    fun document(raw: String, url: String): BookSourceDocument {
        require(raw.length <= MAX_RESPONSE_BYTES && raw.toByteArray(Charsets.UTF_8).size <= MAX_RESPONSE_BYTES) { "书源页面超过 4 MiB" }
        val clean = raw.removePrefix("\uFEFF").trimStart()
        val root: Any = if (clean.startsWith('{') || clean.startsWith('[')) parseJson(clean, MAX_RESPONSE_BYTES) else Jsoup.parse(raw, url).also {
            require(it.getAllElements().size <= MAX_JSON_VALUES) { "书源 HTML 元素过多" }
        }
        return BookSourceDocument(root, publicUrl(url))
    }

    fun select(document: BookSourceDocument, expression: String): List<Any> {
        checkRule(expression)
        if (expression.isBlank()) return emptyList()
        expression.split("||").forEach { alternative ->
            val selected = mutableListOf<Any>()
            alternative.split("&&").forEach { part ->
                val selector = part.trim()
                val nodes: List<Any> = when {
                    selector.contains("{{") -> listOf(expand(selector, document, "", 1, encodeFields = false))
                    isJsonPath(selector) -> jsonSelect(document.value, selector)
                    selector.startsWith("http://") || selector.startsWith("https://") || selector.startsWith('/') -> listOf(selector)
                    document.value is JSONObject && selector.matches(Regex("[\\p{L}\\p{N}_-]+")) -> jsonSelect(document.value, "$." + selector)
                    else -> cssSelect(document.value, selector)
                }
                val nonEmpty = nodes.filter { it !is String || it.isNotBlank() }
                require(selected.size + nonEmpty.size <= MAX_NODES) { "规则合并结果过多" }
                selected.addAll(nonEmpty)
            }
            if (selected.isNotEmpty()) return selected
        }
        return emptyList()
    }
    private fun string(value: Any): String = when (value) { is Element -> value.text(); else -> value.toString() }
    fun text(document: BookSourceDocument, expression: String, limit: Int = 4000): String {
        require(limit in 1..2_000_000) { "提取长度无效" }
        val result = StringBuilder()
        select(document, expression).forEach { value ->
            if (result.length < limit) {
                if (result.isNotEmpty()) result.append('\n')
                result.append(string(value).take((limit - result.length).coerceAtLeast(0)))
            }
        }
        return result.toString().trim()
    }

    fun expand(value: String, document: BookSourceDocument, keyword: String, page: Int, encodeFields: Boolean = true): String {
        checkTemplate(value)
        require(keyword.length <= 100 && page in 1..1000) { "搜索关键词或页码无效" }
        return template.replace(value) { match ->
            when (val key = match.groupValues[1].trim()) {
                "key" -> encode(keyword)
                "page" -> page.toString()
                "baseUrl" -> document.url
                else -> {
                    val field = text(document, key, 2000)
                    if (encodeFields) encode(field) else field
                }
            }
        }.also { require(it.length <= 8192) { "展开后的地址过长" } }
    }
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    fun resolve(base: String, value: String, sameOrigin: Boolean = true): String {
        publicUrl(base)
        require(value.length <= 8192 && value.isNotBlank() && value.none { it < ' ' }) { "书源返回空白或无效链接" }
        val target = publicUrl(URI(base).resolve(value.trim()).toString().substringBefore('#'))
        if (sameOrigin) require(origin(target) == origin(base)) { "书源链接跨越来源域名，已停止" }
        return target
    }
    private fun origin(url: String): String = URI(url).let { "${it.scheme.lowercase()}://${it.host.lowercase()}:${if (it.port == -1) if (it.scheme.equals("https", true)) 443 else 80 else it.port}" }
    fun ruleUrl(document: BookSourceDocument, expression: String, fallback: String = ""): String {
        val value = if (expression.contains("{{")) expand(expression, document, "", 1) else text(document, expression, 8192)
        return if (value.isBlank()) fallback else resolve(document.url, value)
    }
    fun searchUrl(rules: BookSourceRuleSet, keyword: String, page: Int): String {
        require(rules.searchMethod == "GET" && rules.searchBody.isBlank()) { "仅支持公开 GET 搜索" }
        require(page in 1..1000 && keyword.length in 1..100) { "搜索关键词或页码无效" }
        return resolve(rules.baseUrl, expand(rules.searchUrl, BookSourceDocument("", rules.baseUrl), keyword, page))
    }

    fun search(document: BookSourceDocument, rules: BookSourceRuleSet, page: Int): ContentPage<ContentBook> {
        require(page in 1..1000) { "搜索页码无效" }
        require(origin(document.url) == origin(rules.baseUrl)) { "搜索页面跨越来源域名，已停止" }
        val rows = select(document, rules.search.getValue("bookList"))
        require(rows.size <= 500) { "单页书目超过 500 条" }
        val items = rows.mapNotNull { row ->
            val item = document.copy(value = row)
            val title = ContentCodec.plain(text(item, rules.search.getValue("name"), 500)).take(240)
            if (title.isBlank()) return@mapNotNull null
            val url = runCatching { ruleUrl(item, rules.search.getValue("bookUrl")) }.getOrNull()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val cover = text(item, rules.search["coverUrl"].orEmpty(), 8192).let { value -> if (value.isBlank()) "" else runCatching { resolve(document.url, value) }.getOrDefault("") }
            ContentBook(rules.sourceId, ContentCodec.digest(url), title,
                ContentCodec.plain(text(item, rules.search["author"].orEmpty(), 500)).take(240), cover,
                ContentCodec.plain(text(item, rules.search["intro"].orEmpty(), 4000)), url)
        }.distinctBy { it.key }
        require(rows.isEmpty() || items.isNotEmpty()) { "搜索列表存在但未能提取书名和公开详情链接" }
        val next = rules.search["nextPage"].orEmpty()
        // A page placeholder is not evidence that another page actually exists.
        val hasNext = next.isNotBlank() && select(document, next).any { value ->
            value is Element || string(value).trim().lowercase() !in setOf("", "0", "false", "null")
        }
        return ContentPage(items, page, hasNext)
    }
    fun info(document: BookSourceDocument, rules: BookSourceRuleSet, book: ContentBook): BookSourceBookInfo {
        require(book.source == rules.sourceId && origin(document.url) == origin(rules.baseUrl)) { "书籍与书源不匹配" }
        val init = rules.info["init"].orEmpty()
        val root = if (init.isBlank()) document else document.copy(value = select(document, init).firstOrNull() ?: error("详情初始化规则未匹配"))
        val toc = ruleUrl(root, rules.info["tocUrl"].orEmpty(), document.url)
        require(toc.isNotBlank()) { "来源未返回章节目录地址" }
        return BookSourceBookInfo(book.copy(
            title = ContentCodec.plain(text(root, rules.info["name"].orEmpty(), 500)).take(240).ifBlank { book.title },
            author = ContentCodec.plain(text(root, rules.info["author"].orEmpty(), 500)).take(240).ifBlank { book.author },
            description = ContentCodec.plain(text(root, rules.info["intro"].orEmpty(), 4000)).ifBlank { book.description }
        ), toc)
    }
    fun catalog(document: BookSourceDocument, rules: BookSourceRuleSet): List<ContentChapter> {
        require(origin(document.url) == origin(rules.baseUrl)) { "目录页面跨越来源域名，已停止" }
        val rows = select(document, rules.toc.getValue("chapterList"))
        require(rows.size <= MAX_NODES) { "目录超过 20000 项" }
        val chapters = rows.mapNotNull { row ->
            val item = document.copy(value = row)
            val title = ContentCodec.plain(text(item, rules.toc.getValue("chapterName"), 500)).take(240)
            if (title.isBlank()) return@mapNotNull null
            val url = runCatching { ruleUrl(item, rules.toc.getValue("chapterUrl")) }.getOrNull()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val vipRule = rules.toc["isVip"].orEmpty()
            val locked = select(item, vipRule).any { flag ->
                val value = string(flag).trim().lowercase()
                flag is Element && value.isBlank() || value.isNotBlank() && value !in setOf("0", "false", "null", "免费")
            }
            ContentChapter(ContentCodec.digest(url), title, url, locked = locked)
        }.distinctBy { it.id }
        require(chapters.isNotEmpty()) { "来源未返回可解析的公开章节目录" }
        return chapters
    }
    fun body(document: BookSourceDocument, rules: BookSourceRuleSet): String {
        require(origin(document.url) == origin(rules.baseUrl)) { "正文页面跨越来源域名，已停止" }
        val output = StringBuilder()
        select(document, rules.content.getValue("content")).forEach { node ->
            val html = if (node is Element) node.html() else string(node)
            val doc = Jsoup.parseBodyFragment(html.replace(Regex("(?i)<br\\s*/?>"), "\n"))
            doc.select("script,style,noscript,iframe,form,button,nav,header,footer").remove()
            doc.select("p,div,section,article").forEach { it.appendText("\n") }
            val part = doc.wholeText()
            require(output.length.toLong() + part.length + 2 <= 2_000_000) { "章节正文超过 200 万字符" }
            if (output.isNotEmpty()) output.append("\n\n")
            output.append(part)
        }
        val text = output.toString().replace("\u00a0", " ").lines().map(String::trim).filter(String::isNotBlank).joinToString("\n\n").trim()
        require(text.length in 20..2_000_000) { "正文为空或超出限制；页面可能需要登录、验证或订阅" }
        require(!Regex("(?i)^.{0,80}(?:请先登录|登录后阅读|订阅本章|本章为付费章节|验证码|access denied|just a moment)").containsMatchIn(text.take(300))) { "来源返回登录、订阅或访问验证提示" }
        return text
    }

    private fun parseJson(raw: String, maxBytes: Int): Any {
        require(raw.length <= maxBytes && raw.toByteArray(Charsets.UTF_8).size <= maxBytes) { if (maxBytes == MAX_IMPORT_BYTES) "书源配置最大支持 256 KiB" else "书源页面超过 4 MiB" }
        val clean = raw.removePrefix("\uFEFF").trim()
        require(clean.isNotEmpty()) { "书源 JSON 为空" }
        try {
            JsonGuard(clean).validate()
            val tokener = JSONTokener(clean)
            val parsed = tokener.nextValue()
            require((parsed is JSONObject || parsed is JSONArray) && tokener.nextClean() == '\u0000')
            return parsed
        } catch (_: Exception) { throw IllegalArgumentException("书源 JSON 格式无效、重复字段或超出嵌套/数量限制") }
    }

    /** Validate strict JSON before platform JSONTokener; it otherwise accepts single quotes and code-like bare values. */
    private class JsonGuard(private val input: String) {
        private var offset = 0
        private var values = 0
        fun validate() { value(0); space(); require(offset == input.length) }
        private fun space() { while (offset < input.length && input[offset] in " \t\r\n") offset++ }
        private fun take(char: Char) { space(); require(offset < input.length && input[offset++] == char) }
        private fun value(depth: Int) {
            require(depth <= MAX_JSON_DEPTH && ++values <= MAX_JSON_VALUES)
            space(); require(offset < input.length)
            when (input[offset]) {
                '{' -> {
                    offset++; space()
                    val keys = hashSetOf<String>()
                    if (offset < input.length && input[offset] == '}') { offset++; return }
                    while (true) {
                        space(); val key = quoted(); require(keys.add(key)); take(':'); value(depth + 1); space()
                        require(offset < input.length)
                        if (input[offset] == '}') { offset++; break }
                        take(',')
                    }
                }
                '[' -> {
                    offset++; space()
                    if (offset < input.length && input[offset] == ']') { offset++; return }
                    while (true) {
                        value(depth + 1); space(); require(offset < input.length)
                        if (input[offset] == ']') { offset++; break }
                        take(',')
                    }
                }
                '"' -> quoted()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> number()
            }
        }
        private fun literal(text: String) { require(input.startsWith(text, offset)); offset += text.length }
        private fun quoted(): String {
            require(offset < input.length && input[offset++] == '"')
            val result = StringBuilder()
            while (offset < input.length) {
                val char = input[offset++]
                if (char == '"') return result.toString()
                require(char >= ' ')
                if (char != '\\') result.append(char) else {
                    require(offset < input.length)
                    when (val escaped = input[offset++]) {
                        '"', '\\', '/' -> result.append(escaped)
                        'b' -> result.append('\b')
                        'f' -> result.append('\u000c')
                        'n' -> result.append('\n')
                        'r' -> result.append('\r')
                        't' -> result.append('\t')
                        'u' -> {
                            require(offset + 4 <= input.length)
                            val digits = input.substring(offset, offset + 4)
                            require(digits.all { it.isDigit() && it <= '9' || it.lowercaseChar() in 'a'..'f' })
                            result.append(digits.toInt(16).toChar()); offset += 4
                        }
                        else -> error("invalid escape")
                    }
                }
            }
            error("unterminated string")
        }
        private fun number() {
            val start = offset
            if (input[offset] == '-') offset++
            require(offset < input.length)
            if (input[offset] == '0') offset++ else {
                require(input[offset] in '1'..'9')
                while (offset < input.length && input[offset] in '0'..'9') offset++
            }
            if (offset < input.length && input[offset] == '.') {
                offset++; val fraction = offset
                while (offset < input.length && input[offset] in '0'..'9') offset++
                require(offset > fraction)
            }
            if (offset < input.length && input[offset] in "eE") {
                offset++; if (offset < input.length && input[offset] in "+-") offset++
                val exponent = offset
                while (offset < input.length && input[offset] in '0'..'9') offset++
                require(offset > exponent)
            }
            require(offset - start in 1..100)
        }
    }
}
