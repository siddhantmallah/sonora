package com.sonora.player.data

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.sonora.player.data.db.HistoryDao
import com.sonora.player.data.db.PlayEventEntity
import com.sonora.player.youtube.YouTubeRepository
import com.sonora.player.youtube.YtCollection
import com.sonora.player.youtube.YtIds
import com.sonora.player.youtube.YtSearchFilter
import com.sonora.player.youtube.YtSong
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

@Immutable
data class SmartMix(
    val id: String,
    val title: String,
    val subtitle: String,
    val tracks: List<Track>,
    val reason: String? = null,
) {
    val covers: List<Uri?> get() = tracks.mapNotNull { it.art }.distinct().take(4)
}

@Immutable
data class TasteShelf(val title: String, val subtitle: String, val playlists: List<YtCollection>)

/**
 * Builds personal mixes from a [TasteProfile]:
 *  - Daily Mixes: one per top artist, YouTube Music radio seeded by your favourite track of theirs, blended with
 *    their songs from your phone.
 *  - "Because you listened to…": radio from what you played most recently.
 *  - Discover: radio from your top tracks with everything you've already heard filtered out.
 *  - Taste shelves: playlists matching your top language / vibe / time of day.
 * Without YouTube Music (Play builds, offline, or when its radio fails) the Daily Mixes come from the phone's own
 * library ([LocalMixes]). With no listening history yet, the songs on the phone (or the charts where you are) stand in
 * for your taste, so Home has mixes from the first launch.
 */
class MixEngine(
    private val yt: YouTubeRepository,
    private val library: LibraryRepository,
    private val history: HistoryDao,
    private val stats: StatsRepository,
    private val likes: ArtistLikes,
) {
    private val localToVideo = ConcurrentHashMap<String, String>()
    private val radioCache = ConcurrentHashMap<String, List<YtSong>>()

    /** The last taste profile worked out, for autoplay and song radio (recomputed with every Home refresh). */
    @Volatile var lastProfile: TasteProfile? = null
        private set

    /** The mixes Home made last (Daily Mixes, Because you listened, Discover), for Android Auto's For you. */
    @Volatile var lastMixes: List<SmartMix> = emptyList()

    /** Radioly's own listens behind [lastProfile], for "played together" in local mixes and autoplay. */
    @Volatile private var lastEvents: List<PlayEventEntity> = emptyList()

    /** [extra]: listens from outside Radioly (e.g. the user's YouTube Music account history). */
    suspend fun profile(extra: List<PlayEventEntity> = emptyList()): TasteProfile {
        val now = System.currentTimeMillis()
        val events = history.since(now - 120L * 86_400_000) + extra
        // Older play counts and favourites count too, so personalisation works from day one.
        val statsMap = stats.all.value
        val legacy = statsMap.values.filter { it.songId > 0 && it.playCount > 0 }.flatMap { st ->
            val s = library.song(st.songId) ?: return@flatMap emptyList()
            List(min(st.playCount, 5)) { s.asEvent(st.lastPlayed.takeIf { t -> t > 0 } ?: (now - 30L * 86_400_000)) }
        }
        val favLocal = statsMap.values.filter { it.favorite && it.songId > 0 }
            .mapNotNull { library.song(it.songId) }.flatMap { s -> List(3) { s.asEvent(now - 7L * 86_400_000) } }
        val favIds = statsMap.values.filter { it.favorite }.map { it.songId }.toSet()
        val favOnline = yt.knownSongs().filter { YtIds.statsId(it.mediaId) in favIds }.flatMap { s ->
            List(3) {
                PlayEventEntity(
                    mediaId = s.mediaId, title = s.title, artist = s.artistNames, album = s.album?.name, artUri = s.thumbnail,
                    durationMs = s.durationSec * 1000L, playedAt = now - 7L * 86_400_000, listenedMs = s.durationSec * 1000L, skipped = false,
                )
            }
        }
        // Skipped three times, or twice in the first half minute, and never played through: not for you.
        val skipMemory = events.groupBy { it.mediaId }
            .filter { (_, es) ->
                (es.count { it.skipped } >= 3 || es.count { it.skipped && it.listenedMs < 30_000 } >= 2) &&
                    es.none { !it.skipped && it.listenedMs >= it.durationMs * 0.7 }
            }
            .keys
        lastEvents = events
        // Artists you like count as if you'd played their best songs a couple of days ago, every time: a strong,
        // lasting signal that gives them a Daily Mix and ranks their songs up in radio and autoplay.
        val liked = likes.all.value
        val likedKeys = liked.map { it.key }.toSet()
        val likedEvents = liked.flatMap { likedArtistEvents(it, now) }
        val p = TasteAnalyzer.analyze(events + legacy + favLocal + favOnline + likedEvents, now).let { t ->
            t.copy(
                skippedIds = skipMemory,
                likedArtists = likedKeys,
                dislikedArtists = t.dislikedArtists.filterNot { ArtistLikes.key(it) in likedKeys }.toSet(),
            )
        }
        return (if (p.isEmpty) coldStart(now)?.copy(likedArtists = likedKeys) ?: p else p).also { lastProfile = it }
    }

    /** Top songs of liked artists that were only ever seen on their YouTube Music page, by channel id. */
    private val likedTopSongs = ConcurrentHashMap<String, List<YtSong>>()

    /** Stand-in listens for a liked artist: their songs on the phone, and their songs known from YouTube Music. */
    private suspend fun likedArtistEvents(a: com.sonora.player.data.db.LikedArtistEntity, now: Long): List<PlayEventEntity> {
        val at = now - 2L * 86_400_000
        val local = localByArtist(a.name).sortedByDescending { stats.all.value[it.id]?.playCount ?: 0 }.take(4).map { it.asEvent(at) }
        val online = if (!com.sonora.player.BuildConfig.YOUTUBE) emptyList() else {
            val known = yt.knownSongs().filter { s -> s.artists.any { it.name.equals(a.name, ignoreCase = true) } }.take(4)
            known.ifEmpty {
                // Liked from their page before playing anything of theirs: their top songs from that page.
                val id = a.browseId ?: return@ifEmpty emptyList()
                likedTopSongs[id] ?: runCatching { yt.browse(id).allSongs.take(5) }.getOrDefault(emptyList())
                    .also { if (it.isNotEmpty()) likedTopSongs[id] = it }
            }.map { s ->
                PlayEventEntity(
                    mediaId = s.mediaId, title = s.title, artist = s.artistNames, album = s.album?.name, artUri = s.thumbnail,
                    durationMs = s.durationSec * 1000L, playedAt = at, listenedMs = s.durationSec * 1000L, skipped = false,
                )
            }
        }
        return (local + online).flatMap { e -> List(3) { e } }
    }

    /**
     * No listens yet: the artists you keep the most songs of stand in for your taste, or, with no songs on the phone,
     * what's popular in your country. Null when there's neither.
     */
    private suspend fun coldStart(now: Long): TasteProfile? {
        library.ensureLoaded()
        val fromLibrary = LocalMixes.libraryEvents(library.songs.value, now)
        val events = fromLibrary.ifEmpty {
            val country = java.util.Locale.getDefault().country.ifBlank { "US" }
            runCatching { yt.topSongs(country, 25) }.getOrDefault(emptyList()).map { s ->
                PlayEventEntity(
                    mediaId = s.mediaId, title = s.title, artist = s.artistNames, album = s.album?.name, artUri = s.thumbnail,
                    durationMs = s.durationSec * 1000L, playedAt = now - 30L * 86_400_000, listenedMs = s.durationSec * 1000L, skipped = false,
                )
            }
        }
        if (events.isEmpty()) return null
        return TasteAnalyzer.analyze(events, now).copy(coldStart = true)
    }

    /**
     * Songs from the phone to play after [seedIds] (library song ids, most recent first) when a queue of phone songs
     * runs out. [avoidArtists]: artists skipped this session.
     */
    suspend fun nextLocal(seedIds: List<Long>, exclude: Set<Long>, limit: Int = 15, avoidArtists: Set<String> = emptySet()): List<Song> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val p = lastProfile ?: runCatching { profile() }.getOrDefault(TasteProfile())
            val seeds = seedIds.mapNotNull { library.song(it) }
            LocalMixes.next(seeds, library.songs.value, p, lastEvents, exclude, limit, avoidArtists)
        }

    /**
     * What to play next after [seedIds] (YouTube video ids, most important first): radio from each seed, pooled and
     * re-ranked for your taste. [avoidArtists]: artists you skipped in this session.
     */
    suspend fun nextFor(
        seedIds: List<String>,
        exclude: Set<String>,
        limit: Int = 25,
        avoidArtists: Set<String> = emptySet(),
        mode: Recommender.Mode = Recommender.Mode.FAMILIAR,
        /** Song keys ([Recommender.songKey]) of what's already queued. */
        excludeKeys: Set<String> = emptySet(),
        /** Artists you listened through in this session: they rank up. */
        sessionArtists: Set<String> = emptySet(),
    ): List<YtSong> = coroutineScope {
        val seeds = seedIds.distinct().take(3)
        if (seeds.isEmpty()) return@coroutineScope emptyList()
        val p = lastProfile ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { profile() }.getOrDefault(TasteProfile()) }
        val pools = seeds.map { async { radio(it) } }.awaitAll().filter { it.isNotEmpty() }
        val keys = excludeKeys + seeds.mapNotNull { id -> yt.song(id)?.let { Recommender.songKey(it.title, it.artistNames) } }
        val ex = exclude + seeds.map { YtIds.mediaId(it) }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            Recommender.rank(pools, p, mode, limit, ex, avoidArtists, excludeKeys = keys, sessionArtists = sessionArtists)
                // Nothing fits the taste profile: still no junk, repeats or artists you skipped, just unranked by taste.
                .ifEmpty { Recommender.rank(pools, TasteProfile(), mode, limit, ex, avoidArtists, excludeKeys = keys) }
        }
    }

    /** [Recommender.rank] off the main thread (it scores hundreds of candidates). */
    private suspend fun rankOff(pools: List<List<YtSong>>, p: TasteProfile, mode: Recommender.Mode, limit: Int, exclude: Set<String> = emptySet()) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Recommender.rank(pools, p, mode, limit, exclude) }

    private fun Song.asEvent(at: Long) = PlayEventEntity(
        mediaId = id.toString(), title = title, artist = artist, album = album, artUri = artUri.toString(),
        durationMs = durationMs, playedAt = at, listenedMs = durationMs, skipped = false,
    )

    /** YouTube video id for any history entry (searches YouTube Music for local songs, cached). */
    private suspend fun videoIdFor(e: PlayEventEntity): String? {
        YtIds.videoId(e.mediaId)?.let { return it }
        localToVideo[e.mediaId]?.let { return it }
        val q = "${LyricsCleaner.title(e.title)} ${splitArtists(e.artist).first()}"
        val hit = runCatching { yt.search(q, YtSearchFilter.SONGS).allSongs.firstOrNull() }.getOrNull() ?: return null
        localToVideo[e.mediaId] = hit.videoId
        return hit.videoId
    }

    private suspend fun radio(videoId: String): List<YtSong> =
        radioCache[videoId] ?: runCatching { yt.radio(videoId) }.getOrDefault(emptyList()).also {
            if (it.isNotEmpty()) {
                // Autoplay seeds a new radio every few songs: hours of it must not keep every list ever fetched.
                if (radioCache.size >= 100) radioCache.clear()
                radioCache[videoId] = it
            }
        }

    private fun localByArtist(name: String): List<Song> =
        library.artists.value.firstOrNull { it.name.equals(name, ignoreCase = true) }?.songs.orEmpty()

    private fun List<YtSong>.clean(p: TasteProfile) =
        filter { s -> !s.isVideo || s.durationSec in 60..600 }
            .filter { s -> s.artists.none { it.name in p.dislikedArtists } }
            .filter { s -> s.mediaId !in p.skippedIds }

    suspend fun dailyMixes(p: TasteProfile, count: Int = 4): List<SmartMix> {
        val local = suspend {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                LocalMixes.dailyMixes(library.songs.value, p, lastEvents, dayOfYear(), count, fromLibraryOnly = p.coldStart)
            }
        }
        if (!com.sonora.player.BuildConfig.YOUTUBE) return local()
        val online = onlineDailyMixes(p, count)
        // A song in one mix only (top artists often share radio), and the phone's own mixes when radio fails.
        val used = HashSet<String>()
        val deduped = online.mapNotNull { m ->
            val tracks = m.tracks.filter { used.add(it.key) }
            if (tracks.size < 6) null else m.copy(tracks = tracks)
        }
        return deduped.ifEmpty { local() }
    }

    private suspend fun onlineDailyMixes(p: TasteProfile, count: Int): List<SmartMix> = coroutineScope {
        val seeds = p.artistSeeds.entries.take(count)
        seeds.mapIndexed { i, (artist, seed) ->
            async {
                // Your favourite song of theirs plus another one you play, so the mix isn't one song's radio.
                val second = p.topTracks.firstOrNull { it.mediaId != seed.mediaId && artist in splitArtists(it.artist) }
                val pools = listOfNotNull(seed, second).map { s -> async { videoIdFor(s)?.let { radio(it) }.orEmpty() } }.awaitAll()
                val online = rankOff(pools, p, Recommender.Mode.FAMILIAR, 28, setOfNotNull(seed.mediaId, second?.mediaId))
                    .map { Track.Online(it) as Track }
                val local = localByArtist(artist).shuffled(kotlin.random.Random(dayOfYear() + i)).take(8).map { Track.Local(it) as Track }
                val blended = interleave(online, local, every = 3).distinctBy { it.key }
                if (blended.size < 6) null else {
                    val others = blended.map { it.artist }.flatMap { splitArtists(it) }.filter { it != artist }.distinct().take(2)
                    SmartMix(
                        "daily$i", "Daily Mix ${i + 1}", (listOf(artist) + others).joinToString(", "), blended,
                        if (p.coldStart) "To get you started" else "Because you love $artist",
                    )
                }
            }
        }.awaitAll().filterNotNull()
    }

    suspend fun becauseYouListened(p: TasteProfile): SmartMix? {
        // Nothing has been listened to yet: there's no "because".
        if (p.coldStart) return null
        val seed = p.recent.firstOrNull() ?: return null
        val vid = videoIdFor(seed) ?: return null
        val helper = p.recent.getOrNull(1)?.let { videoIdFor(it) }
        val pools = listOfNotNull(vid, helper).map { radio(it) }
        val songs = rankOff(pools, p, Recommender.Mode.SIMILAR, 30, setOf(YtIds.mediaId(vid)))
        if (songs.size < 5) return null
        val short = LyricsCleaner.title(seed.title)
            .replace(Regex("""\s+(feat\.?|ft\.?|featuring|with|x)\s.*$""", RegexOption.IGNORE_CASE), "")
            .substringBefore(" | ").substringBefore(" (").substringBefore(" - ").trim()
            .ifBlank { seed.title }
        return SmartMix("because", short, "Because you listened to $short", songs.map { Track.Online(it) }, "Similar to ${splitArtists(seed.artist).first()}")
    }

    suspend fun discover(p: TasteProfile): SmartMix? = coroutineScope {
        val seeds = (p.topTracks.shuffled(kotlin.random.Random(dayOfYear())).take(3) + p.recent.take(2)).distinctBy { it.mediaId }
        if (seeds.isEmpty()) return@coroutineScope null
        val pools = seeds.map { async { videoIdFor(it)?.let { v -> radio(v) }.orEmpty() } }.awaitAll()
        // Best first, then a daily shuffle within the top so it isn't the same order every day.
        val pool = rankOff(pools, p, Recommender.Mode.FRESH, 40)
            .let { it.take(30).shuffled(kotlin.random.Random(dayOfYear())) }
        if (pool.size < 6) null
        else SmartMix("discover", "Discover Mix", "New artists picked from your taste", pool.map { Track.Online(it) }, "Fresh finds")
    }

    /**
     * "Across your apps": artists you play in two or more places (Radioly, YouTube Music, Spotify, Apple Music…),
     * the strongest signal of what you really love, turned into a radio blend.
     */
    suspend fun crossApp(bySource: Map<String, List<PlayEventEntity>>, p: TasteProfile): SmartMix? = coroutineScope {
        if (bySource.size < 2) return@coroutineScope null
        val artistSources = HashMap<String, MutableSet<String>>()
        val artistPlays = HashMap<String, Int>()
        val seedFor = HashMap<String, PlayEventEntity>()
        for ((src, events) in bySource) for (e in events) for (a in splitArtists(e.artist)) {
            val k = a.lowercase()
            artistSources.getOrPut(k) { HashSet() } += src
            artistPlays[k] = (artistPlays[k] ?: 0) + 1
            seedFor.putIfAbsent(k, e)
        }
        val shared = artistSources.filter { it.value.size >= 2 }.keys.sortedByDescending { artistPlays[it] ?: 0 }.take(4)
        if (shared.isEmpty()) return@coroutineScope null
        val pool = shared.map { k -> async { videoIdFor(seedFor.getValue(k))?.let { radio(it) }.orEmpty() } }.awaitAll()
        val songs = rankOff(pool, p, Recommender.Mode.FAMILIAR, 40)
        if (songs.size < 6) return@coroutineScope null
        val names = shared.mapNotNull { k -> seedFor[k]?.artist?.let { splitArtists(it).firstOrNull { a -> a.equals(k, true) } } }.take(3)
        SmartMix(
            "cross", "Across your apps", names.joinToString(", "),
            songs.map { Track.Online(it) }, "Loved on ${bySource.keys.take(3).joinToString(" & ")}",
        )
    }

    /** Playlists that match the listener's top language, vibe and the time of day. */
    suspend fun tasteShelves(p: TasteProfile, langs: List<String> = emptyList()): List<TasteShelf> = coroutineScope {
        val language = langs.firstOrNull() ?: p.languages.firstOrNull()?.name
        val second = langs.getOrNull(1)
        val vibe = p.vibes.firstOrNull()?.name
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val moment = when (hour) {
            in 5..10 -> "Morning"
            in 11..16 -> "Afternoon"
            in 17..21 -> "Evening"
            else -> "Late night"
        }
        val lang = language.orEmpty()
        val queries = buildList {
            if (vibe != null) add(Triple("$vibe${if (language != null) " • $language" else ""}", "Because you play a lot of ${vibe.lowercase()}", "$vibe ${language.orEmpty()} songs"))
            add(Triple("$moment vibes", "For this time of day", "${moment.lowercase()} ${lang.ifBlank { "" }} ${if (moment == "Late night") "chill" else "hits"} songs"))
            p.topArtists.firstOrNull()?.let { add(Triple("More like ${it.name}", "Playlists for fans of ${it.name}", "${it.name} radio")) }
            if (language != null) add(Triple("Top $language hits", "Your most-played language", "top $language songs ${Calendar.getInstance().get(Calendar.YEAR)}"))
            if (second != null) add(Triple("Top $second hits", "Something in $second", "top $second songs ${Calendar.getInstance().get(Calendar.YEAR)}"))
        }.take(4)
        queries.map { (title, subtitle, q) ->
            async {
                val lists = runCatching { yt.search(q.replace(Regex("\\s+"), " ").trim(), YtSearchFilter.PLAYLISTS) }.getOrNull()
                    ?.shelves?.flatMap { it.items }?.filterIsInstance<YtCollection>().orEmpty().take(10)
                if (lists.isEmpty()) null else TasteShelf(title, subtitle, lists)
            }
        }.awaitAll().filterNotNull()
    }

    private fun interleave(a: List<Track>, b: List<Track>, every: Int): List<Track> {
        if (b.isEmpty()) return a
        val out = ArrayList<Track>(a.size + b.size)
        var bi = 0
        a.forEachIndexed { i, t ->
            out += t
            if ((i + 1) % every == 0 && bi < b.size) out += b[bi++]
        }
        while (bi < b.size) out += b[bi++]
        return out
    }

    private fun dayOfYear() = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
}

/** Title cleanup shared with lyrics matching (drops "(feat…)", "[Remastered]", etc.). */
object LyricsCleaner {
    fun title(t: String) = com.sonora.player.lyrics.LyricsRepository.cleanTitle(t)
}
