package app.xingchen.toolbox.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VideoDownloadRulesTest {
    @Test fun subtitleOnlySuccessFromUpstreamIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            VideoDownloadRules.completedNames(listOf("media.zh-Hans.vtt", "media.en.srt", "media.info.json"))
        }
    }

    @Test fun unmergedTracksAndTemporaryFragmentsAreNotCompletedVideo() {
        assertThrows(IllegalArgumentException::class.java) {
            VideoDownloadRules.completedNames(listOf("media.f137.mp4", "media.f140.m4a", "media.mp4.part", "media.mp4.ytdl"))
        }
    }

    @Test fun mergedMediaKeepsSubtitlesAndExcludesFragmentsAndMetadata() {
        assertEquals(setOf("media.mkv", "media.zh-Hans.vtt", "media.en.orig.srt"),
            VideoDownloadRules.completedNames(listOf("media.mkv", "media.f137.mp4", "media.zh-Hans.vtt", "media.en.orig.srt", "media.info.json", "media.jpg")))
    }

    @Test fun coverAloneCannotBecomeSuccessfulVideo() {
        assertThrows(IllegalArgumentException::class.java) { VideoDownloadRules.completedNames(listOf("media.jpg")) }
    }

    @Test fun explicitImageDownloadKeepsOnlyTheImage() {
        assertEquals(setOf("media.webp"), VideoDownloadRules.completedNames(listOf("media.webp", "media.mp4", "media.en.vtt"), imageDownload = true))
    }

    @Test fun extractedAudioMustContainAnAudioFile() {
        assertThrows(IllegalArgumentException::class.java) { VideoDownloadRules.completedNames(listOf("media.mp4", "media.en.vtt"), audioOnly = true) }
        assertEquals(setOf("media.mp3"), VideoDownloadRules.completedNames(listOf("media.mp3"), audioOnly = true))
    }
}
