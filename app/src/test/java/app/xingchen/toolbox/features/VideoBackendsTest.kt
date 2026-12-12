package app.xingchen.toolbox.features

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test

class VideoBackendsTest {
    private fun result(name: String, url: String = "https://media.example.org/a.mp4") = ParsedVideo("https://example.org/post", "sample", provider = name, formats = listOf(ParsedVideoFormat(name, name, "mp4", url, true, true)))
    @Test fun autoStopsBeforePythonWhenApiSucceeds() = runBlocking {
        val called = mutableListOf<String>()
        val output = runVideoBackends(listOf("local", "api", "python"), false) { called += it; if (it == "local") null else result(it) }
        assertEquals(listOf("local", "api"), called)
        assertEquals(2, output.attempts.size)
        assertFalse(output.formats.single().engineRequired)
    }
    @Test fun aggregateKeepsFailuresAndDeduplicatesMedia() = runBlocking {
        val output = runVideoBackends(listOf("a", "bad", "b"), true) { if (it == "bad") error("HTTP 503") else result(it) }
        assertEquals(1, output.formats.size)
        assertEquals(3, output.attempts.size)
        assertFalse(output.attempts[1].success)
    }
    @Test fun cancellationAndParentTimeoutNeverBecomeBackendFailure() = runBlocking {
        val called = mutableListOf<String>()
        try { runVideoBackends(listOf("a", "b"), true) { called += it; throw CancellationException("cancel") }; fail() } catch (_: CancellationException) { }
        assertEquals(listOf("a"), called)
        try { withTimeout(10) { runVideoBackends(listOf("a", "b"), true) { delay(1000); result(it) } }; fail() } catch (_: CancellationException) { }
    }
    @Test fun childBackendTimeoutFallsBackButDoesNotDiscardAggregateSuccess() = runBlocking {
        val output = runVideoBackends(listOf("first", "timeout", "last"), true) {
            if (it == "timeout") withTimeout(10) { delay(1000); result(it) } else result(it)
        }
        assertEquals(3, output.attempts.size)
        assertFalse(output.attempts[1].success)
        val fallback = runVideoBackends(listOf("timeout", "api"), false) {
            if (it == "timeout") withTimeout(10) { delay(1000); result(it) } else result(it)
        }
        assertEquals("api", fallback.provider)
    }
    @Test fun kit9DocumentedVideoLinkContractMatchesObservedSuccess() {
        val value = VideoBackendJson.parse("""{"code":200,"parsing_type":"抖音","content_type":"video","data":{"video_title":"公开样本","video_link":"https://cdn.example.org/video/?mime_type=video_mp4","video_cover":"https://cdn.example.org/cover.jpg"}}""", "http://v.douyin.com/JYthvL6/", "Kit9", VideoParserConfig(VideoBackendJson.KIT9), true)
        assertEquals("公开样本", value.title)
        assertEquals(1, value.formats.size)
        assertTrue(value.images.isEmpty())
    }
    @Test fun kit9ObservedBusinessErrorsAreNotSuccess() {
        listOf(201,203,209).forEach { code ->
            try { VideoBackendJson.parse("""{"code":$code,"msg":"failure","data":"未取得数据"}""", "https://example.org/", "Kit9", VideoParserConfig(VideoBackendJson.KIT9), true); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains(code.toString())) }
        }
    }
    @Test fun successfulApiRequiresMediaAndNeverUsesCoverAsVideo() {
        val config = VideoParserConfig("https://api.example.org/?link={link}")
        val parsed = VideoBackendJson.parse("""{"code":200,"data":{"title":"test","url":"https://cdn.example.org/movie.mp4","images":["https://cdn.example.org/a.jpg"],"headers":{"Referer":"https://example.org/","Cookie":"secret"}}}""", "https://example.org/", "API", config)
        assertEquals(1, parsed.formats.size); assertEquals(1, parsed.images.size)
        assertFalse(parsed.headers.containsKey("Cookie"))
        try { VideoBackendJson.parse("""{"code":200,"data":{"cover":"https://cdn.example.org/a.jpg"}}""", "https://example.org/", "API", config); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun customPathsAndEncodedLinkAreExplicit() {
        val config = VideoParserConfig("https://api.example.org/parse?url={link}", "result.media.0.url", "result.photos", "result.caption")
        assertTrue(config.address("https://example.org/?a=1&b=2").contains("%26b%3D2"))
        val result = VideoBackendJson.parse("""{"result":{"media":[{"url":"https://cdn.example.org/a.mp4"}],"photos":[],"caption":"ok"}}""", "https://example.org/", "custom", config)
        assertEquals("ok", result.title)
    }
    @Test fun localPlatformsUseEmbeddedPublicJsonFixturesOnly() {
        val fixtures = listOf(
            Triple("https://www.kuaishou.com/short-video/1", "window.__APOLLO_STATE__", "\"photoUrl\":\"https://cdn.example.org/ks.mp4\""),
            Triple("https://www.xiaohongshu.com/explore/1", "window.__INITIAL_STATE__", "\"masterUrl\":\"https://cdn.example.org/xhs.mp4\""),
            Triple("https://weibo.com/1/2", "window.__INITIAL_STATE__", "\"stream_url_hd\":\"https://cdn.example.org/wb.mp4\"")
        )
        fixtures.forEach { (page, marker, field) ->
            val parsed = VideoPublicPageCodec.parse("<script>$marker={\"video\":{$field}};</script>", page)!!
            assertEquals(1, parsed.formats.size); assertFalse(parsed.formats.single().engineRequired)
        }
        assertNull(VideoPublicPageCodec.parse("<script>window.__INITIAL_STATE__={\"masterUrl\":\"https://cdn.example.org/x.mp4\"}</script>", "https://evilxiaohongshu.com/"))
    }
    @Test fun directDownloadRuleRejectsPlaylistsErrorsAndRequiresEngineForTracks() {
        assertFalse(VideoDownloadRules.needsEngine(result("api").formats.single()))
        assertTrue(VideoDownloadRules.needsEngine(result("api").formats.single().copy(extension = "mpd")))
        assertTrue(VideoDownloadRules.needsEngine(result("api").formats.single().copy(hasAudio = false)))
        listOf("text/html", "application/json", "application/vnd.apple.mpegurl").forEach { type -> try { VideoDownloadRules.validateDirectResponse(type, 100); fail() } catch (_: IllegalArgumentException) { } }
        listOf("<html>error", "{\"error\":1}", "#EXTM3U\n").forEach { prefix -> try { VideoDownloadRules.validatePrefix(prefix.toByteArray()); fail() } catch (_: IllegalArgumentException) { } }
    }
    @Test fun malformedDeepApiJsonIsRejectedBeforeParserRecursion() {
        try { VideoBackendJson.checkJsonDepth("[".repeat(40) + "0" + "]".repeat(40)); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun networkUrlsRejectPrivateLiteralAndCredentials() {
        listOf("https://127.0.0.1/a", "https://[::1]/a", "http://localhost/a", "https://user:pwd@example.org/a", "https://example.org/\r\nHeader:x").forEach { assertFalse(VideoParseCodec.validUrl(it)) }
        assertFalse(VideoParseCodec.hostMatches("evilbilibili.com", "bilibili.com"))
    }
}
