package com.sonora.player.youtube

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import androidx.media3.common.MediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class YtSearchFilter(val label: String, val params: String?) {
    ALL("All", null),
    SONGS("Songs", "EgWKAQIIAWoMEA4QChADEAQQCRAF"),
    VIDEOS("Videos", "EgWKAQIQAWoMEA4QChADEAQQCRAF"),
    ALBUMS("Albums", "EgWKAQIYAWoMEA4QChADEAQQCRAF"),
    ARTISTS("Artists", "EgWKAQIgAWoMEA4QChADEAQQCRAF"),
    PLAYLISTS("Playlists", "EgeKAQQoAEABagwQDhAKEAMQBBAJEAU="),
    /** Not YouTube at all: songs people put on SoundCloud. */
    SOUNDCLOUD("SoundCloud", null),
}

object YtBrowse {
    const val HOME = "FEmusic_home"
    const val LIKED_SONGS = "VLLM"
    const val LIBRARY_PLAYLISTS = "FEmusic_liked_playlists"
    const val LIBRARY_ALBUMS = "FEmusic_liked_albums"
    const val LIBRARY_ARTISTS = "FEmusic_library_corpus_artists"
    const val HISTORY = "FEmusic_history"
    const val EXPLORE = "FEmusic_explore"
    const val CHARTS = "FEmusic_charts"
}

/** Everything YouTube Music: browsing, search, radio, likes, account and stream resolution. */
// False in the Play build: every network call below returns nothing there, so R8 drops InnerTube entirely.
private const val YT = com.sonora.player.BuildConfig.YOUTUBE

class YouTubeRepository(private val context: Context, http: OkHttpClient, private val scope: CoroutineScope) {
    val auth = YouTubeAuth(context)
    private val api by lazy { if (YT) InnerTube(http, auth) else throw IllegalStateException("No YouTube in this build") }
    val resolver: StreamResolver by lazy { StreamResolver(http) }

    // Metadata of every YouTube song we've shown, so queues survive restarts and notifications have titles.
    private val metaFile = File(context.filesDir, "yt_songs.json")
    private val meta = object : LinkedHashMap<String, YtSong>(256, 0.75f, true) {
        // Over the cap, drop the oldest song that isn't downloaded: downloads must keep their details so they still
        // show (and play) offline however much you browse.
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, YtSong>?): Boolean {
            if (size <= 2000) return false
            val it = entries.iterator()
            while (it.hasNext()) { if (!keep(it.next().key)) { it.remove(); break } }
            return false
        }
    }

    /** Songs whose details must never be dropped (set by the download manager: downloaded or downloading). */
    @Volatile var keep: (String) -> Boolean = { false }
    private var saveJob: Job? = null

    // Songs liked on YouTube Music (newest first), stored on the phone so the list shows instantly and offline.
    private val likedFile = File(context.filesDir, "yt_liked.json")

    // Both files are written whole to a temporary copy and swapped in (AtomicFile), so the app being killed mid-write
    // (an update installing, low memory) can't leave a cut-off file that loses every saved song. Declared before
    // init, which starts reading them on another thread.
    private val metaAtomic = AtomicFile(metaFile)
    private val likedAtomic = AtomicFile(likedFile)
    private val fileLock = Any()

    private val _liked = kotlinx.coroutines.flow.MutableStateFlow<List<YtSong>>(emptyList())
    val liked: kotlinx.coroutines.flow.StateFlow<List<YtSong>> = _liked
    /** Becomes true once stored song details are loaded, so lists that depend on them can recompute. */
    private val _metaLoaded = kotlinx.coroutines.flow.MutableStateFlow(false)
    val metaLoaded: kotlinx.coroutines.flow.StateFlow<Boolean> = _metaLoaded

    init {
        scope.launch(Dispatchers.IO) {
            loadMeta()
            loadLiked()
            _metaLoaded.value = true
        }
    }

    fun remember(songs: Collection<YtSong>) {
        if (songs.isEmpty()) return
        synchronized(meta) { songs.forEach { meta[it.videoId] = it } }
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) { delay(2000); saveMeta() }
    }

    fun song(videoId: String): YtSong? = synchronized(meta) { meta[videoId] }

    fun knownSongs(): List<YtSong> = synchronized(meta) { meta.values.toList() }

    fun mediaItem(videoId: String): MediaItem =
        song(videoId)?.toMediaItem()
            ?: MediaItem.Builder().setMediaId(YtIds.mediaId(videoId)).online(videoId).build()

    // ------------------------------------------------------------ browsing

    /** Turns a response into a page off the main thread (big pages take a while to walk). */
    private suspend fun parse(root: JSONObject): YtPage = withContext(Dispatchers.Default) { YtParser.page(root) }

    suspend fun home(): YtPage {
        if (!YT) return YtPage()
        var page = parse(api.browse(YtBrowse.HOME))
        // The home feed arrives in pages; pull a couple more for a richer screen.
        repeat(2) {
            val token = page.continuation ?: return@repeat
            val more = runCatching { parse(api.browseContinuation(token)) }.getOrNull() ?: return@repeat
            page = page.copy(shelves = page.shelves + more.shelves, continuation = more.continuation)
        }
        remember(page.allSongs)
        return page
    }

    private val charts = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<YtSong>>>()

    /**
     * Today's top songs for a country ("IN") or the world ("ZZ"), from YouTube Music charts: the "Trending" chart
     * when there is one, otherwise the daily top chart. Cached for 3 hours.
     */
    suspend fun topSongs(country: String, count: Int = 10): List<YtSong> {
        if (!YT) return emptyList()
        charts[country]?.let { (at, list) -> if (System.currentTimeMillis() - at < 3 * 3_600_000L && list.isNotEmpty()) return list }
        val page = parse(api.browse(YtBrowse.CHARTS, country = country))
        val lists = page.shelves.flatMap { it.items }.filterIsInstance<YtCollection>()
        val chart = lists.firstOrNull { it.title.startsWith("Trending", true) }
            ?: lists.firstOrNull { it.title.contains("Daily Top", true) }
            ?: lists.firstOrNull { it.title.contains("Top", true) && it.kind != YtKind.ARTIST }
            ?: return emptyList()
        val songs = browse(chart.browseId).allSongs.take(count)
        if (songs.isNotEmpty()) charts[country] = System.currentTimeMillis() to songs
        return songs
    }

    suspend fun browse(browseId: String): YtPage = if (!YT) YtPage() else parse(api.browse(browseId))
        .let { if (browseId.startsWith("MPRE")) it.albumFilledIn(browseId) else it }.also { remember(it.allSongs) }

    suspend fun more(token: String): YtPage = if (!YT) YtPage() else parse(api.browseContinuation(token)).also { remember(it.allSongs) }

    suspend fun search(query: String, filter: YtSearchFilter): YtPage =
        if (!YT) YtPage()
        else if (filter == YtSearchFilter.SOUNDCLOUD) withContext(Dispatchers.IO) { resolver.searchSoundCloud(query) }
            .also(::remember).let { YtPage(shelves = if (it.isEmpty()) emptyList() else listOf(YtShelf("", it))) }
        else parse(api.search(query, filter.params)).also { remember(it.allSongs) }

    suspend fun searchMore(token: String, filter: YtSearchFilter): YtPage =
        if (!YT) YtPage() else parse(api.searchContinuation(token, filter.params)).also { remember(it.allSongs) }

    private val artistIds = HashMap<String, String?>()

    /**
     * An artist's YouTube Music page (its browse id), found by their name: the artist result whose name matches,
     * or null when none does. Remembered for the run; throws when the search itself fails.
     */
    suspend fun artistId(name: String): String? {
        if (!YT || name.isBlank()) return null
        val key = name.trim().lowercase()
        synchronized(artistIds) { if (key in artistIds) return artistIds[key] }
        val found = search(name, YtSearchFilter.ARTISTS).shelves.flatMap { it.items }
            .filterIsInstance<YtCollection>().filter { it.kind == YtKind.ARTIST && it.browseId.startsWith("UC") }
        fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")
        val id = (found.firstOrNull { norm(it.title) == norm(name) } ?: found.firstOrNull { norm(it.title).contains(norm(name)) })?.browseId
        synchronized(artistIds) { artistIds[key] = id }
        return id
    }

    suspend fun suggestions(query: String): List<String> =
        if (!YT) emptyList() else runCatching { YtParser.suggestions(api.suggestions(query)) }.getOrDefault(emptyList())

    // Song → its official video (or none), so a song looks it up once per run.
    private val videoArt = object : LinkedHashMap<String, Any>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?) = size > 300
    }

    /**
     * The official music video for a song, found by its title and artist (so library songs get one too), or null.
     * Throws when the search itself fails, so a network error isn't remembered as "no video".
     */
    suspend fun videoArt(title: String, artist: String, durationSec: Int): VideoArt? {
        // The length is part of it: a radio edit and the album cut share a title, but only one can follow the video.
        if (!YT) return null
        val key = "${title.lowercase()}|${artist.lowercase()}|$durationSec"
        synchronized(videoArt) { videoArt[key] }?.let { return it as? VideoArt }
        val root = api.search("$title $artist", YtSearchFilter.VIDEOS.params)
        val art = withContext(Dispatchers.Default) {
            VideoArtMatcher.pick(VideoArtMatcher.candidates(root), title, artist, durationSec)
        }
        synchronized(videoArt) { videoArt[key] = art ?: Unit }
        return art
    }

    /**
     * A music video to show for an artist: the official video of one of [songs] (theirs you play most, best first),
     * or else their own most popular official video. Null when they have none; throws when the search fails.
     */
    suspend fun artistVideo(artist: String, songs: List<String>): VideoArt? {
        if (!YT || artist.isBlank()) return null
        for (t in songs.take(3)) videoArt(t, artist, 0)?.let { return it }
        val key = "artist|${artist.lowercase()}"
        synchronized(videoArt) { videoArt[key] }?.let { return it as? VideoArt }
        val root = api.search("$artist official music video", YtSearchFilter.VIDEOS.params)
        val art = withContext(Dispatchers.Default) {
            val want = " " + VideoArtMatcher.norm(artist) + " "
            VideoArtMatcher.candidates(root).take(10).firstOrNull { c ->
                c.type == "MUSIC_VIDEO_TYPE_OMV" && " ${VideoArtMatcher.norm(c.byline)} ".contains(want)
            }?.let { VideoArt(it.videoId, it.durationSec, synced = false) }
        }
        synchronized(videoArt) { videoArt[key] = art ?: Unit }
        return art
    }

    /**
     * The words from YouTube Music's Lyrics tab for a song found by its title and artist (and length, when known), or
     * null when it has none. Plain text: YouTube Music's lyrics come without timings. Throws when offline.
     */
    suspend fun lyrics(title: String, artist: String, durationSec: Int): String? {
        if (!YT || title.isBlank()) return null
        val norm = com.sonora.player.lyrics.LyricsRepository.Companion::norm
        val wantTitle = norm(com.sonora.player.lyrics.LyricsRepository.cleanTitle(title))
        val wantArtists = com.sonora.player.lyrics.LyricsRepository.artistVariants(artist).map(norm).filter { it.isNotBlank() }
        val page = parse(api.search("$title $artist".trim(), YtSearchFilter.SONGS.params))
        val song = page.allSongs.firstOrNull { s ->
            val t = norm(com.sonora.player.lyrics.LyricsRepository.cleanTitle(s.title))
            val titleOk = com.sonora.player.lyrics.LyricsRepository.similar(t, wantTitle)
            val artistOk = wantArtists.isEmpty() || s.artists.any { a -> norm(a.name).let { n -> wantArtists.any { it.contains(n) || n.contains(it) } } }
            val lengthOk = durationSec <= 0 || s.durationSec <= 0 || kotlin.math.abs(s.durationSec - durationSec) <= 6
            titleOk && artistOk && lengthOk
        } ?: return null
        // The watch page names the Lyrics tab's page ("MPLY…"); that page holds the words.
        val browseId = findLyricsBrowseId(api.next(song.videoId)) ?: return null
        return lyricsText(api.browse(browseId))?.takeIf { it.isNotBlank() }
    }

    private fun findLyricsBrowseId(node: Any?): String? = when (node) {
        is JSONObject -> node.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("MPLY") }
            ?: node.keys().asSequence().firstNotNullOfOrNull { findLyricsBrowseId(node.opt(it)) }
        is org.json.JSONArray -> (0 until node.length()).firstNotNullOfOrNull { findLyricsBrowseId(node.opt(it)) }
        else -> null
    }

    private fun lyricsText(node: Any?): String? = when (node) {
        is JSONObject -> node.optJSONObject("musicDescriptionShelfRenderer")?.optJSONObject("description")?.optJSONArray("runs")
            ?.let { runs -> (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() } }
            ?: node.keys().asSequence().firstNotNullOfOrNull { lyricsText(node.opt(it)) }
        is org.json.JSONArray -> (0 until node.length()).firstNotNullOfOrNull { lyricsText(node.opt(it)) }
        else -> null
    }

    /** "Song radio": YouTube Music's endless queue of similar tracks. */
    suspend fun radio(videoId: String, playlistId: String? = null): List<YtSong> {
        if (!YT) return emptyList()
        // A SoundCloud song's radio starts from the same song on YouTube Music, when it's there.
        if (YtIds.isSoundCloud(videoId)) {
            val s = song(videoId) ?: return emptyList()
            val (artist, title) = s.title.split(" - ", limit = 2).let { if (it.size == 2) it[0] to it[1] else s.artistNames to s.title }
            val twin = com.sonora.player.data.PlaylistImport.match(com.sonora.player.data.ImportedTrack(title, artist, s.durationSec * 1000L), search("$artist $title", YtSearchFilter.SONGS).allSongs)
            return if (twin == null) emptyList() else radio(twin.videoId)
        }
        val root = api.next(videoId, playlistId)
        val songs = withContext(Dispatchers.Default) { YtParser.shelves(root).flatMap { it.songs }.distinctBy { it.videoId } }
        remember(songs)
        return songs
    }

    /** The details of songs known only by id. One that's gone from YouTube comes back as [YtSong.unavailable]. */
    suspend fun songs(videoIds: List<String>): List<YtSong> {
        if (!YT) return emptyList()
        val found = videoIds.filterNot(YtIds::isSoundCloud).chunked(50).flatMap { lookUp(it) }
        remember(found.filterNot { it.isUnavailable })
        return found
    }

    private suspend fun lookUp(ids: List<String>): List<YtSong> {
        val rows = try {
            api.songs(ids).optJSONArray("queueDatas") ?: return emptyList()
        } catch (e: java.io.IOException) {
            // One id that no longer exists fails them all: halve until only that one is left out. Anything else (no
            // connection, refused) isn't tried again.
            if (e.message?.endsWith(" 404") != true) return emptyList()
            if (ids.size == 1) return listOf(YtSong.unavailable(ids[0]))
            return ids.chunked((ids.size + 1) / 2).flatMap { lookUp(it) }
        }
        // One answer per id, in order. Should one come back under another id (another upload of the song), the one
        // that was asked for stays.
        return (0 until rows.length()).mapNotNull { i ->
            val song = YtParser.items(JSONArray().put(rows.optJSONObject(i)?.optJSONObject("content"))).firstOrNull() as? YtSong
            val id = if (rows.length() == ids.size) ids[i] else song?.videoId
            // A removed upload answers without a name.
            if (song == null || id == null) null else if (song.title.isBlank()) YtSong.unavailable(id) else song.copy(videoId = id)
        }
    }

    // ------------------------------------------------------------ account

    fun onSignedIn(cookie: String) {
        if (!YT) return
        auth.saveCookie(cookie)
        scope.launch { refreshAccount() }
    }

    suspend fun refreshAccount() {
        if (!YT || !auth.signedIn.value) return
        runCatching { YtParser.account(api.accountMenu()) }
            .onSuccess { it?.let(auth::saveAccount) }
            .onFailure { Log.w("SonoraYT", "account menu failed", it) }
    }

    /**
     * Signs out and forgets the account's liked songs (the list and its file). Returns the songs that were liked,
     * so the caller can take their hearts back off.
     */
    fun signOut(): List<YtSong> {
        auth.signOut()
        val was = _liked.value
        _liked.value = emptyList()
        scope.launch(Dispatchers.IO) { synchronized(fileLock) { runCatching { likedAtomic.delete() } } }
        return was
    }

    suspend fun setLiked(videoId: String, liked: Boolean) {
        if (!YT || !auth.signedIn.value || YtIds.isSoundCloud(videoId)) return
        // Keep the stored list in step right away; YouTube confirms on the next sync.
        val cur = _liked.value
        _liked.value = if (liked) listOfNotNull(song(videoId)) + cur.filter { it.videoId != videoId } else cur.filter { it.videoId != videoId }
        withContext(Dispatchers.IO) { saveLiked(_liked.value) }
        runCatching { api.like(videoId, liked) }.onFailure { Log.w("SonoraYT", "like failed", it) }
    }

    /**
     * Pulls every song in the account's "Liked music" (newest first). Returns null when signed out or when any
     * page couldn't be read, so a hiccup never wipes (or cuts short) the stored list.
     */
    suspend fun syncLiked(): List<YtSong>? {
        if (!YT || !auth.signedIn.value) return null
        val first = runCatching { parse(api.browse(YtBrowse.LIKED_SONGS)) }
            .onFailure { Log.w("SonoraYT", "liked songs failed", it) }.getOrNull() ?: return null
        var page = first
        val all = page.allSongs.toMutableList()
        var guard = 0
        while (guard++ < 60) {
            val token = page.continuation ?: break
            // A later page failing would make the list look shorter than it is (and un-heart the rest): give up.
            page = runCatching { parse(api.browseContinuation(token)) }
                .onFailure { Log.w("SonoraYT", "liked songs page failed", it) }.getOrNull() ?: return null
            if (page.allSongs.isEmpty()) break
            all += page.allSongs
        }
        val list = all.filter { !it.isVideo || it.title.isNotBlank() }.distinctBy { it.videoId }
        // Empty is believed only from a page that really is the Liked music playlist (it has its header) and has
        // nothing more to load; anything else (a layout we can't read) keeps the stored list.
        // A header that itself counts songs ("1,234 songs") while we read none means the list's layout changed.
        val headerCount = first.subtitle
            ?.let { Regex("(\\d[\\d,.]*)\\s*(songs?|tracks?)\\b", RegexOption.IGNORE_CASE).find(it) }
            ?.groupValues?.get(1)?.filter(Char::isDigit)?.toLongOrNull() ?: 0L
        val reallyEmpty = all.isEmpty() && first.title != null && first.continuation == null && headerCount == 0L
        if (list.isEmpty() && _liked.value.isNotEmpty() && !reallyEmpty) return null
        // Signed out while this was loading: don't bring the account's likes back.
        if (!auth.signedIn.value) return null
        remember(list)
        _liked.value = list
        withContext(Dispatchers.IO) { saveLiked(list) }
        return list
    }

    // ------------------------------------------------------------ persistence

    private fun readJsonArray(f: AtomicFile): JSONArray? = synchronized(fileLock) {
        runCatching { JSONArray(String(f.readFully(), Charsets.UTF_8)) }.getOrNull()
    }

    private fun writeAtomically(f: AtomicFile, text: String) {
        synchronized(fileLock) {
            var out: java.io.FileOutputStream? = null
            try {
                out = f.startWrite()
                out.write(text.toByteArray(Charsets.UTF_8))
                f.finishWrite(out)
            } catch (e: Exception) {
                out?.let { f.failWrite(it) }
                Log.w("SonoraYT", "couldn't save ${f.baseFile.name}", e)
            }
        }
    }

    private fun loadLiked() {
        val arr = readJsonArray(likedAtomic) ?: return
        val stored = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::fromJson) }
        // A sync or a heart that landed while the file was being read is newer: don't put the old list back over it.
        _liked.compareAndSet(emptyList(), stored)
    }

    private fun saveLiked(list: List<YtSong>) {
        writeAtomically(likedAtomic, JSONArray().apply { list.forEach { put(toJson(it)) } }.toString())
    }

    private fun loadMeta() {
        val arr = readJsonArray(metaAtomic) ?: return
        val list = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::fromJson) }
        synchronized(meta) { list.forEach { meta.putIfAbsent(it.videoId, it) } }
    }

    private suspend fun saveMeta() = withContext(Dispatchers.IO) {
        // Never before the stored songs are read back in: saving early would replace the file with just the few
        // songs seen so far, losing the rest if the app then closes.
        _metaLoaded.first { it }
        // Copy the list under the lock and build the JSON outside it, so screens asking for a song don't wait.
        val songs = synchronized(meta) { meta.values.toList() }
        val arr = JSONArray()
        songs.forEach { arr.put(toJson(it)) }
        writeAtomically(metaAtomic, arr.toString())
    }

    internal fun toJson(s: YtSong) = JSONObject()
        .put("v", s.videoId).put("t", s.title).put("d", s.durationSec).put("th", s.thumbnail).put("iv", s.isVideo)
        .put("a", JSONArray(s.artists.map { JSONObject().put("n", it.name).put("b", it.browseId) }))
        .put("al", s.album?.let { JSONObject().put("n", it.name).put("b", it.browseId) })

    internal fun fromJson(o: JSONObject): YtSong? {
        val v = o.optString("v").ifBlank { return null }
        val a = o.optJSONArray("a")
        return YtSong(
            videoId = v,
            title = o.optString("t"),
            artists = (0 until (a?.length() ?: 0)).mapNotNull { i ->
                a!!.optJSONObject(i)?.let { YtRef(it.optString("n"), it.optString("b").ifBlank { null }) }
            },
            album = o.optJSONObject("al")?.let { YtRef(it.optString("n"), it.optString("b").ifBlank { null }) },
            durationSec = o.optInt("d"),
            thumbnail = o.optString("th").ifBlank { null },
            isVideo = o.optBoolean("iv"),
        )
    }
}
