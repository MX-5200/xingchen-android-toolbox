package app.xingchen.toolbox.features

import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.jsoup.Jsoup
import org.jsoup.safety.Safelist

/** CommonMark only. Embedded HTML is escaped and previews never fetch remote images. */
internal object MarkdownCodec {
    const val MAX_CHARACTERS = 120000
    private val parser = Parser.builder().build()
    private val renderer = HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build()
    private val tags = Safelist().addTags("p", "br", "h1", "h2", "h3", "h4", "h5", "h6", "strong", "em", "code", "pre", "blockquote", "ul", "ol", "li", "hr", "a")
        .addAttributes("a", "href", "title").addProtocols("a", "href", "https", "http", "mailto")
    fun fragment(markdown: String): String {
        require(markdown.length <= MAX_CHARACTERS) { "文档最多 12 万字符" }
        return Jsoup.clean(renderer.render(parser.parse(markdown)), tags)
    }
    fun html(markdown: String): String = """<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>星辰文档</title>
<style>body{max-width:800px;margin:32px auto;padding:0 20px;font:17px/1.8 system-ui,sans-serif;overflow-wrap:anywhere}pre{padding:16px;background:#f3f4f6;overflow:auto}blockquote{border-left:3px solid #888;padding-left:16px}code{font-family:monospace}</style></head><body>${fragment(markdown)}</body></html>"""
}
