package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.net.URI

/** Strictly data parsers: acquisition TXT only for books; audio enclosures only for feeds. */
internal object ContentFeedCodec {
    const val MAX_ITEMS = 500
    private fun xml(raw: String, base: String): Document {
        require(raw.length <= 4 * 1024 * 1024) { "订阅内容超过 4 MiB" }
        require(!Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE).containsMatchIn(raw)) { "不支持含 DTD 或外部实体的订阅" }
        return Jsoup.parse(raw, base, Parser.xmlParser())
    }
    private fun Element.localChildren(name: String): List<Element> = children().filter { it.tagName().substringAfter(':') == name }
    private fun Element.value(name: String) = localChildren(name).firstOrNull()?.text().orEmpty().take(4000)
    private fun JSONObject.value(name: String): String = when (val value = opt(name)) {
        is String -> value
        is Number -> value.toString()
        else -> ""
    }
    private fun resolve(base: String, value: String): String = if (value.isBlank() || value == "null") "" else runCatching { ContentCodec.webUrl(URI(base).resolve(value.trim()).toString()) }.getOrDefault("")
    private fun resolve(base: String, element: Element, value: String): String {
        var inherited = base
        for (ancestor in element.parents().reversed() + listOf(element)) {
            val declared = ancestor.attr("xml:base")
            if (declared.isNotBlank()) inherited = runCatching { URI(inherited).resolve(declared.trim()).toString() }.getOrElse { return "" }
        }
        return resolve(inherited, value)
    }
    private fun filtered(value: String, query: String): Boolean = query.isBlank() || query.trim().split(Regex("\\s+")).all { value.contains(it, true) }
    private fun <T> page(items: List<T>, number: Int): ContentPage<T> {
        require(number in 1..1000) { "页码超出范围" }
        val start = ((number - 1).toLong() * 20).coerceAtMost(items.size.toLong()).toInt()
        return ContentPage(items.drop(start).take(20), number, start + 20 < items.size)
    }
    fun opds(raw: String, source: ContentSource, base: String, query: String, number: Int): ContentPage<ContentBook> {
        val feed = xml(raw, base).localChildren("feed").firstOrNull()
        require(feed != null) { "OPDS 需要 Atom acquisition feed，不能填写普通网页" }
        val entries = feed.localChildren("entry")
        val books = entries.take(MAX_ITEMS).mapNotNull { entry ->
            val links = entry.localChildren("link")
            val url = links.asSequence().filter { link ->
                link.attr("rel").split(Regex("\\s+")).any { it in setOf("http://opds-spec.org/acquisition", "http://opds-spec.org/acquisition/open-access") } &&
                    link.attr("type").substringBefore(';').trim().equals("text/plain", true)
            }.map { resolve(base, it, it.attr("href")) }.firstOrNull { it.isNotBlank() }.orEmpty()
            val title = entry.value("title").take(240)
            if (url.isBlank() || title.isBlank()) return@mapNotNull null
            val author = entry.localChildren("author").joinToString(" / ") { it.value("name") }.take(240)
            val id = ContentCodec.digest(entry.value("id").ifBlank { url })
            val cover = links.firstOrNull { it.attr("rel").contains("/image") }?.let { resolve(base, it, it.attr("href")) }.orEmpty()
            ContentBook(source.id, id, title, author, cover, ContentCodec.plain(entry.value("summary").ifBlank { entry.value("content") }).take(4000), url)
        }.distinctBy { it.key }.also { parsed ->
            if (entries.isNotEmpty() && parsed.isEmpty()) error("目录没有可直接阅读的 text/plain 获取链接；当前不支持 EPUB、PDF 或导航目录")
        }.filter { filtered("${it.title} ${it.author} ${it.description}", query) }
        return if (source.url.contains("{page}")) ContentPage(books, number,
            feed.localChildren("link").any { "next" in it.attr("rel").split(Regex("\\s+")) }) else page(books, number)
    }
    fun jsonBooks(raw: String, source: ContentSource, base: String, query: String, number: Int): ContentPage<ContentBook> {
        require(raw.length <= 4 * 1024 * 1024) { "书目超过 4 MiB" }
        val root = if (raw.trimStart().startsWith("[")) null else JSONObject(raw)
        val entries = root?.optJSONArray("books") ?: if (root == null) JSONArray(raw) else error("JSON 书目需要 books 数组")
        val books = (0 until entries.length().coerceAtMost(MAX_ITEMS)).mapNotNull { index ->
            val item = entries.optJSONObject(index) ?: return@mapNotNull null
            val title = ContentCodec.plain(item.value("title")).take(240)
            val url = resolve(base, item.value("textUrl"))
            if (title.isBlank() || url.isBlank()) return@mapNotNull null
            ContentBook(source.id, ContentCodec.digest(item.value("id").ifBlank { url }), title,
                ContentCodec.plain(item.value("author")).take(240), resolve(base, item.value("cover")),
                ContentCodec.plain(item.value("description")).take(4000), url)
        }.distinctBy { it.key }.also { parsed ->
            if (entries.length() > 0 && parsed.isEmpty()) error("目录没有可解析的 TXT 获取链接，请检查来源格式")
        }.filter { filtered("${it.title} ${it.author} ${it.description}", query) }
        return if (source.url.contains("{page}")) ContentPage(books, number, root?.optBoolean("hasNext", false) == true) else page(books, number)
    }
    fun audioFeed(raw: String, source: ContentSource, base: String, query: String, number: Int, allItems: Boolean = false): ContentPage<ContentSong> {
        val doc = xml(raw, base)
        val channel = doc.localChildren("rss").firstOrNull()?.localChildren("channel")?.firstOrNull() ?: doc.localChildren("feed").firstOrNull()
        require(channel != null) { "请输入 RSS 2.0 或 Atom 音频订阅地址，不能填写普通网页" }
        val entries = channel.localChildren("item").ifEmpty { channel.localChildren("entry") }
        val channelTitle = channel.value("title").take(240)
        val songs = entries.take(MAX_ITEMS).mapNotNull { entry ->
            val url = entry.children().asSequence().filter { node ->
                val type = node.attr("type").substringBefore(';').trim()
                (node.tagName().substringAfter(':') == "enclosure" || (node.tagName().substringAfter(':') == "link" && "enclosure" in node.attr("rel").split(Regex("\\s+")))) &&
                    (type.startsWith("audio/", true) || type.equals("application/ogg", true) ||
                        (type.isBlank() && Regex("(?i)\\.(mp3|m4a|aac|ogg|opus|wav|flac)(?:\\?|$)").containsMatchIn(node.attr("url").ifBlank { node.attr("href") })))
            }.map { resolve(base, it, it.attr("url").ifBlank { it.attr("href") }) }.firstOrNull { it.isNotBlank() }.orEmpty()
            val title = ContentCodec.plain(entry.value("title")).take(240)
            if (url.isBlank() || title.isBlank()) return@mapNotNull null
            val id = ContentCodec.digest(entry.value("guid").ifBlank { entry.value("id") }.ifBlank { url })
            val author = entry.value("author").ifBlank { entry.value("creator") }.ifBlank { channel.value("author") }.take(240)
            val image = entry.localChildren("image").firstOrNull()?.attr("href").orEmpty()
            ContentSong(source.id, id, title, author, channelTitle, resolve(base, image), duration(entry.value("duration")), url)
        }.distinctBy { it.key }.also { parsed ->
            if (entries.isNotEmpty() && parsed.isEmpty()) error("订阅没有可播放的 audio/* enclosure；不支持网页播放器或付费解锁")
        }.filter { filtered("${it.title} ${it.artist} ${it.album}", query) }
        return if (allItems) ContentPage(songs, number, false) else page(songs, number)
    }
    private fun duration(value: String): Long {
        val parts = value.trim().split(':')
        if (parts.size !in 1..3 || parts.any { it.toLongOrNull() == null }) return 0L
        return parts.fold(0L) { total, part -> (total * 60 + part.toLong().coerceIn(0, 86400)).coerceAtMost(604800) } * 1000
    }
    fun wikiSearch(raw: String, source: String, number: Int): ContentPage<ContentBook> {
        val root = JSONObject(raw)
        require(!root.has("error")) { root.optJSONObject("error")?.optString("info") ?: "维基文库拒绝请求" }
        val query = root.optJSONObject("query") ?: error("文库没有返回搜索结果")
        val entries = query.optJSONArray("search") ?: JSONArray()
        val books = (0 until entries.length().coerceAtMost(50)).mapNotNull { index ->
            val item = entries.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optLong("pageid").takeIf { it > 0 } ?: return@mapNotNull null
            val title = item.value("title").trim().take(240).takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ContentBook(source, id.toString(), title, "维基文库贡献者", description = ContentCodec.plain(item.value("snippet")).take(2000))
        }.distinctBy { it.key }
        return ContentPage(books, number, root.optJSONObject("continue")?.has("sroffset") == true)
    }
    fun wikiText(raw: String): String {
        require(raw.length <= ContentCodec.MAX_TEXT_BYTES) { "文库正文过大" }
        val root = JSONObject(raw)
        require(!root.has("error")) { "维基文库页面已删除或当前无法访问" }
        val parsed = root.optJSONObject("parse") ?: error("文库没有返回正文")
        val body = (parsed.opt("text") as? String)?.takeIf { it.isNotBlank() } ?: error("文库没有返回公开正文")
        val doc = Jsoup.parse(body)
        doc.select(".mw-editsection,.noprint,.navbox,.catlinks,.ws-noexport,script,style").remove()
        val content = doc.selectFirst(".mw-parser-output") ?: doc.body()
        content.select("br").after("\n")
        content.select("p,div.poem,li,blockquote,h1,h2,h3,h4").append("\n\n")
        return content.wholeText().trim().also { require(it.length >= 20) { "该页面没有可读正文，请选择具体卷/回页面" } }
    }
}
