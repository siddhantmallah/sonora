package com.sonora.player.data

import android.content.Context
import android.os.Bundle
import android.util.AtomicFile
import android.util.Xml
import androidx.compose.runtime.Immutable
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.sonora.player.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * A podcast show. Found through Apple's podcast directory (which lists nearly every public podcast, whichever host
 * it's on: Spotify for Creators, Buzzsprout, Libsyn, Acast, iHeart, Megaphone…) or added by its RSS link. Episodes
 * always come from the show's own RSS feed, so they play straight from the podcaster's host.
 */
@Immutable
data class Podcast(
    val feedUrl: String,
    val title: String,
    val author: String?,
    val artwork: String?,
    val genre: String? = null,
    /** Apple's id, when it came from the directory. */
    val appleId: Long? = null,
) {
    val key: String get() = PodcastIds.hash(feedUrl)

    fun toJson(): JSONObject = JSONObject()
        .put("feedUrl", feedUrl).put("title", title)
        .put("author", author ?: JSONObject.NULL).put("artwork", artwork ?: JSONObject.NULL)
        .put("genre", genre ?: JSONObject.NULL).put("appleId", appleId ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): Podcast? = Podcast(
            feedUrl = o.s("feedUrl") ?: return null,
            title = o.s("title") ?: return null,
            author = o.s("author"),
            artwork = o.s("artwork"),
            genre = o.s("genre"),
            appleId = o.optLong("appleId", 0L).takeIf { it > 0 },
        )
    }
}

/** A show as its feed describes it, with its episodes, newest first. */
@Immutable
data class PodcastShow(val podcast: Podcast, val description: String?, val link: String?, val episodes: List<Episode>)

/** One episode, with everything needed to play it again later (it travels inside its MediaItem). */
@Immutable
data class Episode(
    val feedUrl: String,
    val guid: String,
    val title: String,
    val audioUrl: String,
    val mime: String?,
    val publishedAt: Long,
    val durationMs: Long,
    val description: String?,
    val image: String?,
    val showTitle: String,
    val showArt: String?,
) {
    /** Stable across feed refreshes: the show plus the episode's guid (or its audio link when it has none). */
    val key: String get() = PodcastIds.hash("$feedUrl|$guid")
    val mediaId: String get() = PodcastIds.PREFIX + key
    val art: String? get() = image ?: showArt

    fun toMediaItem(): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(showTitle)
            .setAlbumTitle(showTitle)
            .setArtworkUri(art?.let { android.net.Uri.parse(it) })
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
            .apply { if (durationMs > 0) setDurationMs(durationMs) }
            .setExtras(Bundle().apply { putString("source", "podcast"); putString("episode", toJson().toString()) })
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(audioUrl)
            .apply { mime?.takeIf { it.startsWith("audio/") || it.startsWith("video/") }?.let { setMimeType(it) } }
            .setMediaMetadata(meta)
            .build()
    }

    fun toJson(): JSONObject = JSONObject()
        .put("feedUrl", feedUrl).put("guid", guid).put("title", title).put("audioUrl", audioUrl)
        .put("mime", mime ?: JSONObject.NULL).put("publishedAt", publishedAt).put("durationMs", durationMs)
        .put("description", description?.take(600) ?: JSONObject.NULL).put("image", image ?: JSONObject.NULL)
        .put("showTitle", showTitle).put("showArt", showArt ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): Episode? = Episode(
            feedUrl = o.s("feedUrl") ?: return null,
            guid = o.s("guid") ?: return null,
            title = o.s("title") ?: return null,
            audioUrl = o.s("audioUrl") ?: return null,
            mime = o.s("mime"),
            publishedAt = o.optLong("publishedAt", 0L),
            durationMs = o.optLong("durationMs", 0L),
            description = o.s("description"),
            image = o.s("image"),
            showTitle = o.s("showTitle") ?: "",
            showArt = o.s("showArt"),
        )

        fun fromMediaItem(item: MediaItem?): Episode? {
            item ?: return null
            if (!PodcastIds.isPodcast(item.mediaId)) return null
            return item.mediaMetadata.extras?.getString("episode")?.let { runCatching { fromJson(JSONObject(it)) }.getOrNull() }
        }
    }
}

/** Where you are in an episode. [done]: listened to the end (or marked played). */
@Immutable
data class EpisodeProgress(val positionMs: Long, val durationMs: Long, val done: Boolean, val at: Long) {
    val fraction: Float get() = if (done) 1f else if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val leftMs: Long get() = (durationMs - positionMs).coerceAtLeast(0)
}

object PodcastIds {
    const val PREFIX = "pod:"
    fun isPodcast(mediaId: String?): Boolean = mediaId?.startsWith(PREFIX) == true
    fun key(mediaId: String?): String? = mediaId?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)

    fun hash(s: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
        return d.take(10).joinToString("") { "%02x".format(it) }
    }
}

/** Apple's podcast categories (genre ids from its directory), in the order they're offered. */
val PodcastGenres: List<Pair<String, Int>> = listOf(
    "Comedy" to 1303, "News" to 1489, "True crime" to 1488, "Society" to 1324, "Business" to 1321,
    "Sports" to 1545, "Health" to 1512, "Education" to 1304, "Technology" to 1318, "History" to 1487,
    "Arts" to 1301, "Music" to 1310, "Science" to 1533, "Kids & family" to 1305, "Fiction" to 1483,
    "Religion" to 1314, "Film & TV" to 1309,
)

/** Not a podcast link we can open, with the reason in words for the person who pasted it. */
class PodcastLinkException(message: String) : Exception(message)

class PodcastRepository(context: Context, http: OkHttpClient, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val client = http.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()
    private val userAgent = "Radioly/${BuildConfig.VERSION_NAME} (https://radioly.in)"

    private val _subscriptions = MutableStateFlow<List<Podcast>>(emptyList())
    val subscriptions: StateFlow<List<Podcast>> = _subscriptions.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, EpisodeProgress>>(emptyMap())
    /** By [Episode.key]. */
    val progress: StateFlow<Map<String, EpisodeProgress>> = _progress.asStateFlow()

    /** Episodes started and not finished, most recent first (kept with the progress so they can be resumed). */
    private val _inProgress = MutableStateFlow<List<Episode>>(emptyList())
    val inProgress: StateFlow<List<Episode>> = _inProgress.asStateFlow()

    private val prefs = app.getSharedPreferences("podcasts", Context.MODE_PRIVATE)
    private val _speed = MutableStateFlow(prefs.getFloat("speed", 1f))
    /** Podcasts keep their own speed, apart from music's. */
    val speed: StateFlow<Float> = _speed.asStateFlow()

    private val subsFile = AtomicFile(File(app.filesDir, "podcast_subscriptions.json"))
    private val progressFile = AtomicFile(File(app.filesDir, "podcast_progress.json"))
    private val writeLock = Mutex()
    private val loaded = CompletableDeferred<Unit>()

    /** Every show seen this session, so a show page can draw its title and cover before its feed loads. */
    private val seen = ConcurrentHashMap<String, Podcast>()
    fun known(feedUrl: String): Podcast? = _subscriptions.value.firstOrNull { it.feedUrl == feedUrl } ?: seen[feedUrl]
    fun remember(p: Podcast) { seen.putIfAbsent(p.feedUrl, p) }

    private class CachedShow(val at: Long, val show: PodcastShow)
    private val shows = ConcurrentHashMap<String, CachedShow>()
    private class CachedList(val at: Long, val list: List<Podcast>)
    private val lists = ConcurrentHashMap<String, CachedList>()

    init {
        scope.launch(Dispatchers.IO) {
            try {
                val subs = readArray(subsFile)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Podcast::fromJson) } }.orEmpty()
                _subscriptions.update { now -> (now + subs).distinctBy { it.feedUrl } }
                readObject(progressFile)?.let { o ->
                    val map = HashMap<String, EpisodeProgress>()
                    o.optJSONObject("progress")?.let { p ->
                        p.keys().forEach { k ->
                            p.optJSONObject(k)?.let { e ->
                                map[k] = EpisodeProgress(e.optLong("pos"), e.optLong("dur"), e.optBoolean("done"), e.optLong("at"))
                            }
                        }
                    }
                    val eps = o.optJSONArray("episodes")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Episode::fromJson) } }.orEmpty()
                    _progress.update { now -> map + now }
                    _inProgress.update { now -> (now + eps).distinctBy { it.key } }
                }
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    // ------------------------------------------------------------------ the directory

    private fun country(): String = Locale.getDefault().country.lowercase(Locale.ROOT).takeIf { it.length == 2 } ?: "us"

    /** Apple's top shows in this country right now (or in a [genreId]), with their feeds. */
    suspend fun top(genreId: Int? = null, limit: Int = 50): List<Podcast> = cachedList("top/${country()}/$genreId/$limit") {
        val cc = country()
        // Apple's charts list shows by id only; one lookup then fetches their feed links in a single call.
        val ids: List<Long> = if (genreId == null) {
            val json = get("https://rss.marketingtools.apple.com/api/v2/$cc/podcasts/top/$limit/podcasts.json")
                ?: get("https://rss.applemarketingtools.com/api/v2/$cc/podcasts/top/$limit/podcasts.json")
            val results = json?.let { JSONObject(it).optJSONObject("feed")?.optJSONArray("results") }
            (0 until (results?.length() ?: 0)).mapNotNull { results!!.optJSONObject(it)?.optString("id")?.toLongOrNull() }
        } else {
            val json = get("https://itunes.apple.com/$cc/rss/toppodcasts/limit=$limit/genre=$genreId/json")
            val entries = json?.let { JSONObject(it).optJSONObject("feed")?.optJSONArray("entry") }
            (0 until (entries?.length() ?: 0)).mapNotNull {
                entries!!.optJSONObject(it)?.optJSONObject("id")?.optJSONObject("attributes")?.optString("im:id")?.toLongOrNull()
            }
        }
        if (ids.isEmpty()) {
            // The chart didn't answer: the category's name as a search is the next best thing.
            val name = PodcastGenres.firstOrNull { it.second == genreId }?.first
            return@cachedList if (name != null) search(name) else emptyList()
        }
        val found = lookup(ids)
        ids.mapNotNull { found[it] }
    }

    /** Shows in Apple's directory matching [term]. */
    suspend fun search(term: String, limit: Int = 40): List<Podcast> {
        val q = term.trim()
        if (q.length < 2) return emptyList()
        return cachedList("search/${country()}/${q.lowercase()}") {
            val url = "https://itunes.apple.com/search".toHttpUrlOrNull()!!.newBuilder()
                .addQueryParameter("media", "podcast").addQueryParameter("entity", "podcast")
                .addQueryParameter("term", q).addQueryParameter("limit", "$limit")
                .addQueryParameter("country", country()).build().toString()
            parseApple(get(url))
        }
    }

    private suspend fun lookup(ids: List<Long>): Map<Long, Podcast> {
        val out = HashMap<Long, Podcast>()
        for (chunk in ids.distinct().chunked(100)) {
            val json = get("https://itunes.apple.com/lookup?id=${chunk.joinToString(",")}&entity=podcast&country=${country()}")
            parseApple(json).forEach { p -> p.appleId?.let { out[it] = p } }
        }
        return out
    }

    private fun parseApple(json: String?): List<Podcast> {
        val a = json?.let { runCatching { JSONObject(it).optJSONArray("results") }.getOrNull() } ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val feed = o.s("feedUrl") ?: return@mapNotNull null
            Podcast(
                feedUrl = feed,
                title = o.s("collectionName") ?: o.s("trackName") ?: return@mapNotNull null,
                author = o.s("artistName"),
                artwork = o.s("artworkUrl600") ?: o.s("artworkUrl100"),
                genre = o.s("primaryGenreName")?.takeUnless { it == "Podcasts" },
                appleId = o.optLong("collectionId", 0L).takeIf { it > 0 },
            )
        }.distinctBy { it.feedUrl }.onEach { remember(it) }
    }

    /**
     * A show from something pasted: an RSS link, or an Apple Podcasts page. Platform-exclusive shows (Spotify
     * originals, say) have no public feed, and say so.
     */
    suspend fun fromLink(raw: String): PodcastShow {
        val text = raw.trim()
        val url = (if (text.startsWith("http://") || text.startsWith("https://")) text else "https://$text").toHttpUrlOrNull()
            ?: throw PodcastLinkException("That doesn't look like a link.")
        val host = url.host.lowercase(Locale.ROOT)
        when {
            host.endsWith("podcasts.apple.com") || host.endsWith("itunes.apple.com") -> {
                val id = Regex("id(\\d{5,})").find(url.encodedPath)?.groupValues?.get(1)?.toLongOrNull()
                    ?: throw PodcastLinkException("Couldn't find the show in that Apple Podcasts link.")
                val p = lookup(listOf(id))[id] ?: throw PodcastLinkException("Apple doesn't list a public feed for that show.")
                return show(p, force = true) ?: throw PodcastLinkException("The show's feed isn't answering right now.")
            }
            host.endsWith("spotify.com") -> throw PodcastLinkException(
                "Spotify links can't be opened here. Search for the show by name: most shows on Spotify also publish an RSS feed.",
            )
            host.endsWith("youtube.com") || host == "youtu.be" -> throw PodcastLinkException("That's a video link, not a podcast feed. Search for the show by name.")
        }
        val stub = Podcast(url.toString(), url.host, null, null)
        return show(stub, force = true) ?: throw PodcastLinkException("That link isn't a podcast feed, or it isn't answering.")
    }

    // ------------------------------------------------------------------ feeds

    /** The show's feed, parsed (cached for 20 minutes unless [force]). Null when it can't be read. */
    suspend fun show(podcast: Podcast, force: Boolean = false): PodcastShow? {
        val now = System.currentTimeMillis()
        shows[podcast.feedUrl]?.takeIf { !force && now - it.at < SHOW_TTL }?.let { return it.show }
        val parsed = fetchFeed(podcast) ?: return shows[podcast.feedUrl]?.show
        shows[podcast.feedUrl] = CachedShow(now, parsed)
        seen[podcast.feedUrl] = parsed.podcast
        // Keep a subscription's title and artwork in step with its feed.
        if (isSubscribed(podcast.feedUrl)) {
            _subscriptions.update { l -> l.map { if (it.feedUrl == podcast.feedUrl) parsed.podcast.copy(appleId = it.appleId ?: parsed.podcast.appleId) else it } }
            persistSubs()
        }
        return parsed
    }

    /** Downloads and reads the feed in one pass (the parser pulls from the network as it goes). */
    private suspend fun fetchFeed(podcast: Podcast): PodcastShow? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(podcast.feedUrl).header("User-Agent", userAgent)
                .header("Accept", "application/rss+xml, application/xml, text/xml, */*").build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val body = r.body ?: return@use null
                // charStream picks the charset from the headers or a byte-order mark.
                PodcastFeed.parse(podcast, body.charStream(), Xml.newPullParser())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** The newest episodes across your subscriptions, newest first. */
    suspend fun latest(perShow: Int = 3, limit: Int = 30): List<Episode> = coroutineScope {
        val gate = Semaphore(4)
        _subscriptions.value.map { p -> async { gate.withPermit { show(p)?.episodes?.take(perShow).orEmpty() } } }
            .awaitAll().flatten().sortedByDescending { it.publishedAt }.take(limit)
    }

    // ------------------------------------------------------------------ yours

    fun isSubscribed(feedUrl: String): Boolean = _subscriptions.value.any { it.feedUrl == feedUrl }

    fun toggleSubscription(p: Podcast) {
        _subscriptions.update { l -> if (l.any { it.feedUrl == p.feedUrl }) l.filterNot { it.feedUrl == p.feedUrl } else listOf(p) + l }
        persistSubs()
    }

    fun setSpeed(v: Float) {
        val s = v.coerceIn(0.5f, 3f)
        _speed.value = s
        prefs.edit().putFloat("speed", s).apply()
    }

    fun progressOf(e: Episode): EpisodeProgress? = _progress.value[e.key]

    /** Called while an episode plays (and when it stops), so it can be resumed later. */
    fun saveProgress(e: Episode, positionMs: Long, durationMs: Long) {
        val dur = if (durationMs > 0) durationMs else e.durationMs
        val done = dur > 0 && positionMs >= dur - 30_000
        _progress.update { it + (e.key to EpisodeProgress(positionMs, dur, done, System.currentTimeMillis())) }
        _inProgress.update { l ->
            if (done || positionMs < 15_000) l.filterNot { it.key == e.key } else (listOf(e) + l.filterNot { it.key == e.key }).take(MAX_IN_PROGRESS)
        }
        persistProgress()
    }

    fun setPlayed(e: Episode, played: Boolean) {
        _progress.update { m ->
            if (played) m + (e.key to EpisodeProgress(e.durationMs, e.durationMs, true, System.currentTimeMillis())) else m - e.key
        }
        _inProgress.update { l -> l.filterNot { it.key == e.key } }
        persistProgress()
    }

    /** The episode a "pod:" media id stands for, when it was played or saved here. */
    fun episode(key: String): Episode? =
        _inProgress.value.firstOrNull { it.key == key } ?: shows.values.asSequence().flatMap { it.show.episodes }.firstOrNull { it.key == key }

    // ------------------------------------------------------------------ plumbing

    private fun persistSubs() = write(subsFile) { JSONArray().apply { _subscriptions.value.forEach { put(it.toJson()) } }.toString() }

    private fun persistProgress() = write(progressFile) {
        val p = JSONObject()
        // Only the last 2000 episodes touched are remembered.
        _progress.value.entries.sortedByDescending { it.value.at }.take(2000).forEach { (k, v) ->
            p.put(k, JSONObject().put("pos", v.positionMs).put("dur", v.durationMs).put("done", v.done).put("at", v.at))
        }
        JSONObject().put("progress", p).put("episodes", JSONArray().apply { _inProgress.value.forEach { put(it.toJson()) } }).toString()
    }

    private var pendingWrites = HashMap<String, kotlinx.coroutines.Job>()

    private fun write(file: AtomicFile, body: () -> String) {
        val name = file.baseFile.name
        synchronized(pendingWrites) {
            pendingWrites[name]?.cancel()
            pendingWrites[name] = scope.launch(Dispatchers.IO) {
                loaded.await()
                kotlinx.coroutines.delay(400) // progress ticks often: write once things settle
                writeLock.withLock {
                    val bytes = body().toByteArray(Charsets.UTF_8)
                    var out: java.io.FileOutputStream? = null
                    try {
                        out = file.startWrite(); out.write(bytes); file.finishWrite(out)
                    } catch (e: Exception) {
                        if (out != null) file.failWrite(out)
                    }
                }
            }
        }
    }

    private fun readArray(f: AtomicFile): JSONArray? = try { JSONArray(String(f.readFully(), Charsets.UTF_8)) } catch (e: FileNotFoundException) { null } catch (e: Exception) { null }
    private fun readObject(f: AtomicFile): JSONObject? = try { JSONObject(String(f.readFully(), Charsets.UTF_8)) } catch (e: FileNotFoundException) { null } catch (e: Exception) { null }

    private suspend fun cachedList(key: String, load: suspend () -> List<Podcast>): List<Podcast> {
        val now = System.currentTimeMillis()
        lists[key]?.takeIf { now - it.at < LIST_TTL }?.let { return it.list }
        val l = try { load() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
        if (l.isNotEmpty()) lists[key] = CachedList(now, l)
        return l.ifEmpty { lists[key]?.list.orEmpty() }
    }

    private suspend fun get(url: String, accept: String = "application/json"): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", accept).build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val body = r.body ?: return@use null
                if (body.contentLength() > MAX_FEED_BYTES) return@use null
                val source = body.source()
                source.request(MAX_FEED_BYTES)
                body.string()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        private const val SHOW_TTL = 20 * 60_000L
        private const val LIST_TTL = 60 * 60_000L
        private const val MAX_IN_PROGRESS = 30
        private const val MAX_FEED_BYTES = 12L * 1024 * 1024

    }
}

/** Reads a podcast's RSS (or Atom) feed. Plain Kotlin over any XmlPullParser, so it's tested off the phone. */
internal object PodcastFeed {
    private const val MAX_EPISODES = 500

    fun parse(podcast: Podcast, xml: String, p: XmlPullParser): PodcastShow = parse(podcast, java.io.StringReader(xml), p)

    /**
     * Reads the feed as it arrives and stops after [MAX_EPISODES] (newest first in nearly every feed), so a show with
     * thousands of episodes doesn't have to download in full.
     */
    fun parse(podcast: Podcast, input: java.io.Reader, p: XmlPullParser): PodcastShow {
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        runCatching { p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        p.setInput(skipLeadingJunk(input))
        // Real feeds carry HTML entities (&nbsp;, &rsquo;) XML doesn't define: teach the parser them (after setInput,
        // which resets its table).
        for ((name, value) in NAMED) if (name !in XML_BUILTIN) runCatching { p.defineEntityReplacementText(name, value) }
        var title: String? = null
        var author: String? = null
        var description: String? = null
        var link: String? = null
        var image: String? = null
        var category: String? = null
        val episodes = ArrayList<Episode>()
        // Per item.
        var inItem = false
        var iTitle: String? = null; var iGuid: String? = null; var iUrl: String? = null; var iType: String? = null
        var iDate = 0L; var iDur = 0L; var iDesc: String? = null; var iImage: String? = null
        val stack = ArrayList<String>()
        val text = StringBuilder()
        fun tag(name: String, ns: String): String = when {
            ns.contains("itunes", ignoreCase = true) -> "itunes:$name"
            ns.contains("purl.org/rss/1.0/modules/content") -> "content:$name"
            ns.contains("search.yahoo.com/mrss") -> "media:$name"
            else -> name
        }
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT && episodes.size < MAX_EPISODES) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val t = tag(p.name, p.namespace.orEmpty())
                    stack += t
                    text.setLength(0)
                    when (t) {
                        "item", "entry" -> {
                            inItem = true
                            iTitle = null; iGuid = null; iUrl = null; iType = null; iDate = 0L; iDur = 0L; iDesc = null; iImage = null
                        }
                        "enclosure" -> if (inItem) {
                            val u = p.getAttributeValue(null, "url")
                            if (iUrl == null && !u.isNullOrBlank()) { iUrl = u.trim(); iType = p.getAttributeValue(null, "type") }
                        }
                        "itunes:image" -> {
                            val h = p.getAttributeValue(null, "href")?.trim()?.takeIf { it.isNotEmpty() }
                            if (inItem) iImage = iImage ?: h else image = image ?: h
                        }
                        "itunes:category" -> if (!inItem && category == null) category = p.getAttributeValue(null, "text")
                        "link" -> if (inItem && iUrl == null && p.getAttributeValue(null, "rel") == "enclosure") {
                            iUrl = p.getAttributeValue(null, "href"); iType = p.getAttributeValue(null, "type")
                        }
                        "media:content" -> if (inItem && iUrl == null) {
                            iUrl = p.getAttributeValue(null, "url"); iType = p.getAttributeValue(null, "type")
                        }
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> p.text?.let { text.append(it) }
                XmlPullParser.END_TAG -> {
                    val t = stack.removeLastOrNull() ?: ""
                    val parent = stack.lastOrNull()
                    val v = text.toString().trim()
                    text.setLength(0)
                    if (inItem && v.isNotEmpty()) when (t) {
                        "title" -> if (parent == "item" || parent == "entry") iTitle = v
                        "itunes:title" -> if (iTitle == null) iTitle = v
                        "guid", "id" -> iGuid = v
                        "pubDate", "published", "updated" -> if (iDate == 0L) iDate = parseDate(v)
                        "itunes:duration" -> iDur = parseDuration(v)
                        "content:encoded" -> iDesc = v
                        "description", "summary", "itunes:summary" -> if (iDesc == null) iDesc = v
                    } else if (!inItem && v.isNotEmpty()) when (t) {
                        "title" -> if (parent == "channel" || parent == "feed") title = title ?: v
                        "itunes:author" -> author = author ?: v
                        "description", "subtitle", "itunes:summary" -> if (parent == "channel" || parent == "feed") description = description ?: v
                        "link" -> if (parent == "channel") link = link ?: v
                        "url" -> if (parent == "image") image = image ?: v
                    }
                    if ((t == "item" || t == "entry") && inItem) {
                        inItem = false
                        val u = iUrl
                        if (!u.isNullOrBlank() && (u.startsWith("http://") || u.startsWith("https://"))) {
                            episodes += Episode(
                                feedUrl = podcast.feedUrl,
                                guid = iGuid ?: u,
                                title = iTitle ?: "Episode",
                                audioUrl = u,
                                mime = iType,
                                publishedAt = iDate,
                                durationMs = iDur,
                                description = iDesc?.let(::plainText),
                                image = iImage,
                                showTitle = title ?: podcast.title,
                                showArt = image ?: podcast.artwork,
                            )
                        }
                    }
                }
            }
            event = p.next()
        }
        val show = podcast.copy(
            title = title?.takeIf { it.isNotBlank() } ?: podcast.title,
            author = author ?: podcast.author,
            artwork = podcast.artwork ?: image,
            genre = podcast.genre ?: category,
        )
        // Episodes carry the show's final title and art (the channel's image tag can come after the first items).
        val fixed = episodes.map { it.copy(showTitle = show.title, showArt = image ?: show.artwork) }
            .distinctBy { it.key }
            .sortedByDescending { it.publishedAt }
        return PodcastShow(show, description?.let(::plainText), link, fixed)
    }

    private val DATE_FORMATS = listOf(
        "EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, d MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm Z",
        "dd MMM yyyy HH:mm:ss Z", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd",
    )

    internal fun parseDate(s: String): Long {
        for (f in DATE_FORMATS) {
            val fmt = SimpleDateFormat(f, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = true }
            runCatching { return fmt.parse(s)!!.time }
        }
        return 0L
    }

    /** "1:02:03", "62:03", "3723" or "3723.5" → ms. */
    internal fun parseDuration(s: String): Long {
        val parts = s.split(':').map { it.trim() }
        return runCatching {
            when (parts.size) {
                1 -> (parts[0].toDouble() * 1000).toLong()
                2 -> (parts[0].toLong() * 60 + parts[1].toDouble()).times(1000).toLong()
                else -> (parts[0].toLong() * 3600 + parts[1].toLong() * 60 + parts[2].toDouble()).times(1000).toLong()
            }
        }.getOrDefault(0L)
    }

    /** Show notes without their HTML: paragraphs kept as line breaks, entities decoded. */
    internal fun plainText(html: String): String {
        val withBreaks = html.replace(Regex("(?i)<br\\s*/?>|</p>|</li>|</h\\d>"), "\n")
        val noTags = withBreaks.replace(Regex("<[^>]+>"), "")
        return decodeEntities(noTags).replace(Regex("[ \\t\\u00A0]+"), " ").replace(Regex("\\n\\s*\\n+"), "\n\n").trim()
    }

    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0", "rsquo" to "\u2019",
        "lsquo" to "\u2018", "rdquo" to "\u201D", "ldquo" to "\u201C", "ndash" to "\u2013", "mdash" to "\u2014",
        "hellip" to "\u2026", "copy" to "\u00A9", "reg" to "\u00AE", "trade" to "\u2122", "eacute" to "\u00E9",
    )

    /** A byte-order mark or blank lines before "<?xml" make strict parsers give up: drop them. */
    private fun skipLeadingJunk(r: java.io.Reader): java.io.Reader {
        val pb = java.io.PushbackReader(if (r is java.io.BufferedReader) r else java.io.BufferedReader(r), 1)
        while (true) {
            val c = pb.read()
            if (c < 0) return pb
            if (c == 0xFEFF || Character.isWhitespace(c)) continue
            pb.unread(c)
            return pb
        }
    }

    private val XML_BUILTIN = setOf("amp", "lt", "gt", "quot", "apos")

    internal fun decodeEntities(s: String): String = Regex("&(#[xX][0-9a-fA-F]+|#\\d+|[a-zA-Z]+);").replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
            e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
            else -> NAMED[e]
        } ?: m.value
    }
}

private fun JSONObject.s(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
}
