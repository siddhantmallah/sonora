package com.sonora.player.data

import android.content.Context
import com.sonora.player.lyrics.LyricsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/** An album, EP or single by an artist you follow. */
data class Release(val id: Long, val title: String, val artist: String, val art: String?, val date: LocalDate, val songs: Int) {
    val entry get() = ChartEntry(title, artist, art)
}

/**
 * New music from the artists you've hearted, from Apple's public catalogue (no key, no account). Only artists' names
 * and a country are sent. Looked up once a day.
 */
class NewReleases(context: Context, private val http: OkHttpClient) {
    private val file = java.io.File(context.noBackupFilesDir, "new_releases.json")
    private val lock = Mutex()

    /** What [artists] put out in the last [DAYS] days, newest first; the last known list when there's no connection. */
    suspend fun latest(artists: List<String>, now: Long = System.currentTimeMillis()): List<Release> = withContext(Dispatchers.IO) {
        lock.withLock {
            val saved = runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()
            val names = artists.take(MAX).map { it.trim() }.filter { it.isNotEmpty() }
            val asked = names.joinToString("|") { it.lowercase(Locale.ROOT) }
            val old = parseSaved(saved.optJSONArray("releases"))
            val today = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
            fun fresh(l: List<Release>) = l.filter { it.date > today.minusDays(DAYS) && it.date <= today.plusDays(1) }
            if (names.isEmpty()) return@withLock emptyList()
            if (saved.optString("artists") == asked && now - saved.optLong("at") < DAY_MS) return@withLock fresh(old)
            val ids = saved.optJSONObject("ids") ?: JSONObject()
            try {
                for (name in names) {
                    val key = name.lowercase(Locale.ROOT)
                    if (ids.has(key)) continue
                    ids.put(key, artistId(name))
                    delay(GAP_MS) // Apple allows about twenty questions a minute.
                }
                val wanted = names.mapNotNull { ids.optLong(it.lowercase(Locale.ROOT)).takeIf { id -> id > 0 } }.distinct()
                val found = wanted.chunked(10).flatMap { some ->
                    val url = "https://itunes.apple.com/lookup".toHttpUrl().newBuilder().addQueryParameter("id", some.joinToString(","))
                        .addQueryParameter("entity", "album").addQueryParameter("sort", "recent").addQueryParameter("limit", "15")
                        .addQueryParameter("country", country()).build().toString()
                    parse(get(url), some.toSet()).also { delay(GAP_MS) }
                }
                val list = fresh(tidy(found))
                write(JSONObject().put("at", now).put("artists", asked).put("ids", ids).put("releases", save(list)))
                list
            } catch (e: java.io.IOException) {
                // Offline or asked too often: keep the ids found so far, and try the rest next time.
                write(saved.put("ids", ids))
                fresh(old)
            } catch (e: org.json.JSONException) {
                fresh(old)
            }
        }
    }

    private fun artistId(name: String): Long {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder().addQueryParameter("term", name)
            .addQueryParameter("entity", "musicArtist").addQueryParameter("limit", "5").addQueryParameter("country", country()).build().toString()
        return pickArtist(get(url), name)
    }

    private fun get(url: String): String = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
        if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
        r.body.string()
    }

    private fun write(o: JSONObject) { runCatching { file.writeText(o.toString()) } }

    private fun save(l: List<Release>) = JSONArray(l.map {
        JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist).put("art", it.art).put("date", it.date.toString()).put("songs", it.songs)
    })

    private fun parseSaved(a: JSONArray?): List<Release> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        runCatching {
            val o = a!!.getJSONObject(i)
            Release(o.getLong("id"), o.getString("title"), o.getString("artist"), o.optString("art").ifEmpty { null }, LocalDate.parse(o.getString("date")), o.optInt("songs"))
        }.getOrNull()
    }

    private fun country() = Locale.getDefault().country.lowercase(Locale.ROOT).takeIf { it.length == 2 } ?: "us"

    companion object {
        const val DAYS = 60L
        private const val MAX = 40
        private const val DAY_MS = 20 * 3_600_000L
        private const val GAP_MS = 1_200L
        private val SUFFIX = Regex("""\s+-\s+(Single|EP)$""", RegexOption.IGNORE_CASE)

        /** The artist of exactly this name, or 0: a namesake's releases would be worse than none. */
        fun pickArtist(body: String, name: String): Long {
            val r = JSONObject(body).optJSONArray("results") ?: return 0
            val want = LyricsRepository.norm(name)
            return (0 until r.length()).map { r.getJSONObject(it) }.firstOrNull { LyricsRepository.norm(it.optString("artistName")) == want }?.optLong("artistId") ?: 0
        }

        /** Apple also lists albums the artist only guests on; [artists] keeps those that are theirs. */
        fun parse(body: String, artists: Set<Long>): List<Release> {
            val r = JSONObject(body).optJSONArray("results") ?: return emptyList()
            return (0 until r.length()).mapNotNull { i ->
                val o = r.getJSONObject(i)
                if (o.optString("wrapperType") != "collection" || o.optLong("artistId") !in artists) return@mapNotNull null
                val date = runCatching { LocalDate.parse(o.optString("releaseDate").take(10)) }.getOrNull() ?: return@mapNotNull null
                val name = o.optString("collectionName").replace(SUFFIX, "").trim()
                if (name.isEmpty()) return@mapNotNull null
                Release(
                    o.optLong("collectionId"), name, o.optString("artistName"),
                    o.optString("artworkUrl100").takeIf { it.startsWith("https://") }?.replace("100x100bb", "600x600bb"), date, o.optInt("trackCount"),
                )
            }
        }

        /** One of each (clean and explicit are listed apart), newest first, and no more than three by one artist. */
        fun tidy(l: List<Release>): List<Release> = l.sortedByDescending { it.date }
            .distinctBy { LyricsRepository.norm(it.title) to LyricsRepository.norm(it.artist) }
            .groupBy { it.artist }.flatMap { it.value.take(3) }.sortedByDescending { it.date }
    }
}
