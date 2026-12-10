package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Test

class VideoParseCodecTest {
    @Test fun missingNativeLibraryIsReportedWithoutExposingItsRawLinkageFailure() {
        val message = VideoParseEngine.errorMessage(NoClassDefFoundError("native dependency unavailable"))
        assertTrue(message.contains("无法加载"))
        assertFalse(message.contains("native dependency unavailable"))
    }

    @Test fun nativeLoadingAndStaticInitializationHaveDifferentRecoveryMessages() {
        val native = VideoParseEngine.errorMessage(UnsatisfiedLinkError("/private/library.so token=private"))
        val init = VideoParseEngine.errorMessage(ExceptionInInitializerError("private initializer input"))
        assertTrue(native.contains("UnsatisfiedLinkError"))
        assertTrue(init.contains("初始化失败"))
        assertNotEquals(native, init)
        assertFalse(native.contains("/private"))
        assertFalse(native.contains("token=private"))
        assertFalse(init.contains("private initializer input"))
    }

    @Test fun shareTextExtractsHttpLinkWithoutChinesePunctuation() {
        assertEquals("https://v.douyin.com/abcd/", VideoParseCodec.link("复制这段打开看看 https://v.douyin.com/abcd/。"))
        assertEquals("https://example.org/watch?a=1&b=2", VideoParseCodec.link("https://example.org/watch?a=1&b=2"))
    }
    @Test fun downloadedLinksNeverPermitLocalFilesOrEmbeddedCredentials() {
        listOf("file:///data/data/app/private", "javascript:alert(1)", "https://user:pass@example.org/video", "https:///broken").forEach { value ->
            assertFalse(value, VideoParseCodec.validUrl(value))
        }
        assertTrue(VideoParseCodec.validUrl("https://media.example.org/video.mp4?signature=example"))
    }
    @Test fun dashFormatsKeepAudioAndVideoSeparateForCorrectMergeSelection() {
        val result = VideoParseCodec.ytdlp("""{"title":"sample","extractor_key":"Test","duration":12,"formats":[
          {"format_id":"140","url":"https://example.org/audio.m4a","ext":"m4a","vcodec":"none","acodec":"aac"},
          {"format_id":"137","url":"https://example.org/video.mp4","ext":"mp4","height":1080,"vcodec":"h264","acodec":"none"},
          {"format_id":"18","url":"https://example.org/combined.mp4","ext":"mp4","vcodec":"h264","acodec":"aac","http_headers":{"Referer":"https://example.org/"}}
        ]}""", "https://example.org/watch/1")
        assertEquals(3, result.formats.size)
        assertFalse(result.formats[0].hasVideo)
        assertFalse(result.formats[1].hasAudio)
        assertEquals("18", result.preview?.id)
        assertEquals("https://example.org/", result.preview?.headers?.get("Referer"))
    }
    @Test fun drmAndLocalFormatUrlsAreExcluded() {
        val result = VideoParseCodec.ytdlp("""{"formats":[
          {"format_id":"locked","url":"https://example.org/locked","has_drm":true,"vcodec":"h264","acodec":"aac"},
          {"format_id":"local","url":"file:///private","vcodec":"h264","acodec":"aac"},
          {"format_id":"ok","url":"https://example.org/video.mp4","vcodec":"h264","acodec":"aac"}
        ]}""", "https://example.org/watch")
        assertEquals(listOf("ok"), result.formats.map { it.id })
    }
    @Test fun rootDrmFlagCannotFallBackToDirectMedia() {
        assertFails { VideoParseCodec.ytdlp("""{"has_drm":true,"url":"https://example.org/locked.mp4"}""", "https://example.org/watch") }
    }
    @Test fun playlistsAndMetadataWithoutMediaFailClearly() {
        assertFails { VideoParseCodec.ytdlp("""{"_type":"playlist","entries":[{"title":"one"}]}""", "https://example.org/list") }
        assertFails { VideoParseCodec.ytdlp("""{"title":"no video"}""", "https://example.org/no-video") }
    }
    @Test fun remoteHeadersCannotInjectNewLinesOrStoredCredentials() {
        val result = VideoParseCodec.headers(org.json.JSONObject("""{"Referer":"https://example.org/","Cookie":"session=secret","Authorization":"Bearer secret","User-Agent":"test\r\nInjected: true"}"""))
        assertEquals(mapOf("Referer" to "https://example.org/"), result)
    }
    @Test fun douyinSharePageSupportsBothVideosAndOriginalImageLists() {
        val raw = """<script>window._ROUTER_DATA = {"loaderData":{"video_(id)/page":{"videoInfoRes":{"item_list":[{"desc":"image post","author":{"nickname":"tester"},"images":[{"url_list":["https://example.org/1.webp"]},{"url_list":["https://example.org/2.webp"]}]}]}}}};</script>"""
        val result = VideoParseCodec.douyin(raw, "https://www.iesdouyin.com/share/video/1/")
        assertEquals("tester", result?.author)
        assertEquals(2, result?.images?.size)
        assertTrue(result?.formats?.isEmpty() == true)
    }
    private fun assertFails(block: () -> Unit) {
        try { block(); fail("Expected readable extraction failure") } catch (_: IllegalArgumentException) { } catch (_: IllegalStateException) { }
    }
}
