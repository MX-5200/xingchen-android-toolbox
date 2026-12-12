package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Test

class GuwenContentCodecTest {
    @Test fun publicIndexFiltersLocallyAndRetainsStableBookIds() {
        val html = """<a href='/guwen/book_db8fe8b5a11f.aspx'><b>老子</b></a><a href='/guwen/book_db8fe8b5a11f.aspx'>详情</a><a href='https://evil.test/guwen/book_db8fe8b5a11f.aspx'>恶意</a><a href='/guwen/book_c412f1d0ea81.aspx'>孙子兵法</a>"""
        val book = GuwenContentCodec.index(html, "老子", 1).items.single()
        assertEquals("guwendao:db8fe8b5a11f", book.key)
        assertEquals(book, ContentCodec.bookFromJson(ContentCodec.bookJson(book)))
        assertTrue(GuwenContentCodec.index(html, "未收录书名", 1).items.isEmpty())
    }
    @Test fun catalogPreservesDocumentOrderAndIgnoresOutOfScopeLinks() {
        val html = """<a href='/guwen/bookv_333333333333.aspx'>推荐</a><div class='bookcont'><a href='/guwen/bookv_63ba586b03e1.aspx'>第一章</a><a href='/guwen/bookv_1b6bf917f516.aspx'>第二章</a><a href='https://evil.test/guwen/bookv_63ba586b03e1.aspx'>坏链接</a></div>"""
        val chapters = GuwenContentCodec.catalog(html)
        assertEquals(listOf("63ba586b03e1", "1b6bf917f516"), chapters.map { it.id })
    }
    @Test fun originalTextRequiresMatchingBookAndDoesNotIncludeScriptsOrNavigation() {
        val html = """<div class='bookvmiddle'><a href='/guwen/book_db8fe8b5a11f.aspx'>目录</a></div><div id='contson63ba586b03e1'>道可道，非常道；名可名，非常名。<script>alert('私有')</script><br>无名天地之始。</div><div>广告</div>"""
        val body = GuwenContentCodec.chapter(html, "63ba586b03e1", "db8fe8b5a11f")
        assertTrue(body.contains("道可道")); assertFalse(body.contains("私有")); assertFalse(body.contains("广告"))
        assertThrows(IllegalArgumentException::class.java) { GuwenContentCodec.chapter(html, "63ba586b03e1", "111111111111") }
    }
    @Test fun loginOrMissingOriginalIsNotMisrepresentedAsChapter() {
        assertThrows(IllegalArgumentException::class.java) { GuwenContentCodec.checkedId("../../a") }
        assertThrows(IllegalArgumentException::class.java) { GuwenContentCodec.chapter("<html>请登录</html>", "63ba586b03e1", "db8fe8b5a11f") }
    }
}
