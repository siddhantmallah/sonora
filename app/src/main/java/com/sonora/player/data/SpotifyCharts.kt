package com.sonora.player.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Spotify's weekly global charts, from the feed its public charts page shows before anyone signs in (no key, no
 * account, nothing about the listener sent). Country charts need a Spotify login, so this is the world's chart only.
 * Like [AppleCharts] it names songs and albums; the app finds each in its own catalogue to play.
 */
class SpotifyCharts(private val http: OkHttpClient) {
    private var cached: Pair<Long, Map<String, List<ChartEntry>>>? = null

    suspend fun songs(count: Int = 20): List<ChartEntry> = charts()["songs"].orEmpty().take(count)
    suspend fun albums(count: Int = 12): List<ChartEntry> = charts()["albums"].orEmpty().take(count)

    private suspend fun charts(): Map<String, List<ChartEntry>> = withContext(Dispatchers.IO) {
        cached?.let { (at, map) -> if (System.currentTimeMillis() - at < TTL) return@withContext map }
        val body = runCatching {
            http.newCall(Request.Builder().url("https://charts-spotify-com-service.spotify.com/public/v0/charts").build()).execute()
                .use { r -> if (r.isSuccessful) r.body.string() else null }
        }.getOrNull()
        val map = runCatching { parse(body) }.getOrDefault(emptyMap())
        if (map.isNotEmpty()) cached = System.currentTimeMillis() to map
        map
    }

    companion object {
        private const val TTL = 6 * 3_600_000L

        /** "songs" and "albums", each in chart order. */
        fun parse(body: String?): Map<String, List<ChartEntry>> {
            val charts = JSONObject(body ?: return emptyMap()).optJSONArray("chartEntryViewResponses") ?: return emptyMap()
            val out = HashMap<String, List<ChartEntry>>()
            for (i in 0 until charts.length()) {
                val entries = charts.optJSONObject(i)?.optJSONArray("entries") ?: continue
                val (kind, meta, name) = when {
                    entries.optJSONObject(0)?.has("trackMetadata") == true -> Triple("songs", "trackMetadata", "trackName")
                    entries.optJSONObject(0)?.has("albumMetadata") == true -> Triple("albums", "albumMetadata", "albumName")
                    else -> continue
                }
                if (kind in out) continue
                out[kind] = (0 until entries.length()).mapNotNull { j ->
                    val m = entries.optJSONObject(j)?.optJSONObject(meta) ?: return@mapNotNull null
                    val artists = m.optJSONArray("artists")
                    val by = (0 until (artists?.length() ?: 0)).mapNotNull { artists!!.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }
                    val title = fix(m.optString(name)).trim()
                    if (title.isEmpty() || by.isEmpty()) null
                    else ChartEntry(title, by.joinToString(", ") { fix(it) }, m.optString("displayImageUri").takeIf { it.startsWith("https://") })
                }
            }
            return out
        }

        /** The feed sends some names encoded twice ("BublÃ©"); this reads them back ("Bublé"), and leaves the rest alone. */
        fun fix(s: String): String {
            if (s.none { it == 'Ã' || it == 'Â' || it == 'â' } || s.any { it.code > 0xFF }) return s
            val back = String(s.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
            return if (back.contains('\uFFFD')) s else back
        }
    }
}
