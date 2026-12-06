package app.xingchen.toolbox.features

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TempMailCodecTest {
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected validation failure") }
        catch (error: IllegalArgumentException) { assertTrue(error.message?.isNotBlank() == true) }
    }

    @Test fun normalizesOnlyDomainAndRejectsMalformedAddresses() {
        assertEquals("Test.Name+tag@example.com", TempMailCodec.address(" Test.Name+tag@EXAMPLE.COM "))
        listOf("missing", "a@", "a@b", "a@@example.com", "a\n@example.com", "a b@example.com", "a..b@example.com",
            ".a@example.com", "a@example-.com", "a@-example.com", "a@example.com/path").forEach { value ->
            rejects { TempMailCodec.address(value) }
        }
    }

    @Test fun prefixSupportsPastedAddressWithoutAppendingItsDomain() {
        assertEquals("hello_123", TempMailCodec.prefix("hello_123@EXAMPLE.COM"))
        rejects { TempMailCodec.prefix("../escape") }
        rejects { TempMailCodec.prefix("x".repeat(65)) }
    }

    @Test fun originalDomainsUsesPublicDomainsAndRejectsHtml() {
        val input = """{"domains":[{"name":"EXAMPLE.COM","type":"public"},{"name":"private.example","type":"premium"},{"name":"bad/path","type":"public"}]}"""
        assertEquals(listOf("example.com"), TempMailCodec.originalDomains(input))
        rejects { TempMailCodec.originalDomains("<html>challenge</html>") }
        rejects { TempMailCodec.originalDomains("""{"domains":[]}""") }
    }

    @Test fun generatedOriginalMailboxRequiresAddressAndCredential() {
        assertEquals("hello@example.com" to "unit-test-placeholder", TempMailCodec.originalCreated(
            """{"email":"hello@example.com","token":"unit-test-placeholder"}"""))
        rejects { TempMailCodec.originalCreated("""{"email":"hello@example.com"}""") }
        assertFalse(TempMailbox("test", TempMailProvider.ORIGINAL, "hello@example.com", "unit-test-placeholder").toString().contains("placeholder"))
    }

    @Test fun ymDomainsComeFromActualDomainSelectOnly() {
        val html = """<option value="unrelated.example">noise</option><select id="domain" class="form-control"><option value="first.example">first</option><option value='SECOND.EXAMPLE'>second</option></select>"""
        assertEquals(listOf("first.example", "second.example"), TempMailCodec.ymDomains(html))
        rejects { TempMailCodec.ymDomains("<html>No domain select</html>") }
    }

    @Test fun ymHomepageInboxReallyHasNoSuccessField() {
        assertEquals(emptyList<TempMailMessage>(), TempMailCodec.ymMessages("""{"emails":[]}""", generatedInbox = true))
        rejects { TempMailCodec.ymMessages("""{"emails":[]}""") }
        assertEquals(emptyList<TempMailMessage>(), TempMailCodec.ymMessages("""{"success":true,"emails":[]}"""))
        rejects { TempMailCodec.ymMessages("""{"success":false,"error":"未激活邮箱"}""", generatedInbox = true) }
    }

    @Test fun ymCreationAndSessionParsingNeverUsePreviousSession() {
        assertEquals("new@example.com", TempMailCodec.ymCreated("""{"success":true,"mailbox":{"fullAddress":"new@example.com"},"emails":[]}"""))
        assertEquals("abcdefghijklmnop1234", TempMailCodec.ymMonitorSession("<script>const sessionId = 'abcdefghijklmnop1234';</script>"))
        rejects { TempMailCodec.ymMonitorSession("<html>session unavailable</html>") }
        rejects { TempMailCodec.ymCreated("""{"success":false,"mailbox":{"fullAddress":"new@example.com"}}""") }
    }

    @Test fun originalMessagesConvertHtmlAndPreferExplicitPlainText() {
        val messages = TempMailCodec.originalMessages("""[
          {"id":"2","from":"sender@example.com","to":"new@example.com","subject":"确认","body_text":"验证码：123456","body_html":"<b>Wrong 888888</b>","created_at":"2026-12-06T08:00:00Z"},
          {"id":"1","from":"sender@example.com","subject":"html","body_html":"<p>Hello &amp; welcome</p><script>network()</script>","created_at":"2026-12-05T08:00:00Z"}
        ]""")
        assertEquals(listOf("2", "1"), messages.map { it.id })
        assertEquals("验证码：123456", messages.first().text)
        assertEquals(listOf("123456"), messages.first().codes)
        assertEquals("Hello & welcome", messages.last().text)
    }

    @Test fun ymDetailParsesActualFieldNamesAndAttachmentNamesOnly() {
        val detail = TempMailCodec.ymDetail("""{"success":true,"email":{"_id":"mail-test","from":"sender@example.com","to":"new@example.com","subject":"Verify","text":"Security code: A1B2C3","receivedAt":"2026-12-06T08:00:00.000Z","attachments":[{"filename":"unit-test.txt","url":"https://untrusted.invalid/track"}]}}""")
        assertEquals("mail-test", detail.id)
        assertEquals("new@example.com", detail.recipient)
        assertEquals(listOf("A1B2C3"), detail.codes)
        assertEquals(listOf("unit-test.txt"), detail.attachments)
        assertTrue(detail.timestamp > 0)
    }

    @Test fun plainTextRemovesActiveElementsAndDecodesUnicodeEntities() {
        val result = TempMailCodec.plainText("""<head>hidden</head><p>验证码 &#49;&#50;&#51;&#52;&#53;&#54;</p><img src="https://track.invalid/a"><iframe>hidden</iframe><script>alert(1)</script><p>&#x1F31F; &lt;safe&gt;</p>""")
        assertTrue(result.contains("验证码 123456"))
        assertTrue(result.contains("🌟 <safe>"))
        assertFalse(result.contains("track.invalid"))
        assertFalse(result.contains("alert"))
        assertFalse(result.contains("hidden"))
    }

    @Test fun verificationCodesPreferContextAndDoNotSplitLongNumbers() {
        assertEquals(listOf("123456"), TempMailCodec.verificationCodes("验证码：123456", "订单号 987654"))
        assertEquals(emptyList<String>(), TempMailCodec.verificationCodes("Hello", "order1234567890 and 123456789012"))
        assertEquals(listOf("4820"), TempMailCodec.verificationCodes("Your verification code", "Use 4820 to continue"))
    }

    @Test fun deduplicatesIdsSkipsMissingIdsAndSortsByReceivedTime() {
        val item = JSONObject().put("_id", "same").put("subject", "hello").put("receivedAt", "2026-12-06T08:00:00Z")
        val input = JSONObject().put("success", true).put("emails", JSONArray().put(item).put(item).put(JSONObject().put("subject", "no id")))
        assertEquals(1, TempMailCodec.ymMessages(input.toString()).size)
    }

    @Test fun serviceErrorMessagesNeverEchoResponseAddressesOrTokens() {
        try {
            TempMailCodec.ymSuccess("""{"success":false,"error":"unknown private-token new@example.com"}""")
            fail("Expected service failure")
        } catch (error: IllegalArgumentException) {
            assertFalse(error.message.orEmpty().contains("private-token"))
            assertFalse(error.message.orEmpty().contains("example.com"))
        }
    }

    @Test fun boundsMalformedOrHugeResponsesAndBodyLengths() {
        rejects { TempMailCodec.originalMessages("not json") }
        rejects { TempMailCodec.ymMessages("{" + "x".repeat(TempMailCodec.MAX_RESPONSE_BYTES) + "}") }
        val obj = JSONObject().put("_id", "large").put("text", "a".repeat(TempMailCodec.MAX_BODY + 50))
        val input = JSONObject().put("success", true).put("email", obj).toString()
        assertEquals(TempMailCodec.MAX_BODY, TempMailCodec.ymDetail(input).text.length)
    }
}
