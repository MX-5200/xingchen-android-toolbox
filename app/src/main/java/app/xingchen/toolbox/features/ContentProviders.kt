package app.xingchen.toolbox.features

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

/** Public upstream protocols, selected from the original toolbox's decoded host evidence. */
internal object ContentProviders {
    val novelSources = listOf(
        ContentSource("qq", "QQ 阅读", "https://book.qq.com", "现代中文小说 · 平台公开章节"),
        ContentSource("gutenberg", "古腾堡书库", "https://www.gutenberg.org", "中文经典与世界文学 · 整本可缓存")
    )
    val videoSources = listOf(
        ContentSource("360", "360 资源", "https://360zy.com/api.php/provide/vod/"),
        ContentSource("haohua", "豪华资源", "https://www.haohuazy.com/api.php/provide/vod/")
    )
    val musicSources = listOf(
        ContentSource("netease", "网易云音乐", "https://music.163.com", "公开音频 · 版权受限歌曲会给出原因"),
        ContentSource("kuwo", "酷我音乐", "https://www.kuwo.cn", "原站公开搜索及音频地址")
    )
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
            else -> error("书源记录无效")
        }
    }

    suspend fun chapter(context: Context, book: ContentBook, chapter: ContentChapter): String = withContext(Dispatchers.IO) {
        require(!chapter.locked) { "该章节需要在原平台订阅或授权，请选择目录中的公开章节" }
        if (chapter.body.isNotBlank()) return@withContext chapter.body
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
        ContentCodec.parseVod(ContentHttp.text("${provider.url}?ac=detail&ids=${encode(id)}"), source, 1).items.firstOrNull()
            ?: error("影片已下架，请返回搜索并换源")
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

    /** Resolve on every play, so short-lived audio URLs are never saved as favourites. */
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
