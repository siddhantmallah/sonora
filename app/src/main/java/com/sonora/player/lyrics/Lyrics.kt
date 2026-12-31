package com.sonora.player.lyrics

import androidx.compose.runtime.Immutable
import com.sonora.player.data.SettingsRepository
import com.sonora.player.data.Song
import com.sonora.player.data.db.LyricsDao
import com.sonora.player.data.db.LyricsEntity
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@Immutable
data class LyricWord(val startMs: Long, val text: String)

/** A lyric line; [words] carry per-word timings (from enhanced LRC, or estimated) for karaoke highlighting. */
@Immutable
data class LyricLine(val timeMs: Long, val text: String, val endMs: Long = timeMs + 4000, val words: List<LyricWord> = emptyList())

@Immutable
data class Lyrics(
    val lines: List<LyricLine>,
    val synced: Boolean,
    val source: String,
    val offsetMs: Long = 0,
    /** Timings were estimated (lyrics came without them), so they are approximate. */
    val estimated: Boolean = false,
    /** The song has no words (LRCLIB says it's an instrumental). */
    val instrumental: Boolean = false,
) {
    /** Index of the line that should be highlighted at [positionMs], or -1 before the first line. */
    fun indexAt(positionMs: Long): Int {
        if (!synced || lines.isEmpty()) return -1
        val t = positionMs + offsetMs
        var lo = 0
        var hi = lines.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= t) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }
}

@Immutable
data class LyricsCandidate(
    val id: Long,
    val track: String,
    val artist: String,
    val album: String,
    val durationSec: Double,
    val synced: String?,
    val plain: String?,
    val instrumental: Boolean = false,
    /** Where it came from: "LRCLIB", "NetEase" or "KuGou". */
    val source: String = "LRCLIB",
) {
    val best: String? get() = synced?.takeIf { it.isNotBlank() } ?: plain?.takeIf { it.isNotBlank() }
}

object LrcParser {
    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val wordTag = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
    private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val metaTag = Regex("""^\[[a-zA-Z]+:.*]$""")

    fun isSynced(text: String) = timeTag.containsMatchIn(text)

    /** Stored for songs that have no words, so they aren't looked up again. */
    const val INSTRUMENTAL = "[sonora-instrumental]"

    /** When the last timed line starts, or null for unsynced text. */
    fun lastTimeMs(text: String): Long? =
        timeTag.findAll(text).maxOfOrNull { stamp(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }

    fun parse(text: String, source: String, extraOffset: Long = 0): Lyrics {
        if (text.trim() == INSTRUMENTAL) return Lyrics(emptyList(), synced = false, source = source, instrumental = true)
        if (!isSynced(text)) {
            val lines = text.lines().map { LyricLine(0, it.trim()) }
            return Lyrics(lines, synced = false, source = source)
        }
        val fileOffset = offsetTag.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        // Radioly's own tag for slowed / sped-up versions: original timings × factor.
        val tempo = tempoTag.find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in 0.4..2.5 } ?: 1.0
        data class Raw(val time: Long, val body: String)
        val raws = ArrayList<Raw>()
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            val tags = timeTag.findAll(line).toList()
            if (tags.isEmpty()) continue
            val body = line.substring(tags.last().range.last + 1)
            for (t in tags) raws += Raw((stamp(t.groupValues[1], t.groupValues[2], t.groupValues[3]) * tempo).toLong(), body)
        }
        raws.sortBy { it.time }
        val out = raws.mapIndexed { i, r ->
            val end = raws.getOrNull(i + 1)?.time ?: (r.time + 5000)
            val words = wordsOf(r.body, r.time, end)
            LyricLine(r.time, r.body.replace(wordTag, "").replace(Regex("\\s+"), " ").trim(), end, words)
        }
        // LRC "offset" is positive when lyrics should appear earlier.
        return Lyrics(out, synced = true, source = source, offsetMs = fileOffset + extraOffset)
    }

    private val tempoTag = Regex("""\[sonora-tempo:\s*([0-9.]+)\s*]""", RegexOption.IGNORE_CASE)

    /** Marks synced lyrics to be stretched by [factor] (song length / original length). */
    fun withTempo(text: String, factor: Double) = "[sonora-tempo:%.4f]\n%s".format(java.util.Locale.US, factor, text)

    /**
     * Gives unsynced lyrics estimated timings so the current line can still be followed: lines share the song
     * between a short intro and outro in proportion to their length (blank lines count as short pauses).
     */
    fun estimate(lyrics: Lyrics, durationMs: Long): Lyrics {
        val lines = lyrics.lines.dropWhile { it.text.isBlank() }.dropLastWhile { it.text.isBlank() }
        if (durationMs < 30_000 || lines.size < 3) return lyrics
        val intro = (durationMs * 0.07).toLong().coerceIn(4_000, 14_000)
        val outro = (durationMs * 0.06).toLong().coerceIn(3_000, 12_000)
        val span = (durationMs - intro - outro).coerceAtLeast(10_000)
        val weights = lines.map { if (it.text.isBlank()) 6.0 else 10.0 + it.text.length }
        val total = weights.sum()
        var t = intro.toDouble()
        val out = lines.mapIndexed { i, l ->
            val start = t.toLong()
            t += span * weights[i] / total
            LyricLine(start, l.text, t.toLong())
        }
        return lyrics.copy(lines = out, synced = true, estimated = true)
    }

    private val wordTagCapture = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")

    private fun stamp(min: String, sec: String, frac: String): Long {
        val ms = when (frac.length) {
            0 -> 0L
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.take(3).toLong()
        }
        return min.toLong() * 60_000 + sec.toLong() * 1000 + ms
    }

    /**
     * Word timings: real ones from enhanced LRC (`<mm:ss.xx>word`), otherwise spread across the line by word length
     * (capped so a long instrumental gap doesn't stretch the last line).
     */
    private fun wordsOf(body: String, start: Long, end: Long): List<LyricWord> {
        val tagged = wordTagCapture.findAll(body).toList()
        if (tagged.isNotEmpty()) {
            return tagged.mapIndexedNotNull { i, m ->
                val textEnd = tagged.getOrNull(i + 1)?.range?.first ?: body.length
                val w = body.substring(m.range.last + 1, textEnd)
                if (w.isBlank()) null else LyricWord(stamp(m.groupValues[1], m.groupValues[2], m.groupValues[3]), w)
            }
        }
        val plain = body.replace(wordTag, "").trim()
        if (plain.isEmpty()) return emptyList()
        // Double spaces split off whitespace-only tokens: drop them (an empty word breaks karaoke drawing).
        val tokens = plain.split(Regex("(?<=\\s)")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val span = (end - start).coerceIn(600, 7000) * 0.92
        val total = tokens.sumOf { it.trim().length.coerceAtLeast(1) }.toDouble()
        var t = start.toDouble()
        return tokens.map { tok ->
            val w = LyricWord(t.toLong(), tok)
            t += span * tok.trim().length.coerceAtLeast(1) / total
            w
        }
    }

    /** Synced LRC → plain text (for when the timing can't be trusted). */
    fun stripTimes(text: String) = text.lines().map { it.replace(timeTag, "").replace(wordTag, "").trim() }
        .filterNot { metaTag.matches(it) }.joinToString("\n")

    fun stripMeta(text: String) = text.lines().filterNot { metaTag.matches(it.trim()) }.joinToString("\n")
}

/**
 * Finds lyrics for a song, in order: saved/edited lyrics, lyrics embedded in the file's tags, a sidecar .lrc next to
 * the audio file, LRCLIB (free, synced, no API key), NetEase and KuGou (synced; see [LyricSources]), YouTube Music's
 * lyrics tab (builds with YouTube only), then lyrics.ovh. Timed lyrics from any of them beat untimed ones.
 *
 * Online lookups are cached both ways: a match is saved with the song, and "nothing found" is remembered for a few
 * days so a song without lyrics doesn't hit the network every time it plays. A failed request (offline, timeout, a
 * Wi-Fi login page) is never remembered as "nothing found".
 */
class LyricsRepository(
    private val dao: LyricsDao,
    private val settings: SettingsRepository,
    http: OkHttpClient,
    private val misses: SharedPreferences,
    /** Plain lyrics from YouTube Music for a title, artist and length (seconds), or null; throws when offline. */
    private val youtube: (suspend (title: String, artist: String, durationSec: Int) -> String?)? = null,
) {
    // The app's shared client (one connection pool), with a deadline per request so a stalled server can't keep
    // the lyrics spinner going.
    private val client = http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
    private val more = LyricSources(client)

    private val embedded = ConcurrentHashMap<Long, String>()
    private val _version = MutableStateFlow(0)
    /** Bumps whenever stored lyrics change so screens can reload. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Lookups in progress, so the lyrics panel and the now-playing pill asking at once share one. */
    private val inFlight = ConcurrentHashMap<String, Deferred<String?>>()
    private val lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun putEmbedded(songId: Long, text: String) {
        if (text.isBlank() || embedded[songId] == text) return
        // Re-read from the tags whenever a song plays, so only recent songs need keeping (hours of a big library
        // would otherwise keep every song's lyrics in memory).
        if (embedded.size >= 200) embedded.clear()
        embedded[songId] = text
        _version.update { it + 1 }
    }

    suspend fun load(song: Song): Lyrics? = withContext(Dispatchers.IO) {
        dao.get(song.id)?.let { return@withContext LrcParser.parse(it.content, it.source, it.offsetMs) }
        embedded[song.id]?.let { return@withContext LrcParser.parse(it, "Embedded") }
        readSidecar(song)?.let { return@withContext LrcParser.parse(it, ".lrc file") }
        if (!settings.current().onlineLyrics || recentlyMissed(song)) return@withContext null
        // Keyed by the length too: a stream reports it a moment after it starts, and matching relies on it.
        val key = "${song.id}|${song.durationMs / 1000}"
        val job = inFlight.computeIfAbsent(key) { lookupScope.async { lookUpOnline(song) } }
        val found = try { job.await() } catch (_: Exception) { null } finally { inFlight.remove(key, job) }
        found?.let { stored -> dao.get(song.id)?.let { LrcParser.parse(it.content, it.source, it.offsetMs) } ?: LrcParser.parse(stored, "LRCLIB") }
    }

    /** Looks online and saves what it finds (or that there was nothing). Throws when the network fails. */
    private suspend fun lookUpOnline(song: Song): String? {
        suspend fun keep(text: String, source: String): String {
            dao.upsert(LyricsEntity(song.id, text, source))
            return text
        }
        val lrclib = fetchBestMatch(song)
        if (lrclib == LrcParser.INSTRUMENTAL) return keep(lrclib, "Instrumental")
        if (lrclib != null && LrcParser.isSynced(lrclib)) return keep(lrclib, "LRCLIB")
        // LRCLIB has it untimed, or not at all: NetEase and KuGou often have it line by line.
        val other = fetchElsewhere(song)
        if (other != null && LrcParser.isSynced(other.first)) return keep(other.first, other.second)
        if (lrclib != null) return keep(lrclib, "LRCLIB")
        if (other != null) return keep(other.first, other.second)
        val yt = youtube?.let { find ->
            try { find(song.title, song.artist, (song.durationMs / 1000).toInt()) }
            catch (e: IOException) { throw e } // offline: try again next time
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null } // YouTube's answer changed shape: no lyrics from there
        }
        if (!yt.isNullOrBlank()) {
            dao.upsert(LyricsEntity(song.id, yt, "YouTube Music"))
            return yt
        }
        val ovh = artistVariants(song.artist).firstOrNull()?.let { artist ->
            try { more.ovh(titleVariants(song.title, song.artist).last(), artist) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null }
        }
        if (!ovh.isNullOrBlank()) return keep(ovh, "lyrics.ovh")
        // Only a confident "nothing": the length was known (matching needs it) and every request got an answer.
        if (song.durationMs > 0) misses.edit().putLong(missKey(song), System.currentTimeMillis()).apply()
        return null
    }

    private fun missKey(song: Song) = "m_${song.id}"

    private fun recentlyMissed(song: Song): Boolean {
        val at = misses.getLong(missKey(song), 0L)
        return at > 0 && System.currentTimeMillis() - at < MISS_TTL
    }

    suspend fun save(songId: Long, content: String, source: String) = withContext(Dispatchers.IO) {
        val offset = dao.get(songId)?.offsetMs ?: 0
        dao.upsert(LyricsEntity(songId, content, source, offset))
        misses.edit().remove("m_$songId").apply()
        _version.update { it + 1 }
    }

    /** Lyrics timed by hand: their times are exact, so any offset set before is dropped. */
    suspend fun saveTimed(songId: Long, lrc: String) = withContext(Dispatchers.IO) {
        dao.upsert(LyricsEntity(songId, lrc, "Your timing", 0))
        misses.edit().remove("m_$songId").apply()
        _version.update { it + 1 }
    }

    suspend fun adjustOffset(songId: Long, deltaMs: Long, current: Lyrics) = withContext(Dispatchers.IO) {
        val existing = dao.get(songId)
        if (existing != null) {
            dao.upsert(existing.copy(offsetMs = existing.offsetMs + deltaMs))
        } else {
            // Lyrics came from tags or a sidecar file: persist them so the offset sticks.
            val text = embedded[songId] ?: current.lines.joinToString("\n") { l ->
                val t = l.timeMs
                "[%02d:%02d.%02d]%s".format(t / 60000, (t / 1000) % 60, (t % 1000) / 10, l.text)
            }
            dao.upsert(LyricsEntity(songId, text, current.source, deltaMs))
        }
        _version.update { it + 1 }
    }

    suspend fun clear(songId: Long) = withContext(Dispatchers.IO) {
        dao.delete(songId)
        embedded.remove(songId)
        misses.edit().remove("m_$songId").apply()
        _version.update { it + 1 }
    }

    /**
     * The best match on NetEase or KuGou and where it's from, or null. Both are asked at once; neither failing (they
     * can be slow or unreachable from some networks) stops the other, or the sources tried after them.
     */
    private suspend fun fetchElsewhere(song: Song): Pair<String, String>? = coroutineScope {
        val durationSec = song.durationMs / 1000.0
        val titles = titleVariants(song.title, song.artist)
        val artists = artistVariants(song.artist)
        if (artists.isEmpty()) return@coroutineScope null
        val query = "${titles.last()} ${artists.first()}"
        val asked = listOf<(String, Int) -> List<LyricsCandidate>>(more::netease, more::kugou).map { ask ->
            async { runCatching { ask(query, 3) }.getOrDefault(emptyList()) }
        }
        val found = asked.awaitAll().mapNotNull { pool ->
            pick(pool, titles, artists, durationSec, remix = false)?.takeIf { it != LrcParser.INSTRUMENTAL }?.let { it to pool.first().source }
        }
        found.firstOrNull { LrcParser.isSynced(it.first) } ?: found.firstOrNull()
    }

    /** Manual search for the "match lyrics" dialog: LRCLIB's matches, then NetEase's and KuGou's. */
    suspend fun search(title: String, artist: String): List<LyricsCandidate> = withContext(Dispatchers.IO) {
        coroutineScope {
            val url = "$BASE/api/search?track_name=${enc(title)}" + if (artist.isNotBlank()) "&artist_name=${enc(artist)}" else ""
            val query = "$title $artist".trim()
            // Offline, or a 200 that isn't JSON (a Wi-Fi login page, say): just no results from that one.
            val lrclib = async { runCatching { httpGet(url)?.let { parseArray(JSONArray(it)) }.orEmpty() }.getOrDefault(emptyList()) }
            val netease = async { runCatching { more.netease(query, 3) }.getOrDefault(emptyList()) }
            val kugou = async { runCatching { more.kugou(query, 3) }.getOrDefault(emptyList()) }
            // The sheet lists twelve: room for each source, LRCLIB first.
            lrclib.await().take(6) + netease.await() + kugou.await()
        }
    }

    private fun readSidecar(song: Song): String? {
        if (song.path.isBlank()) return null
        val base = song.path.substringBeforeLast('.')
        for (ext in listOf(".lrc", ".LRC", ".txt")) {
            val f = File(base + ext)
            val text = runCatching { if (f.canRead()) f.readText() else null }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    /**
     * Finds the best LRCLIB match. Works for messy streaming metadata too ("Song (From \"Film\")", "Artist - Song
     * (Official Video)", several artists, unknown length):
     *  1. exact signature lookups (when the length is known) and searches with a few cleaned-up title variants, all
     *     at once rather than one after another,
     *  2. a free-text query if those found nothing,
     *  3. the best candidate by title + artist similarity, preferring synced lyrics whose length is close and whose
     *     timings fit inside the song. When the length is unknown or clearly different, plain (unsynced) lyrics are
     *     used rather than mistimed ones. A track LRCLIB marks instrumental returns [LrcParser.INSTRUMENTAL].
     */
    private suspend fun fetchBestMatch(song: Song): String? = coroutineScope {
        val durationSec = song.durationMs / 1000.0
        val titles = titleVariants(song.title, song.artist)
        val artists = artistVariants(song.artist)
        val mainArtist = artists.firstOrNull().orEmpty()

        val exact = if (durationSec > 0 && mainArtist.isNotBlank()) titles.take(2).map { t ->
            async {
                val url = "$BASE/api/get?track_name=${enc(t)}&artist_name=${enc(mainArtist)}" +
                    (if (song.album.isNotBlank()) "&album_name=${enc(song.album)}" else "") + "&duration=${durationSec.toInt()}"
                httpGet(url)?.let { candidate(JSONObject(it)) }
            }
        } else emptyList()
        val searches = if (mainArtist.isNotBlank()) titles.take(3).map { t ->
            async { httpGet("$BASE/api/search?track_name=${enc(t)}&artist_name=${enc(mainArtist)}")?.let { parseArray(JSONArray(it)) }.orEmpty() }
        } else emptyList()

        for (c in exact.awaitAll().filterNotNull()) {
            if (c.instrumental) return@coroutineScope LrcParser.INSTRUMENTAL
            val synced = c.synced?.takeIf { it.isNotBlank() && fits(it, durationSec) }
            (synced ?: c.plain?.takeIf { it.isNotBlank() })?.let { return@coroutineScope it }
        }

        val pool = LinkedHashMap<Long, LyricsCandidate>()
        searches.awaitAll().flatten().forEach { pool.putIfAbsent(it.id, it) }
        fun add(url: String) = httpGet(url)?.let { parseArray(JSONArray(it)) }.orEmpty().forEach { pool.putIfAbsent(it.id, it) }
        if (pool.isEmpty()) add("$BASE/api/search?q=${enc("${titles.first()} $mainArtist".trim())}")
        if (pool.isEmpty()) add("$BASE/api/search?track_name=${enc(titles.first())}")
        pick(pool.values.toList(), titles, artists, durationSec, remix = false)?.let { return@coroutineScope it }

        // Remixes / edits / slowed versions are usually listed under the original artist: use the original's words,
        // unsynced (the timing of a remix differs).
        if (remixMarker.containsMatchIn(song.title)) {
            val t = titles.last()
            add("$BASE/api/search?track_name=${enc(t)}")
            return@coroutineScope pick(pool.values.toList(), listOf(t), artists, durationSec, remix = true, rawTitle = song.title)
        }
        null
    }

    private val tempoMarker = Regex("""\b(slowed|sped|speed|nightcore|reverb|daycore)\b""", RegexOption.IGNORE_CASE)

    private val remixMarker = Regex("""\b(remix|mix|edit|slowed|sped|reverb|bootleg|flip|cover|version|lofi|lo-fi|8d|nightcore|mashup)\b""", RegexOption.IGNORE_CASE)

    private fun pick(all: List<LyricsCandidate>, titles: List<String>, artists: List<String>, durationSec: Double, remix: Boolean, rawTitle: String = ""): String? {
        val wantTitles = titles.map(::norm).filter { it.isNotBlank() }
        val wantArtists = artists.map(::norm).filter { it.isNotBlank() }
        data class Scored(val c: LyricsCandidate, val score: Double)
        val scored = all.filter { it.best != null || it.instrumental }.mapNotNull { c ->
            val t = norm(c.track)
            val a = norm(c.artist)
            val exactTitle = wantTitles.any { it == t }
            if (!exactTitle && wantTitles.none { w -> similar(t, w) }) return@mapNotNull null
            val artistOk = wantArtists.isEmpty() || wantArtists.any { w -> a.contains(w) || w.contains(a) || similar(a, w) }
            val diff = if (durationSec > 0 && c.durationSec > 0) abs(c.durationSec - durationSec) else Double.NaN
            if (!remix && wantArtists.isEmpty() && !sameWithoutArtist(exactTitle, diff)) return@mapNotNull null
            var score = 0.0
            if (remix) {
                // Only an exact title match is trusted when the artist can't be.
                if (!exactTitle || t.length < 4) return@mapNotNull null
            } else if (artistOk) score += 4 else score -= 3
            if (exactTitle) score += 2
            if (!c.synced.isNullOrBlank()) score += if (fits(c.synced, durationSec)) 1.5 else -1.0
            if (!diff.isNaN()) score -= (diff / 3.0).coerceAtMost(6.0)
            Scored(c, score)
        }.sortedByDescending { it.score }
        val best = scored.firstOrNull()?.takeIf { remix || it.score > 0 }?.c ?: return null
        if (best.instrumental && !remix) return LrcParser.INSTRUMENTAL
        if (remix) {
            val ratio = if (durationSec > 0 && best.durationSec > 0) durationSec / best.durationSec else 0.0
            if (!best.synced.isNullOrBlank() && tempoMarker.containsMatchIn(rawTitle) && ratio in 0.55..1.8) {
                return LrcParser.withTempo(best.synced, ratio)
            }
            return best.plain?.takeIf { it.isNotBlank() } ?: best.synced?.let { LrcParser.stripTimes(it) }
        }
        val diff = if (durationSec > 0 && best.durationSec > 0) abs(best.durationSec - durationSec) else Double.NaN
        // Synced lyrics from a different cut of the song would drift; fall back to the plain text then.
        val syncedOk = !best.synced.isNullOrBlank() && (diff.isNaN() || diff <= 8) && fits(best.synced, durationSec)
        return if (syncedOk) best.synced else best.plain?.takeIf { it.isNotBlank() } ?: best.synced?.let { LrcParser.stripTimes(it) }
    }

    /** Synced lyrics whose last line comes after the song has ended are for another cut of it. */
    private fun fits(synced: String, durationSec: Double): Boolean {
        if (durationSec <= 0) return true
        val last = LrcParser.lastTimeMs(synced) ?: return true
        return last / 1000.0 <= durationSec + 3
    }

    private fun parseArray(arr: JSONArray): List<LyricsCandidate> =
        (0 until arr.length()).map { candidate(arr.getJSONObject(it)) }

    private fun candidate(o: JSONObject) = LyricsCandidate(
        id = o.optLong("id"),
        track = o.optString("trackName"),
        artist = o.optString("artistName"),
        album = o.optString("albumName"),
        durationSec = o.optDouble("duration", 0.0),
        synced = o.optString("syncedLyrics").takeIf { !o.isNull("syncedLyrics") },
        plain = o.optString("plainLyrics").takeIf { !o.isNull("plainLyrics") },
        instrumental = o.optBoolean("instrumental", false),
    )

    /** The body of a 200, null for "not found"; throws when the request fails (so it isn't taken for a miss). */
    private fun httpGet(url: String): String? {
        val request = Request.Builder().url(url)
            .header("User-Agent", "Radioly/${com.sonora.player.BuildConfig.VERSION_NAME} (https://radioly.in)")
            .build()
        client.newCall(request).execute().use { r ->
            if (r.code == 404) return null
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body.string()
        }
    }

    companion object {
        private const val BASE = "https://lrclib.net"

        /**
         * Whether a match can be trusted when the song's artist isn't known. Many songs share a title, so it has to be
         * exactly the same and run just as long; [diff] is the difference in seconds, NaN when a length is missing.
         */
        fun sameWithoutArtist(exactTitle: Boolean, diff: Double): Boolean = exactTitle && diff <= 2.0

        /** How long "no lyrics found" is believed before looking again (LRCLIB grows every day). */
        private const val MISS_TTL = 3L * 24 * 60 * 60 * 1000
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        private val noise = listOf(
            Regex("""\s*[(\[](feat|ft|with)\.?\s[^)\]]*[)\]]""", RegexOption.IGNORE_CASE),
            Regex("""\s*[(\[][^)\]]*(remaster|version|edit|mix|live|mono|stereo|explicit)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE),
            Regex("""\s+-\s+.*(remaster|version|edit|live|mono|stereo).*$""", RegexOption.IGNORE_CASE),
        )

        fun cleanTitle(t: String): String = noise.fold(t) { acc, r -> acc.replace(r, "") }.trim()

        private val streamNoise = listOf(
            Regex("""\s*[(\[][^)\]]*\b(from|official|video|audio|lyric|lyrics|visuali[sz]er|full song|hd|4k|explicit|clean|prod\.?)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE),
            Regex("""\s*[|｜].*$"""),
            Regex("""\s+-\s+(from|official|lyric|lyrics|audio|video)\b.*$""", RegexOption.IGNORE_CASE),
            Regex("""\s+(feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE),
        )

        /** Title variants from most to least specific, e.g. "Sitaare (From "Ikkis")" -> ["Sitaare (From…)", "Sitaare"]. */
        fun titleVariants(raw: String, artist: String): List<String> {
            val out = LinkedHashSet<String>()
            var t = raw.trim()
            // "Artist - Title" style video titles.
            val dash = t.split(" - ", limit = 2)
            if (dash.size == 2 && artistVariants(artist).any { norm(dash[0]).contains(norm(it)) || norm(it).contains(norm(dash[0])) }) t = dash[1]
            // Track numbers left in file names ("03 - Song", "03. Song").
            t = t.replace(Regex("""^\d{1,3}\s*[-.]\s+"""), "")
            out += cleanTitle(t)
            val stripped = streamNoise.fold(cleanTitle(t)) { acc, r -> acc.replace(r, "") }.trim()
            out += stripped
            out += stripped.substringBefore(" (").substringBefore(" [").substringBefore(" - ").trim()
            return out.filter { it.isNotBlank() }
        }

        fun artistVariants(raw: String): List<String> {
            val parts = raw.split(Regex("""\s*(,|&| x | and |\bfeat\.?|\bft\.?|•|;|/)\s*""", RegexOption.IGNORE_CASE))
                .map { it.replace(Regex("""\s*-\s*topic$""", RegexOption.IGNORE_CASE), "").trim() }
                .filter { it.isNotBlank() && !it.equals("YouTube Music", true) && !it.equals("<unknown>", true) && !it.equals("Unknown artist", true) }
            return parts.distinct().take(3)
        }

        /** Lowercase letters/digits only (any script), accents folded ("Beyoncé" = "beyonce"), for loose comparisons. */
        fun norm(s: String): String =
            java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).filter { it.isLetterOrDigit() }

        /**
         * Two normalised names that are the same allowing for small differences: one a prefix of the other, or a
         * typo or two apart ("Dont Start Now" vs "Don't Start Now" are already equal once normalised).
         */
        fun similar(a: String, b: String): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            if (a == b) return true
            val longest = maxOf(a.length, b.length)
            val shortest = minOf(a.length, b.length)
            // A prefix counts when it's a good part of the name ("Tum Hi Ho" in "Tum Hi Ho (From Aashiqui 2)"), not a
            // short word that happens to start a different one ("Hero" in "Heroes and Villains").
            if (shortest >= 4 && shortest >= longest * 0.3 && (a.startsWith(b) || b.startsWith(a))) return true
            if (longest > 64 || shortest < 4) return false
            return 1.0 - editDistance(a, b).toDouble() / longest >= 0.82
        }

        private fun editDistance(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            var cur = IntArray(b.length + 1)
            for (i in 1..a.length) {
                cur[0] = i
                for (j in 1..b.length) {
                    cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                }
                val t = prev; prev = cur; cur = t
            }
            return prev[b.length]
        }
    }
}
