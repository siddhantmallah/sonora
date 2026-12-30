package com.sonora.player.data

import com.sonora.player.lyrics.LyricsRepository
import com.sonora.player.youtube.YtCollection
import com.sonora.player.youtube.YtKind
import com.sonora.player.youtube.YtSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** One place on a chart: what it is and who it's by, before it's matched to something the app can play. */
data class ChartEntry(val title: String, val artist: String, val art: String?)

/**
 * What's most played on Apple Music right now, from Apple's public chart feeds (no key, no account; the request
 * carries only a country). The feeds name songs and albums; the app then finds each one in its own catalogue to play.
 */
class AppleCharts(private val http: OkHttpClient) {
    private val cache = ConcurrentHashMap<String, Pair<Long, List<ChartEntry>>>()

    suspend fun songs(count: Int = 20): List<ChartEntry> = feed("songs", count)
    suspend fun albums(count: Int = 12): List<ChartEntry> = feed("albums", count)

    private suspend fun feed(kind: String, count: Int): List<ChartEntry> = withContext(Dispatchers.IO) {
        cache["$kind$count"]?.let { (at, list) -> if (System.currentTimeMillis() - at < TTL) return@withContext list }
        // Apple has a chart for most countries, not all: the US one stands in where there's none.
        val list = listOf(country(), "us").distinct().firstNotNullOfOrNull { cc ->
            runCatching { parse(get("https://rss.marketingtools.apple.com/api/v2/$cc/music/most-played/$count/$kind.json")) }.getOrNull()?.takeIf { it.isNotEmpty() }
        }.orEmpty()
        if (list.isNotEmpty()) cache["$kind$count"] = System.currentTimeMillis() to list
        list
    }

    private fun get(url: String): String? =
        http.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body.string() else null }

    private fun country(): String = Locale.getDefault().country.lowercase(Locale.ROOT).takeIf { it.length == 2 } ?: "us"

    companion object {
        private const val TTL = 6 * 3_600_000L
        private val SUFFIX = Regex("""\s+-\s+(Single|EP)$""", RegexOption.IGNORE_CASE)

        fun parse(body: String?): List<ChartEntry> {
            val results = JSONObject(body ?: return emptyList()).optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
            return (0 until results.length()).mapNotNull { i ->
                val r = results.optJSONObject(i) ?: return@mapNotNull null
                val name = r.optString("name").replace(SUFFIX, "").trim()
                val artist = r.optString("artistName").trim()
                if (name.isEmpty() || artist.isEmpty()) null
                else ChartEntry(name, artist, r.optString("artworkUrl100").takeIf { it.startsWith("https://") }?.replace("100x100bb", "300x300bb"))
            }
        }

        private fun title(s: String) = LyricsRepository.norm(MusicFactsRepository.clean(s))
        private fun artists(s: String) = LyricsRepository.artistVariants(s).map(LyricsRepository.Companion::norm).filter { it.length > 1 }

        /**
         * The search result that is this chart song: same title, and one of its artists. Null rather than a near
         * miss, so a chart never shows (or plays) a different song under the right number.
         */
        fun match(entry: ChartEntry, results: List<YtSong>): YtSong? {
            val want = title(entry.title)
            val who = artists(entry.artist)
            if (want.isEmpty() || who.isEmpty()) return null
            return results.take(6).firstOrNull { s ->
                val by = LyricsRepository.norm(s.artistNames)
                !s.isVideo && LyricsRepository.similar(title(s.title), want) && who.any { by.contains(it) }
            }
        }

        /** The same for an album: the title, and the artist somewhere in the result's second line. */
        fun matchAlbum(entry: ChartEntry, results: List<YtCollection>): YtCollection? {
            val want = title(entry.title)
            val who = artists(entry.artist)
            if (want.isEmpty()) return null
            return results.filter { it.kind == YtKind.ALBUM }.take(6).firstOrNull { c ->
                val line = LyricsRepository.norm(c.subtitle)
                LyricsRepository.similar(title(c.title), want) && (who.isEmpty() || who.any { line.contains(it) })
            }
        }
    }
}
