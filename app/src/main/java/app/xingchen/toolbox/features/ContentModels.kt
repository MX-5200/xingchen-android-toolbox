package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

internal data class ContentPage<T>(val items: List<T>, val page: Int, val hasNext: Boolean)
internal enum class ContentKind(val label: String) { BOOK("书源"), VIDEO("片源"), MUSIC("音源") }
internal enum class ContentProtocol(val label: String, val kind: ContentKind) {
    QQ("QQ 公开章节", ContentKind.BOOK), GUTENBERG("古腾堡", ContentKind.BOOK),
    WIKISOURCE("维基文库", ContentKind.BOOK), OPDS("OPDS · TXT", ContentKind.BOOK),
    JSON_BOOKS("JSON · TXT 书目", ContentKind.BOOK), MACCMS("MacCMS JSON", ContentKind.VIDEO),
    BLENDER("Blender 开放电影", ContentKind.VIDEO), NETEASE("网易", ContentKind.MUSIC),
    KUWO("酷我", ContentKind.MUSIC), AUDIO_RSS("音频 RSS / Atom", ContentKind.MUSIC),
    SOUNDHELIX("SoundHelix 示例音乐", ContentKind.MUSIC),
    ITUNES_PREVIEW("iTunes 公开试听", ContentKind.MUSIC),
    GUWEN_INDEX("古文岛公开古籍索引", ContentKind.BOOK),
    BOOK_SOURCE_RULES("公开 HTML / JSON 书源规则", ContentKind.BOOK)
}
internal enum class ContentSourceSupport(val label: String) {
    SUPPORTED("已适配"), NEEDS_SCRIPT("需要脚本"), NEEDS_LOGIN("需要登录"),
    PRIVATE_CONFIGURATION("含私有配置"), UNSUPPORTED_RULES("规则不兼容"), INCOMPLETE("规则不完整")
}
internal data class ContentSource(
    val id: String, val name: String, val url: String, val description: String = "",
    val protocol: ContentProtocol = ContentProtocol.MACCMS, val enabled: Boolean = true, val builtIn: Boolean = true,
    val support: ContentSourceSupport = ContentSourceSupport.SUPPORTED, val supportReason: String = "",
    val defaultEnabled: Boolean = enabled, val ruleJson: String = ""
) {
    val kind: ContentKind get() = protocol.kind
    val canEnable: Boolean get() = support == ContentSourceSupport.SUPPORTED
}
internal data class ContentSourceStatus(val source: String, val name: String, val count: Int = 0, val error: String = "")
internal data class ContentSearchResult<T>(val page: ContentPage<T>, val statuses: List<ContentSourceStatus>)
internal data class ContentBook(
    val source: String, val id: String, val title: String, val author: String = "",
    val cover: String = "", val description: String = "", val textUrl: String = ""
) {
    val key: String get() = "$source:$id"
}
internal data class ContentChapter(val id: String, val title: String, val url: String = "", val body: String = "", val locked: Boolean = false)
internal data class ContentNovel(val book: ContentBook, val chapters: List<ContentChapter>)
internal data class ContentBookProgress(val book: ContentBook, val starred: Boolean, val chapter: String, val paragraph: Int, val offset: Int)
internal data class ContentEpisode(val title: String, val url: String)
internal data class ContentVideoLine(val name: String, val episodes: List<ContentEpisode>)
internal data class ContentVideo(
    val source: String, val id: String, val title: String, val cover: String = "", val year: String = "",
    val area: String = "", val category: String = "", val remarks: String = "", val actor: String = "",
    val description: String = "", val lines: List<ContentVideoLine> = emptyList()
)
internal data class ContentSong(
    val source: String, val id: String, val title: String, val artist: String = "", val album: String = "",
    val cover: String = "", val durationMs: Long = 0L, val uri: String = ""
) {
    val key: String get() = "$source:$id"
}

/** Pure parsers shared by network adapters and regression fixtures. No private app code is used. */
internal object ContentCodec {
    const val MAX_TEXT_BYTES = 16 * 1024 * 1024
    private val chapterHeading = Regex("(?im)^[\\t \\u3000]*(?:第[零〇一二三四五六七八九十百千万兩两壹贰叁肆伍陆柒捌玖拾佰仟0-9]{1,12}[章回节卷集部篇].{0,70}|chapter[ \\t]+(?:[0-9ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten)(?:[^\\n]{0,70}))[\\t \\u3000]*$")

    private val chineseNumberPrefix = Regex("^第([零〇一二三四五六七八九十百千万兩两壹贰叁肆伍陆柒捌玖拾佰仟0-9]{1,12})([章回节卷集部篇])")
    private val englishNumberPrefix = Regex("(?i)^chapter[\\t ]+([0-9ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten)(?=\\s|[:：.\\-]|$)")
    private val numberValues = mapOf('零' to 0, '〇' to 0, '一' to 1, '壹' to 1, '二' to 2, '两' to 2, '兩' to 2, '贰' to 2,
        '三' to 3, '叁' to 3, '四' to 4, '肆' to 4, '五' to 5, '伍' to 5, '六' to 6, '陆' to 6, '七' to 7, '柒' to 7,
        '八' to 8, '捌' to 8, '九' to 9, '玖' to 9, '十' to 10, '拾' to 10, '百' to 100, '佰' to 100, '千' to 1000, '仟' to 1000, '万' to 10000)

    /** Repeated references to the current chapter number belong to its body, not a new chapter. */
    private fun headingIdentity(heading: String): String? {
        val trimmed = heading.trim()
        val match = chineseNumberPrefix.find(trimmed)
            ?: return englishNumberPrefix.find(trimmed)?.let { "chapter:${it.groupValues[1].lowercase()}" }
        val digits = match.groupValues[1].map { numberValues[it] ?: it.digitToInt() }
        val number = if (digits.all { it < 10 }) digits.joinToString("").toLongOrNull() else {
            var total = 0L; var section = 0L; var current = 0L
            digits.forEach { value ->
                when {
                    value < 10 -> current = value.toLong()
                    value < 10000 -> { section += current.coerceAtLeast(1) * value; current = 0L }
                    else -> { total += (section + current).coerceAtLeast(1) * value; section = 0L; current = 0L }
                }
            }
            total + section + current
        }
        return "${match.groupValues[2]}:${number ?: match.groupValues[1]}"
    }
    private fun headingStructureScore(heading: String): Int {
        val trimmed = heading.trim()
        val prefix = chineseNumberPrefix.find(trimmed) ?: return 0
        val next = trimmed.getOrNull(prefix.range.last + 1)
        return if (next == null || next.isWhitespace() || next in ":：、.．") 2 else 1
    }

    fun webUrl(value: String): String {
        val clean = value.trim()
        require(clean.length in 8..8192 && clean.none { it <= ' ' || it == '\u007f' }) { "来源返回了无效地址" }
        val uri = URI(clean)
        require(uri.scheme?.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null) { "仅支持 HTTP 或 HTTPS 地址" }
        return uri.toASCIIString()
    }

    fun optionalWebUrl(value: String): String = runCatching { webUrl(value) }.getOrDefault("")
    fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    fun plain(value: String): String = Jsoup.parseBodyFragment(value).text().trim()
    private fun String.short(limit: Int) = take(limit).trim()
    private fun JSONObject.text(key: String, limit: Int = 2000) = optString(key).takeUnless { it == "null" }.orEmpty().short(limit)

    fun bookJson(book: ContentBook): String = JSONObject().put("source", book.source).put("id", book.id).put("title", book.title)
        .put("author", book.author).put("cover", book.cover).put("description", book.description).put("textUrl", book.textUrl).toString()
    fun bookFromJson(raw: String): ContentBook {
        require(raw.length <= 32768) { "书籍记录过大" }
        val o = JSONObject(raw)
        return ContentBook(o.text("source", 64), o.text("id", 200), o.text("title", 240), o.text("author", 240),
            optionalWebUrl(o.text("cover", 8192)), o.text("description", 4000), optionalWebUrl(o.text("textUrl", 8192))).also {
            require((it.source in setOf("qq", "gutenberg", "wikisource", "wikisource-en", "guwendao", "local") || ContentSourceCodec.isCustomId(it.source)) && it.id.isNotBlank() && it.title.isNotBlank()) { "书籍记录无效" }
        }
    }
    fun songJson(song: ContentSong): String = JSONObject().put("source", song.source).put("id", song.id).put("title", song.title)
        .put("artist", song.artist).put("album", song.album).put("cover", song.cover).put("duration", song.durationMs).put("uri", song.uri).toString()
    fun songFromJson(raw: String): ContentSong {
        require(raw.length <= 20000) { "音乐记录过大" }
        val o = JSONObject(raw)
        return ContentSong(o.text("source", 64), o.text("id", 240), o.text("title", 240), o.text("artist", 240), o.text("album", 240),
            optionalWebUrl(o.text("cover", 8192)), o.optLong("duration").coerceAtLeast(0), o.text("uri", 8192)).also {
            require((it.source in setOf("netease", "kuwo", "soundhelix", "nasa", "itunes-preview", "local") || ContentSourceCodec.isCustomId(it.source)) && it.id.isNotBlank() && it.title.isNotBlank()) { "音乐记录无效" }
            if (it.source != "local" && it.uri.isNotBlank()) webUrl(it.uri)
            require(it.source != "local" || URI(it.uri).scheme == "content") { "本地音乐授权地址无效" }
        }
    }

    fun decodeText(bytes: ByteArray): String {
        require(bytes.size <= MAX_TEXT_BYTES) { "TXT 最大支持 16 MiB" }
        require(bytes.isNotEmpty()) { "TXT 文件为空" }
        return when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> String(bytes, Charsets.UTF_16LE).removePrefix("\uFEFF")
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> String(bytes, Charsets.UTF_16BE).removePrefix("\uFEFF")
            else -> runCatching {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
            }.getOrElse { String(bytes, charset("GB18030")) }
        }.also { require(!it.contains('\u0000')) { "文件不是可读 TXT，请检查格式" } }
    }

    fun splitText(text: String): List<ContentChapter> {
        require(text.toByteArray().size <= MAX_TEXT_BYTES) { "正文超过 16 MiB" }
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        require(normalized.isNotBlank()) { "正文为空" }
        val candidates = chapterHeading.findAll(normalized).take(40001).toList()
        require(candidates.size <= 40000) { "章节候选数过多" }
        val headings = mutableListOf<MatchResult>()
        candidates.forEach { candidate ->
            val previous = headings.lastOrNull()
            val identity = headingIdentity(candidate.value)
            if (identity != null && previous != null && identity == headingIdentity(previous.value)) {
                // A later explicit title beats an earlier short body reference with the same number.
                // Skipped matches remain in the surrounding substring, so their text is never lost.
                if (headingStructureScore(candidate.value) > headingStructureScore(previous.value)) headings[headings.lastIndex] = candidate
            } else headings += candidate
        }
        require(headings.size <= 20000) { "章节数过多" }
        if (headings.isEmpty()) return normalized.chunked(8000).mapIndexed { index, body -> ContentChapter(index.toString(), "第 ${index + 1} 节", body = body) }
        val result = mutableListOf<ContentChapter>()
        if (headings.first().range.first > 0) {
            val preface = normalized.substring(0, headings.first().range.first).trim()
            if (preface.isNotBlank()) result += ContentChapter("preface", "前言", body = preface)
        }
        headings.forEachIndexed { index, match ->
            val end = headings.getOrNull(index + 1)?.range?.first ?: normalized.length
            result += ContentChapter("chapter-$index", match.value.trim(), body = normalized.substring(match.range.last + 1, end).trim())
        }
        return result
    }

    fun paragraphs(body: String): List<String> = body.replace("\r\n", "\n").split(Regex("\\n[\\t \\u3000]*\\n|\\n"))
        .map(String::trim).filter(String::isNotBlank).flatMap { it.chunked(2000) }

    fun parseQqSearch(html: String): List<ContentBook> {
        val doc = Jsoup.parse(html, "https://book.qq.com/")
        return doc.select("a[href*=/book-detail/]").mapNotNull { anchor ->
            val id = Regex("/book-detail/(\\d+)").find(anchor.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val title = (anchor.selectFirst("h3,h4,.book-title,.book-name")?.text()
                ?: anchor.attr("title").ifBlank { anchor.selectFirst("img[alt]")?.attr("alt").orEmpty() }).short(240)
            if (title.isBlank()) return@mapNotNull null
            val cover = anchor.selectFirst("img")?.let { optionalWebUrl(it.absUrl("src")) }.orEmpty()
                .ifBlank { "https://wfqqreader-1252317822.image.myqcloud.com/cover/${id.takeLast(3).toInt()}/$id/t5_$id.jpg" }
            val author = anchor.selectFirst("a[href*=/book-writer/]")?.text().orEmpty().short(240)
            ContentBook("qq", id, title, author, cover, anchor.selectFirst("p,.intro,.book-intro")?.text().orEmpty().short(1400))
        }.distinctBy { it.key }.take(60)
    }

    fun parseQqCatalog(html: String, bookId: String): List<ContentChapter> {
        val doc = Jsoup.parse(html, "https://book.qq.com/")
        val pattern = Regex("/book-read/${Regex.escape(bookId)}/(\\d+)")
        return doc.select(".book-dir a[href*=/book-read/]").mapNotNull { a ->
            val id = pattern.find(a.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val title = (a.selectFirst(".name")?.text() ?: a.attr("title").ifBlank { a.text() }).trim()
            if (title.isBlank() || title in setOf("开始阅读", "下一章", "上一章")) return@mapNotNull null
            ContentChapter(id, title.take(240), "https://book.qq.com/book-read/$bookId/$id", locked = a.parent()?.selectFirst(".lock") != null)
        }.distinctBy { it.id }.sortedBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }.take(20000)
    }

    fun parseQqChapter(html: String): String {
        val doc = Jsoup.parse(html)
        val root = doc.selectFirst("#article,.reader-content,.read-content,.chapter-content,.content-detail,.read-content-text,[class*=readerContent]")
            ?: error("来源没有返回公开正文，章节可能需要登录或订阅")
        val candidates = root.select("p").map(Element::text).map(String::trim).filter(String::isNotBlank)
        val blocked = doc.text().contains("本章为付费章节") || doc.text().contains("订阅本章") || doc.text().contains("付费后继续阅读")
        val text = candidates.filterNot { it.contains("为你推荐") || it.startsWith("Copyright") || it.startsWith("网站合作") }.joinToString("\n\n")
        if (text.length < 80 || (blocked && text.length < 500)) error("本章需要平台授权，或来源未返回公开正文")
        require(text.length <= 2_000_000) { "章节正文过大" }
        return text
    }

    fun parseGutenbergSearch(html: String): List<ContentBook> {
        val doc = Jsoup.parse(html, "https://www.gutenberg.org/")
        return doc.select("li.booklink").mapNotNull { item ->
            val a = item.selectFirst("a.link") ?: return@mapNotNull null
            val id = Regex("^/ebooks/(\\d+)$").find(a.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val title = item.selectFirst(".title")?.text().orEmpty().short(240)
            if (title.isBlank()) return@mapNotNull null
            ContentBook("gutenberg", id, title, item.selectFirst(".subtitle")?.text().orEmpty().short(240),
                "https://www.gutenberg.org/cache/epub/$id/pg$id.cover.medium.jpg")
        }.distinctBy { it.key }
    }

    fun parseVod(raw: String, source: String, page: Int): ContentPage<ContentVideo> {
        require(raw.length <= 12_000_000) { "片源返回过大" }
        val root = JSONObject(raw)
        require(root.optInt("code", 1) == 1) { root.text("msg", 200).ifBlank { "片源拒绝了请求" } }
        val list = root.optJSONArray("list") ?: error("片源未返回影片列表")
        val items = (0 until list.length().coerceAtMost(200)).mapNotNull { index ->
            val o = list.optJSONObject(index) ?: return@mapNotNull null
            val id = o.text("vod_id", 80); val title = plain(o.text("vod_name", 600)).short(240)
            if (id.isBlank() || title.isBlank()) return@mapNotNull null
            val category = o.text("type_name", 80)
            if (Regex("伦理|情色|福利|成人|三级").containsMatchIn(category)) return@mapNotNull null
            ContentVideo(source, id, title, optionalWebUrl(o.text("vod_pic", 8192)), o.text("vod_year", 40), o.text("vod_area", 80),
                category, o.text("vod_remarks", 200), o.text("vod_actor", 1000), plain(o.text("vod_content", 16000)).short(8000),
                parseVideoLines(o.text("vod_play_from", 16000), o.text("vod_play_url", 2_000_000)))
        }.distinctBy { it.id }
        return ContentPage(items, page, root.optInt("pagecount", page) > page)
    }

    fun parseVideoLines(names: String, urls: String): List<ContentVideoLine> {
        val nameList = names.split("$$$")
        return urls.split("$$$").take(30).mapIndexedNotNull { line, values ->
            val episodes = values.split('#').take(10000).mapIndexedNotNull { index, value ->
                val marker = value.indexOf('$')
                val title = if (marker >= 0) plain(value.substring(0, marker)).ifBlank { "第 ${index + 1} 集" } else "第 ${index + 1} 集"
                val url = optionalWebUrl(if (marker >= 0) value.substring(marker + 1) else value)
                if (url.isBlank() || !isDirectMedia(url)) null else ContentEpisode(title.take(200), url)
            }.distinctBy { it.url }
            if (episodes.isEmpty()) null else ContentVideoLine(nameList.getOrNull(line)?.takeIf { it.isNotBlank() }?.take(100) ?: "线路 ${line + 1}", episodes)
        }
    }

    fun isDirectMedia(url: String): Boolean = runCatching {
        Regex("\\.(m3u8|mp4|mkv|webm|mpd|mov|m4v|ts)$", RegexOption.IGNORE_CASE).containsMatchIn(URI(url).path.orEmpty())
    }.getOrDefault(false)

    fun parseNetease(raw: String, page: Int): ContentPage<ContentSong> {
        val root = JSONObject(raw)
        require(root.optInt("code") == 200) { "网易搜索暂不可用（${root.optInt("code")}）" }
        val result = root.optJSONObject("result") ?: return ContentPage(emptyList(), page, false)
        val list = result.optJSONArray("songs") ?: JSONArray()
        val songs = (0 until list.length().coerceAtMost(100)).mapNotNull { index ->
            val o = list.optJSONObject(index) ?: return@mapNotNull null
            val id = o.text("id", 80); val title = o.text("name", 240)
            if (id.isBlank() || title.isBlank()) return@mapNotNull null
            val artists = o.optJSONArray("artists") ?: o.optJSONArray("ar") ?: JSONArray()
            val album = o.optJSONObject("album") ?: o.optJSONObject("al") ?: JSONObject()
            ContentSong("netease", id, title, (0 until artists.length()).mapNotNull { artists.optJSONObject(it)?.optString("name") }.joinToString(" / ").take(240),
                album.text("name", 240), optionalWebUrl(album.text("picUrl", 8192)), o.optLong("duration", o.optLong("dt")).coerceAtLeast(0))
        }.distinctBy { it.key }
        return ContentPage(songs, page, result.optInt("songCount") > page * 20)
    }

    fun neteaseStream(raw: String): String {
        val root = JSONObject(raw)
        val first = root.optJSONArray("data")?.optJSONObject(0) ?: error("歌曲服务没有返回音频")
        val url = first.optString("url").takeUnless { it == "null" }.orEmpty()
        require(first.optInt("code") == 200 && url.isNotBlank()) { "歌曲暂不支持公开播放，可能受版权、账号或地区限制" }
        return webUrl(if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url)
    }
}
