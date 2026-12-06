package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic structural fixtures, modelled on the verified public responses; no network or credentials. */
class ContentCodecTest {
    @Test fun httpAndHttpsUrlsAreAccepted() {
        assertEquals("https://example.org/a.m3u8?x=1&y=2", ContentCodec.webUrl(" https://example.org/a.m3u8?x=1&y=2 "))
        assertEquals("http://example.org/path", ContentCodec.webUrl("http://example.org/path"))
    }
    @Test fun nonAsciiPathsAreEncoded() {
        assertEquals("https://example.org/%E4%B9%A6", ContentCodec.webUrl("https://example.org/书"))
    }
    @Test fun executableAndLocalUrlsAreRejected() {
        listOf("javascript:alert(1)", "file:///sdcard/private", "content://documents/1", "data:text/html,test").forEach { assertThrows(IllegalArgumentException::class.java) { ContentCodec.webUrl(it) } }
    }
    @Test fun urlCredentialsAndControlCharactersAreRejected() {
        listOf("https://user:password@example.org/a", "https://example.org/a\nb", "https://example.org/a b", "https:///a").forEach { assertThrows(Exception::class.java) { ContentCodec.webUrl(it) } }
    }
    @Test fun optionalCoverFailureDoesNotInvalidateBook() { assertEquals("", ContentCodec.optionalWebUrl("javascript:bad()")) }
    @Test fun digestIsStableAndSafeForPrivateFilenames() {
        val id = ContentCodec.digest("星辰")
        assertTrue(id.matches(Regex("[a-f0-9]{64}")))
        assertEquals(id, ContentCodec.digest("星辰"))
        assertNotEquals(id, ContentCodec.digest("星辰2"))
    }
    @Test fun utf8AndBomAreDecoded() { assertEquals("第一章\n正文", ContentCodec.decodeText("\uFEFF第一章\n正文".toByteArray())) }
    @Test fun utf16LittleEndianIsDecoded() { assertEquals("中文正文", ContentCodec.decodeText("\uFEFF中文正文".toByteArray(Charsets.UTF_16LE))) }
    @Test fun utf16BigEndianIsDecoded() { assertEquals("中文正文", ContentCodec.decodeText("\uFEFF中文正文".toByteArray(Charsets.UTF_16BE))) }
    @Test fun gb18030IsDecoded() { assertEquals("小说正文，云水之间。", ContentCodec.decodeText("小说正文，云水之间。".toByteArray(charset("GB18030")))) }
    @Test fun binaryAndEmptyTxtAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ContentCodec.decodeText(byteArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) { ContentCodec.decodeText(byteArrayOf(0, 1, 2)) }
    }
    @Test fun chineseChaptersPreservePrefaceAndText() {
        val list = ContentCodec.splitText("前言\r\n\r\n第一回 云起\r\n第一回正文\r\n\r\n第二回 风止\r\n第二回正文")
        assertEquals(listOf("前言", "第一回 云起", "第二回 风止"), list.map { it.title })
        assertEquals("第一回正文", list[1].body)
        assertEquals("第二回正文", list[2].body)
    }
    @Test fun englishRomanChapterTitlesAreRecognised() {
        val list = ContentCodec.splitText("CHAPTER I\nFirst body.\n\nCHAPTER II\nSecond body.")
        assertEquals(2, list.size)
        assertEquals("CHAPTER II", list[1].title)
        assertEquals("First body.", list[0].body)
    }
    @Test fun noSpaceChineseHeadingsRemainSupported() {
        val chapters = ContentCodec.splitText("第一章云起\n故事从山谷开始。\n\n第二章风止\n故事来到河边。")
        assertEquals(listOf("第一章云起", "第二章风止"), chapters.map { it.title })
        assertEquals("故事从山谷开始。", chapters[0].body)
        assertEquals("故事来到河边。", chapters[1].body)
    }
    @Test fun duplicateChapterNumberInBodyRetainsAllText() {
        val chapters = ContentCodec.splitText("第一章 云起\n正文开场。\n\n第一章正文中的回忆\n后续故事。\n\n第二章 风止\n新的故事。")
        assertEquals(listOf("第一章 云起", "第二章 风止"), chapters.map { it.title })
        assertEquals("正文开场。\n\n第一章正文中的回忆\n后续故事。", chapters[0].body)
    }
    @Test fun equivalentArabicAndChineseNumbersDoNotCreateDuplicateChapters() {
        val chapters = ContentCodec.splitText("第一百零一章 云起\n故事开场。\n第101章正文中的回忆\n\n第一〇二章风止\n另一段故事。\n第102章正文回顾")
        assertEquals(listOf("第一百零一章 云起", "第一〇二章风止"), chapters.map { it.title })
        assertTrue(chapters[0].body.contains("第101章正文中的回忆"))
        assertTrue(chapters[1].body.contains("第102章正文回顾"))
    }
    @Test fun laterExplicitTitleWinsOverEarlierAmbiguousBodyReference() {
        val chapters = ContentCodec.splitText("第一回 云起\n首回的故事。\n\n第二回正文中提到的旧事\n\n第二回 风止\n次回的故事。")
        assertEquals(listOf("第一回 云起", "第二回 风止"), chapters.map { it.title })
        assertTrue(chapters[0].body.contains("第二回正文中提到的旧事"))
        assertEquals("次回的故事。", chapters[1].body)
    }
    @Test fun differentHeadingUnitsAndNewVolumesAllowNumberingRestarts() {
        val chapters = ContentCodec.splitText("第一卷 天\n\n第一章云起\n故事一。\n\n第二章风止\n故事二。\n\n第二卷 地\n\n第一章月明\n另一卷的故事。")
        assertEquals(listOf("第一卷 天", "第一章云起", "第二章风止", "第二卷 地", "第一章月明"), chapters.map { it.title })
        assertEquals("另一卷的故事。", chapters.last().body)
    }
    @Test fun repeatedEnglishPageHeadersIgnoreCaseAndKeepTheirText() {
        val chapters = ContentCodec.splitText("CHAPTER I\nFirst page.\n\nchapter i\nSecond page.\n\nCHAPTER II\nAnother chapter.")
        assertEquals(listOf("CHAPTER I", "CHAPTER II"), chapters.map { it.title })
        assertEquals("First page.\n\nchapter i\nSecond page.", chapters[0].body)
    }
    @Test fun unstructuredTxtIsSplitIntoBoundedReadableSections() {
        val list = ContentCodec.splitText("文".repeat(17001))
        assertEquals(3, list.size)
        assertEquals(17001, list.sumOf { it.body.length })
        assertTrue(list.all { it.body.length <= 8000 })
    }
    @Test fun blankBodyIsRejected() { assertThrows(IllegalArgumentException::class.java) { ContentCodec.splitText("  \n  ") } }
    @Test fun paragraphsStayBoundedAndRemoveEmptyLines() {
        val paragraphs = ContentCodec.paragraphs("第一段\r\n\r\n\u3000\n" + "长".repeat(4001))
        assertEquals(4, paragraphs.size)
        assertTrue(paragraphs.all { it.length <= 2000 })
        assertEquals("第一段", paragraphs.first())
    }
    @Test fun bookRoundTripRetainsIdentifiersAndMetadata() {
        val book = ContentBook("qq", "51664274", "测试书名", "作者", "https://example.org/cover.jpg", "简介")
        assertEquals(book, ContentCodec.bookFromJson(ContentCodec.bookJson(book)))
    }
    @Test fun unknownBookSourcesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ContentCodec.bookFromJson("""{"source":"bad","id":"1","title":"书"}""") }
    }
    @Test fun localSongRoundTripRetainsDocumentPermissionUri() {
        val song = ContentSong("local", "local-id", "旋律", "作者", "专辑", durationMs = 4000, uri = "content://documents/audio/1")
        assertEquals(song, ContentCodec.songFromJson(ContentCodec.songJson(song)))
    }
    @Test fun localSongCannotReopenArbitraryFilesystemPaths() {
        val song = ContentSong("local", "bad-id", "曲目", uri = "file:///data/private")
        assertThrows(IllegalArgumentException::class.java) { ContentCodec.songFromJson(ContentCodec.songJson(song)) }
    }
    @Test fun onlineSongFavouritesDoNotNeedResolvedAudioUrls() {
        val song = ContentSong("netease", "3372049929", "曲目", "歌手")
        val restored = ContentCodec.songFromJson(ContentCodec.songJson(song))
        assertEquals("", restored.uri)
        assertEquals(song.key, restored.key)
    }
    @Test fun qqSearchUsesTitleAndIntroInsteadOfWholeCardText() {
        val html = """<div class="result-list"><a title="测试小说" href="//book.qq.com/book-detail/51664274"><h4 class="title">测试<span>小说</span></h4><p class="intro">一段简介</p></a><a href="//book.qq.com/book-detail/51664274" title="测试小说">同书重复入口</a><a href="/book-detail/not-a-number" title="无效">无效</a></div>"""
        val books = ContentCodec.parseQqSearch(html)
        assertEquals(1, books.size)
        assertEquals("测试小说", books.single().title)
        assertEquals("一段简介", books.single().description)
        assertTrue(books.single().cover.endsWith("/274/51664274/t5_51664274.jpg"))
    }
    @Test fun qqCatalogUsesCompleteDirectoryDeduplicatesAndSorts() {
        val html = """<a href="/book-read/1/999" title="最新章节">最新章节</a><ul class="book-dir"><li><a href="//book.qq.com/book-read/1/2"><span class="name">第二章</span></a><i class="lock"></i></li><li><a href="/book-read/1/1"><span class="name">第一章</span></a></li><li><a href="/book-read/1/1"><span class="name">第一章</span></a></li><li><a href="/book-read/2/3">另一书籍</a></li></ul>"""
        val chapters = ContentCodec.parseQqCatalog(html, "1")
        assertEquals(listOf("1", "2"), chapters.map { it.id })
        assertFalse(chapters[0].locked)
        assertTrue(chapters[1].locked)
        assertEquals("第二章", chapters[1].title)
    }
    @Test fun qqChapterDoesNotMixRecommendationsIntoBody() {
        val paragraph = "公开正文内容。".repeat(20)
        val html = """<div id="article" class="chapter-content"><p>$paragraph</p><p>第二段正文。</p></div><section><p>这是推荐书介绍</p></section>"""
        val body = ContentCodec.parseQqChapter(html)
        assertTrue(body.startsWith(paragraph))
        assertTrue(body.contains("第二段正文。"))
        assertFalse(body.contains("推荐"))
    }
    @Test fun qqErrorAndPaywallPagesAreNotReportedAsReadable() {
        assertThrows(IllegalStateException::class.java) { ContentCodec.parseQqChapter("<p>页面不存在</p><p>推荐内容</p>") }
        assertThrows(IllegalStateException::class.java) { ContentCodec.parseQqChapter("<div id='article'><p>订阅本章</p></div>") }
    }
    @Test fun gutenbergSearchUsesBookLinksAndActualMetadata() {
        val html = """<li class="booklink"><a class="link" href="/ebooks/23962"><span class="title">西遊記 (Chinese)</span><span class="subtitle">Cheng'en Wu</span></a></li><li class="booklink"><a class="link" href="/ebooks/bookshelf/1"><span class="title">分类</span></a></li>"""
        val books = ContentCodec.parseGutenbergSearch(html)
        assertEquals(1, books.size)
        assertEquals("23962", books[0].id)
        assertEquals("Cheng'en Wu", books[0].author)
    }
    @Test fun maccmsChannelAndEpisodeSeparatorsRemainAligned() {
        val delimiter = "$$$"
        val lines = ContentCodec.parseVideoLines("html${delimiter}hls${delimiter}backup", "正片${'$'}https://media.example/play/1${delimiter}第1集${'$'}https://media.example/1.m3u8#第2集${'$'}https://media.example/2.m3u8${delimiter}全片${'$'}https://media.example/full.mp4")
        assertEquals(listOf("hls", "backup"), lines.map { it.name })
        assertEquals(listOf("第1集", "第2集"), lines[0].episodes.map { it.title })
        assertEquals("https://media.example/full.mp4", lines[1].episodes.single().url)
    }
    @Test fun missingEpisodeLabelsGetReadableNumbers() {
        val lines = ContentCodec.parseVideoLines("hls", "https://media.example/1.m3u8#${'$'}https://media.example/2.m3u8")
        assertEquals(listOf("第 1 集", "第 2 集"), lines.single().episodes.map { it.title })
    }
    @Test fun malformedEpisodeUrlsAndHtmlParsersAreNotPlayable() {
        val lines = ContentCodec.parseVideoLines("hls", "x${'$'}javascript:alert(1)#y${'$'}https://media.example/play.html#z${'$'}file:///sdcard/a.mp4#")
        assertTrue(lines.isEmpty())
    }
    @Test fun mediaDetectionUsesPathAndPreservesQueries() {
        assertTrue(ContentCodec.isDirectMedia("https://media.example/VIDEO.M3U8?token=test"))
        assertTrue(ContentCodec.isDirectMedia("https://media.example/stream.mpd"))
        assertFalse(ContentCodec.isDirectMedia("https://media.example/page?url=a.mp4"))
    }
    @Test fun vodPageParsesRealProtocolFieldsAndSkipsInvalidEntries() {
        val entry = JSONObject().put("vod_id", 20).put("vod_name", "电影 &amp; 剧集").put("type_name", "剧情片").put("vod_year", "2024")
            .put("vod_pic", "https://example.org/cover.jpg").put("vod_content", "<p>真实简介</p>").put("vod_play_from", "hls")
            .put("vod_play_url", "正片${'$'}https://media.example/film.m3u8")
        val raw = JSONObject().put("code", 1).put("pagecount", 2).put("list", JSONArray().put(entry).put(JSONObject().put("vod_id", 21))).toString()
        val page = ContentCodec.parseVod(raw, "360", 1)
        assertTrue(page.hasNext)
        assertEquals(1, page.items.size)
        assertEquals("电影 & 剧集", page.items.single().title)
        assertEquals("真实简介", page.items.single().description)
        assertEquals("20", page.items.single().id)
    }
    @Test fun sourceErrorsDoNotBecomeEmptySuccessfulVideoPages() {
        assertThrows(IllegalArgumentException::class.java) { ContentCodec.parseVod("""{"code":0,"msg":"维护中"}""", "360", 1) }
        assertThrows(IllegalStateException::class.java) { ContentCodec.parseVod("""{"code":1}""", "360", 1) }
    }
    @Test fun emptyVodPageIsValidAndTerminatesPagination() {
        val page = ContentCodec.parseVod("""{"code":1,"pagecount":1,"list":[]}""", "360", 1)
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasNext)
    }
    @Test fun neteaseSearchRetainsLongIdsArtistAlbumAndPagination() {
        val raw = """{"code":200,"result":{"songCount":21,"songs":[{"id":3372049929,"name":"曲名","duration":196623,"artists":[{"name":"歌手甲"},{"name":"歌手乙"}],"album":{"name":"专辑","picUrl":"https://example.org/cover.jpg"}}]}}"""
        val page = ContentCodec.parseNetease(raw, 1)
        val song = page.items.single()
        assertEquals("3372049929", song.id)
        assertEquals("歌手甲 / 歌手乙", song.artist)
        assertEquals(196623L, song.durationMs)
        assertTrue(page.hasNext)
    }
    @Test fun neteaseAlternativeArAlFieldsAreSupported() {
        val raw = """{"code":200,"result":{"songs":[{"id":1,"name":"曲名","dt":5000,"ar":[{"name":"歌手"}],"al":{"name":"专辑"}}]}}"""
        val song = ContentCodec.parseNetease(raw, 1).items.single()
        assertEquals("歌手", song.artist)
        assertEquals(5000L, song.durationMs)
    }
    @Test fun emptyNeteaseSearchIsValid() {
        val page = ContentCodec.parseNetease("""{"code":200,"result":{"songCount":0}}""", 1)
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasNext)
    }
    @Test fun musicSearchServiceErrorsAreExplicit() { assertThrows(IllegalArgumentException::class.java) { ContentCodec.parseNetease("""{"code":403}""", 1) } }
    @Test fun neteasePublicAudioAddressUsesHttps() {
        assertEquals("https://media.example/song.mp3", ContentCodec.neteaseStream("""{"code":200,"data":[{"code":200,"url":"http://media.example/song.mp3"}]}"""))
    }
    @Test fun unavailableSongsAreNotReplacedWithSampleAudio() {
        assertThrows(IllegalArgumentException::class.java) { ContentCodec.neteaseStream("""{"code":200,"data":[{"code":404,"url":null}]}""") }
        assertThrows(IllegalStateException::class.java) { ContentCodec.neteaseStream("""{"code":200,"data":[]}""") }
    }
    @Test fun upstreamKuwoQuotedObjectFormatIsParsedWithoutEvaluation() {
        val response = "{'TOTAL':'1','abslist':[{'MUSICRID':'MUSIC_91637031','SONGNAME':'曲名'}]}"
        assertEquals("MUSIC_91637031", JSONObject(response).getJSONArray("abslist").getJSONObject(0).getString("MUSICRID"))
    }
}
