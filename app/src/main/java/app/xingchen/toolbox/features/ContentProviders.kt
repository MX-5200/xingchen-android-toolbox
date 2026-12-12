package app.xingchen.toolbox.features

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

/** Public upstream protocols, selected from the original toolbox's decoded host evidence. */
internal object ContentProviders {
    val novelSources = listOf(
        ContentSource("qq", "QQ 阅读", "https://book.qq.com", "现代中文小说 · 平台公开章节", ContentProtocol.QQ),
        ContentSource("gutenberg", "古腾堡书库", "https://www.gutenberg.org", "中文经典与世界文学 · 整本可缓存", ContentProtocol.GUTENBERG),
        ContentSource("wikisource", "中文维基文库", "https://zh.wikisource.org/w/api.php", "中文公开古籍 · 按页面全文搜索，选择具体卷/回阅读", ContentProtocol.WIKISOURCE),
        ContentSource("wikisource-en", "英文维基文库", "https://en.wikisource.org/w/api.php", "英文公开作品 · 搜索具体篇章阅读；非整书自动抓取", ContentProtocol.WIKISOURCE),
        ContentSource("guwendao", "古文岛古籍索引", GuwenContentCodec.BASE, "仅筛选公开古籍索引最多500条书名 · 非全站搜索；按目录阅读原文，不读取译注", ContentProtocol.GUWEN_INDEX)
    )
    val videoSources = listOf(
        ContentSource("360", "360 资源", "https://360zy.com/api.php/provide/vod/"),
        ContentSource("haohua", "豪华资源", "https://www.haohuazy.com/api.php/provide/vod/"),
        ContentSource("feifan", "非凡资源", "https://api.ffzyapi.com/api.php/provide/vod/", "MacCMS JSON · 公开直放线路，网络与版权限制由原站决定"),
        ContentSource("guangsu", "光速资源", "https://api.guangsuapi.com/api.php/provide/vod", "MacCMS JSON · 仅保留原站返回的直接媒体线路"),
        ContentSource("uku", "U酷资源", "https://api.ukuapi88.com/api.php/provide/vod", "MacCMS JSON · ukm3u8 直放线路；不解析网页播放器"),
        ContentSource("baofeng", "暴风资源", "https://bfzyapi.com/api.php/provide/vod", "MacCMS JSON · bfzym3u8 线路，站点搜索与详情协议已核对")
    )
    val musicSources = listOf(
        ContentSource("netease", "网易云音乐", "https://music.163.com", "公开音频 · 版权受限歌曲会给出原因", ContentProtocol.NETEASE),
        ContentSource("kuwo", "酷我音乐", "https://www.kuwo.cn", "原站公开搜索及音频地址", ContentProtocol.KUWO),
        ContentSource("itunes-preview", "iTunes 公开试听", "https://itunes.apple.com", "Apple 公开检索 · 仅原站提供的短试听，不是完整歌曲", ContentProtocol.ITUNES_PREVIEW),
        ContentSource("soundhelix", "SoundHelix 原创示例", "https://www.soundhelix.com/audio-examples", "开放音乐示例 · 输入 SoundHelix、Song 或 1 浏览已验证曲目", ContentProtocol.SOUNDHELIX),
        ContentSource("nasa", "NASA 休斯敦播客", "https://feeds.megaphone.fm/nationalaeronauticsandspaceadministration1776343825", "NASA 官方英文音频 RSS · 搜索订阅最近 500 条；不代表全站搜索", ContentProtocol.AUDIO_RSS)
    )
    val builtInSources: List<ContentSource> get() = novelSources + videoSources + musicSources
    fun sourceName(context: Context, id: String): String = builtInSources.firstOrNull { it.id == id }?.name
        ?: runCatching { ContentSourceStore.get(context).all().firstOrNull { it.id == id }?.name }.getOrNull() ?: "已删除来源"

    private fun ruleSet(source: ContentSource): BookSourceRuleSet {
        require(source.protocol == ContentProtocol.BOOK_SOURCE_RULES && source.canEnable && source.ruleJson.isNotBlank()) { source.supportReason.ifBlank { "书源规则不可用" } }
        return BookSourceRules.parseStored(source.ruleJson)
    }

    private fun ruleGuard(rules: BookSourceRuleSet): (String) -> Unit = { target ->
        BookSourceRules.resolve(rules.baseUrl, target)
    }

    private fun ruleText(response: ContentHttpResponse, rules: BookSourceRuleSet): String =
        String(response.bytes, java.nio.charset.Charset.forName(rules.charset))

    /** A failed upstream never cancels successful siblings. Overall fan-out is limited to 4 connections. */
    internal suspend fun <T> searchAcross(sources: List<ContentSource>, page: Int, fetch: suspend (ContentSource) -> ContentPage<T>): ContentSearchResult<T> = supervisorScope {
        require(sources.isNotEmpty()) { "没有选中的已启用来源，请打开来源管理启用或添加" }
        require(sources.size <= ContentSourceCodec.MAX_ENABLED) { "单次最多搜索 12 个来源" }
        val semaphore = Semaphore(4)
        val responses = sources.map { source -> async {
            try {
                val response = semaphore.withPermit { withTimeout(25000) { withContext(Dispatchers.IO) { fetch(source) } } }
                response to ContentSourceStatus(source.id, source.name, response.items.size)
            } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                currentCoroutineContext().ensureActive() // An ancestor deadline is cancellation, not an upstream failure.
                ContentPage<T>(emptyList(), page, false) to ContentSourceStatus(source.id, source.name, error = "请求超过 25 秒，可单独重试")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                ContentPage<T>(emptyList(), page, false) to ContentSourceStatus(source.id, source.name, error = failure.message?.take(240) ?: "请求失败")
            }
        } }.awaitAll()
        ContentSearchResult(ContentPage(responses.flatMap { it.first.items }, page, responses.any { it.first.hasNext }), responses.map { it.second })
    }
    private fun selected(context: Context, kind: ContentKind, id: String): List<ContentSource> = ContentSourceStore.get(context)
        .sources(kind, enabledOnly = true).filter { id == "all" || it.id == id }
    suspend fun searchBooks(context: Context, source: String, keyword: String, page: Int = 1): ContentSearchResult<ContentBook> {
        searchTerm(keyword); validatePage(page)
        return searchAcross(selected(context, ContentKind.BOOK, source), page) { bookPage(it, keyword, page) }
    }
    suspend fun videos(context: Context, source: String, keyword: String = "", page: Int = 1): ContentSearchResult<ContentVideo> {
        validatePage(page); if (keyword.isNotBlank()) searchTerm(keyword)
        return searchAcross(selected(context, ContentKind.VIDEO, source), page) { vodPage(it, keyword, page) }
    }
    suspend fun songs(context: Context, source: String, keyword: String, page: Int = 1): ContentSearchResult<ContentSong> {
        searchTerm(keyword); validatePage(page)
        return searchAcross(selected(context, ContentKind.MUSIC, source), page) { songPage(it, keyword, page) }
    }
    private suspend fun bookPage(source: ContentSource, keyword: String, page: Int): ContentPage<ContentBook> = when (source.protocol) {
        ContentProtocol.QQ, ContentProtocol.GUTENBERG -> searchBooks(source.id, keyword, page)
        ContentProtocol.GUWEN_INDEX -> GuwenContentCodec.index(ContentHttp.text("${source.url}/guwen/", maxBytes = 4 * 1024 * 1024), keyword, page)
        ContentProtocol.WIKISOURCE -> ContentFeedCodec.wikiSearch(ContentHttp.text("${source.url}?action=query&list=search&srnamespace=0&srsearch=${encode(keyword)}&srlimit=20&sroffset=${(page - 1) * 20}&format=json&formatversion=2"), source.id, page)
        ContentProtocol.OPDS, ContentProtocol.JSON_BOOKS -> {
            val response = ContentHttp.get(ContentSourceCodec.endpoint(source, keyword, page), maxBytes = 4 * 1024 * 1024)
            val filter = if (source.url.contains("{searchTerms}")) "" else keyword
            if (source.protocol == ContentProtocol.OPDS) ContentFeedCodec.opds(response.text(), source, response.url, filter, page)
            else ContentFeedCodec.jsonBooks(response.text(), source, response.url, filter, page)
        }
        ContentProtocol.BOOK_SOURCE_RULES -> {
            val rules = ruleSet(source)
            val endpoint = BookSourceRules.searchUrl(rules, keyword, page)
            val response = ContentHttp.get(endpoint, maxBytes = BookSourceRules.MAX_RESPONSE_BYTES, urlGuard = ruleGuard(rules))
            BookSourceRules.search(BookSourceRules.document(ruleText(response, rules), response.url), rules, page)
                .let { result -> result.copy(items = result.items.map { it.copy(cover = "") }) }
        }
        else -> error("来源协议与书籍不匹配")
    }
    internal fun vodUrl(source: ContentSource, query: String): String {
        val url = ContentSourceCodec.endpoint(source, "", 1)
        // Pasted endpoints often include a previous search. Replace only application-owned keys;
        // preserve other raw parameters exactly, including user-supplied access values.
        val parameters = java.net.URI(url).rawQuery.orEmpty().split('&').filter { parameter ->
            parameter.isNotEmpty() && java.net.URLDecoder.decode(parameter.substringBefore('='), "UTF-8").lowercase() !in setOf("ac", "pg", "wd", "ids")
        }
        return "${url.substringBefore('?')}?${(parameters + query).joinToString("&")}"
    }
    private suspend fun vodPage(source: ContentSource, keyword: String, page: Int): ContentPage<ContentVideo> {
        require(source.protocol == ContentProtocol.MACCMS) { "不支持此片源协议" }
        return ContentCodec.parseVod(ContentHttp.text(vodUrl(source, "ac=detail&pg=$page${if (keyword.isBlank()) "" else "&wd=${encode(keyword)}"}"), maxBytes = 12 * 1024 * 1024), source.id, page)
    }
    suspend fun video(context: Context, source: String, id: String): ContentVideo = withContext(Dispatchers.IO) {
        require(id.length in 1..80 && id.none { it < ' ' }) { "影片编号无效" }
        val provider = ContentSourceStore.get(context).requireSource(source, ContentKind.VIDEO)
        ContentCodec.parseVod(ContentHttp.text(vodUrl(provider, "ac=detail&ids=${encode(id)}"), maxBytes = 12 * 1024 * 1024), source, 1).items.firstOrNull { it.id == id }
            ?: error("片源未返回所选影片，请返回搜索并换源")
    }
    private suspend fun songPage(source: ContentSource, keyword: String, page: Int): ContentPage<ContentSong> = when (source.protocol) {
        ContentProtocol.NETEASE, ContentProtocol.KUWO -> songs(source.id, keyword, page)
        ContentProtocol.ITUNES_PREVIEW -> PublicContentCodec.itunesSongs(ContentHttp.text(
            "${source.url}/search?term=${encode(keyword)}&entity=song&media=music&limit=20&offset=${(page - 1) * 20}"
        ), page)
        ContentProtocol.SOUNDHELIX -> ContentPage(if (page == 1 && listOf("SoundHelix Song 1", "原创 示例").any { it.contains(keyword, true) })
            listOf(ContentSong(source.id, "1", "SoundHelix Song 1", "SoundHelix", "原创示例音乐", uri = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3")) else emptyList(), page, false)
        ContentProtocol.AUDIO_RSS -> {
            val response = ContentHttp.get(source.url, maxBytes = 4 * 1024 * 1024)
            ContentFeedCodec.audioFeed(response.text(), source, response.url, keyword, page)
        }
        else -> error("来源协议与音频不匹配")
    }
    suspend fun validate(source: ContentSource): String = withContext(Dispatchers.IO) { try { withTimeout(30000) {
        val count = when (source.kind) {
            ContentKind.BOOK -> when (source.protocol) {
                ContentProtocol.OPDS, ContentProtocol.JSON_BOOKS, ContentProtocol.GUWEN_INDEX -> bookPage(source, "", 1).items.size
                else -> bookPage(source, "红楼梦", 1).items.size
            }
            ContentKind.VIDEO -> vodPage(source, "", 1).items.size
            ContentKind.MUSIC -> songPage(source, if (source.protocol == ContentProtocol.AUDIO_RSS) "" else "Song", 1).items.size
        }
        "协议校验成功，返回 $count 条可解析记录（不保证每条媒体当前可播放）"
    } } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        error("来源校验超过 30 秒，请检查地址或稍后重试")
    } }
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    private fun searchTerm(value: String): String = value.trim().also { require(it.length in 1..100) { "请输入 1–100 字的关键词" } }
    private fun validatePage(value: Int): Int = value.also { require(it in 1..1000) { "页码超出范围" } }

    suspend fun searchBooks(source: String, keyword: String, page: Int = 1): ContentPage<ContentBook> = withContext(Dispatchers.IO) {
        val q = searchTerm(keyword); validatePage(page)
        when (source) {
            "qq" -> {
                val html = ContentHttp.text("https://book.qq.com/book-search/${encode(q)}?page=$page")
                val items = ContentCodec.parseQqSearch(html)
                val doc = Jsoup.parse(html)
                ContentPage(items, page, doc.select("a[href]").any { it.text().contains("下一页") })
            }
            "gutenberg" -> {
                val html = ContentHttp.text("https://www.gutenberg.org/ebooks/search/?query=${encode(q)}&start_index=${(page - 1) * 25 + 1}")
                val items = ContentCodec.parseGutenbergSearch(html)
                ContentPage(items, page, Jsoup.parse(html).select("a[title]").any { it.attr("title").contains("next page", true) })
            }
            else -> error("请选择有效书源")
        }
    }

    suspend fun novel(context: Context, book: ContentBook): ContentNovel = withContext(Dispatchers.IO) {
        val store = ContentLibraryStore.get(context)
        when (book.source) {
            "qq" -> {
                require(book.id.matches(Regex("\\d{1,24}"))) { "书号无效" }
                val html = ContentHttp.text("https://book.qq.com/book-chapter/${book.id}")
                val chapters = ContentCodec.parseQqCatalog(html, book.id)
                require(chapters.isNotEmpty()) { "书源没有返回目录，请重试或切换来源" }
                val doc = Jsoup.parse(html)
                val metadata = book.copy(
                    author = doc.selectFirst("meta[property=og:novel:author]")?.attr("content").orEmpty().ifBlank { book.author },
                    description = doc.selectFirst("meta[property=og:description]")?.attr("content").orEmpty().ifBlank { book.description }
                )
                ContentNovel(metadata, chapters)
            }
            "gutenberg" -> {
                require(book.id.matches(Regex("\\d{1,12}"))) { "书号无效" }
                val text = store.cachedText("gutenberg-${book.id}") {
                    ContentHttp.text("https://www.gutenberg.org/ebooks/${book.id}.txt.utf-8", maxBytes = ContentCodec.MAX_TEXT_BYTES)
                }
                ContentNovel(book, ContentCodec.splitText(text))
            }
            "local" -> ContentNovel(book, ContentCodec.splitText(store.localBookText(book.id)))
            "guwendao" -> {
                val id = GuwenContentCodec.checkedId(book.id)
                val html = ContentHttp.text("${GuwenContentCodec.BASE}/guwen/book_$id.aspx", maxBytes = 4 * 1024 * 1024)
                ContentNovel(book, GuwenContentCodec.catalog(html))
            }
            "wikisource", "wikisource-en" -> {
                require(book.id.matches(Regex("\\d{1,20}"))) { "文库页号无效" }
                val provider = ContentSourceStore.get(context).requireSource(book.source, ContentKind.BOOK)
                val text = store.cachedText("${book.source}-${book.id}") {
                    ContentFeedCodec.wikiText(ContentHttp.text("${provider.url}?action=parse&pageid=${book.id}&prop=text&format=json&formatversion=2", maxBytes = ContentCodec.MAX_TEXT_BYTES))
                }
                ContentNovel(book, ContentCodec.splitText(text))
            }
            else -> {
                require(ContentSourceCodec.isCustomId(book.source) && book.textUrl.isNotBlank()) { "书源记录无效" }
                val provider = ContentSourceStore.get(context).requireSource(book.source, ContentKind.BOOK)
                if (provider.protocol == ContentProtocol.BOOK_SOURCE_RULES) {
                    val rules = ruleSet(provider)
                    val detail = ContentHttp.get(book.textUrl, maxBytes = BookSourceRules.MAX_RESPONSE_BYTES, urlGuard = ruleGuard(rules))
                    val info = BookSourceRules.info(BookSourceRules.document(ruleText(detail, rules), detail.url), rules, book)
                    val toc = ContentHttp.get(info.tocUrl, maxBytes = BookSourceRules.MAX_RESPONSE_BYTES, urlGuard = ruleGuard(rules))
                    val chapters = BookSourceRules.catalog(BookSourceRules.document(ruleText(toc, rules), toc.url), rules)
                    ContentNovel(info.book, chapters)
                } else {
                    val text = store.cachedText("${book.key}-${ContentCodec.digest(book.textUrl)}") {
                        val response = ContentHttp.get(book.textUrl, maxBytes = ContentCodec.MAX_TEXT_BYTES)
                        require(!response.type.contains("html", true) && !response.type.contains("xml", true)) { "来源返回了网页或目录，需提供 TXT 正文链接" }
                        ContentCodec.decodeText(response.bytes).also {
                            require(!it.trimStart().startsWith("<!DOCTYPE", true) && !it.trimStart().startsWith("<html", true)) { "该链接返回 HTML，请改用公开 TXT 获取链接" }
                        }
                    }
                    ContentNovel(book, ContentCodec.splitText(text))
                }
            }
        }
    }

    suspend fun chapter(context: Context, book: ContentBook, chapter: ContentChapter): String = withContext(Dispatchers.IO) {
        require(!chapter.locked) { "该章节需要在原平台订阅或授权，请选择目录中的公开章节" }
        if (chapter.body.isNotBlank()) return@withContext chapter.body
        if (book.source == "guwendao") {
            val id = GuwenContentCodec.checkedId(chapter.id)
            return@withContext ContentLibraryStore.get(context).cachedText("guwendao-${book.id}-$id") {
                GuwenContentCodec.chapter(ContentHttp.text("${GuwenContentCodec.BASE}/guwen/bookv_$id.aspx", maxBytes = 4 * 1024 * 1024), id, book.id)
            }
        }
        if (ContentSourceCodec.isCustomId(book.source)) {
            val provider = ContentSourceStore.get(context).requireSource(book.source, ContentKind.BOOK)
            if (provider.protocol == ContentProtocol.BOOK_SOURCE_RULES) {
                val rules = ruleSet(provider)
                val response = ContentHttp.get(chapter.url, maxBytes = BookSourceRules.MAX_RESPONSE_BYTES, urlGuard = ruleGuard(rules))
                return@withContext BookSourceRules.body(BookSourceRules.document(ruleText(response, rules), response.url), rules)
            }
        }
        require(book.source == "qq" && chapter.id.matches(Regex("\\d{1,24}"))) { "章节地址无效" }
        ContentLibraryStore.get(context).cachedText("qq-${book.id}-${chapter.id}") {
            val html = ContentHttp.text("https://book.qq.com/book-read/${book.id}/${chapter.id}")
            ContentCodec.parseQqChapter(html)
        }
    }

    suspend fun videos(source: String, keyword: String = "", page: Int = 1): ContentPage<ContentVideo> = withContext(Dispatchers.IO) {
        validatePage(page)
        val provider = videoSources.firstOrNull { it.id == source } ?: error("片源无效")
        val query = if (keyword.isBlank()) "" else "&wd=${encode(searchTerm(keyword))}"
        ContentCodec.parseVod(ContentHttp.text("${provider.url}?ac=detail&pg=$page$query", maxBytes = 12 * 1024 * 1024), source, page)
    }

    suspend fun video(source: String, id: String): ContentVideo = withContext(Dispatchers.IO) {
        val provider = videoSources.firstOrNull { it.id == source } ?: error("片源无效")
        require(id.matches(Regex("\\d{1,24}"))) { "影片编号无效" }
        ContentCodec.parseVod(ContentHttp.text("${provider.url}?ac=detail&ids=${encode(id)}"), source, 1).items.firstOrNull { it.id == id }
            ?: error("片源未返回所选影片，请返回搜索并换源")
    }

    suspend fun songs(source: String, keyword: String, page: Int = 1): ContentPage<ContentSong> = withContext(Dispatchers.IO) {
        val q = searchTerm(keyword); validatePage(page)
        when (source) {
            "netease" -> ContentCodec.parseNetease(ContentHttp.text(
                "https://music.163.com/api/search/get/web?s=${encode(q)}&type=1&offset=${(page - 1) * 20}&total=true&limit=20",
                mapOf("Referer" to "https://music.163.com/")
            ), page)
            "kuwo" -> {
                val raw = ContentHttp.text("https://search.kuwo.cn/r.s?all=${encode(q)}&ft=music&itemset=web_2013&client=kt&pn=${page - 1}&rn=20&rformat=json&encoding=utf8")
                // Android's JSONTokener accepts the upstream's quoted-object response; never evaluate JavaScript.
                val root = JSONObject(raw)
                val list = root.optJSONArray("abslist") ?: JSONArray()
                val songs = (0 until list.length().coerceAtMost(100)).mapNotNull { index ->
                    val o = list.optJSONObject(index) ?: return@mapNotNull null
                    val id = o.optString("MUSICRID").removePrefix("MUSIC_")
                    val title = ContentCodec.plain(o.optString("SONGNAME", o.optString("NAME"))).take(240)
                    if (!id.matches(Regex("\\d{1,24}")) || title.isBlank()) return@mapNotNull null
                    ContentSong("kuwo", id, title, ContentCodec.plain(o.optString("ARTIST")).replace("\\u0026", " & ").take(240),
                        ContentCodec.plain(o.optString("ALBUM")).take(240), durationMs = o.optLong("DURATION").coerceAtLeast(0) * 1000)
                }.distinctBy { it.key }
                ContentPage(songs, page, root.optInt("TOTAL") > page * 20)
            }
            else -> error("音乐来源无效")
        }
    }

    suspend fun songUri(context: Context, song: ContentSong): String = withContext(Dispatchers.IO) {
        when {
            song.source in setOf("local", "netease", "kuwo") -> songUri(song)
            song.source == "itunes-preview" -> {
                require(song.id.matches(Regex("\\d{1,24}"))) { "试听曲目编号无效" }
                PublicContentCodec.itunesSongs(ContentHttp.text("https://itunes.apple.com/lookup?id=${song.id}&entity=song"), 1)
                    .items.firstOrNull { it.id == song.id }?.uri ?: error("原站未提供此曲目的公开试听，可换一首或前往原站")
            }
            song.source == "soundhelix" -> {
                require(song.id == "1") { "未知示例曲目" }
                "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3"
            }
            else -> {
                val source = ContentSourceStore.get(context).requireSource(song.source, ContentKind.MUSIC)
                require(source.protocol == ContentProtocol.AUDIO_RSS) { "音源协议无效" }
                val response = ContentHttp.get(source.url, maxBytes = 4 * 1024 * 1024)
                ContentFeedCodec.audioFeed(response.text(), source, response.url, "", 1, allItems = true).items.firstOrNull { it.id == song.id }?.uri
                    ?: error("节目已移出订阅最近 500 条，收藏记录仍保留；可前往原站查看")
            }
        }
    }

    /** Legacy source resolution remains unchanged for old favourites. */
    suspend fun songUri(song: ContentSong): String = withContext(Dispatchers.IO) {
        when (song.source) {
            "local" -> song.uri.also { require(android.net.Uri.parse(it).scheme == "content") { "本机音乐授权已失效，请重新选择文件" } }
            "netease" -> {
                require(song.id.matches(Regex("\\d{1,24}"))) { "歌曲编号无效" }
                ContentCodec.neteaseStream(ContentHttp.text("https://music.163.com/api/song/enhance/player/url?ids=%5B${song.id}%5D&br=128000", mapOf("Referer" to "https://music.163.com/")))
            }
            "kuwo" -> {
                require(song.id.matches(Regex("\\d{1,24}"))) { "歌曲编号无效" }
                val url = ContentHttp.text("https://antiserver.kuwo.cn/anti.s?type=convert_url&rid=MUSIC_${song.id}&format=mp3&response=url").trim()
                require(url.startsWith("http")) { "本曲暂不支持公开播放，请换一首或切换来源" }
                ContentCodec.webUrl(url)
            }
            else -> error("音乐来源无效")
        }
    }
}
