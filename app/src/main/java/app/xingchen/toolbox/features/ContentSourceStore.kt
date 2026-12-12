package app.xingchen.toolbox.features

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.UUID

/** Versioned, data-only source definitions. No JavaScript, HTML rule engine or credentials are executed. */
internal object ContentSourceCodec {
    const val MAX_SOURCES = 50
    const val MAX_ENABLED = 12
    const val MAX_IMPORT_BYTES = 256 * 1024
    val customProtocols = setOf(ContentProtocol.MACCMS, ContentProtocol.OPDS, ContentProtocol.JSON_BOOKS, ContentProtocol.AUDIO_RSS)
    fun isRuleSource(source: ContentSource) = source.protocol == ContentProtocol.BOOK_SOURCE_RULES
    fun isCustomId(value: String) = value.matches(Regex("user-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
    fun custom(name: String, url: String, protocol: ContentProtocol, description: String = "", id: String = "user-${UUID.randomUUID()}"): ContentSource {
        require(protocol in customProtocols) { "自定义来源仅支持 MacCMS、OPDS TXT、JSON TXT 书目和音频 RSS" }
        require(isCustomId(id)) { "自定义来源 ID 无效" }
        require(name.trim().length in 1..60 && name.none { it < ' ' }) { "来源名称需为 1–60 字，不能含控制字符" }
        require(description.length <= 500) { "来源说明最多 500 字" }
        val clean = url.trim()
        require(clean.length <= 4096) { "来源地址最多 4096 字符" }
        val placeholders = Regex("\\{[^}]*}").findAll(clean).map { it.value }.toList()
        require(placeholders.all { it in setOf("{searchTerms}", "{page}") }) { "仅支持 {searchTerms} 和 {page} 占位符" }
        require(protocol !in setOf(ContentProtocol.AUDIO_RSS, ContentProtocol.MACCMS) || placeholders.isEmpty()) { "RSS / MacCMS 请输入完整端点，不使用搜索占位符；MacCMS 参数由应用附加" }
        val checked = ContentCodec.webUrl(clean.replace("{searchTerms}", "test").replace("{page}", "1"))
        require(URI(checked).rawFragment == null) { "来源地址不能包含 # 片段，请填写 API 或订阅地址" }
        return ContentSource(id, name.trim(), clean, description.trim(), protocol, builtIn = false)
    }
    fun endpoint(source: ContentSource, query: String, page: Int): String = ContentCodec.webUrl(source.url
        .replace("{searchTerms}", URLEncoder.encode(query, "UTF-8").replace("+", "%20"))
        .replace("{page}", page.toString()))
    fun json(source: ContentSource): JSONObject = JSONObject().put("id", source.id).put("name", source.name)
        .put("url", source.url).put("protocol", source.protocol.name).put("description", source.description).put("enabled", source.enabled).apply {
            if (source.protocol == ContentProtocol.BOOK_SOURCE_RULES) put("ruleJson", source.ruleJson)
        }
    fun parseImport(raw: String): List<ContentSource> = parse(raw, restoreStoredState = false)
    fun parseStored(raw: String): List<ContentSource> = parse(raw, restoreStoredState = true)

    private fun parse(raw: String, restoreStoredState: Boolean): List<ContentSource> {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_IMPORT_BYTES) { "来源配置最大支持 256 KiB" }
        val clean = raw.removePrefix("\uFEFF").trim()
        require(clean.isNotEmpty()) { "来源配置为空" }
        val list = try {
            if (clean.startsWith("[")) JSONArray(clean) else {
                val root = JSONObject(clean)
                if (root.has("sources")) {
                    require(!root.has("version") || root.opt("version") is Number && root.get("version").toString() == "1") { "不支持该来源配置版本" }
                    root.getJSONArray("sources")
                } else JSONArray().put(root)
            }
        } catch (failure: IllegalArgumentException) { throw failure }
        catch (_: Exception) { error("不是有效的 JSON 来源配置；请查看导入格式说明") }
        require(list.length() in 1..MAX_SOURCES) { "每次导入 1–50 个来源" }
        val result = (0 until list.length()).map { index ->
            try {
                val item = list.getJSONObject(index)
                val protocol = runCatching { ContentProtocol.valueOf(item.getString("protocol").uppercase()) }.getOrNull()
                    ?: error("protocol 无效；支持 MACCMS / OPDS / JSON_BOOKS / AUDIO_RSS / BOOK_SOURCE_RULES")
                if (protocol == ContentProtocol.BOOK_SOURCE_RULES) {
                    val normalized = item.optString("ruleJson").takeIf { it.isNotBlank() }
                        ?: error("声明式书源缺少规范化规则")
                    val imported = BookSourceRules.parseImport(normalized).single()
                    val rules = imported.rules ?: error(imported.source.supportReason.ifBlank { "书源规则不兼容" })
                    require(item.optString("id") == imported.source.id && item.optString("name") == imported.source.name &&
                        item.optString("url") == imported.source.url && item.optString("description") == imported.source.description) {
                        "声明式书源的外层元数据与规范化规则不一致"
                    }
                    imported.source.copy(enabled = restoreStoredState && item.optBoolean("enabled", false), ruleJson = imported.normalizedJson)
                } else {
                    custom(item.getString("name"), item.getString("url"), protocol, item.optString("description").takeUnless { item.isNull("description") }.orEmpty(),
                        item.optString("id").takeUnless { item.isNull("id") }.orEmpty().ifBlank { "user-${UUID.randomUUID()}" }).copy(enabled = item.optBoolean("enabled", true))
                }
            } catch (failure: Exception) { throw IllegalArgumentException("第 ${index + 1} 个来源：${failure.message ?: "缺少 name、url 或 protocol"}", failure) }
        }
        require(result.distinctBy { it.id }.size == result.size) { "导入配置中有重复 ID" }
        require(result.distinctBy(::identity).size == result.size) { "导入配置中有重复协议和地址" }
        return result
    }
    fun identity(source: ContentSource): String {
        val base = "${source.protocol}:${source.url.trimEnd('/')}"
        if (source.protocol != ContentProtocol.BOOK_SOURCE_RULES || source.ruleJson.isBlank()) return base
        val search = runCatching { BookSourceRules.parseStored(source.ruleJson).searchUrl }.getOrDefault("")
        return "$base\n$search"
    }
    private fun exportJson(sources: List<ContentSource>): String = JSONObject().put("version", 1).put("sources", JSONArray().apply {
        sources.filterNot { it.builtIn }.forEach { put(json(it)) }
    }).toString(2)
    fun export(sources: List<ContentSource>): String {
        require(sources.any { !it.builtIn }) { "没有可导出的自定义来源" }
        validateCollection(sources)
        return exportJson(sources)
    }
    fun validateCollection(sources: List<ContentSource>) {
        require(sources.count { !it.builtIn } <= MAX_SOURCES) { "自定义来源最多保留 50 个" }
        require(sources.distinctBy { it.id }.size == sources.size) { "来源 ID 重复" }
        require(sources.distinctBy(::identity).size == sources.size) { "来源协议和地址重复" }
        sources.filterNot { it.builtIn }.forEach { source ->
            if (source.protocol == ContentProtocol.BOOK_SOURCE_RULES) {
                require(isCustomId(source.id) && source.ruleJson.isNotBlank()) { "声明式书源配置无效" }
                val rules = BookSourceRules.parseStored(source.ruleJson)
                require(rules.sourceId == source.id && rules.baseUrl == source.url) { "声明式书源 ID 或地址不一致" }
                require(source.canEnable) { "不兼容书源不能保存为启用状态" }
            } else custom(source.name, source.url, source.protocol, source.description, source.id)
            require(!source.enabled || source.canEnable) { "不兼容来源不能启用" }
        }
        ContentKind.entries.forEach { kind -> require(sources.count { it.kind == kind && it.enabled } <= MAX_ENABLED) { "${kind.label}最多同时启用 $MAX_ENABLED 个，请先禁用部分来源" } }
        // Bound the accumulated, escaped export, not only each import. A successful write must be readable again.
        require(exportJson(sources).toByteArray(Charsets.UTF_8).size <= MAX_IMPORT_BYTES) { "全部自定义配置导出后超过 256 KiB，请缩短地址/说明或移除部分来源；本次未保存" }
    }
}

/** Separate private preferences; the existing content-library.db and imported media are never migrated or removed. */
internal class ContentSourceStore private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("content-sources-v1", Context.MODE_PRIVATE)
    @Synchronized fun all(): List<ContentSource> {
        val disabled = preferences.getStringSet("disabled", emptySet()).orEmpty()
        val custom = preferences.getString("custom", null)?.takeUnless { it.trim() == "[]" }?.let { raw ->
            // A corrupt config must not silently disappear and then be overwritten by a later edit.
            ContentSourceCodec.parseStored(raw)
        }.orEmpty()
        return ContentProviders.builtInSources.map { it.copy(enabled = it.id !in disabled && it.enabled) } + custom
    }
    fun sources(kind: ContentKind, enabledOnly: Boolean = false) = all().filter { it.kind == kind && (!enabledOnly || it.enabled) }
    fun requireSource(id: String, kind: ContentKind): ContentSource = all().firstOrNull { it.id == id && it.kind == kind }
        ?: error("来源已被删除，请重新添加原配置；书架与收藏记录仍保留")
    @Synchronized fun setEnabled(id: String, enabled: Boolean) {
        val current = all()
        require(current.any { it.id == id }) { "来源不存在" }
        persist(current.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }
    @Synchronized fun add(source: ContentSource) {
        require(!source.builtIn) { "只能添加自定义来源" }
        val current = all()
        require(current.none { it.id == source.id || ContentSourceCodec.identity(it) == ContentSourceCodec.identity(source) }) { "该协议和地址已存在，请启用已有来源" }
        persist(current + source)
    }
    @Synchronized fun update(source: ContentSource) {
        require(!source.builtIn) { "只能编辑自定义来源" }
        val current = all()
        require(current.any { it.id == source.id && !it.builtIn && it.kind == source.kind }) { "只能编辑同一类别的自定义来源" }
        require(current.none { it.id != source.id && ContentSourceCodec.identity(it) == ContentSourceCodec.identity(source) }) { "该协议和地址已存在" }
        persist(current.map { if (it.id == source.id) source else it })
    }
    @Synchronized fun import(raw: String): Int {
        val imported = ContentSourceCodec.parseImport(raw)
        val current = all()
        val additions = imported.filter { source ->
            val byId = current.firstOrNull { it.id == source.id }
            val byAddress = current.firstOrNull { ContentSourceCodec.identity(it) == ContentSourceCodec.identity(source) }
            if (byId == null && byAddress == null) true else {
                require(byId != null && byAddress?.id == byId.id && byId.name == source.name && byId.url == source.url &&
                    byId.protocol == source.protocol && byId.description == source.description && byId.ruleJson == source.ruleJson) {
                    "「${source.name}」与已有来源 ID 或地址冲突；本次未导入任何来源"
                }
                false
            }
        }
        persist(current + additions)
        return additions.size
    }
    @Synchronized fun remove(id: String) {
        val current = all()
        require(current.any { it.id == id && !it.builtIn }) { "内置来源只能禁用" }
        persist(current.filterNot { it.id == id })
    }
    fun export(): String = ContentSourceCodec.export(all())
    suspend fun importFile(context: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "请通过系统文件选择器导入 JSON" }
        val raw = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= ContentSourceCodec.MAX_IMPORT_BYTES) { "来源配置最大支持 256 KiB" }
                output.write(buffer, 0, count)
            }
            output.toString("UTF-8")
        } ?: error("无法读取来源配置")
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        import(raw)
    }
    private fun persist(sources: List<ContentSource>) {
        ContentSourceCodec.validateCollection(sources)
        val custom = JSONArray().apply { sources.filterNot { it.builtIn }.forEach { put(ContentSourceCodec.json(it)) } }
        check(preferences.edit().putString("custom", custom.toString())
            .putStringSet("disabled", sources.filter { it.builtIn && !it.enabled }.map { it.id }.toSet()).commit()) { "来源配置未能写入磁盘，请重试；暂勿退出应用" }
    }
    companion object {
        @Volatile private var instance: ContentSourceStore? = null
        fun get(context: Context): ContentSourceStore = instance ?: synchronized(this) {
            instance ?: ContentSourceStore(context.applicationContext).also { instance = it }
        }
    }
}
