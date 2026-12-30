package com.sonora.player.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** What a record's sleeve says about it: genre, the day it came out, who owns it. Any part may be missing. */
@Immutable
data class MusicFacts(
    val genre: String? = null,
    val released: LocalDate? = null,
    val copyright: String? = null,
    val album: String? = null,
) {
    val year: Int? get() = released?.year
    /** e.g. "19 April 2018" */
    val releasedText: String? get() = released?.format(DATE)

    private companion object {
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy")
    }
}

/**
 * Sleeve notes for albums and songs from Apple's public catalogue search (no key, no account): the album page's
 * "genre · year" line and footer, and Now Playing's song info. Only the title and artist are sent. Answers, and
 * "Apple doesn't know it", are remembered until the app closes; a failed request isn't, so it's asked again.
 */
class MusicFactsRepository(private val http: OkHttpClient) {
    private val cache = ConcurrentHashMap<String, MusicFacts>()
    private val barcodes = ConcurrentHashMap<String, String>()

    suspend fun album(title: String, artist: String): MusicFacts? = find("album", title, artist)
    suspend fun song(title: String, artist: String): MusicFacts? = find("song", title, artist)

    /**
     * The album's barcode (UPC or EAN, 12 or 13 digits) from MusicBrainz, the open music encyclopedia, or null.
     * Sends the album's title and artist; no key.
     */
    suspend fun barcode(title: String, artist: String): String? {
        val t = clean(title)
        val a = firstArtist(artist)
        if (norm(t).length < 2 || a.isEmpty()) return null
        val key = "${norm(t)}|${norm(a)}"
        barcodes[key]?.let { return it.ifEmpty { null } }
        return withContext(Dispatchers.IO) {
            val url = "https://musicbrainz.org/ws/2/release/".toHttpUrlOrNull()!!.newBuilder()
                .addQueryParameter("query", "release:\"${t.replace("\"", "")}\" AND artist:\"${a.replace("\"", "")}\"")
                .addQueryParameter("fmt", "json").addQueryParameter("limit", "12").build().toString()
            // MusicBrainz is a volunteer-run service that often answers "busy": a few spaced tries, then leave it
            // for the next time the album is opened.
            repeat(4) { attempt ->
                if (attempt > 0) kotlinx.coroutines.delay(1_600L * attempt)
                try {
                    val found = pickBarcode(get(url, "Radioly/${com.sonora.player.BuildConfig.VERSION_NAME} (https://radioly.in)"), t)
                    barcodes[key] = found.orEmpty()
                    return@withContext found
                } catch (e: IOException) {
                    // busy or offline: try again
                } catch (e: org.json.JSONException) {
                    return@withContext null
                }
            }
            null
        }
    }

    private suspend fun find(kind: String, title: String, artist: String): MusicFacts? {
        val t = clean(title)
        val a = firstArtist(artist)
        if (norm(t).length < 2) return null
        val key = "$kind|${norm(t)}|${norm(a)}"
        cache[key]?.let { return it.takeIf { f -> f !== NONE } }
        return withContext(Dispatchers.IO) {
            val found = try {
                fetch(kind, t, a)
            } catch (e: IOException) {
                return@withContext null
            } catch (e: org.json.JSONException) {
                return@withContext null
            }
            cache[key] = found ?: NONE
            found
        }
    }

    private fun fetch(kind: String, title: String, artist: String): MusicFacts? {
        val url = "https://itunes.apple.com/search".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("media", "music").addQueryParameter("entity", kind)
            .addQueryParameter("term", "$title $artist".trim()).addQueryParameter("limit", "10")
            .addQueryParameter("country", country()).build().toString()
        val results = JSONObject(get(url) ?: return null).optJSONArray("results") ?: return null
        val want = norm(title)
        val by = norm(artist)
        val nameKey = if (kind == "album") "collectionName" else "trackName"
        val hit = (0 until results.length()).mapNotNull { results.optJSONObject(it) }.firstOrNull { o ->
            val name = norm(clean(o.optString(nameKey)))
            val who = norm(o.optString("artistName"))
            name.isNotEmpty() && (name == want || name.startsWith(want) || want.startsWith(name)) &&
                (by.isEmpty() || who.contains(by) || by.contains(who))
        } ?: return null
        var copyright = hit.str("copyright")
        // Songs don't carry the © line; their album does.
        if (copyright == null && kind == "song") {
            val id = hit.optLong("collectionId")
            if (id > 0) copyright = runCatching {
                JSONObject(get("https://itunes.apple.com/lookup?id=$id&country=${country()}").orEmpty())
                    .optJSONArray("results")?.optJSONObject(0)?.str("copyright")
            }.getOrNull()
        }
        return MusicFacts(
            genre = hit.str("primaryGenreName")?.takeIf { it != "Music" },
            released = hit.str("releaseDate")?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            copyright = copyright,
            album = hit.str("collectionName"),
        )
    }

    private fun get(url: String, agent: String? = null): String? =
        http.newCall(Request.Builder().url(url).apply { if (agent != null) header("User-Agent", agent) }.build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body.string()
        }

    private fun country(): String = Locale.getDefault().country.lowercase(Locale.ROOT).takeIf { it.length == 2 } ?: "us"

    companion object {
        private val NONE = MusicFacts()
        private val BRACKETS = Regex("""\s*[(\[][^)\]]*[)\]]""")
        private val TAIL = Regex("""\s+-\s+.*(remaster|version|edit|live|single|deluxe|official|video|audio|lyric).*$""", RegexOption.IGNORE_CASE)
        private val VIDEO_TAIL = Regex("""\s*[|｜].*$""")
        private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
        private val ARTIST_SPLIT = Regex("""\s*(?:,|&|;|/|\bfeat\.?\s|\bft\.?\s|\bx\s)\s*""", RegexOption.IGNORE_CASE)

        /** The first official release with this title that has a barcode, from a MusicBrainz release search. */
        fun pickBarcode(body: String?, title: String): String? {
            val releases = JSONObject(body ?: return null).optJSONArray("releases") ?: return null
            val want = norm(clean(title))
            val all = (0 until releases.length()).mapNotNull { releases.optJSONObject(it) }.filter { r ->
                norm(clean(r.optString("title"))) == want && r.optString("barcode").let { b -> (b.length == 12 || b.length == 13) && b.all(Char::isDigit) }
            }
            return (all.firstOrNull { it.optString("status") == "Official" } ?: all.firstOrNull())?.optString("barcode")
        }

        /** "lovely (with Khalid) - Single" -> "lovely" */
        fun clean(title: String): String =
            title.replace(BRACKETS, "").replace(TAIL, "").replace(VIDEO_TAIL, "").trim().ifBlank { title.trim() }

        fun norm(s: String): String = s.lowercase(Locale.ROOT).replace(NOT_WORD, "")

        fun firstArtist(artist: String): String {
            val a = artist.trim()
            if (a.isEmpty() || a == "<unknown>" || a.equals("YouTube Music", true) || a.equals("Various Artists", true)) return ""
            return a.split(ARTIST_SPLIT).firstOrNull { it.isNotBlank() }?.trim() ?: a
        }

        private fun JSONObject.str(key: String): String? = optString(key).takeIf { it.isNotBlank() && !isNull(key) }
    }
}
