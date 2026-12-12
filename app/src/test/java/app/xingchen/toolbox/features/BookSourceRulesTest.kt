package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BookSourceRulesTest {
    private val id = "user-12345678-1234-1234-1234-123456789abc"
    private fun htmlSource() = JSONObject()
        .put("id", id).put("bookSourceName", "示例书库").put("bookSourceUrl", "https://example.org/")
        .put("searchUrl", "/search?q={{key}}&page={{page}}")
        .put("ruleSearch", JSONObject().put("bookList", ".book").put("name", "h2@text").put("bookUrl", "a@href")
            .put("author", ".author@text").put("coverUrl", "img@src").put("nextPage", "a.next@href"))
        .put("ruleBookInfo", JSONObject().put("name", "h1@text").put("tocUrl", ".catalog@href"))
        .put("ruleToc", JSONObject().put("chapterList", ".chapters li").put("chapterName", "a@text").put("chapterUrl", "a@href").put("isVip", ".vip"))
        .put("ruleContent", JSONObject().put("content", "#content"))
    private fun jsonSource() = htmlSource()
        .put("ruleSearch", JSONObject().put("bookList", "$.books[*]").put("name", "$.title").put("bookUrl", "$.url").put("author", "$.author"))
        .put("ruleBookInfo", JSONObject().put("init", "$.book").put("name", "$.name").put("tocUrl", "$.toc"))
        .put("ruleToc", JSONObject().put("chapterList", "$.chapters[*]").put("chapterName", "$.name").put("chapterUrl", "$.url").put("isVip", "$.paid"))
        .put("ruleContent", JSONObject().put("content", "$.content"))
    private fun imported(source: JSONObject = htmlSource()) = BookSourceRules.parseImport(source.toString()).single()
    private fun htmlRules() = imported().rules!!
    private fun jsonRules() = imported(jsonSource()).rules!!

    @Test fun importsSupportedShapesWithoutActivatingOrChangingStableSourceId() {
        val source = htmlSource().put("enabled", true)
        val raw = source.toString()
        listOf(raw, "[$raw]", """{"version":1,"sources":[$raw]}""").forEach { input ->
            val entry = BookSourceRules.parseImport(input).single()
            assertEquals(id, entry.source.id)
            assertEquals(ContentProtocol.BOOK_SOURCE_RULES, entry.source.protocol)
            assertEquals(ContentSourceSupport.SUPPORTED, entry.source.support)
            assertFalse(entry.source.builtIn)
            assertFalse(entry.source.enabled)
            assertFalse(entry.source.defaultEnabled)
            assertNotNull(entry.rules)
        }
    }

    @Test fun generatedIdsRemainStableAcrossMetadataAndEntryOrderChanges() {
        val first = htmlSource().apply { remove("id") }
        val original = imported(first)
        val renamed = imported(JSONObject(first.toString()).put("bookSourceName", "新名称").put("bookSourceComment", "说明"))
        assertTrue(ContentSourceCodec.isCustomId(original.source.id))
        assertEquals(original.source.id, renamed.source.id)
        assertNotEquals(original.source.id, imported(first.put("searchUrl", "/another?q={{key}}" )).source.id)
    }

    @Test fun normalizedConfigurationRoundTripsOnlySupportedFieldsAndOriginalId() {
        val entry = imported(htmlSource().put("bookSourceComment", "<b>公开目录</b>").put("unrelatedMetadata", "do not persist"))
        val stored = BookSourceRules.parseStored(entry.normalizedJson)
        assertEquals(entry.rules, stored)
        assertFalse(entry.normalizedJson.contains("unrelatedMetadata"))
        assertFalse(JSONObject(entry.normalizedJson).getBoolean("enabled"))
        assertEquals(id, JSONObject(entry.normalizedJson).getString("id"))
        assertEquals("公开目录", entry.source.description)
    }

    @Test fun normalizedRulesRoundTripThroughSourceCodecDisabledAndBoundToTheirMetadata() {
        val rule = imported()
        val outer = JSONObject().put("id", rule.source.id).put("name", rule.source.name).put("url", rule.source.url)
            .put("description", rule.source.description).put("protocol", ContentProtocol.BOOK_SOURCE_RULES.name)
            .put("enabled", true).put("ruleJson", rule.normalizedJson)
        val payload = JSONObject().put("version", 1).put("sources", JSONArray().put(outer)).toString()
        val restored = ContentSourceCodec.parseImport(payload).single()
        assertEquals(rule.source.id, restored.id)
        assertEquals(rule.normalizedJson, restored.ruleJson)
        assertFalse(restored.enabled)
        assertFalse(restored.defaultEnabled)

        // External import remains disabled, while persisted enabled state survives reload.
        val persisted = ContentSourceCodec.json(restored.copy(enabled = true)).toString()
        val reloaded = ContentSourceCodec.parseStored(persisted).single()
        assertTrue(reloaded.enabled)
        assertEquals(rule.normalizedJson, reloaded.ruleJson)
        assertFalse(ContentSourceCodec.parseImport(persisted).single().enabled)

        val alternate = imported(htmlSource().put("id", "user-aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa").put("searchUrl", "/catalog?q={{key}}"))
        val alternateSource = alternate.source.copy(ruleJson = alternate.normalizedJson)
        val restoredSource = restored.copy(ruleJson = rule.normalizedJson)
        assertNotEquals(ContentSourceCodec.identity(restoredSource), ContentSourceCodec.identity(alternateSource))
        val mismatched = JSONObject(outer.toString()).put("url", "https://other.example/")
        assertThrows(IllegalArgumentException::class.java) {
            ContentSourceCodec.parseImport(JSONObject().put("version", 1).put("sources", JSONArray().put(mismatched)).toString())
        }
    }

    @Test fun rejectsMalformedStrictJsonDuplicateKeysAndTrailingCode() {
        listOf("", "{'name':'single'}", "{name:bare}", "{\"x\":1,}", "[1,]", "{\"x\":1,\"x\":2}", "{};alert(1)", "{\"x\":01}", "{\"x\":NaN}", "{\"x\":\"bad\\x20\"}").forEach { input ->
            assertThrows(IllegalArgumentException::class.java) { BookSourceRules.parseImport(input) }
        }
        assertThrows(Exception::class.java) { BookSourceRules.parseImport("[]") }
        assertThrows(Exception::class.java) { BookSourceRules.parseImport("[false]") }
        assertThrows(Exception::class.java) { BookSourceRules.parseImport("""{"version":"1","sources":[]}""") }
    }

    @Test fun importByteCountArrayCountAndNestingAreBoundedBeforeObjectParsing() {
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.parseImport("说".repeat(BookSourceRules.MAX_IMPORT_BYTES / 2)) }
        val oversized = JSONArray().apply { repeat(51) { put(htmlSource().put("id", "user-00000000-0000-0000-0000-${it.toString().padStart(12, '0')}")) } }
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.parseImport(oversized.toString()) }
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.parseImport("[".repeat(45) + "{}" + "]".repeat(45)) }
        val duplicate = htmlSource().toString()
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.parseImport("[$duplicate,$duplicate]") }
    }

    @Test fun privateOrExecutableSourcesHaveExplicitDisabledClassificationWithoutPayloadExport() {
        val script = imported(htmlSource().put("ruleContent", JSONObject().put("content", "@js:java.ajax(result)")))
        assertEquals(ContentSourceSupport.NEEDS_SCRIPT, script.source.support)
        val login = imported(htmlSource().put("loginUrl", "https://example.org/login"))
        assertEquals(ContentSourceSupport.NEEDS_LOGIN, login.source.support)
        val headers = imported(htmlSource().put("header", "{\"User-Agent\":\"custom\"}"))
        assertEquals(ContentSourceSupport.PRIVATE_CONFIGURATION, headers.source.support)
        val cookies = imported(htmlSource().put("cookies", "synthetic-test-cookie"))
        assertEquals(ContentSourceSupport.PRIVATE_CONFIGURATION, cookies.source.support)
        val signed = imported(htmlSource().put("searchUrl", "/search?%74oken=synthetic&q={{key}}"))
        assertEquals(ContentSourceSupport.PRIVATE_CONFIGURATION, signed.source.support)
        listOf(script, login, headers, cookies, signed).forEach { entry ->
            assertFalse(entry.source.canEnable)
            assertFalse(entry.source.enabled)
            assertNull(entry.rules)
            assertEquals("", entry.normalizedJson)
            assertFalse(entry.source.supportReason.contains("synthetic"))
        }
    }

    @Test fun postBodiesAndInlineRequestOptionsAreNeverAccepted() {
        val sources = listOf(
            htmlSource().put("searchMethod", "POST"),
            htmlSource().put("method", "POST"),
            htmlSource().put("searchBody", "q={{key}}"),
            htmlSource().put("searchUrl", "/search,{\"method\":\"POST\",\"body\":\"q={{key}}\"}")
        )
        sources.forEach { assertNull(imported(it).rules) }
        val rules = htmlRules().copy(searchMethod = "POST", searchBody = "q=test")
        assertNotNull(rules.incompatibility())
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.searchUrl(rules, "test", 1) }
    }

    @Test fun everyRegexReplacementSyntaxAndComplexStageIsClassifiedUnsupported() {
        listOf("#content##<[^>]+>", "#content##\\s+", "#content##(a+)+$##", "#content##literal##new").forEach { rule ->
            assertThrows(IllegalArgumentException::class.java) { BookSourceRules.checkRule(rule) }
            assertEquals(ContentSourceSupport.UNSUPPORTED_RULES,
                imported(htmlSource().put("ruleContent", JSONObject().put("content", rule))).source.support)
        }
        val paginated = htmlSource().getJSONObject("ruleToc").put("nextTocUrl", ".next@href")
        assertNull(imported(htmlSource().put("ruleToc", paginated)).rules)
    }

    @Test fun incompleteAndInvalidSourcesDoNotOverwriteBuiltInIds() {
        val missing = htmlSource().apply { remove("ruleContent") }
        assertEquals(ContentSourceSupport.INCOMPLETE, imported(missing).source.support)
        assertEquals(ContentSourceSupport.UNSUPPORTED_RULES, imported(htmlSource().put("id", "qq")).source.support)
        assertEquals(ContentSourceSupport.UNSUPPORTED_RULES, imported(htmlSource().put("bookSourceType", 1)).source.support)
    }

    @Test fun urlTemplatesEncodeKeywordAsDataAndCannotExpandExpressionsOrMoveAuthority() {
        assertEquals("https://example.org/search?q=%E7%BA%A2%E6%A5%BC%26admin%3D1&page=2", BookSourceRules.searchUrl(htmlRules(), "红楼&admin=1", 2))
        listOf("/search?q={{key + 1}}", "/{{java.md5Encode(key)}}", "https://{{key}}/search").forEach { url ->
            assertNull(imported(htmlSource().put("searchUrl", url)).rules)
        }
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.searchUrl(htmlRules(), "book", 0) }
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.searchUrl(htmlRules(), "book", 1001) }
    }

    @Test fun onlyPublicHttpDomainLinksAreResolvedAndContentsStayWithinOrigin() {
        listOf("file:///etc/passwd", "javascript:alert(1)", "https://user:pass@example.org/a", "https://127.0.0.1/a", "http://localhost/a", "https://example.local/a", "https://example.org:8443/a", "https://example.org/a?signature=synthetic").forEach { value ->
            assertThrows(Exception::class.java) { BookSourceRules.publicUrl(value) }
        }
        assertEquals("https://example.org/book/one", BookSourceRules.resolve("https://example.org/catalog/list", "../book/one#top"))
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.resolve("https://example.org/", "https://other.example/one") }
        assertEquals("https://covers.example/one.jpg", BookSourceRules.resolve("https://example.org/", "https://covers.example/one.jpg", false))
    }

    @Test fun htmlSearchPreservesMetadataResolvesLinksAndHasStableRoundTrippableBookIds() {
        val html = """<div class="book"><h2>红楼梦</h2><a href="/book/1">详情</a><span class="author">曹雪芹</span><img src="/cover/1.jpg"></div><a class="next" href="?page=2">下一页</a>"""
        val document = BookSourceRules.document(html, "https://example.org/search?q=book")
        val page = BookSourceRules.search(document, htmlRules(), 1)
        val book = page.items.single()
        assertTrue(page.hasNext)
        assertEquals("红楼梦", book.title)
        assertEquals("曹雪芹", book.author)
        assertEquals("https://example.org/book/1", book.textUrl)
        assertEquals("https://example.org/cover/1.jpg", book.cover)
        assertEquals(ContentCodec.digest(book.textUrl), book.id)
        assertEquals(book, ContentCodec.bookFromJson(ContentCodec.bookJson(book)))
        assertFalse(BookSourceRules.search(BookSourceRules.document(html.substringBefore("<a class=\"next\""), document.url), htmlRules(), 1).hasNext)
    }

    @Test fun pagePlaceholderDoesNotPretendToProveAnotherResultsPageExists() {
        val rules = htmlRules().copy(search = htmlRules().search - "nextPage")
        val doc = BookSourceRules.document("<div class='book'><h2>书</h2><a href='/one'>详情</a></div>", "https://example.org/search")
        assertFalse(BookSourceRules.search(doc, rules, 1).hasNext)
        assertTrue(BookSourceRules.search(BookSourceRules.document("<p>没有结果</p>", doc.url), rules, 1).items.isEmpty())
    }

    @Test fun explicitJsonNextPageFalseRemainsFalse() {
        val source = jsonSource().apply { getJSONObject("ruleSearch").put("nextPage", "$.hasNext") }
        val rules = imported(source).rules!!
        val document = BookSourceRules.document("""{"books":[],"hasNext":false}""", "https://example.org/search")
        assertFalse(BookSourceRules.search(document, rules, 1).hasNext)
        assertTrue(BookSourceRules.search(BookSourceRules.document("""{"books":[],"hasNext":true}""", document.url), rules, 1).hasNext)
    }

    @Test fun htmlDetailsAndCatalogRetainOrderMarkEmptyVipIconsAndRemoveDuplicateChapters() {
        val rules = htmlRules()
        val book = ContentBook(id, "one", "旧标题", textUrl = "https://example.org/book/1")
        val info = BookSourceRules.info(BookSourceRules.document("<h1>新标题</h1><a class='catalog' href='/toc/1'>目录</a>", book.textUrl), rules, book)
        assertEquals("新标题", info.book.title)
        assertEquals("https://example.org/toc/1", info.tocUrl)
        val html = """<ol class="chapters"><li><a href="/ch/2">第一章</a></li><li><a href="/ch/1">第二章</a><i class="vip"></i></li><li><a href="/ch/2">重复</a></li></ol>"""
        val chapters = BookSourceRules.catalog(BookSourceRules.document(html, info.tocUrl), rules)
        assertEquals(listOf("第一章", "第二章"), chapters.map { it.title })
        assertFalse(chapters[0].locked)
        assertTrue(chapters[1].locked)
        assertEquals(ContentCodec.digest("https://example.org/ch/2"), chapters[0].id)
    }

    @Test fun jsonSearchInfoAndCatalogUseOnlyFieldIndexAndWildcardRules() {
        val rules = jsonRules()
        val doc = BookSourceRules.document("""{"books":[{"title":"故事","url":"/books/1","author":"作者"}]}""", "https://example.org/search")
        val book = BookSourceRules.search(doc, rules, 1).items.single()
        val info = BookSourceRules.info(BookSourceRules.document("""{"book":{"name":"完整书名","toc":"/toc/1"}}""", book.textUrl), rules, book)
        assertEquals("完整书名", info.book.title)
        val chapters = BookSourceRules.catalog(BookSourceRules.document("""{"chapters":[{"name":"一","url":"/one","paid":false},{"name":"二","url":"/two","paid":true}]}""", info.tocUrl), rules)
        assertEquals(listOf(false, true), chapters.map { it.locked })
        assertEquals("作者", book.author)
    }

    @Test fun jsonPathSupportsBoundedRecursiveFieldAndQuotedKeysWithoutEvaluation() {
        val doc = BookSourceRules.document("""{"data":{"rows":[{"title":"一"},{"title":"二"}]},"rows":[{"title":"三"}]}""", "https://example.org/a")
        assertEquals(3, BookSourceRules.select(doc, "$..rows[*]").size)
        assertEquals("一", BookSourceRules.text(doc, "$.data['rows'][0].title"))
        listOf("$.rows[?(@.paid==false)]", "$.rows[0:3]", "$.rows[-1]", "$..*").forEach { path ->
            assertThrows(Exception::class.java) { BookSourceRules.checkRule(path) }
        }
    }

    @Test fun readingCssChainsAndKnownAttributesWorkButRegexAndRecursivePseudosDoNot() {
        val doc = BookSourceRules.document("<div class='book'><h2>第一本</h2></div><div class='book'><h2>第二本</h2></div>", "https://example.org/a")
        assertEquals("第二本", BookSourceRules.text(doc, "class.book.1@tag.h2@text"))
        assertEquals("第一本", BookSourceRules.text(doc, "class.book.0@tag.h2@text"))
        listOf("a:matches((a+)+$)", "div:has(a)", "a[href~=(a+)+$]", "a:contains(test)", "a:matchText", "\\61:matches(a)").forEach { css ->
            assertThrows(Exception::class.java) { BookSourceRules.checkRule(css) }
        }
    }

    @Test fun fallbacksAndMergesAreBoundedAndDoNotMaskUnsafeAlternativeRules() {
        val doc = BookSourceRules.document("<p class='one'>第一段</p><p class='two'>第二段</p>", "https://example.org/a")
        assertEquals("第一段", BookSourceRules.text(doc, ".missing@text||.one@text"))
        assertEquals("第一段\n第二段", BookSourceRules.text(doc, ".one@text&&.two@text"))
        assertThrows(Exception::class.java) { BookSourceRules.select(doc, ".one@text||@js:evil()") }
        assertThrows(Exception::class.java) { BookSourceRules.select(doc, (1..5).joinToString("||") { ".one" }) }
    }

    @Test fun templateJsonFieldsAreEncodedAndInformationFromOtherSourcesIsRejected() {
        val doc = BookSourceRules.document("""{"id":"one&admin=1"}""", "https://example.org/a")
        assertEquals("https://example.org/book?id=one%26admin%3D1", BookSourceRules.ruleUrl(doc, "/book?id={{$.id}}"))
        assertThrows(Exception::class.java) { BookSourceRules.info(doc, jsonRules(), ContentBook("qq", "1", "错误来源")) }
        val external = BookSourceRules.document("<p>body</p>", "https://other.example/a")
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.search(external, htmlRules(), 1) }
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.catalog(external, htmlRules()) }
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.body(external, htmlRules()) }
    }

    @Test fun bodyRetainsParagraphBreaksRemovesMarkupAndRejectsLoginOrMissingText() {
        val html = """<div id="content"><p>第一段正文在这里，足够长的公开章节内容。</p><p>第二段正文<br>下一行文字。</p><script>doNotExecute()</script><nav>导航不属于正文</nav></div>"""
        val body = BookSourceRules.body(BookSourceRules.document(html, "https://example.org/ch/1"), htmlRules())
        assertTrue(body.contains("第一段正文"))
        assertTrue(body.contains("第二段正文"))
        assertTrue(body.contains("\n\n"))
        assertFalse(body.contains("doNotExecute"))
        assertFalse(body.contains("导航不属于正文"))
        assertThrows(Exception::class.java) { BookSourceRules.body(BookSourceRules.document("<p>无正文</p>", "https://example.org/a"), htmlRules()) }
        assertThrows(Exception::class.java) { BookSourceRules.body(BookSourceRules.document("<div id='content'>请先登录后阅读，当前内容需要订阅后方可阅读全文。</div>", "https://example.org/a"), htmlRules()) }
    }

    @Test fun jsonBodyIsRenderedAsTextWithoutRunningEmbeddedHtmlScripts() {
        val content = JSONObject().put("content", "<p>这是一段足够长的公开正文，展示 JSON 章节与 HTML 片段兼容。</p><script>ignore()</script>").toString()
        val body = BookSourceRules.body(BookSourceRules.document(content, "https://example.org/ch/1"), jsonRules())
        assertTrue(body.startsWith("这是一段"))
        assertFalse(body.contains("ignore"))
    }

    @Test fun responseSizeNestingAndSearchCardinalityHaveExplicitLimits() {
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.document("x".repeat(BookSourceRules.MAX_RESPONSE_BYTES + 1), "https://example.org/a") }
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.document("[".repeat(45) + "0" + "]".repeat(45), "https://example.org/a") }
        val books = JSONArray().apply { repeat(501) { put(JSONObject().put("title", "书$it").put("url", "/$it")) } }
        val doc = BookSourceRules.document(JSONObject().put("books", books).toString(), "https://example.org/search")
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.search(doc, jsonRules(), 1) }
    }

    @Test fun unparseableOrCrossOriginRowsAreNotReportedAsSuccessfulBookResults() {
        val doc = BookSourceRules.document("""{"books":[{"title":"错误链接","url":"https://other.example/one"}]}""", "https://example.org/search")
        assertThrows(IllegalArgumentException::class.java) { BookSourceRules.search(doc, jsonRules(), 1) }
        val empty = BookSourceRules.document("""{"books":[]}""", doc.url)
        assertTrue(BookSourceRules.search(empty, jsonRules(), 1).items.isEmpty())
    }
}
