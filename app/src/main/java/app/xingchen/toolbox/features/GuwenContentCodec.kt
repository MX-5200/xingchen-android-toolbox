package app.xingchen.toolbox.features

import org.jsoup.Jsoup
import java.net.URI

/** Public classical-text index, not a scraper for the site's login-only global search. */
internal object GuwenContentCodec {
    const val BASE = "https://www.guwendao.net"
    private val bookPath = Regex("^/guwen/book_([a-f0-9]{12})\\.aspx$")
    private val chapterPath = Regex("^/guwen/bookv_([a-f0-9]{12})\\.aspx$")
    fun checkedId(id: String): String = id.also { require(it.matches(Regex("[a-f0-9]{12}"))) { "古籍编号无效" } }
    private fun id(url: String, pattern: Regex): String? = runCatching {
        val uri = URI(BASE).resolve(url)
        if (uri.host != "www.guwendao.net" || uri.scheme != "https" || uri.rawUserInfo != null || uri.rawQuery != null) null
        else pattern.matchEntire(uri.path)?.groupValues?.get(1)
    }.getOrNull()
    fun index(html: String, query: String, page: Int): ContentPage<ContentBook> {
        require(html.length <= 4 * 1024 * 1024 && page in 1..1000)
        val doc = Jsoup.parse(html, BASE)
        val all = doc.select("a[href]").mapNotNull { anchor ->
            val bookId = id(anchor.attr("href"), bookPath) ?: return@mapNotNull null
            val title = anchor.text().trim().take(240)
            if (title.isBlank() || title in setOf("详情", "目录")) return@mapNotNull null
            ContentBook("guwendao", bookId, title, description = "古文岛公开古籍索引 · 仅读原文；未抓取译注或全站搜索")
        }.distinctBy { it.key }.take(500)
        require(all.isNotEmpty()) { "古籍索引暂未返回公开目录，请稍后重试" }
        val matches = all.filter { query.isBlank() || it.title.contains(query.trim(), true) }
        val start = ((page - 1).toLong() * 20).coerceAtMost(matches.size.toLong()).toInt()
        return ContentPage(matches.drop(start).take(20), page, start + 20 < matches.size)
    }
    fun catalog(html: String): List<ContentChapter> {
        require(html.length <= 4 * 1024 * 1024)
        val doc = Jsoup.parse(html, BASE)
        val chapters = doc.select(".bookcont a[href]").mapNotNull { anchor ->
            val chapterId = id(anchor.attr("href"), chapterPath) ?: return@mapNotNull null
            val name = anchor.text().trim().take(240)
            if (name.isBlank()) null else ContentChapter(chapterId, name, "$BASE/guwen/bookv_$chapterId.aspx")
        }.distinctBy { it.id }.take(20000)
        require(chapters.isNotEmpty()) { "来源没有返回古籍目录，可能需原站登录或页面已变化" }
        return chapters
    }
    fun chapter(html: String, chapterId: String, bookId: String): String {
        checkedId(chapterId); checkedId(bookId)
        require(html.length <= 4 * 1024 * 1024)
        val doc = Jsoup.parse(html, BASE)
        // Require the public page's catalog backlink to match the selected book.
        require(doc.select(".bookvmiddle a[href]").any { id(it.attr("href"), bookPath) == bookId }) { "章节与所选古籍不匹配，请重新读取目录" }
        val content = doc.getElementById("contson$chapterId") ?: error("原站未返回公开原文，暂不支持登录或译注接口")
        content.select("script,style,.tool,.yizhu").remove()
        content.select("br").after("\n")
        content.select("p").append("\n\n")
        return content.wholeText().trim().also { require(it.length in 8..2_000_000) { "章节原文为空或超限，请前往原站核对" } }
    }
}
