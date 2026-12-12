package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Test

class PublicContentCodecTest {
    @Test fun previewMetadataCannotClaimFullSongDurationOrLoseFavouriteId() {
        val parsed = PublicContentCodec.itunesSongs("""{"results":[{"kind":"song","trackId":1544494392,"trackName":"Hello","artistName":"Adele","collectionName":"25","trackTimeMillis":295502,"previewUrl":"https://audio-ssl.itunes.apple.com/preview.m4a"}]}""", 1)
        val song = parsed.items.single()
        assertEquals("itunes-preview:1544494392", song.key)
        assertEquals(0L, song.durationMs)
        assertTrue(song.album.contains("短试听"))
        assertEquals(song, ContentCodec.songFromJson(ContentCodec.songJson(song)))
    }

    @Test fun missingPreviewAndUnexpectedMediaHostsAreNotPlayableResults() {
        val parsed = PublicContentCodec.itunesSongs("""{"results":[{"kind":"song","trackId":1,"trackName":"paid"},{"kind":"song","trackId":2,"trackName":"bad","previewUrl":"https://itunes.apple.com.evil.test/full.mp3"},{"kind":"podcast","trackId":3,"trackName":"podcast","previewUrl":"https://audio-ssl.itunes.apple.com/x.m4a"}]}""", 1)
        assertTrue(parsed.items.isEmpty())
        assertFalse(parsed.hasNext)
    }

    @Test fun newBookSourceRoundTripsWithoutChangingLegacyKeys() {
        val old = ContentBook("wikisource", "1434", "作品")
        val english = old.copy(source = "wikisource-en")
        assertEquals(old.key, ContentCodec.bookFromJson(ContentCodec.bookJson(old)).key)
        assertEquals(english, ContentCodec.bookFromJson(ContentCodec.bookJson(english)))
        assertNotEquals(old.key, english.key)
    }

    @Test fun macCmsKeepsDirectLineButDoesNotRunWebPlayer() {
        val raw = """{"code":1,"pagecount":1,"list":[{"vod_id":100826,"vod_name":"西游记86版","vod_play_from":"gsyun${'$'}${'$'}${'$'}gsm3u8","vod_play_url":"第1集${'$'}https://v.example.org/play/one${'$'}${'$'}${'$'}第1集${'$'}https://v.example.org/play/one/index.m3u8"}]}"""
        val video = ContentCodec.parseVod(raw, "guangsu", 1).items.single()
        assertEquals(1, video.lines.size)
        assertEquals("gsm3u8", video.lines.single().name)
    }
}
