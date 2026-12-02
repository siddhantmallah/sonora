package com.sonora.player.data

import android.content.Context
import android.os.Bundle
import android.util.AtomicFile
import androidx.compose.runtime.Immutable
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import com.sonora.player.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** One internet radio station from the Radio Browser directory (https://www.radio-browser.info). */
@Immutable
data class Station(
    val uuid: String,
    val name: String,
    val url: String,
    val favicon: String?,
    val tags: List<String>,
    val country: String?,
    val countryCode: String?,
    val language: String?,
    val codec: String?,
    val bitrate: Int,
    val hls: Boolean,
    val homepage: String?,
) {
    val mediaId: String get() = RadioIds.PREFIX + uuid

    /** Up to two tags, tidied for display ("Smooth jazz", "Lo-fi", "EDM"). */
    val topTags: List<String> get() = tags.asSequence().map { prettyTag(it) }.filter { it.isNotEmpty() }.distinct().take(2).toList()

    /** The station's country by name, in the phone's language when we know its code. */
    val countryName: String? get() {
        val code = countryCode?.trim()?.uppercase()?.takeIf { it.length == 2 }
        val local = code?.let { c -> runCatching { Locale.Builder().setRegion(c).build().displayCountry }.getOrNull() }
        return local?.takeIf { it.isNotBlank() } ?: country?.takeIf { it.isNotBlank() }
    }

    /** "Jazz · Lounge · France". */
    val subtitle: String get() {
        val parts = topTags + listOfNotNull(countryName)
        return parts.joinToString(" · ").ifEmpty { language?.replaceFirstChar { it.titlecase(Locale.getDefault()) } ?: "Radio" }
    }

    /** "AAC · 128 kbps"; "HLS" for adaptive streams without a known codec; "Live" when nothing is known. */
    val quality: String get() {
        val c = codec?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "UNKNOWN" } ?: if (hls) "HLS" else null
        val b = bitrate.takeIf { it > 0 }?.let { "$it kbps" }
        return listOfNotNull(c, b).joinToString(" · ").ifEmpty { "Live" }
    }

    /** A playable Media3 item: id "radio:<uuid>", HLS mime type when needed, the station itself in the extras. */
    fun toMediaItem(): MediaItem {
        val art = favicon?.trim()?.takeIf { it.isNotEmpty() }?.let { android.net.Uri.parse(it) }
        val extras = Bundle().apply {
            putString("source", "radio")
            putString("station", toJson().toString())
        }
        val meta = MediaMetadata.Builder()
            .setTitle(name)
            .setArtist(subtitle)
            .setArtworkUri(art)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            .setExtras(extras)
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(url)
            .apply { if (hls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .setMediaMetadata(meta)
            .build()
    }

    fun toJson(): JSONObject = JSONObject()
        .put("uuid", uuid)
        .put("name", name)
        .put("url", url)
        .put("favicon", favicon ?: JSONObject.NULL)
        .put("tags", JSONArray(tags))
        .put("country", country ?: JSONObject.NULL)
        .put("countryCode", countryCode ?: JSONObject.NULL)
        .put("language", language ?: JSONObject.NULL)
        .put("codec", codec ?: JSONObject.NULL)
        .put("bitrate", bitrate)
        .put("hls", hls)
        .put("homepage", homepage ?: JSONObject.NULL)

    companion object {
        /** Reads what [toJson] wrote; null when it isn't a usable station. */
        fun fromJson(o: JSONObject): Station? {
            val uuid = o.str("uuid") ?: return null
            val url = o.str("url") ?: return null
            val tags = o.optJSONArray("tags")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optString(i).trim().takeIf { it.isNotEmpty() } } }.orEmpty()
            return Station(
                uuid = uuid,
                name = o.str("name") ?: return null,
                url = url,
                favicon = o.str("favicon"),
                tags = tags,
                country = o.str("country"),
                countryCode = o.str("countryCode"),
                language = o.str("language"),
                codec = o.str("codec"),
                bitrate = o.optInt("bitrate", 0),
                hls = o.optBoolean("hls", false),
                homepage = o.str("homepage"),
            )
        }

        fun fromJson(json: String): Station? = runCatching { fromJson(JSONObject(json)) }.getOrNull()

        /** The station a radio MediaItem was built from (see [toMediaItem]). */
        fun fromMediaItem(item: MediaItem?): Station? {
            item ?: return null
            if (!RadioIds.isRadio(item.mediaId)) return null
            return item.mediaMetadata.extras?.getString("station")?.let { fromJson(it) }
        }

        private val TAG_NAMES = mapOf(
            "edm" to "EDM", "rnb" to "R&B", "r&b" to "R&B", "hiphop" to "Hip hop", "hip-hop" to "Hip hop",
            "lofi" to "Lo-fi", "lo-fi" to "Lo-fi", "chillout" to "Chillout", "top 40" to "Top 40", "top40" to "Top 40",
            "80s" to "80s", "90s" to "90s", "70s" to "70s", "60s" to "60s", "00s" to "00s", "bbc" to "BBC", "npr" to "NPR",
            "fm" to "FM", "am" to "AM", "uk" to "UK", "usa" to "USA",
        )

        internal fun prettyTag(raw: String): String {
            val t = raw.trim().lowercase(Locale.ROOT)
            if (t.length < 2 || t.length > 24) return ""
            TAG_NAMES[t]?.let { return it }
            return t.replaceFirstChar { it.titlecase(Locale.getDefault()) }
        }
    }
}

/** Trimmed string, or null when missing, JSON null, blank or the literal "null". */
private fun JSONObject.str(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
}

/** Media ids for radio stations: "radio:<stationuuid>". */
object RadioIds {
    const val PREFIX = "radio:"
    fun isRadio(mediaId: String?): Boolean = mediaId?.startsWith(PREFIX) == true
    fun uuid(mediaId: String?): String? = mediaId?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.takeIf { it.isNotBlank() }
}

/**
 * Internet radio from the free Radio Browser directory: search, genres, top lists, favourites and recently played.
 * Every call is main-safe and returns an empty list on failure; nothing here throws to the UI.
 */
class RadioRepository(context: Context, http: OkHttpClient, private val scope: CoroutineScope) {
    private val app = context.applicationContext

    /** Same pool as the app's client, with quicker timeouts so a dead mirror hands over to the next one fast. */
    private val client = http.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()
    private val userAgent = "Radioly/${BuildConfig.VERSION_NAME} (https://radioly.com)"

    /** The mirror that answered last; tried first next time. */
    @Volatile private var server: String? = null
    @Volatile private var pool: List<String>? = null
    private val discoverLock = Mutex()

    private val _reachable = MutableStateFlow(true)
    /** False after a request that no mirror answered; true again after the next one that works. */
    val reachable: StateFlow<Boolean> = _reachable.asStateFlow()

    private val _favorites = MutableStateFlow<List<Station>>(emptyList())
    val favorites: StateFlow<List<Station>> = _favorites.asStateFlow()

    private val _recent = MutableStateFlow<List<Station>>(emptyList())
    val recent: StateFlow<List<Station>> = _recent.asStateFlow()

    /** Every station seen this session, so a "radio:" media id can become a station again. */
    private val seen = ConcurrentHashMap<String, Station>()
    private val cache = ConcurrentHashMap<String, Cached>()

    private class Cached(val at: Long, val stations: List<Station>)

    private val favFile = AtomicFile(File(app.filesDir, "radio_favorites.json"))
    private val recentFile = AtomicFile(File(app.filesDir, "radio_recent.json"))
    private val writeLock = Mutex()
    private val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch(Dispatchers.IO) {
            try {
                val favs = readList(favFile)
                val rec = readList(recentFile)
                // Anything changed before the files were read stays (in front); the saved lists fill in behind it.
                _favorites.update { now -> (now + favs).distinctBy { it.uuid } }
                _recent.update { now -> (now + rec).distinctBy { it.uuid }.take(MAX_RECENT) }
                (favs + rec).forEach { seen[it.uuid] = it }
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    // ------------------------------------------------------------------ queries

    /** Stations whose name matches [query]; topped up with ones tagged with it ("jazz", "news"). */
    suspend fun search(query: String, limit: Int = 40): List<Station> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        return safe {
            coroutineScope {
                val byName = async { fetch("json/stations/search", listOf("name" to q) + common(limit), limit) }
                val byTag = async { fetch("json/stations/search", listOf("tag" to q.lowercase(Locale.ROOT)) + common(limit), limit) }
                dedupe(byName.await() + byTag.await()).take(limit)
            }
        }
    }

    /** The most-listened stations with [tag], in [countryCode] when given. */
    suspend fun byTag(tag: String, countryCode: String? = null, limit: Int = 40): List<Station> {
        val t = tag.trim().lowercase(Locale.ROOT)
        if (t.isEmpty()) return emptyList()
        val cc = countryCode?.trim()?.uppercase()?.takeIf { it.length == 2 }
        return cached("tag:$t:$cc:$limit") {
            val base = listOf("tag" to t) + listOfNotNull(cc?.let { "countrycode" to it }) + common(limit)
            val exact = fetch("json/stations/search", base + ("tagExact" to "true"), limit)
            // "lofi" is usually tagged exactly; rarer tags ("devotional") often only appear inside longer ones.
            if (exact.size >= limit / 3 || !_reachable.value) exact
            else dedupe(exact + fetch("json/stations/search", base, limit)).take(limit)
        }
    }

    /** A few tag lists merged: interleaved so no single tag dominates the top, deduped. */
    suspend fun byTags(tags: List<String>, countryCode: String? = null, limit: Int = 30): List<Station> {
        val wanted = tags.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct().take(4)
        if (wanted.isEmpty()) return emptyList()
        return safe {
            val lists = coroutineScope { wanted.map { t -> async { byTag(t, countryCode, limit) } }.awaitAll() }
            val mixed = ArrayList<Station>()
            val longest = lists.maxOf { it.size }
            for (i in 0 until longest) for (l in lists) l.getOrNull(i)?.let(mixed::add)
            dedupe(mixed).take(limit)
        }
    }

    /** Most-clicked stations in [countryCode] (exact), or worldwide when null. */
    suspend fun top(countryCode: String?, limit: Int = 30): List<Station> {
        val cc = countryCode?.trim()?.uppercase()?.takeIf { it.length == 2 }
        return cached("top:$cc:$limit") {
            if (cc == null) fetch("json/stations/topclick/${fetchLimit(limit)}", listOf("hidebroken" to "true"), limit)
            else fetch("json/stations/search", listOf("countrycode" to cc) + common(limit), limit)
        }
    }

    /** Fresh copies of specific stations (e.g. favourites), in the order asked for. */
    suspend fun byUuids(uuids: List<String>): List<Station> {
        val ids = uuids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (ids.isEmpty()) return emptyList()
        return safe {
            val found = ids.chunked(50).flatMap { chunk ->
                fetch("json/stations/byuuid", listOf("uuids" to chunk.joinToString(",")), chunk.size, strict = false)
            }.associateBy { it.uuid }
            ids.mapNotNull { found[it] }
        }
    }

    /** Counts a play with Radio Browser, as it asks apps to do. Failures are ignored. */
    suspend fun click(station: Station) {
        try {
            get("json/url/${station.uuid}", emptyList(), countFailure = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
        }
    }

    // ------------------------------------------------------------------ favourites and recent

    fun isFavorite(uuid: String): Boolean = _favorites.value.any { it.uuid == uuid }

    fun toggleFavorite(station: Station) {
        seen[station.uuid] = station
        _favorites.update { list ->
            if (list.any { it.uuid == station.uuid }) list.filterNot { it.uuid == station.uuid } else listOf(station) + list
        }
        persist(favFile, _favorites)
    }

    /** A station started playing: it goes to the front of Recent, and the play is counted with Radio Browser. */
    fun played(station: Station) {
        seen[station.uuid] = station
        _recent.update { list -> (listOf(station) + list.filterNot { it.uuid == station.uuid }).take(MAX_RECENT) }
        persist(recentFile, _recent)
        scope.launch(Dispatchers.IO) { click(station) }
    }

    /** Any station seen this session, favourited or recently played. */
    fun station(uuid: String): Station? =
        seen[uuid] ?: _favorites.value.firstOrNull { it.uuid == uuid } ?: _recent.value.firstOrNull { it.uuid == uuid }

    private fun persist(file: AtomicFile, flow: StateFlow<List<Station>>) {
        scope.launch(Dispatchers.IO) {
            // Never write before the saved list is read (that would replace it with only today's changes).
            loaded.await()
            writeLock.withLock {
                // The latest value, not a snapshot: quick taps in a row all end up saved, in order.
                val bytes = JSONArray().apply { flow.value.forEach { put(it.toJson()) } }.toString().toByteArray(Charsets.UTF_8)
                var out: java.io.FileOutputStream? = null
                try {
                    out = file.startWrite()
                    out.write(bytes)
                    file.finishWrite(out)
                } catch (e: IOException) {
                    if (out != null) file.failWrite(out)
                }
            }
        }
    }

    private fun readList(file: AtomicFile): List<Station> = try {
        val a = JSONArray(String(file.readFully(), Charsets.UTF_8))
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Station.fromJson(it) } }.distinctBy { it.uuid }
    } catch (e: FileNotFoundException) {
        emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    // ------------------------------------------------------------------ plumbing

    private fun fetchLimit(limit: Int) = (limit * 2).coerceIn(10, 150)

    private fun common(limit: Int) = listOf(
        "hidebroken" to "true", "order" to "clickcount", "reverse" to "true", "limit" to fetchLimit(limit).toString(),
    )

    private suspend fun safe(block: suspend () -> List<Station>): List<Station> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        emptyList()
    }

    private suspend fun cached(key: String, load: suspend () -> List<Station>): List<Station> {
        val hit = cache[key]
        if (hit != null && System.currentTimeMillis() - hit.at < TTL_MS) return hit.stations
        val fresh = safe(load)
        // Only real answers are kept: a failure (empty) is retried next time.
        if (fresh.isNotEmpty()) cache[key] = Cached(System.currentTimeMillis(), fresh)
        return fresh.ifEmpty { hit?.stations.orEmpty() }
    }

    /** GET a station list, parse, keep only playable stations, dedupe. */
    private suspend fun fetch(path: String, params: List<Pair<String, String>>, limit: Int, strict: Boolean = true): List<Station> {
        val body = get(path, params) ?: return emptyList()
        return withContext(Dispatchers.Default) {
            val arr = try { JSONArray(body) } catch (e: Exception) { return@withContext emptyList<Station>() }
            val parsed = ArrayList<Station>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val s = parse(o, strict) ?: continue
                parsed += s
            }
            val out = if (strict) dedupe(parsed).take(limit) else parsed
            if (seen.size > 4000) seen.clear()
            out.forEach { seen[it.uuid] = it }
            out
        }
    }

    private fun parse(o: JSONObject, strict: Boolean): Station? {
        val uuid = o.str("stationuuid") ?: return null
        val name = o.str("name")?.replace(Regex("\\s+"), " ") ?: return null
        val url = o.str("url_resolved") ?: o.str("url") ?: return null
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null
        val hls = o.optInt("hls", 0) == 1
        val codec = o.str("codec")
        if (strict) {
            if (o.optInt("lastcheckok", 0) != 1) return null
            if (!hls && (codec?.uppercase(Locale.ROOT) ?: "") !in CODECS) return null
        }
        return Station(
            uuid = uuid,
            name = name,
            url = url,
            favicon = o.str("favicon")?.takeIf { it.startsWith("http", ignoreCase = true) },
            tags = o.str("tags")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            country = o.str("country"),
            countryCode = o.str("countrycode")?.uppercase(Locale.ROOT),
            language = o.str("language")?.substringBefore(','),
            codec = codec,
            bitrate = o.optInt("bitrate", 0).coerceAtLeast(0),
            hls = hls,
            homepage = o.str("homepage"),
        )
    }

    /** One station per name (many are listed several times); an https copy wins over plain http. */
    private fun dedupe(list: List<Station>): List<Station> {
        val out = LinkedHashMap<String, Station>()
        for (s in list) {
            val key = s.name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.ifEmpty { s.uuid }
            val prev = out[key]
            if (prev == null) out[key] = s
            else if (!prev.url.startsWith("https", ignoreCase = true) && s.url.startsWith("https", ignoreCase = true)) out[key] = s
        }
        return out.values.toList()
    }

    /**
     * GET [path] from a Radio Browser mirror. On a network error or a 5xx the next mirror is tried (up to 3); the one
     * that answers is remembered. Null when none does.
     */
    private suspend fun get(path: String, params: List<Pair<String, String>>, countFailure: Boolean = true): String? =
        withContext(Dispatchers.IO) {
            val hosts = hosts()
            for (host in hosts.take(MAX_TRIES)) {
                val url = HttpUrl.Builder().scheme("https").host(host).addPathSegments(path)
                    .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }
                    .build()
                val request = Request.Builder().url(url)
                    .header("User-Agent", userAgent)
                    .header("Accept", "application/json")
                    .build()
                try {
                    client.newCall(request).execute().use { r ->
                        when {
                            r.isSuccessful -> {
                                val text = r.body.string()
                                server = host
                                _reachable.value = true
                                return@withContext text
                            }
                            // A client error won't get better on another mirror.
                            r.code < 500 -> {
                                _reachable.value = true
                                return@withContext null
                            }
                            else -> Unit
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                } catch (e: RuntimeException) {
                }
                if (server == host) server = null
            }
            // Nobody answered: look the mirrors up again next time (the list may have changed).
            pool = null
            if (countFailure) _reachable.value = false
            null
        }

    private suspend fun hosts(): List<String> {
        val list = pool ?: discoverLock.withLock { pool ?: discover().also { pool = it } }
        val first = server?.takeIf { it in list } ?: list.random()
        return listOf(first) + (list - first).shuffled()
    }

    /** The live mirror list from all.api.radio-browser.info, or a known set when that can't be read. */
    private fun discover(): List<String> {
        try {
            val request = Request.Builder().url("https://all.api.radio-browser.info/json/servers")
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .build()
            val text = client.newCall(request).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
                ?: return FALLBACK_SERVERS
            val a = JSONArray(text)
            return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.str("name") }
                .map { it.lowercase(Locale.ROOT) }
                .filter { it.endsWith(".api.radio-browser.info") }
                .distinct()
                .ifEmpty { FALLBACK_SERVERS }
        } catch (e: Exception) {
            return FALLBACK_SERVERS
        }
    }

    companion object {
        private const val MAX_TRIES = 3
        private const val MAX_RECENT = 20
        private const val TTL_MS = 30 * 60 * 1000L
        private val CODECS = setOf("MP3", "AAC", "AAC+", "OGG", "OPUS", "FLAC")
        private val FALLBACK_SERVERS = listOf(
            "de1.api.radio-browser.info",
            "de2.api.radio-browser.info",
            "nl1.api.radio-browser.info",
            "at1.api.radio-browser.info",
            "fi1.api.radio-browser.info",
        )
    }
}

/** Turns the app's mood phrases (Sky Mix, place mixes) into Radio Browser tags. */
object RadioMoods {
    private val DEFAULT = listOf("pop", "hits")

    private val EXACT = mapOf(
        // Sky Mix: weather and time of day.
        "rainy day songs" to listOf("chillout", "lounge", "jazz"),
        "mellow cloudy day songs" to listOf("chillout", "acoustic", "easy listening"),
        "cozy winter songs" to listOf("jazz", "acoustic", "easy listening"),
        "fresh morning songs" to listOf("pop", "acoustic", "indie"),
        "feel good afternoon songs" to listOf("pop", "hits", "top 40"),
        "sunset golden hour songs" to listOf("chillout", "lounge", "soul"),
        "evening chill songs" to listOf("chillout", "lounge", "smooth jazz"),
        "late night songs" to listOf("chillout", "ambient", "jazz"),
        // Place mixes: home and work.
        "lazy morning songs" to listOf("acoustic", "easy listening", "jazz"),
        "chill afternoon songs" to listOf("chillout", "lounge", "indie"),
        "cozy evening songs" to listOf("smooth jazz", "lounge", "acoustic"),
        "late night calm songs" to listOf("ambient", "chillout", "classical"),
        "relaxing evening songs" to listOf("relax", "chillout", "smooth jazz"),
        "focus music for work" to listOf("lofi", "ambient", "classical"),
        // Place mixes: everywhere else.
        "beach vibes songs" to listOf("chillout", "reggae", "lounge"),
        "mountain road trip acoustic songs" to listOf("acoustic", "folk", "indie"),
        "travel songs" to listOf("pop", "rock", "indie"),
        "chill lounge songs" to listOf("lounge", "chillout", "smooth jazz"),
        "gym workout songs" to listOf("dance", "electronic", "edm"),
        "travel commute songs" to listOf("pop", "hits", "news"),
        "study music lofi" to listOf("lofi", "ambient", "classical"),
        "coffee shop acoustic songs" to listOf("acoustic", "jazz", "folk"),
        "party songs" to listOf("dance", "house", "hits"),
        "dinner jazz songs" to listOf("jazz", "smooth jazz", "lounge"),
        "feel good pop hits" to listOf("pop", "hits", "top 40"),
        "walking songs" to listOf("pop", "indie", "rock"),
        "calm acoustic songs" to listOf("acoustic", "folk", "easy listening"),
        "peaceful devotional songs" to listOf("devotional", "spiritual", "bhajan"),
    )

    /** For phrases that aren't in [EXACT]: the first keyword found wins. */
    private val KEYWORDS = listOf(
        listOf("devotional", "bhajan", "spiritual", "gospel", "worship", "prayer") to listOf("devotional", "spiritual"),
        listOf("gym", "workout", "running", "run ", "fitness") to listOf("dance", "electronic", "edm"),
        listOf("party", "club", "dance") to listOf("dance", "house", "hits"),
        listOf("focus", "study", "lofi", "lo-fi", "work") to listOf("lofi", "ambient", "classical"),
        listOf("rain", "monsoon", "storm") to listOf("chillout", "lounge", "jazz"),
        listOf("jazz", "dinner") to listOf("jazz", "smooth jazz", "lounge"),
        listOf("coffee", "acoustic", "unplugged") to listOf("acoustic", "folk", "jazz"),
        listOf("lounge", "beach", "summer") to listOf("chillout", "lounge", "reggae"),
        listOf("road trip", "drive", "travel", "commute") to listOf("pop", "rock", "indie"),
        listOf("sleep", "calm", "peaceful", "relax", "late night", "night") to listOf("ambient", "chillout", "classical"),
        listOf("winter", "cozy", "cosy") to listOf("jazz", "acoustic", "easy listening"),
        listOf("morning", "sunrise") to listOf("pop", "acoustic", "indie"),
        listOf("sunset", "golden", "evening", "chill") to listOf("chillout", "lounge", "soul"),
        listOf("bollywood", "hindi") to listOf("bollywood", "hindi"),
        listOf("punjabi") to listOf("punjabi", "bhangra"),
        listOf("hip hop", "hiphop", "rap") to listOf("hiphop", "rap"),
        listOf("rock") to listOf("rock", "classic rock"),
        listOf("classical", "piano") to listOf("classical", "piano"),
        listOf("romantic", "love") to listOf("love songs", "soft rock", "rnb"),
        listOf("80s", "retro", "oldies") to listOf("80s", "oldies"),
        listOf("pop", "hits", "feel good", "walking") to listOf("pop", "hits", "top 40"),
    )

    fun tagsFor(query: String): List<String> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return DEFAULT
        EXACT[q]?.let { return it }
        val padded = "$q "
        return KEYWORDS.firstOrNull { (words, _) -> words.any { it in padded } }?.second ?: DEFAULT
    }
}

/** Genre chips: label to Radio Browser tag. */
val RadioGenres: List<Pair<String, String>> = listOf(
    "Pop" to "pop",
    "Rock" to "rock",
    "Jazz" to "jazz",
    "Lo-fi" to "lofi",
    "Chill" to "chillout",
    "Classical" to "classical",
    "Dance" to "dance",
    "Hip hop" to "hiphop",
    "Bollywood" to "bollywood",
    "Indie" to "indie",
    "Electronic" to "electronic",
    "Ambient" to "ambient",
    "80s" to "80s",
    "News" to "news",
    "Talk" to "talk",
    "Devotional" to "devotional",
)
