package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Test

class MarkdownCodecTest {
    @Test fun rendersCommonMarkWithoutFetchingImagesOrExecutingHtml() {
        val html = MarkdownCodec.fragment("# 星辰\n\n**文字**\n\n<script>alert(1)</script>\n\n![pic](https://example.com/tracker.png)\n\n[bad](javascript:alert%281%29)")
        assertTrue(html.contains("<h1>星辰</h1>"))
        assertTrue(html.contains("<strong>文字</strong>"))
        assertFalse(html.contains("<script"))
        assertFalse(html.contains("<img"))
        assertFalse(html.contains("href=\"javascript:"))
    }
    @Test fun exportDeclaresUtf8AndPreservesFencedCodeLiterally() {
        val html = MarkdownCodec.html("```html\n<img onerror=alert(1)>\n```\n\n- 第一项\n- 第二项")
        assertTrue(html.contains("charset=\"utf-8\""))
        assertTrue(html.contains("&lt;img"))
        assertTrue(html.contains("<ul>"))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsOversizedDocument() {
        MarkdownCodec.fragment("a".repeat(MarkdownCodec.MAX_CHARACTERS + 1))
    }
}
