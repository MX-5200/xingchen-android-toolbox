package app.xingchen.toolbox.features

import org.json.JSONObject
import java.net.URI

/** Independent data-only adapters for documented public responses; no source scripts are run. */
internal object PublicContentCodec {
    fun itunesSongs(raw: String, page: Int): ContentPage<ContentSong> {
        require(page in 1..1000 && raw.length <= 4 * 1024 * 1024)
        val root = JSONObject(raw)
        val list = root.optJSONArray("results") ?: error("试听来源没有返回 results 数组")
        val items = (0 until list.length().coerceAtMost(200)).mapNotNull { index ->
            val item = list.optJSONObject(index) ?: return@mapNotNull null
            if (item.optString("kind") != "song") return@mapNotNull null
            val id = item.optString("trackId")
            val title = ContentCodec.plain(item.optString("trackName")).take(240)
            val preview = ContentCodec.optionalWebUrl(item.optString("previewUrl"))
            // The provider only resolves Apple's own short preview files, never purchase/full-song URLs.
            val host = runCatching { URI(preview).host.orEmpty().lowercase() }.getOrDefault("")
            if (!id.matches(Regex("\\d{1,24}")) || title.isBlank() || preview.isBlank() ||
                !(host == "itunes.apple.com" || host.endsWith(".itunes.apple.com"))) return@mapNotNull null
            ContentSong("itunes-preview", id, title,
                ContentCodec.plain(item.optString("artistName")).take(240),
                "公开短试听 · " + ContentCodec.plain(item.optString("collectionName")).take(200),
                ContentCodec.optionalWebUrl(item.optString("artworkUrl100")),
                // trackTimeMillis describes the purchased full track, not this preview's duration.
                durationMs = 0, uri = preview)
        }.distinctBy { it.key }
        return ContentPage(items, page, list.length() >= 20)
    }
}
