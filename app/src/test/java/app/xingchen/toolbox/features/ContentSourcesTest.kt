package app.xingchen.toolbox.features

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ContentSourcesTest {
    private val id = "user-12345678-1234-1234-1234-123456789abc"
    private fun source(protocol: ContentProtocol, url: String = "https://example.org/feed") = ContentSourceCodec.custom("测试来源", url, protocol, id = id)

    @Test fun customSourceRoundTripPreservesStableIdAndEnabledFlag() {
        val item = source(ContentProtocol.AUDIO_RSS).copy(enabled = false)
        assertEquals(item, ContentSourceCodec.parseImport(ContentSourceCodec.json(item).toString()).single())
    }
    @Test fun supportedImportShapesAndDefaults() {
        val item = """{"name":"影视","protocol":"MACCMS","url":"https://example.org/api"}"""
        assertEquals(ContentProtocol.MACCMS, ContentSourceCodec.parseImport(item).single().protocol)
        assertEquals(1, ContentSourceCodec.parseImport("[$item]").size)
        assertEquals(1, ContentSourceCodec.parseImport("""{"version":1,"sources":[$item]}""").size)
        assertTrue(ContentSourceCodec.parseImport(item).single().id.startsWith("user-"))
    }
    @Test fun executableProtocolsUnsupportedRulesAndCredentialsAreRejected() {
        listOf("javascript:alert(1)", "file:///sdcard/a", "https://user:password@example.org/a", "https://example.org/a#fragment", "https://example.org/{script}").forEach { url ->
            assertThrows(Exception::class.java) { source(ContentProtocol.OPDS, url) }
        }
        assertThrows(IllegalArgumentException::class.java) { source(ContentProtocol.QQ) }
        assertThrows(Exception::class.java) { ContentSourceCodec.parseImport("""{"name":"JS","protocol":"JAVASCRIPT","url":"https://example.org"}""") }
    }
    @Test fun templateValuesAreEncodedAsData() {
        val item = source(ContentProtocol.JSON_BOOKS, "https://example.org/books?q={searchTerms}&page={page}")
        assertEquals("https://example.org/books?q=%E7%BA%A2%E6%A5%BC%26ids%3D1&page=2", ContentSourceCodec.endpoint(item, "红楼&ids=1", 2))
        assertThrows(IllegalArgumentException::class.java) { source(ContentProtocol.AUDIO_RSS, "https://example.org/{page}") }
    }
    @Test fun duplicateIdsAndEndpointsFailBeforeAnyStoreWrite() {
        val item = ContentSourceCodec.json(source(ContentProtocol.OPDS)).toString()
        assertThrows(IllegalArgumentException::class.java) { ContentSourceCodec.parseImport("[$item,$item]") }
        assertThrows(Exception::class.java) { ContentSourceCodec.parseImport("""[{"name":"bad","url":"https://example.org"}]""") }
    }
    @Test fun importLimitsAndVersionsAreExplicit() {
        assertThrows(IllegalArgumentException::class.java) { ContentSourceCodec.parseImport("x".repeat(ContentSourceCodec.MAX_IMPORT_BYTES + 1)) }
        assertThrows(IllegalArgumentException::class.java) { ContentSourceCodec.parseImport("""{"version":2,"sources":[]}""") }
        assertThrows(IllegalArgumentException::class.java) { ContentSourceCodec.validateCollection((1..13).map { source(ContentProtocol.AUDIO_RSS).copy(id = "test-$it") }) }
    }
    @Test fun opdsOnlyAcceptsPlainTextAcquisitionAndResolvesRelativeLinks() {
        val xml = """<feed xmlns="http://www.w3.org/2005/Atom"><entry><id>book-1</id><title>红楼梦</title><author><name>曹雪芹</name></author><link rel="http://opds-spec.org/acquisition/open-access" type="text/plain; charset=utf-8" href="../book.txt"/></entry><entry><title>EPUB only</title><link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="b.epub"/></entry></feed>"""
        val item = ContentFeedCodec.opds(xml, source(ContentProtocol.OPDS), "https://example.org/catalog/feed.xml", "红楼", 1).items.single()
        assertEquals("https://example.org/book.txt", item.textUrl)
        assertEquals("曹雪芹", item.author)
        assertEquals(item, ContentCodec.bookFromJson(ContentCodec.bookJson(item)))
    }
    @Test fun opdsNavigationAndHtmlAreNotMistakenForBooks() {
        val navigation = """<feed><entry><title>分类</title><link rel="subsection" type="application/atom+xml" href="next.xml"/></entry></feed>"""
        assertThrows(IllegalStateException::class.java) { ContentFeedCodec.opds(navigation, source(ContentProtocol.OPDS), "https://example.org/feed", "", 1) }
        assertThrows(IllegalArgumentException::class.java) { ContentFeedCodec.opds("<html>login</html>", source(ContentProtocol.OPDS), "https://example.org/", "", 1) }
    }
    @Test fun xmlEntityDeclarationsAreRejectedWithoutExternalRequests() {
        assertThrows(IllegalArgumentException::class.java) { ContentFeedCodec.audioFeed("<!DOCTYPE rss SYSTEM 'file:///etc/passwd'><rss/>", source(ContentProtocol.AUDIO_RSS), "https://example.org", "", 1) }
    }
    @Test fun jsonBooksRequireExplicitTextUrlAndKeepIdsStable() {
        val data = """{"books":[{"id":"1","title":"古籍","author":"作者","textUrl":"/book.txt"},{"title":"网页","url":"/page"}]}"""
        val item = ContentFeedCodec.jsonBooks(data, source(ContentProtocol.JSON_BOOKS), "https://example.org/feed", "作者", 1).items.single()
        assertEquals("https://example.org/book.txt", item.textUrl)
        assertEquals(ContentCodec.digest("1"), item.id)
    }
    @Test fun rssAudioUsesStableGuidAndRejectsWebAndVideoEnclosures() {
        val data = """<rss><channel><title>测试播客</title><item><title>第一期</title><guid>episode-1</guid><author>主持人</author><itunes:duration xmlns:itunes="http://example.org/itunes">01:02:03</itunes:duration><enclosure type="audio/mpeg" url="/one.mp3?token=one"/></item><item><title>网页</title><enclosure type="text/html" url="/page"/></item><item><title>视频</title><enclosure type="video/mp4" url="/video.mp4"/></item></channel></rss>"""
        val item = ContentFeedCodec.audioFeed(data, source(ContentProtocol.AUDIO_RSS), "https://example.org/feed", "主持人", 1).items.single()
        assertEquals(ContentCodec.digest("episode-1"), item.id)
        assertEquals(3723000L, item.durationMs)
        assertEquals("https://example.org/one.mp3?token=one", item.uri)
        assertEquals(item, ContentCodec.songFromJson(ContentCodec.songJson(item)))
        val updated = ContentFeedCodec.audioFeed(data.replace("token=one", "token=two"), source(ContentProtocol.AUDIO_RSS), "https://example.org/feed", "", 1).items.single()
        assertEquals(item.key, updated.key)
        assertNotEquals(item.uri, updated.uri)
    }
    @Test fun atomAudioAndBoundedFeedPaginationWork() {
        val entries = (1..25).joinToString("") { "<entry><id>$it</id><title>Episode $it</title><link rel=\"enclosure\" type=\"audio/ogg\" href=\"https://example.org/$it.ogg\"/></entry>" }
        val xml = "<feed>$entries</feed>"
        val first = ContentFeedCodec.audioFeed(xml, source(ContentProtocol.AUDIO_RSS), "https://example.org/feed", "", 1)
        assertEquals(20, first.items.size); assertTrue(first.hasNext)
        val second = ContentFeedCodec.audioFeed(xml, source(ContentProtocol.AUDIO_RSS), "https://example.org/feed", "", 2)
        assertEquals(5, second.items.size); assertFalse(second.hasNext)
        assertEquals(25, ContentFeedCodec.audioFeed(xml, source(ContentProtocol.AUDIO_RSS), "https://example.org/feed", "", 1, allItems = true).items.size)
    }
    @Test fun wikiSearchAndPageBodyAreParsedWithoutNavigation() {
        val result = ContentFeedCodec.wikiSearch("""{"query":{"search":[{"pageid":123,"title":"红楼梦/第一回","snippet":"<span>正文</span>"}]},"continue":{"sroffset":20}}""", "wikisource", 1)
        assertTrue(result.hasNext); assertEquals("123", result.items.single().id)
        val html = "<div class='mw-parser-output'><p>公开正文内容。公开正文内容。公开正文内容。</p><span class='mw-editsection'>编辑</span></div>"
        val body = ContentFeedCodec.wikiText(org.json.JSONObject().put("parse", org.json.JSONObject().put("text", html)).toString())
        assertTrue(body.contains("公开正文")); assertFalse(body.contains("编辑"))
    }
    @Test fun successfulSiblingsSurviveUpstreamFailureAndSourceIdsRemainDistinct() = runBlocking {
        val sources = (1..3).map { source(ContentProtocol.MACCMS).copy(id = "test-$it") }
        val result = ContentProviders.searchAcross(sources, 1) { item ->
            if (item.id == "test-2") error("HTTP 503")
            ContentPage(listOf(item.id), 1, item.id == "test-3")
        }
        assertEquals(listOf("test-1", "test-3"), result.page.items)
        assertTrue(result.page.hasNext)
        assertEquals("HTTP 503", result.statuses[1].error)
    }
    @Test fun concurrentRequestsAreBoundedAtFour() = runBlocking {
        val active = AtomicInteger(); val maximum = AtomicInteger()
        val sources = (1..8).map { source(ContentProtocol.MACCMS).copy(id = "test-$it") }
        val result = ContentProviders.searchAcross(sources, 1) {
            val count = active.incrementAndGet(); maximum.updateAndGet { old -> maxOf(old, count) }
            delay(10); active.decrementAndGet(); ContentPage(listOf(it.id), 1, false)
        }
        assertEquals(8, result.page.items.size); assertTrue(maximum.get() <= 4)
    }
    @Test fun cancellationIsPropagatedInsteadOfReportedAsSourceError() = runBlocking {
        val failure = runCatching { ContentProviders.searchAcross<String>(listOf(source(ContentProtocol.MACCMS)), 1) {
            throw CancellationException("cancelled")
        } }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }
    @Test fun exportedConfigurationPreservesIdsDescriptionsAccessParametersAndDisabledState() {
        val imported = ContentSourceCodec.parseImport("""{"name":"私人来源","protocol":"AUDIO_RSS","id":"$id","enabled":false,"description":"保留说明","url":"https://example.org/feed?access=private%26value","books":["private-book"],"favourites":["private-song"]}""").single()
        val exported = ContentSourceCodec.export(ContentProviders.musicSources + imported)
        assertEquals(imported, ContentSourceCodec.parseImport(exported).single())
        val root = org.json.JSONObject(exported)
        assertEquals(2, root.length())
        assertEquals(1, root.getJSONArray("sources").length())
        val item = root.getJSONArray("sources").getJSONObject(0)
        assertEquals(6, item.length())
        assertFalse(exported.contains("private-book")); assertFalse(exported.contains("private-song"))
        assertFalse(item.has("builtIn")); assertFalse(item.has("kind"))
    }
    @Test fun accumulatedEscapedUtf8ConfigurationIsBoundedBeforePersistence() {
        val items = (1..50).map { index -> ContentSourceCodec.custom("来源 $index", "https://example.org/$index?token=" + "x".repeat(3900),
            ContentProtocol.AUDIO_RSS, "说".repeat(500), "user-00000000-0000-0000-0000-${index.toString().padStart(12, '0')}").copy(enabled = false) }
        val failure = assertThrows(IllegalArgumentException::class.java) { ContentSourceCodec.validateCollection(items) }
        assertTrue(failure.message.orEmpty().contains("256 KiB"))
    }
    @Test fun emptyExportMalformedUuidAndInvalidVersionAreExplicit() {
        assertThrows(IllegalArgumentException::class.java) { ContentSourceCodec.export(ContentProviders.musicSources) }
        assertThrows(IllegalArgumentException::class.java) { source(ContentProtocol.OPDS).let { ContentSourceCodec.custom(it.name, it.url, it.protocol, id = "user-" + "-".repeat(36)) } }
        listOf("null", "true", "\"1\"", "1.5").forEach { version ->
            assertThrows(IllegalArgumentException::class.java) { ContentSourceCodec.parseImport("""{"version":$version,"sources":[{"name":"RSS","protocol":"AUDIO_RSS","url":"https://example.org"}]}""") }
        }
    }
    @Test fun nullOptionalImportFieldsUseDefaultsInsteadOfLiteralNull() {
        val item = ContentSourceCodec.parseImport("""{"id":null,"description":null,"name":"RSS","protocol":"AUDIO_RSS","url":"https://example.org"}""").single()
        assertTrue(ContentSourceCodec.isCustomId(item.id)); assertEquals("", item.description)
    }
    @Test fun opdsSkipsInvalidAcquisitionBeforeValidLinkAndHonoursXmlBase() {
        val xml = """<feed xml:base="../library/"><entry xml:base="works/"><title>作品</title><link rel="http://opds-spec.org/acquisition" type="text/plain" href=""/><link xml:base="text/" rel="http://opds-spec.org/acquisition" type="text/plain" href="book.txt"/><link rel="http://opds-spec.org/image" href="cover.jpg"/></entry></feed>"""
        val book = ContentFeedCodec.opds(xml, source(ContentProtocol.OPDS), "https://example.org/catalog/feed.xml", "", 1).items.single()
        assertEquals("https://example.org/library/works/text/book.txt", book.textUrl)
        assertEquals("https://example.org/library/works/cover.jpg", book.cover)
    }
    @Test fun onlyDirectFeedNextLinksControlServerPaginationAndLargePagesAreNotTruncated() {
        val entries = (1..250).joinToString("") { """<entry><id>$it</id><title>作品 $it</title><link rel="http://opds-spec.org/acquisition" type="text/plain" href="/$it.txt"/><link rel="next" href="wrong.xml"/></entry>""" }
        val source = source(ContentProtocol.OPDS, "https://example.org/feed?page={page}")
        val first = ContentFeedCodec.opds("<feed>$entries</feed>", source, "https://example.org/feed?page=1", "", 1)
        assertEquals(250, first.items.size); assertFalse(first.hasNext)
        assertTrue(ContentFeedCodec.opds("""<feed><link rel="next" href="?page=2"/>$entries</feed>""", source, "https://example.org/feed?page=1", "", 1).hasNext)
    }
    @Test fun nullJsonIdsFallBackToEachTextUrlAndNullMetadataDoesNotBecomeText() {
        val data = """{"books":[{"id":null,"title":"甲","textUrl":"a.txt","author":null},{"id":null,"title":"乙","textUrl":"b.txt"},{"title":null,"textUrl":"c.txt"}]}"""
        val books = ContentFeedCodec.jsonBooks(data, source(ContentProtocol.JSON_BOOKS), "https://example.org/feed", "", 1).items
        assertEquals(2, books.size); assertNotEquals(books[0].id, books[1].id); assertEquals("", books[0].author)
    }
    @Test fun jsonServerPageRetainsAllBoundedEntriesAndSearchMissIsNotProtocolFailure() {
        val entries = (1..250).joinToString(",") { """{"title":"Book $it","textUrl":"/$it.txt"}""" }
        val source = source(ContentProtocol.JSON_BOOKS, "https://example.org/feed?page={page}")
        val raw = """{"books":[$entries],"hasNext":true}"""
        val result = ContentFeedCodec.jsonBooks(raw, source, "https://example.org/feed", "", 1)
        assertEquals(250, result.items.size); assertTrue(result.hasNext)
        assertTrue(ContentFeedCodec.jsonBooks(raw, source, "https://example.org/feed", "missing", 1).items.isEmpty())
    }
    @Test fun audioSkipsInvalidFirstEnclosureAndUsesAtomXmlBase() {
        val xml = """<feed xml:base="https://example.org/audio/"><title>节目</title><entry><id>one</id><title>第一期</title><link rel="enclosure" type="audio/mpeg" href="file:///private.mp3"/><link rel="enclosure" type="application/ogg; codecs=opus" href="one.ogg"/></entry></feed>"""
        assertEquals("https://example.org/audio/one.ogg", ContentFeedCodec.audioFeed(xml, source(ContentProtocol.AUDIO_RSS), "https://example.org/feed", "", 1).items.single().uri)
        assertThrows(IllegalArgumentException::class.java) { ContentFeedCodec.audioFeed("<html><feed/></html>", source(ContentProtocol.AUDIO_RSS), "https://example.org", "", 1) }
    }
    @Test fun malformedFeedIsAnUpstreamErrorEvenWhenSearchKeywordIsPresent() {
        val xml = """<rss><channel><item><title>网页</title><enclosure type="text/html" url="/page"/></item></channel></rss>"""
        assertThrows(IllegalStateException::class.java) { ContentFeedCodec.audioFeed(xml, source(ContentProtocol.AUDIO_RSS), "https://example.org", "other", 1) }
    }
    @Test fun maccmsReplacesOnlyApplicationParametersAndPreservesPrivateQueryData() {
        val source = source(ContentProtocol.MACCMS, "https://example.org/api?access=a%26b&ac=list&%77d=old&pg=99&ids=old&extra=keep+space")
        assertEquals("https://example.org/api?access=a%26b&extra=keep+space&ac=detail&wd=new&pg=2", ContentProviders.vodUrl(source, "ac=detail&wd=new&pg=2"))
    }
    @Test fun ancestorDeadlineCancelsAggregateInsteadOfReturningSourceTimeoutStatus() = runBlocking {
        val failure = runCatching { kotlinx.coroutines.withTimeout(20) {
            ContentProviders.searchAcross<String>(listOf(source(ContentProtocol.MACCMS)), 1) { delay(1000); ContentPage(emptyList(), 1, false) }
        } }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.TimeoutCancellationException)
    }
}
