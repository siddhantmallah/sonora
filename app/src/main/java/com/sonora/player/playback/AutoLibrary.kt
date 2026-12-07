package com.sonora.player.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import com.composables.icons.lucide.R as L
import com.sonora.player.BuildConfig
import com.sonora.player.container
import com.sonora.player.data.Song
import com.sonora.player.data.Station
import com.sonora.player.data.Track
import com.sonora.player.data.db.PlayEventEntity
import com.sonora.player.youtube.YtIds
import com.sonora.player.youtube.YtSearchFilter
import com.sonora.player.youtube.toMediaItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.Locale

/**
 * What Android Auto (and other media browsers: Wear OS, car head units, assistants) can browse and search.
 *
 * Four tabs, each a short, glanceable list as Auto's driver-distraction rules want:
 *  - For you: songs to jump back into, then mixes (Daily Mixes when they've been made, On repeat, Rediscover…)
 *  - Radio: your stations, recent ones and a few genres, as logos in a grid
 *  - Library: Liked songs, Playlists, Albums, Artists, Songs, Recently added
 *  - Recent: what you played lately
 *
 * A song inside a list plays in that list's context: tapping track 5 of an album queues the album from track 5. Those
 * items carry "ctx|<list>|<song>" ids, which [expand] turns back into the list. "shuffle|<list>" plays a list shuffled.
 */
@OptIn(UnstableApi::class)
internal class AutoLibrary(
    private val context: Context,
    /** The service's resolver: turns a bare media id into something the player can load. */
    private val resolve: (MediaItem) -> MediaItem,
    /** Tells browsers that a list changed (a mix finished building). */
    private val changed: (String) -> Unit,
) {
    private val c get() = context.container

    // ---------------------------------------------------------------- root

    fun rootExtras(): Bundle = Bundle().apply {
        // Default looks: playlists, albums and mixes as covers in a grid, songs as a list.
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        putBoolean(SEARCH_SUPPORTED, true)
    }

    private fun tabs(limit: Int): List<MediaItem> = listOf(
        folder(FOR_YOU, "For you", icon = "foryou", children = GRID, playables = LIST),
        folder(RADIO, "Radio", icon = "radio", children = GRID, playables = GRID),
        folder(LIBRARY, "Library", icon = "library", children = CATEGORY_LIST, playables = LIST),
        folder(RECENT, "Recent", icon = "recent", children = LIST, playables = LIST),
    ).take(limit.coerceIn(1, 4))

    /** The children of [parentId], for a browser from [pkg] (cover addresses are granted to it). */
    suspend fun children(parentId: String, pkg: String, rootLimit: Int = 4): List<MediaItem> {
        c.library.ensureLoaded()
        val items = when {
            parentId == ROOT -> tabs(rootLimit)
            parentId == FOR_YOU -> forYou()
            parentId == RADIO -> radioTab()
            parentId == LIBRARY -> libraryTab()
            parentId == RECENT -> recentSongs(60).map { it.inList(parentId) }
            parentId.startsWith(MIX) -> mix(parentId.removePrefix(MIX)).withShuffle(parentId)
            parentId == SONGS -> library().map { it.toMediaItem().inList(parentId) }.withShuffle(parentId)
            parentId == FAVORITES -> favorites().map { it.inList(parentId) }.withShuffle(parentId)
            parentId == ADDED -> c.library.songs.value.sortedByDescending { it.dateAddedSec }.take(100).map { it.toMediaItem().inList(parentId) }
            parentId == ALBUMS -> c.library.albums.value.sortedBy { it.title.lowercase(Locale.ROOT) }.map {
                folder("$ALBUMS/${it.id}", it.title, it.artist, it.artUri, MediaMetadata.MEDIA_TYPE_ALBUM)
            }
            parentId.startsWith("$ALBUMS/") -> albumSongs(parentId).map { it.toMediaItem().inList(parentId) }
            parentId == ARTISTS -> c.library.artists.value.sortedBy { it.name.lowercase(Locale.ROOT) }.map {
                folder("$ARTISTS/${Uri.encode(it.name)}", it.name, songCount(it.songs.size), it.artUri, MediaMetadata.MEDIA_TYPE_ARTIST, playables = LIST)
            }
            parentId.startsWith("$ARTISTS/") -> artistSongs(parentId).map { it.toMediaItem().inList(parentId) }.withShuffle(parentId)
            parentId == PLAYLISTS -> c.playlists.summaries.first().map {
                folder("$PLAYLISTS/${it.id}", it.name, songCount(it.songCount), playlistArt(it.id), MediaMetadata.MEDIA_TYPE_PLAYLIST, playables = LIST)
            }
            parentId.startsWith("$PLAYLISTS/") -> playlistSongs(parentId).map { it.toMediaItem().inList(parentId) }.withShuffle(parentId)
            parentId == DOWNLOADS -> downloads().map { it.inList(parentId) }.withShuffle(parentId)
            parentId == STATIONS_FAV -> c.radio.favorites.value.map { it.toMediaItem() }
            parentId.startsWith(STATIONS) -> stations(parentId.removePrefix(STATIONS)).map { it.toMediaItem() }
            else -> emptyList()
        }
        return items.map { it.forBrowser(pkg) }
    }

    /** A single item, for browsers that ask for one by id. */
    suspend fun item(mediaId: String, pkg: String): MediaItem? {
        c.library.ensureLoaded()
        if (mediaId == ROOT) return folder(ROOT, "Radioly")
        tabs(4).firstOrNull { it.mediaId == mediaId }?.let { return it }
        val raw = rawId(mediaId) ?: mediaId
        return resolve(MediaItem.Builder().setMediaId(raw).build()).takeIf { it.localConfiguration != null }?.forBrowser(pkg)
    }

    // ---------------------------------------------------------------- tabs

    private suspend fun forYou(): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        // Jump back in: the last few songs, ready to play (a list, with their covers).
        recentSongs(6).forEach { out += it.inList(RECENT).grouped("Jump back in").asList() }
        val mixes = mixes()
        if (mixes.isEmpty()) ensureMixes()
        mixes.forEach { (id, title, sub, art) -> out += folder(MIX + id, title, sub, art, MediaMetadata.MEDIA_TYPE_PLAYLIST, playables = LIST).grouped("Mixes for you") }
        // Nothing played yet: the library itself, shuffled, so there's always something to start.
        if (out.isEmpty() && c.library.songs.value.isNotEmpty()) {
            out += shuffleItem(SONGS, "Shuffle your library")
        }
        return out
    }

    private fun radioTab(): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        c.radio.favorites.value.take(12).forEach { out += it.toMediaItem().grouped("Your stations") }
        val favIds = c.radio.favorites.value.map { it.uuid }.toSet()
        c.radio.recent.value.filter { it.uuid !in favIds }.take(8).forEach { out += it.toMediaItem().grouped("Recently played") }
        val country = Locale.getDefault().country.takeIf { it.length == 2 }
        val genres = buildList {
            if (country != null) add("near" to "Popular near you")
            if (country == "IN") add("bollywood" to "Bollywood")
            addAll(listOf("pop" to "Pop hits", "lofi" to "Lo-fi", "jazz" to "Jazz", "rock" to "Rock", "classical" to "Classical", "news" to "News & talk"))
        }
        genres.forEach { (tag, name) ->
            out += folder(STATIONS + tag, name, playables = GRID, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS, icon = if (tag == "near") "near" else "radio")
                .grouped("Browse stations")
        }
        return out
    }

    private fun libraryTab(): List<MediaItem> = buildList {
        add(folder(FAVORITES, "Liked songs", playables = LIST, mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST, icon = "liked"))
        add(folder(PLAYLISTS, "Playlists", children = GRID, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS, icon = "playlists"))
        add(folder(ALBUMS, "Albums", children = GRID, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, icon = "albums"))
        add(folder(ARTISTS, "Artists", children = LIST, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS, icon = "artists"))
        add(folder(SONGS, "Songs", playables = LIST, icon = "songs"))
        add(folder(ADDED, "Recently added", playables = LIST, icon = "added"))
        if (BuildConfig.YOUTUBE && c.downloads.states.value.isNotEmpty()) add(folder(DOWNLOADS, "Downloads", playables = LIST, icon = "downloads"))
    }

    // ---------------------------------------------------------------- lists

    private fun library(): List<Song> = c.library.songs.value.sortedBy { it.title.lowercase(Locale.ROOT) }

    private fun favorites(): List<MediaItem> {
        val favs = c.stats.favorites.value
        val local = c.library.songs.value.filter { it.id in favs }.map { it.toMediaItem() }
        val online = if (BuildConfig.YOUTUBE) c.youtube.knownSongs().filter { YtIds.statsId(it.mediaId) in favs }.map { it.toMediaItem() } else emptyList()
        return local + online
    }

    private fun downloads(): List<MediaItem> {
        if (!BuildConfig.YOUTUBE) return emptyList()
        val st = c.downloads.states.value
        return c.youtube.knownSongs().filter { st[it.videoId] == DlState.DONE }.map { it.toMediaItem() }
    }

    private fun albumSongs(parentId: String): List<Song> {
        val id = parentId.substringAfter('/').toLongOrNull()
        return c.library.albums.value.firstOrNull { it.id == id }?.songs.orEmpty()
    }

    private fun artistSongs(parentId: String): List<Song> {
        val name = Uri.decode(parentId.substringAfter('/'))
        return c.library.artists.value.firstOrNull { it.name == name }?.songs.orEmpty()
    }

    private suspend fun playlistSongs(parentId: String): List<Song> {
        val id = parentId.substringAfter('/').toLongOrNull() ?: return emptyList()
        return c.playlists.entries(id).first().mapNotNull { c.library.song(it.songId) }
    }

    private suspend fun playlistArt(id: Long): Uri? =
        c.playlists.entries(id).first().firstNotNullOfOrNull { c.library.song(it.songId) }?.artUri

    /** Recently played songs, newest first, one entry per song. */
    private suspend fun recentSongs(limit: Int): List<MediaItem> {
        val events = runCatching { c.history.since(System.currentTimeMillis() - 60L * DAY) }.getOrDefault(emptyList())
        return events.asSequence().filter { !it.skipped }.distinctBy { it.mediaId }.mapNotNull { eventItem(it) }.take(limit).toList()
    }

    private fun eventItem(e: PlayEventEntity): MediaItem? {
        e.mediaId.toLongOrNull()?.let { id -> return c.library.song(id)?.toMediaItem() }
        val vid = YtIds.videoId(e.mediaId) ?: return null
        if (!BuildConfig.YOUTUBE) return null
        return c.youtube.song(vid)?.toMediaItem() ?: MediaItem.Builder()
            .setMediaId(e.mediaId).setUri(Uri.parse("ytm:$vid"))
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(e.title).setArtist(e.artist).setAlbumTitle(e.album)
                    .setArtworkUri(e.artUri?.let(Uri::parse)).setIsPlayable(true).setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
            ).build()
    }

    private suspend fun stations(tag: String): List<Station> = withTimeoutOrNull(8_000) {
        runCatching {
            val country = Locale.getDefault().country.takeIf { it.length == 2 }
            if (tag == "near") c.radio.top(country, 40) else c.radio.byTag(tag, null, 40)
        }.getOrNull()
    }.orEmpty()

    // ---------------------------------------------------------------- mixes

    private data class MixCard(val id: String, val title: String, val subtitle: String?, val art: Uri?)

    /** The mixes For you lists: the ones Home made (when it has), plus a few worked out from your own listening. */
    private suspend fun mixes(): List<MixCard> {
        val out = ArrayList<MixCard>()
        c.mixes.lastMixes.forEach { m -> out += MixCard(m.id, m.title, m.subtitle, m.covers.firstOrNull()) }
        val repeat = onRepeat()
        if (repeat.size >= 5) out += MixCard("repeat", "On repeat", "Songs you can't stop playing", repeat.first().mediaMetadata.artworkUri)
        val favs = favorites()
        if (favs.size >= 3) out += MixCard("liked", "Liked songs", songCount(favs.size), favs.first().mediaMetadata.artworkUri)
        val again = rediscover()
        if (again.size >= 5) out += MixCard("again", "Rediscover", "Favourites you haven't heard in a while", again.first().mediaMetadata.artworkUri)
        if (c.library.songs.value.size >= 10) out += MixCard("shuffle", "Library shuffle", songCount(c.library.songs.value.size), c.library.songs.value.random().artUri)
        return out
    }

    private suspend fun mix(id: String): List<MediaItem> {
        val list = when (id) {
            "repeat" -> onRepeat()
            "liked" -> favorites()
            "again" -> rediscover()
            "shuffle" -> c.library.songs.value.shuffled().take(150).map { it.toMediaItem() }
            else -> c.mixes.lastMixes.firstOrNull { it.id == id }?.tracks.orEmpty()
                .filter { BuildConfig.YOUTUBE || it is Track.Local }.map { it.mediaItem() }
        }
        return list.map { it.inList(MIX + id) }
    }

    /** Most played in the last four weeks. */
    private suspend fun onRepeat(): List<MediaItem> {
        val events = runCatching { c.history.since(System.currentTimeMillis() - 28L * DAY) }.getOrDefault(emptyList())
        return events.filter { !it.skipped }.groupBy { it.mediaId }.entries
            .sortedByDescending { it.value.size }.filter { it.value.size >= 2 }
            .mapNotNull { eventItem(it.value.first()) }.take(40)
    }

    /** Played a lot before, not in the last month. */
    private suspend fun rediscover(): List<MediaItem> {
        val now = System.currentTimeMillis()
        val events = runCatching { c.history.since(now - 365L * DAY) }.getOrDefault(emptyList())
        val recent = events.filter { now - it.playedAt < 30L * DAY }.map { it.mediaId }.toSet()
        return events.filter { !it.skipped && it.mediaId !in recent }.groupBy { it.mediaId }.entries
            .sortedByDescending { it.value.size }.filter { it.value.size >= 3 }
            .mapNotNull { eventItem(it.value.first()) }.take(40)
    }

    @Volatile private var mixesRequested = 0L

    /** Home makes the Daily Mixes; a car that connects first (the app not opened yet) asks for them here, once. */
    private fun ensureMixes() {
        if (!BuildConfig.YOUTUBE || !c.network.online.value) return
        val now = System.currentTimeMillis()
        if (now - mixesRequested < 30 * 60_000L) return
        mixesRequested = now
        c.scope.launchCatching {
            val p = c.mixes.profile()
            if (p.isEmpty) return@launchCatching
            val made = c.mixes.dailyMixes(p)
            if (made.isNotEmpty() && c.mixes.lastMixes.isEmpty()) {
                c.mixes.lastMixes = made
                changed(FOR_YOU)
            }
        }
    }

    // ---------------------------------------------------------------- search

    suspend fun search(query: String, pkg: String): List<MediaItem> {
        c.library.ensureLoaded()
        val q = norm(query)
        if (q.isBlank()) return emptyList()
        val songs = c.library.songs.value
        val hits = songs.filter { norm(it.title).contains(q) }.take(15) +
            songs.filter { !norm(it.title).contains(q) && (norm(it.artist).contains(q) || norm(it.album).contains(q)) }.take(10)
        val out = ArrayList<MediaItem>()
        hits.forEach { out += it.toMediaItem().grouped("Songs") }
        c.library.artists.value.filter { norm(it.name).contains(q) }.take(5).forEach {
            out += folder("$ARTISTS/${Uri.encode(it.name)}", it.name, songCount(it.songs.size), it.artUri, MediaMetadata.MEDIA_TYPE_ARTIST, playables = LIST).grouped("Artists")
        }
        c.library.albums.value.filter { norm(it.title).contains(q) }.take(5).forEach {
            out += folder("$ALBUMS/${it.id}", it.title, it.artist, it.artUri, MediaMetadata.MEDIA_TYPE_ALBUM).grouped("Albums")
        }
        if (BuildConfig.YOUTUBE && c.network.online.value) {
            withTimeoutOrNull(6_000) { runCatching { c.youtube.search(query, YtSearchFilter.SONGS).allSongs.take(12) }.getOrNull() }
                ?.forEach { out += it.toMediaItem().grouped("More songs") }
        }
        if (c.network.online.value) {
            withTimeoutOrNull(5_000) { runCatching { c.radio.search(query, 8) }.getOrNull() }?.forEach { out += it.toMediaItem().grouped("Stations") }
        }
        return out.map { it.forBrowser(pkg) }
    }

    /**
     * "Hey Google, play … on Radioly": the best match for [query] with what comes with it (an artist's songs, an
     * album, a song and then the rest of its album, a station). A blank query plays your music (resume is handled
     * by the session itself).
     */
    suspend fun playFromSearch(query: String, extras: Bundle?): Pair<List<MediaItem>, Int>? {
        c.library.ensureLoaded()
        val songs = c.library.songs.value
        val q = norm(query)
        if (q.isBlank()) {
            val favs = favorites()
            val pick = if (favs.size >= 10) favs.shuffled() else songs.shuffled().take(200).map { it.toMediaItem() }
            return pick.takeIf { it.isNotEmpty() }?.let { it to 0 }
        }
        val focus = extras?.getString(MediaStore.EXTRA_MEDIA_FOCUS)
        val artistQ = norm(extras?.getString(MediaStore.EXTRA_MEDIA_ARTIST).orEmpty())
        val albumQ = norm(extras?.getString(MediaStore.EXTRA_MEDIA_ALBUM).orEmpty())
        val titleQ = norm(extras?.getString(MediaStore.EXTRA_MEDIA_TITLE).orEmpty())
        val wantsRadio = focus == MediaStore.Audio.Radio.ENTRY_CONTENT_TYPE || Regex("""\b(radio|fm|station)\b""").containsMatchIn(query.lowercase(Locale.ROOT))

        if (!wantsRadio) {
            // An artist: their songs, shuffled.
            val artist = c.library.artists.value.firstOrNull { norm(it.name) == q || (artistQ.isNotEmpty() && norm(it.name) == artistQ && titleQ.isEmpty()) }
            if (artist != null && (focus == null || focus == MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE || focus == "vnd.android.cursor.item/artist")) {
                return artist.songs.shuffled().map { it.toMediaItem() } to 0
            }
            // An album, in order.
            val album = c.library.albums.value.firstOrNull { norm(it.title) == q || (albumQ.isNotEmpty() && norm(it.title) == albumQ) }
            if (album != null) return album.songs.map { it.toMediaItem() } to 0
            // A song: it, then the rest of what matched, then its album.
            val t = titleQ.ifEmpty { q }
            val song = songs.firstOrNull { norm(it.title) == t && (artistQ.isEmpty() || norm(it.artist).contains(artistQ)) }
                ?: songs.firstOrNull { norm(it.title).startsWith(t) }
                ?: songs.firstOrNull { norm("${it.title} ${it.artist}").contains(t) }
            if (song != null) {
                val rest = (songs.filter { it.albumId == song.albumId } + songs.filter { it.primaryArtist == song.primaryArtist })
                    .distinctBy { it.id }.filter { it.id != song.id }
                return (listOf(song) + rest).map { it.toMediaItem() } to 0
            }
            if (BuildConfig.YOUTUBE && c.network.online.value) {
                val online = withTimeoutOrNull(8_000) { runCatching { c.youtube.search(query, YtSearchFilter.SONGS).allSongs.take(10) }.getOrNull() }
                if (!online.isNullOrEmpty()) return online.map { it.toMediaItem() } to 0
            }
        }
        val station = withTimeoutOrNull(8_000) {
            runCatching { c.radio.search(query.replace(Regex("""\b(radio|station)\b""", RegexOption.IGNORE_CASE), "").trim().ifBlank { query }, 5) }.getOrNull()
        }?.firstOrNull()
        return station?.let { listOf(it.toMediaItem()) to 0 }
    }

    // ---------------------------------------------------------------- playing in context

    /** A tapped "ctx|…" or "shuffle|…" item becomes its whole list (and where to start); null for anything else. */
    suspend fun expand(mediaId: String): Pair<List<MediaItem>, Int>? {
        val shuffle = mediaId.startsWith(SHUFFLE)
        if (!shuffle && !mediaId.startsWith(CTX)) return null
        val parent = if (shuffle) mediaId.removePrefix(SHUFFLE) else mediaId.removePrefix(CTX).substringBeforeLast('|')
        val target = if (shuffle) null else mediaId.substringAfterLast('|')
        val list = children(parent, context.packageName)
            .filter { it.mediaMetadata.isPlayable == true && !it.mediaId.startsWith(SHUFFLE) }
            .map { item -> resolve(item.buildUpon().setMediaId(rawId(item.mediaId) ?: item.mediaId).build()) }
            .filter { it.localConfiguration != null }
        if (list.isEmpty()) return null
        if (shuffle) return list.shuffled() to 0
        return list to list.indexOfFirst { it.mediaId == target }.coerceAtLeast(0)
    }

    // ---------------------------------------------------------------- helpers

    private fun MediaItem.inList(parent: String): MediaItem = buildUpon().setMediaId("$CTX$parent|$mediaId").build()

    private fun List<MediaItem>.withShuffle(parent: String): List<MediaItem> =
        if (size < 3) this else listOf(shuffleItem(parent, "Shuffle")) + this

    private fun shuffleItem(parent: String, title: String) = MediaItem.Builder()
        .setMediaId(SHUFFLE + parent)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setIsPlayable(true).setIsBrowsable(false)
                .setArtworkUri(iconUri("shuffle")).setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST).build(),
        ).build()

    private fun MediaItem.grouped(title: String): MediaItem {
        val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply { putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, title) }
        return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }

    /** Shown as a row even inside a grid (e.g. songs under For you). */
    private fun MediaItem.asList(): MediaItem {
        val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM, LIST) }
        return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }

    private fun MediaItem.forBrowser(pkg: String): MediaItem {
        val art = mediaMetadata.artworkUri ?: return this
        val mapped = if (art.scheme == "android.resource") art else ArtProvider.forBrowser(context, art, pkg)
        if (mapped == art) return this
        return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setArtworkUri(mapped).build()).build()
    }

    private fun folder(
        id: String,
        title: String,
        subtitle: String? = null,
        art: Uri? = null,
        mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
        icon: String? = null,
        children: Int? = null,
        playables: Int? = null,
    ): MediaItem {
        val extras = Bundle().apply {
            children?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, it) }
            playables?.let { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, it) }
        }
        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setArtist(subtitle)
                    .setArtworkUri(art ?: icon?.let(::iconUri))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(mediaType)
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    /** Tab and tile icons (vector drawables Auto tints to match the car's theme). */
    private fun iconUri(name: String): Uri {
        val res = when (name) {
            "foryou" -> L.drawable.lucide_ic_sparkles
            "radio" -> L.drawable.lucide_ic_radio
            "library" -> L.drawable.lucide_ic_library
            "recent" -> L.drawable.lucide_ic_history
            "liked" -> L.drawable.lucide_ic_heart
            "playlists" -> L.drawable.lucide_ic_list_music
            "albums" -> L.drawable.lucide_ic_disc_3
            "artists" -> L.drawable.lucide_ic_mic_vocal
            "songs" -> L.drawable.lucide_ic_music
            "added" -> L.drawable.lucide_ic_clock
            "downloads" -> L.drawable.lucide_ic_circle_arrow_down
            "near" -> L.drawable.lucide_ic_map_pin
            else -> L.drawable.lucide_ic_shuffle
        }
        return Uri.parse("android.resource://${context.packageName}/$res")
    }

    private fun songCount(n: Int) = if (n == 1) "1 song" else "$n songs"

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    companion object {
        const val ROOT = "root"
        const val FOR_YOU = "auto/foryou"
        const val RADIO = "auto/radio"
        const val LIBRARY = "auto/library"
        const val RECENT = "auto/recent"
        // Kept from the first car tree, so ids an older car session remembers still work.
        const val SONGS = "songs"
        const val ALBUMS = "albums"
        const val FAVORITES = "favorites"
        const val ADDED = "recent"
        const val ARTISTS = "artists"
        const val PLAYLISTS = "playlists"
        const val DOWNLOADS = "downloads"
        const val MIX = "mix/"
        const val STATIONS = "stations/"
        const val STATIONS_FAV = "stations/favorites"
        const val CTX = "ctx|"
        const val SHUFFLE = "shuffle|"
        private const val DAY = 86_400_000L
        private const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
        private const val LIST = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        private const val GRID = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        private const val CATEGORY_LIST = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_LIST_ITEM

        /** The song inside a "ctx|list|song" id (null when [mediaId] isn't one). */
        fun rawId(mediaId: String): String? = if (mediaId.startsWith(CTX)) mediaId.substringAfterLast('|') else null
    }
}

/** Launches [block] and logs instead of crashing when it fails (background work for browsers). */
private fun kotlinx.coroutines.CoroutineScope.launchCatching(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) =
    launch { runCatching { block() }.onFailure { android.util.Log.w("RadiolyAuto", "background browse work failed", it) } }
