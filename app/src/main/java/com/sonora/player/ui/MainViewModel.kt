package com.sonora.player.ui

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.emitAll
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sonora.player.AppContainer
import com.sonora.player.data.Album
import com.sonora.player.data.AppSettings
import com.sonora.player.data.Artist
import com.sonora.player.data.Song
import com.sonora.player.data.SongSort
import com.sonora.player.data.db.PlaylistSongEntity
import com.sonora.player.data.db.PlaylistSummary
import com.sonora.player.data.db.SongStatsEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import com.sonora.player.youtube.YtIds
import com.sonora.player.youtube.YtPage
import com.sonora.player.youtube.YtSong
import com.sonora.player.playback.toMediaItem
import com.sonora.player.youtube.toMediaItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar

@Immutable
data class Mix(val title: String, val subtitle: String, val artUri: Uri?, val songs: List<Song>)

@Immutable
data class HomeData(
    val recentlyPlayed: List<Song> = emptyList(),
    val mostPlayed: List<Song> = emptyList(),
    val recentlyAddedAlbums: List<Album> = emptyList(),
    val topArtists: List<Artist> = emptyList(),
    val mixes: List<Mix> = emptyList(),
    val rediscover: List<Album> = emptyList(),
    val totalSongs: Int = 0,
)

/** Built-in "smart" playlists use negative ids so they share the playlist screen. */
object SmartPlaylists {
    const val FAVORITES = -1L
    const val MOST_PLAYED = -2L
    const val RECENTLY_PLAYED = -3L
    const val RECENTLY_ADDED = -4L
    const val NEVER_PLAYED = -5L

    fun name(id: Long) = when (id) {
        FAVORITES -> "Favorites"
        MOST_PLAYED -> "Most played"
        RECENTLY_PLAYED -> "Recently played"
        RECENTLY_ADDED -> "Recently added"
        NEVER_PLAYED -> "Never played"
        else -> "Playlist"
    }
}

class MainViewModel(val c: AppContainer) : ViewModel() {
    val songs: StateFlow<List<Song>> = c.library.songs
    val albums = c.library.albums
    val artists = c.library.artists
    val genres = c.library.genres
    val folders = c.library.folders
    val loaded = c.library.loaded
    val hasPermission = c.library.hasPermission
    val settings: StateFlow<AppSettings> = c.settings.state
    val stats: StateFlow<Map<Long, SongStatsEntity>> = c.stats.all
    val favorites: StateFlow<Set<Long>> = c.stats.favorites
    val player = c.playerConnection.state
    val output = c.output.state
    val eqInfo = c.effects.info

    val playlists: StateFlow<List<PlaylistSummary>> =
        c.playlists.summaries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sortedSongs: StateFlow<List<Song>> = combine(songs, settings.map { it.songSort }) { list, sort ->
        when (sort) {
            SongSort.TITLE -> list.sortedBy { it.title.lowercase() }
            SongSort.ARTIST -> list.sortedWith(compareBy({ it.artist.lowercase() }, { it.album.lowercase() }, { it.trackNumber }))
            SongSort.ALBUM -> list.sortedWith(compareBy({ it.album.lowercase() }, { it.trackNumber }))
            SongSort.DATE_ADDED -> list.sortedByDescending { it.dateAddedSec }
            SongSort.DURATION -> list.sortedByDescending { it.durationMs }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val home: StateFlow<HomeData> = combine(songs, albums, artists, stats) { songs, albums, artists, stats ->
        buildHome(songs, albums, artists, stats)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, HomeData())

    private fun buildHome(songs: List<Song>, albums: List<Album>, artists: List<Artist>, stats: Map<Long, SongStatsEntity>): HomeData {
        val byId = songs.associateBy { it.id }
        val played = stats.values.filter { it.playCount > 0 && it.songId in byId }
        val recentlyPlayed = played.sortedByDescending { it.lastPlayed }.take(20).mapNotNull { byId[it.songId] }
        val mostPlayed = played.sortedByDescending { it.playCount }.take(20).mapNotNull { byId[it.songId] }

        fun artistScore(a: Artist) = a.songs.sumOf { stats[it.id]?.playCount ?: 0 }
        val topArtists = artists.filter { artistScore(it) > 0 }.sortedByDescending(::artistScore).take(12)
            .ifEmpty { artists.sortedByDescending { it.songs.size }.take(12) }

        // "Daily mix"-style: each top artist seeds a mix with their songs plus songs from the same genres.
        val daySeed = Calendar.getInstance().get(Calendar.DAY_OF_YEAR).toLong()
        val mixes = topArtists.take(6).mapIndexed { i, artist ->
            val genres = artist.songs.mapNotNull { it.genre?.lowercase() }.toSet()
            val related = songs.filter { s -> artist.name !in s.artists && s.genre?.lowercase() in genres }
            val pool = (artist.songs.shuffled(kotlin.random.Random(daySeed + i)).take(15) +
                related.shuffled(kotlin.random.Random(daySeed * 31 + i)).take(25))
                .distinctBy { it.id }.shuffled(kotlin.random.Random(daySeed + 7 * i))
            val others = pool.map { it.primaryArtist }.filter { it != artist.name }.distinct().take(2)
            Mix(
                title = "Mix ${i + 1}",
                subtitle = (listOf(artist.name) + others).joinToString(", "),
                artUri = artist.artUri,
                songs = pool,
            )
        }.filter { it.songs.size >= 5 }

        val playedAlbumIds = played.mapNotNull { byId[it.songId]?.albumId }.toSet()
        val rediscover = albums.filter { it.id !in playedAlbumIds }.shuffled(kotlin.random.Random(daySeed)).take(12)

        return HomeData(
            recentlyPlayed = recentlyPlayed,
            mostPlayed = mostPlayed,
            recentlyAddedAlbums = albums.sortedByDescending { it.dateAddedSec }.take(16),
            topArtists = topArtists,
            mixes = mixes,
            rediscover = rediscover,
            totalSongs = songs.size,
        )
    }

    fun smartPlaylist(id: Long): Flow<List<Song>> = combine(songs, stats) { songs, stats ->
        val byId = songs.associateBy { it.id }
        when (id) {
            SmartPlaylists.FAVORITES -> stats.values.filter { it.favorite }.sortedByDescending { it.lastPlayed }.mapNotNull { byId[it.songId] }
            SmartPlaylists.MOST_PLAYED -> stats.values.filter { it.playCount > 0 }.sortedByDescending { it.playCount }.take(100).mapNotNull { byId[it.songId] }
            SmartPlaylists.RECENTLY_PLAYED -> stats.values.filter { it.lastPlayed > 0 }.sortedByDescending { it.lastPlayed }.take(100).mapNotNull { byId[it.songId] }
            SmartPlaylists.RECENTLY_ADDED -> songs.sortedByDescending { it.dateAddedSec }.take(100)
            SmartPlaylists.NEVER_PLAYED -> songs.filter { (stats[it.id]?.playCount ?: 0) == 0 }
            else -> emptyList()
        }
    }.flowOn(Dispatchers.Default)

    fun playlistName(id: Long) = c.playlists.playlist(id).map { it?.name }
    fun playlistEntries(id: Long): Flow<List<Pair<PlaylistSongEntity, Song>>> =
        combine(c.playlists.entries(id), songs) { entries, songs ->
            val byId = songs.associateBy { it.id }
            entries.mapNotNull { e -> byId[e.songId]?.let { e to it } }
        }

    // ------------------------------------------------------------ actions

    fun refreshLibrary() = viewModelScope.launch { c.library.refresh() }
    fun onPermissionsResult() {
        refreshLibrary()
        c.output.onPermissionsChanged()
    }

    fun play(list: List<Song>, index: Int = 0) = c.playerConnection.play(list, index)
    fun shuffle(list: List<Song>) = c.playerConnection.play(list, shuffle = true)
    /** The "Shuffle all" shortcut. On a cold start the library is still being read: wait for it, or it shuffles nothing. */
    fun shuffleAll() = viewModelScope.launch {
        c.library.ensureLoaded()
        songs.value.takeIf { it.isNotEmpty() }?.let { shuffle(it) }
    }
    fun playNext(song: Song) = c.playerConnection.playNext(listOf(song))
    fun playNext(list: List<Song>) = c.playerConnection.playNext(list)
    fun addToQueue(song: Song) = c.playerConnection.addToQueue(listOf(song))
    fun addToQueue(list: List<Song>) = c.playerConnection.addToQueue(list)

    /** A library write that fails (e.g. the phone's storage is full) says so instead of crashing the app. */
    private val storageGuard = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.w("Radioly", "Couldn't save", e)
        com.sonora.player.ui.fluid.Island.say(c.app, "Couldn't save that. Your phone's storage may be full.")
    }

    fun toggleFavorite(songId: Long) = viewModelScope.launch(storageGuard) { c.stats.toggleFavorite(songId) }

    /** Artists you like, newest first, and their lower-cased names (see [com.sonora.player.data.ArtistLikes]). */
    val likedArtists = c.artistLikes.all
    val likedArtistKeys = c.artistLikes.keys

    /** The heart on an artist page. Home's mixes are made again the next time it opens, with them in. */
    fun toggleArtistLike(name: String, browseId: String?, artUri: String?) = viewModelScope.launch(storageGuard) {
        if (name.isBlank()) return@launch
        val liked = c.artistLikes.toggle(name, browseId, artUri)
        com.sonora.player.ui.fluid.Island.say(c.app, if (liked) "You like $name: more of them in your mixes" else "$name is no longer in your artists")
        feedLoadedAt = 0L
    }

    /** A liked artist's page told us their channel or picture: keep them for the liked-artists row. */
    fun fillInLikedArtist(name: String, browseId: String?, artUri: String?) = viewModelScope.launch(storageGuard) {
        c.artistLikes.fillIn(name, browseId, artUri)
    }

    /**
     * Likes/unlikes any track (local or YouTube) straight in the database, so every heart in the app updates
     * instantly; the service sees the same change and refreshes the notification button.
     */
    fun toggleFavoriteMedia(mediaId: String?) = viewModelScope.launch(storageGuard) {
        val id = YtIds.statsId(mediaId) ?: return@launch
        val fav = c.stats.toggleFavorite(id)
        YtIds.videoId(mediaId)?.let { yt.setLiked(it, fav) }
    }

    fun createPlaylist(name: String, songs: List<Long> = emptyList()) = viewModelScope.launch(storageGuard) { c.playlists.create(name, songs) }
    fun addToPlaylist(playlistId: Long, songs: List<Long>) = viewModelScope.launch(storageGuard) { c.playlists.add(playlistId, songs) }
    fun removeFromPlaylist(entryId: Long) = viewModelScope.launch(storageGuard) { c.playlists.remove(entryId) }
    fun renamePlaylist(id: Long, name: String) = viewModelScope.launch(storageGuard) { c.playlists.rename(id, name) }
    fun deletePlaylist(id: Long) = viewModelScope.launch(storageGuard) { c.playlists.delete(id) }
    fun reorderPlaylist(entries: List<PlaylistSongEntity>) = viewModelScope.launch(storageGuard) { c.playlists.reorder(entries) }

    fun song(id: Long?): Song? = id?.let { c.library.song(it) }

    // ------------------------------------------------------------ YouTube Music

    val yt = c.youtube
    val searchYouTube = MutableStateFlow(false)
    val ytSignedIn = yt.auth.signedIn
    val ytAccount = yt.auth.account

    private val _ytHome = MutableStateFlow<Load<YtPage>>(Load.Loading)
    val ytHome: StateFlow<Load<YtPage>> = _ytHome

    fun loadYtHome(force: Boolean = false) {
        if (!force && _ytHome.value is Load.Ready) return
        _ytHome.value = Load.Loading
        viewModelScope.launch {
            _ytHome.value = runCatching { yt.home() }.fold({ Load.Ready(it) }, { Load.Error(it.message ?: "Couldn't reach YouTube Music") })
        }
    }

    /** Whether the phone has a working internet connection right now. */
    val online: StateFlow<Boolean> = c.network.online

    init {
        // Personal feed changes when you sign in or out.
        viewModelScope.launch { ytSignedIn.drop(1).collect { loadFeed(force = true) } }
    }


    /** Whether [t] can play without the internet: it's on the phone, or downloaded. */
    fun playableOffline(t: com.sonora.player.data.Track): Boolean = when (t) {
        is com.sonora.player.data.Track.Local -> true
        is com.sonora.player.data.Track.Online -> c.downloads.isDownloaded(t.song.videoId)
    }

    private fun offlineToast(text: String) =
        com.sonora.player.ui.fluid.Island.say(c.app, text)

    // ------------------------------------------------------------ personalised home feed

    private val _feed = MutableStateFlow(HomeFeed())
    val feed: StateFlow<HomeFeed> = _feed
    private var feedJob: kotlinx.coroutines.Job? = null
    private var feedLoadedAt = 0L

    /** Builds the home feed: taste profile → mixes, your YouTube playlists and the YouTube Music home shelves. */
    fun loadFeed(force: Boolean = false) {
        if (feedJob?.isActive == true && !force) return
        if (!force && System.currentTimeMillis() - feedLoadedAt < 30 * 60_000L && _feed.value.ytHome != null) return
        feedJob?.cancel()
        feedJob = viewModelScope.launch {
            _feed.value = _feed.value.copy(loadingMixes = true, offline = false)
            c.library.ensureLoaded()
            // What you play on YouTube Music anywhere (app, web, other devices) counts toward your taste too.
            if (ytSignedIn.value) {
                runCatching { yt.browse(com.sonora.player.youtube.YtBrowse.HISTORY) }.onSuccess { ytHistory = historyEvents(it) }
            }
            // Connected apps (Spotify, Apple Music, Last.fm…) count too: their listens and their "top tracks".
            val now = System.currentTimeMillis()
            val external = runCatching { c.external.since(now - 365L * 86_400_000) }.getOrDefault(emptyList())
                .sortedByDescending { it.playedAt }.take(20_000)
                .map { e ->
                    com.sonora.player.data.db.PlayEventEntity(
                        mediaId = "ext:${e.title.lowercase()}|${e.artist.lowercase()}", title = e.title, artist = e.artist, album = e.album, artUri = null,
                        durationMs = e.msPlayed, playedAt = e.playedAt, listenedMs = e.msPlayed, skipped = e.msPlayed in 1..29_999,
                    ) to e.source
                }
            val tops = c.connections.topTracks().take(150).map { (t, a) ->
                com.sonora.player.data.db.PlayEventEntity(
                    mediaId = "ext:${t.lowercase()}|${a.lowercase()}", title = t, artist = a, album = null, artUri = null,
                    durationMs = 200_000, playedAt = now - 5L * 86_400_000, listenedMs = 200_000, skipped = false,
                )
            }
            val p = runCatching { c.mixes.profile(ytHistory + external.map { it.first } + tops) }.getOrDefault(com.sonora.player.data.TasteProfile())
            _feed.update { it.copy(profile = p) }
            refreshRecent()
            val jobs = listOf(
                launch {
                    runCatching { yt.home() }
                        .onSuccess { page -> _feed.update { it.copy(ytHome = page) }; _ytHome.value = Load.Ready(page) }
                        .onFailure { _feed.update { it.copy(offline = true) } }
                },
                launch { if (ytSignedIn.value) runCatching { syncYtLikes() } },
                launch {
                    if (ytSignedIn.value) runCatching { yt.browse(com.sonora.player.youtube.YtBrowse.LIBRARY_PLAYLISTS) }.onSuccess { pg ->
                        val lists = pg.shelves.flatMap { it.items }.filterIsInstance<com.sonora.player.youtube.YtCollection>()
                            .filter { it.browseId != "VLLM" && it.browseId != com.sonora.player.youtube.YtBrowse.LIKED_SONGS }
                        _feed.update { it.copy(ytPlaylists = lists) }
                    }
                },
                // With no history yet the profile is a cold start (the phone's artists, or the charts): mixes still show.
                launch { if (!p.isEmpty) runCatching { c.mixes.dailyMixes(p) }.getOrNull()?.let { m -> _feed.update { it.copy(dailyMixes = m) } } },
                launch { if (!p.isEmpty) runCatching { c.mixes.becauseYouListened(p) }.getOrNull().let { b -> _feed.update { it.copy(because = b) } } },
                launch { if (!p.isEmpty) runCatching { c.mixes.discover(p) }.getOrNull().let { d -> _feed.update { it.copy(discover = d) } } },
                launch { if (!p.isEmpty) runCatching { c.mixes.tasteShelves(p, suggestionLangs()) }.getOrDefault(emptyList()).let { t -> _feed.update { it.copy(tasteShelves = t) } } },
                launch {
                    // With two or more sources, recommend from the artists you love everywhere.
                    val own = runCatching { c.history.since(now - 180L * 86_400_000) }.getOrDefault(emptyList())
                    val bySource = buildMap<String, List<com.sonora.player.data.db.PlayEventEntity>> {
                        if (own.isNotEmpty()) put("Radioly", own)
                        if (ytHistory.isNotEmpty()) put("YouTube Music", ytHistory)
                        external.groupBy({ it.second }, { it.first }).forEach { (k, v) -> put(k, v) }
                    }
                    val mix = runCatching { c.mixes.crossApp(bySource, p) }.getOrNull()
                    _feed.update { it.copy(crossApp = mix) }
                },
            )
            jobs.forEach { it.join() }
            _feed.update { it.copy(loadingMixes = false) }
            // The same mixes in the car (Android Auto's For you).
            _feed.value.let { f -> c.mixes.lastMixes = f.dailyMixes + listOfNotNull(f.because, f.discover) }
            feedLoadedAt = System.currentTimeMillis()
        }
    }

    // ---- Library analytics (YouTube-Studio style), recomputed live
    val insightsDays = MutableStateFlow<Int?>(28)
    val sourceSummary: StateFlow<List<com.sonora.player.data.db.SourceSummary>> =
        c.external.observeSummary().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val insights: StateFlow<com.sonora.player.data.Insights?> = combine(
        c.history.observeCount(),
        sourceSummary,
        insightsDays,
        kotlinx.coroutines.flow.flow { while (true) { emit(Unit); kotlinx.coroutines.delay(30_000) } },
    ) { _, _, days, _ -> days }
        .mapLatest { days ->
            val own = c.history.since(0)
            val ext = c.external.since(0)
            com.sonora.player.data.InsightsEngine.compute(com.sonora.player.data.InsightsEngine.listens(own, ext), days)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // ---- Home banner: weather / air quality and trending charts
    private val _weather = MutableStateFlow<com.sonora.player.data.Weather?>(null)
    val weather: StateFlow<com.sonora.player.data.Weather?> = _weather
    private val _trending = MutableStateFlow<Map<String, List<YtSong>>>(emptyMap())
    val trending: StateFlow<Map<String, List<YtSong>>> = _trending
    /** Other services' charts, found here to play: songs and albums by service ("apple", "spotify"). */
    private val _chartSongs = MutableStateFlow<Map<String, List<YtSong>>>(emptyMap())
    val chartSongs: StateFlow<Map<String, List<YtSong>>> = _chartSongs
    private val _chartAlbums = MutableStateFlow<Map<String, List<com.sonora.player.youtube.YtCollection>>>(emptyMap())
    val chartAlbums: StateFlow<Map<String, List<com.sonora.player.youtube.YtCollection>>> = _chartAlbums
    private var chartsJob: kotlinx.coroutines.Job? = null
    private var chartsAt = 0L

    fun refreshWeather(force: Boolean = false) = viewModelScope.launch {
        c.ambient.weather(force)?.let { _weather.value = it }
    }

    /** Pulls new listens from signed-in services (Spotify, Last.fm) in the background. */
    fun syncConnections() = viewModelScope.launch(Dispatchers.IO) { runCatching { c.connections.syncAll() } }

    fun finishSpotify(uri: android.net.Uri) = viewModelScope.launch {
        if (c.connections.finishSpotify(uri)) loadFeed(force = true)
    }

    // ---- Search → Moods & genres: live covers, artists and a playlist per mood from YouTube Music
    private val _moodCards = MutableStateFlow<Map<String, MoodCard>>(emptyMap())
    val moodCards: StateFlow<Map<String, MoodCard>> = _moodCards
    private var moodsLoadedAt = 0L
    private var moodLangs: List<String> = emptyList()

    /** Fills [moodCards] for (name, query, personal) specs; personal moods follow your top language. */
    fun loadMoods(specs: List<Triple<String, String, Boolean>>) {
        // Fresh every few hours, or straight away when the languages change in Settings.
        val nowLangs = suggestionLangs()
        if (System.currentTimeMillis() - moodsLoadedAt < 3 * 3_600_000L && _moodCards.value.size >= specs.size && nowLangs == moodLangs) return
        moodsLoadedAt = System.currentTimeMillis()
        moodLangs = nowLangs
        if (_moodCards.value.isNotEmpty()) _moodCards.value = emptyMap()
        viewModelScope.launch {
            // Personal moods take turns across your top two languages, so the shelf stays varied.
            // Romanised titles (e.g. Hindi written in English letters) hide a language, so the phone's region adds one.
            val langs = suggestionLangs()
            var personalIndex = 0
            val gate = kotlinx.coroutines.sync.Semaphore(4)
            specs.map { (name, query, personal) ->
                val lang = if (personal && langs.isNotEmpty()) langs[personalIndex++ % langs.size] else null
                launch {
                    gate.acquire()
                    try {
                        val q = if (lang != null) "$query $lang" else query
                        val songs = runCatching { yt.search("$q songs", com.sonora.player.youtube.YtSearchFilter.SONGS).allSongs }.getOrDefault(emptyList())
                        val list = runCatching { yt.search("$q playlist", com.sonora.player.youtube.YtSearchFilter.PLAYLISTS) }.getOrNull()
                            ?.shelves?.flatMap { it.items }?.filterIsInstance<com.sonora.player.youtube.YtCollection>()?.firstOrNull()
                        val artists = songs.flatMap { s -> s.artists.map { it.name } }
                            .filter { it.isNotBlank() && !it.equals("YouTube Music", true) }.distinct().take(3)
                        val covers = songs.mapNotNull { com.sonora.player.youtube.hiResThumb(it.thumbnail, 226) }.distinct().take(3)
                        if (covers.isNotEmpty() || list != null) {
                            _moodCards.update {
                                it + (name to MoodCard(covers.ifEmpty { listOfNotNull(list?.thumbnail) }, artists, list?.browseId, list?.title, songs.take(30)))
                            }
                        }
                    } finally { gate.release() }
                }
            }
        }
    }

    // ---- Sky Mix: music for the weather, time of day and your taste
    /** Plays radio stations as a queue (next / previous move between them) and remembers the one you chose. */
    fun playStations(stations: List<com.sonora.player.data.Station>, index: Int = 0) {
        if (stations.isEmpty()) return
        val i = index.coerceIn(0, stations.lastIndex)
        // The player service adds each station to Recent (and counts the play) once it actually starts playing.
        c.playerConnection.playItems(stations.map { it.toMediaItem() }, i, false)
    }

    /** A mood ("rainy day songs", "gym workout songs") as live radio: stations tagged for it, near you first. */
    private suspend fun playRadioMood(label: String, query: String) {
        val tags = com.sonora.player.data.RadioMoods.tagsFor(query)
        val country = java.util.Locale.getDefault().country.takeIf { it.length == 2 }
        val near = c.radio.byTags(tags, country, limit = 10)
        val stations = (near + c.radio.byTags(tags, null, limit = 20)).distinctBy { it.uuid }.take(20)
        if (stations.isEmpty()) {
            com.sonora.player.ui.fluid.Island.say(c.app, "Couldn't reach the radio right now")
            return
        }
        playStations(stations, 0)
        com.sonora.player.ui.fluid.Island.say(c.app, "$label · ${stations.first().name}")
    }

    /** Turns a Home mode on (or off, with null). */
    fun setHomeMode(m: com.sonora.player.ui.screens.HomeMode?) = viewModelScope.launch {
        c.settings.set(com.sonora.player.data.SettingsRepository.Keys.homeMode, com.sonora.player.ui.screens.HomeMode.store(m))
    }

    /** The languages suggestions come in (Settings, or automatic: yours, your region's and English). */
    fun suggestionLangs(): List<String> =
        com.sonora.player.data.Languages.pick(c.settings.state.value.musicLanguages, _feed.value.profile)
            .also { com.sonora.player.data.Languages.chosen = it.toSet() }

    /**
     * Music for a Home mode, from the playlists people actually curate for it (searched per language: "bollywood
     * party hits", "punjabi gym songs"…) rather than a loose song search, in your two or three main languages only,
     * mixed across a few playlists and kept to songs of a sensible length you haven't been skipping.
     */
    fun playModeMix(m: com.sonora.player.ui.screens.HomeMode) = viewModelScope.launch {
        if (!online.value) { shuffleOffline(); return@launch }
        if (!com.sonora.player.BuildConfig.YOUTUBE) { playRadioMood(m.label, m.query); return@launch }
        val chosen = suggestionLangs()
        val profile = _feed.value.profile
        // Your main languages by what you actually play. Picked in Settings: those, most-played first. Automatic:
        // only languages that make up a real share of your listening (not English just because it's the default).
        val auto = c.settings.state.value.musicLanguages.isBlank()
        val played = profile.languages
        val top = played.maxOfOrNull { it.weight } ?: 0.0
        val langs = if (auto && played.isNotEmpty()) {
            played.filter { it.weight >= top * 0.15 }.map { it.name }.take(3)
        } else {
            (played.map { it.name }.filter { it in chosen } + chosen).distinct().take(3)
        }.ifEmpty { chosen.take(3) }
        val queries = com.sonora.player.ui.screens.modePlaylistQueries(m, langs)
        val maxSec = if (m == com.sonora.player.ui.screens.HomeMode.SLEEP || m == com.sonora.player.ui.screens.HomeMode.OFFICE) 1800 else 420
        val pools = kotlinx.coroutines.coroutineScope {
            queries.map { q ->
                async {
                    val lists = runCatching { yt.search(q, com.sonora.player.youtube.YtSearchFilter.PLAYLISTS) }.getOrNull()
                        ?.shelves?.flatMap { it.items }?.filterIsInstance<com.sonora.player.youtube.YtCollection>()
                        // Official, editor-made playlists first.
                        ?.sortedByDescending { it.subtitle.contains("YouTube Music", ignoreCase = true) }
                        ?.take(2).orEmpty()
                    lists.map { l -> async { runCatching { yt.browse(l.browseId).allSongs }.getOrDefault(emptyList()) } }
                        .map { it.await() }.flatten()
                }
            }.map { it.await() } // one pool per search, in language order
        }
        val skipped = profile.skippedIds
        val disliked = profile.dislikedArtists.map { it.lowercase() }.toSet()
        // Music-video uploads ("Full Video | …", "Official Video") only when a list has little else.
        val videoish = Regex("""(?i)\b(full video|official video|video song|lyrical|full song)\b""")
        val usable = pools.map { pool ->
            val ok = pool.filter { s ->
                s.durationSec in 100..maxSec && s.mediaId !in skipped && s.artists.none { it.name.lowercase() in disliked }
            }
            val clean = ok.filter { !it.isVideo && !videoish.containsMatchIn(it.title) }
            (if (clean.size >= 12) clean else ok).take(60).shuffled()
        }
        // Your main language leads: two of its songs for every one from each of the others.
        val mixed = ArrayList<YtSong>()
        val cursor = IntArray(usable.size)
        repeat(80) {
            usable.forEachIndexed { k, p ->
                repeat(if (k == 0 && usable.size > 1) 2 else 1) { p.getOrNull(cursor[k]++)?.let { mixed += it } }
            }
        }
        val songs = mixed.distinctBy { it.videoId }.distinctBy { it.title.lowercase().substringBefore(" (") }.take(50)
        if (songs.size < 8) { playSkyMix(m.label, m.query, say = "${m.label} mode"); return@launch }
        playYt(songs)
        com.sonora.player.ui.fluid.Island.say(c.app, "${m.label} mode")
    }

    // ---- Ask the DJ: a playlist for a mood or an occasion, made by a language model, played from YouTube Music.

    sealed interface DjState {
        data object Idle : DjState
        data class Working(val label: String) : DjState
        data class Playing(val label: String, val mix: com.sonora.player.data.DjMix, val songs: List<YtSong>, val saved: Boolean = false) : DjState
        data class Failed(val label: String, val message: String) : DjState
    }
    private val _dj = MutableStateFlow<DjState>(DjState.Idle)
    val dj: StateFlow<DjState> = _dj
    private var djJob: kotlinx.coroutines.Job? = null

    /**
     * Asks the DJ for a playlist for [ask] ("" is "whatever fits right now") and plays it: the first songs start as
     * soon as they're found, the rest join the queue in the DJ's order. Without the DJ (offline, the Play build, or
     * the DJ failing) it falls back to a search-built mix for the same words.
     */
    fun askDj(label: String, ask: String) {
        djJob?.cancel()
        djJob = viewModelScope.launch {
            if (!online.value) { _dj.value = DjState.Failed(label, "You're offline, so here's a shuffle of your saved songs"); shuffleOffline(); return@launch }
            if (!com.sonora.player.BuildConfig.YOUTUBE) { _dj.value = DjState.Idle; playRadioMood(label, ask.ifBlank { label }); return@launch }
            _dj.value = DjState.Working(label)
            val mix = try {
                c.askDj.mix(ask, _feed.value.profile, suggestionLangs(), weather.value)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                // The DJ can't be reached: a plain search mix still gets the music going.
                val why = (e.message ?: "The DJ is having trouble").trimEnd('.')
                _dj.value = DjState.Failed(label, if (ask.isNotBlank()) "$why, so here's a $label mix from search instead" else why)
                if (ask.isNotBlank()) playSkyMix(label, "${ask.substringBefore(':')} songs", say = label)
                return@launch
            }
            val found = arrayOfNulls<YtSong>(mix.songs.size)
            val gate = kotlinx.coroutines.sync.Semaphore(6)
            var started = false
            var queued = 0
            val lock = kotlinx.coroutines.sync.Mutex()
            suspend fun flush() = lock.withLock {
                // Everything from the top of the DJ's order up to the first song still being looked for.
                var upTo = 0
                while (upTo < found.size && found[upTo] != null) upTo++
                if (upTo <= queued) return@withLock
                val fresh = (queued until upTo).mapNotNull { found[it] }.filter { it !== MISSING }
                if (!started) {
                    // Start once three are in (or all of them are), in order.
                    if (fresh.size < 3 && upTo < found.size) return@withLock
                    if (fresh.isEmpty()) { queued = upTo; return@withLock }
                    started = true
                    playYt(fresh)
                    com.sonora.player.ui.fluid.Island.say(c.app, mix.title)
                } else if (fresh.isNotEmpty()) {
                    yt.remember(fresh)
                    c.playerConnection.addItems(fresh.map { it.toMediaItem() }, byYou = false)
                }
                queued = upTo
            }
            kotlinx.coroutines.coroutineScope {
                mix.songs.forEachIndexed { i, pick ->
                    launch {
                        gate.withPermit { found[i] = findSong(pick) ?: MISSING }
                        flush()
                    }
                }
            }
            val songs = found.filterNotNull().filter { it !== MISSING }.distinctBy { it.videoId }
            if (songs.isEmpty()) { _dj.value = DjState.Failed(label, "Couldn't find those songs; try again"); return@launch }
            _dj.value = DjState.Playing(label, mix, songs, c.savedLists.isSaved(djId(mix)))
        }
    }

    /** The YouTube Music song for a pick: the first result whose artist matches, else the top result. */
    private suspend fun findSong(p: com.sonora.player.data.DjPick): YtSong? {
        val results = runCatching { yt.search("${p.title} ${p.artist}", com.sonora.player.youtube.YtSearchFilter.SONGS).allSongs }.getOrDefault(emptyList())
        if (results.isEmpty()) return null
        val want = p.artist.lowercase().split(',', '&').map { it.trim() }.filter { it.length > 1 }
        return results.take(5).firstOrNull { s -> val a = s.artistNames.lowercase(); want.any { a.contains(it) } } ?: results.first()
    }
    private val MISSING = YtSong("", "", emptyList(), null, 0, null)
    private fun djId(m: com.sonora.player.data.DjMix) = "dj:${m.title}:${m.songs.size}:${m.songs.firstOrNull()?.title}"

    fun stopDj() { djJob?.cancel(); _dj.value = DjState.Idle }

    /** Keeps the DJ's mix in Library (or lets it go again). */
    fun toggleSaveDj() {
        val st = _dj.value as? DjState.Playing ?: return
        val id = djId(st.mix)
        if (c.savedLists.isSaved(id)) c.savedLists.remove(id)
        else c.savedLists.save(com.sonora.player.data.SavedList(id, st.mix.title, st.mix.line, st.songs.firstOrNull()?.thumbnail, st.songs, System.currentTimeMillis()))
        _dj.value = st.copy(saved = c.savedLists.isSaved(id))
    }

    /** Bringing a playlist in from another app or a file (see [importLink], [importFile]). */
    sealed interface ImportState {
        data object Idle : ImportState
        data object Reading : ImportState
        data class Matching(val title: String, val art: String?, val done: Int, val total: Int) : ImportState
        data class Done(
            val title: String, val source: String, val art: String?, val found: Int, val missing: List<com.sonora.player.data.ImportedTrack>,
            /** Where it was saved: a playlist of songs on the phone, or a saved online list. */
            val playlistId: Long? = null, val savedId: String? = null,
            /** The service only shows the first part of a long playlist. */
            val capped: Boolean = false,
        ) : ImportState
        data class Failed(val message: String) : ImportState
    }

    private val _import = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState: StateFlow<ImportState> = _import
    private var importJob: kotlinx.coroutines.Job? = null

    fun resetImport() { importJob?.cancel(); _import.value = ImportState.Idle }

    private fun runImport(offline: String, block: suspend () -> ImportState) {
        importJob?.cancel()
        _import.value = ImportState.Reading
        importJob = viewModelScope.launch {
            _import.value = try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ImportState.Failed(offline)
            }
        }
    }

    private val _tagSaving = MutableStateFlow(false)
    val tagSaving: StateFlow<Boolean> = _tagSaving

    /**
     * Writes [edit] into [songs]' files, then refreshes the library. [done] gets how many couldn't be changed and the
     * album the first song is in now. Carries on if the page is left: a file is never abandoned half written.
     */
    /** Copies already removed from the phone: playlists, hearts and play counts move to the copy that stays. Returns how many are really gone. */
    suspend fun replaceSongs(moves: Map<Long, Long>): Int {
        val job = c.scope.async {
            c.library.refresh()
            val here = c.library.songs.value.mapTo(HashSet()) { it.id }
            val gone = moves.filterKeys { it !in here }
            gone.forEach { (from, to) -> c.playlists.replace(from, to); c.stats.merge(from, to) }
            gone.size
        }
        return job.await()
    }

    // ---- New music and concerts by the artists you've hearted
    private val _newReleases = MutableStateFlow<List<com.sonora.player.data.Release>>(emptyList())
    val newReleases: StateFlow<List<com.sonora.player.data.Release>> = _newReleases
    private val _concerts = MutableStateFlow<List<com.sonora.player.data.Concert>>(emptyList())
    val concerts: StateFlow<List<com.sonora.player.data.Concert>> = _concerts

    init {
        if (com.sonora.player.BuildConfig.YOUTUBE) viewModelScope.launch {
            kotlinx.coroutines.flow.combine(c.artistLikes.all, online) { l, on -> l.map { it.name } to on }.distinctUntilChanged()
                .collectLatest { (names, on) ->
                    kotlinx.coroutines.delay(3_000) // Home's own rows load first.
                    if (on) _newReleases.value = c.newReleases.latest(names)
                }
        }
        if (com.sonora.player.data.Concerts.available) viewModelScope.launch {
            kotlinx.coroutines.flow.combine(c.artistLikes.all, weather, online) { l, w, on -> Triple(l.map { it.name to it.artUri }, w?.lat?.let { la -> w.lon?.let { la to it } }, on) }
                .distinctUntilChanged().collectLatest { (artists, here, on) -> if (on && here != null) _concerts.value = c.concerts.near(artists, here.first, here.second) }
        }
    }

    /** The page of a new release, found by name; null when it isn't there. */
    suspend fun findRelease(r: com.sonora.player.data.Release): String? = runCatching {
        val found = yt.search("${r.title} ${r.artist}", com.sonora.player.youtube.YtSearchFilter.ALBUMS)
            .shelves.flatMap { it.items }.filterIsInstance<com.sonora.player.youtube.YtCollection>()
        com.sonora.player.data.AppleCharts.matchAlbum(r.entry, found)?.browseId
    }.getOrNull()

    fun saveTags(songs: List<Song>, edit: com.sonora.player.data.TagEdit, done: (failed: Int, albumId: Long) -> Unit) {
        if (_tagSaving.value) return
        _tagSaving.value = true
        c.scope.launch(Dispatchers.Main) {
            var failed = 0
            try {
                c.playerConnection.whileRewriting(songs.map { it.id.toString() }.toSet(), change = {
                    val changed = songs.filter { c.tagEditor.write(it, edit).also { ok -> if (!ok) failed++ } }
                    c.tagEditor.rescan(changed.map { it.path })
                    c.library.refresh()
                    if (edit.cover != null) {
                        coil3.SingletonImageLoader.get(c.app).memoryCache?.clear()
                        com.sonora.player.ui.screens.forgetTones()
                    }
                }, renamed = { id -> id.toLongOrNull()?.let(c.library::song)?.toMediaItem() })
            } finally {
                _tagSaving.value = false
            }
            done(failed, songs.firstOrNull()?.let { c.library.song(it.id)?.albumId ?: it.albumId } ?: -1)
        }
    }

    /** Rebuilds the playlist behind a Spotify, Apple Music or YouTube link ([text] may be a whole shared message). */
    fun importLink(text: String) {
        val link = com.sonora.player.data.PlaylistImport.link(text)
        if (link == null) {
            importJob?.cancel()
            _import.value = ImportState.Failed("That isn't a playlist link Radioly can read. Copy the link of a Spotify, Apple Music or YouTube playlist.")
            return
        }
        runImport("Couldn't open that playlist. Check the connection, and that the playlist is public.") {
            if (link is com.sonora.player.data.PlaylistLink.YouTube) importYouTube(link.listId)
            else {
                val list = c.playlistImport.fetch(link)
                if (list == null) ImportState.Failed("No songs found there. The playlist may be private, empty or no longer available.")
                else bringIn(list, preferPhone = false)
            }
        }
    }

    /** Reads an M3U or M3U8 file and rebuilds it, from the songs on the phone where they're there. */
    fun importFile(uri: Uri) = runImport("Couldn't read that file.") {
        val list = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val name = runCatching {
                c.app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: uri.lastPathSegment.orEmpty()
            val bytes = c.app.contentResolver.openInputStream(uri)?.use { it.readNBytesCompat(5_000_000) } ?: throw java.io.IOException("no file")
            // Older .m3u files are Latin-1; anything that isn't valid UTF-8 is read as that.
            val text = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString() }.getOrElse { String(bytes, Charsets.ISO_8859_1) }
            // A picture or a song picked by mistake is full of zero bytes; a playlist never is.
            if ('\u0000' in text) null else com.sonora.player.data.PlaylistImport.m3u(text, name)
        }
        if (list == null || list.tracks.isEmpty()) ImportState.Failed("No songs found in that file. Choose an .m3u or .m3u8 playlist.")
        else bringIn(list, preferPhone = true)
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private suspend fun importYouTube(listId: String): ImportState {
        if (!com.sonora.player.BuildConfig.YOUTUBE) return ImportState.Failed("YouTube playlists aren't available in this version of Radioly.")
        val browseId = if (listId.startsWith("MPREb_")) listId else "VL$listId"
        val (page, songs) = wholeList(browseId)
        if (songs.isEmpty()) return ImportState.Failed("No songs found there. The playlist may be private, empty or no longer available.")
        val title = page.title?.ifBlank { null } ?: "YouTube playlist"
        val art = page.thumbnail ?: songs.first().thumbnail
        // The same id the playlist's own page saves under, so its heart shows as saved too.
        val id = "yt:$browseId"
        c.savedLists.save(com.sonora.player.data.SavedList(id, title, page.subtitle.orEmpty(), art, songs, System.currentTimeMillis()))
        return ImportState.Done(title, "YouTube", art, songs.size, emptyList(), savedId = id)
    }

    /**
     * Finds [list]'s songs and saves them as a playlist. Without YouTube Music they can only come from the phone;
     * with it, a file's songs come from the phone when at least half are there, and everything else from online.
     */
    private suspend fun bringIn(list: com.sonora.player.data.ImportedList, preferPhone: Boolean): ImportState {
        val online = com.sonora.player.BuildConfig.YOUTUBE
        if (preferPhone || !online) {
            val here = songs.value
            val pairs = kotlinx.coroutines.withContext(Dispatchers.Default) { com.sonora.player.data.PlaylistImport.matchLocal(list.tracks, here) }
            val found = pairs.mapNotNull { it.second }
            if (found.isNotEmpty() && (!online || found.size * 2 >= pairs.size)) {
                val id = c.playlists.create(list.title, found.map { it.id })
                return ImportState.Done(list.title, list.source, list.art, found.size, pairs.filter { it.second == null }.map { it.first }, playlistId = id, capped = list.capped)
            }
            if (!online) return ImportState.Failed("None of the ${list.tracks.size} songs in “${list.title}” are on this phone.")
        }
        val total = list.tracks.size
        val done = java.util.concurrent.atomic.AtomicInteger()
        val failed = java.util.concurrent.atomic.AtomicInteger()
        _import.value = ImportState.Matching(list.title, list.art, 0, total)
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        val matched = kotlinx.coroutines.coroutineScope {
            list.tracks.map { t ->
                async {
                    gate.withPermit {
                        val hit = try {
                            com.sonora.player.data.PlaylistImport.match(t, yt.search("${t.title} ${t.artist}".trim(), com.sonora.player.youtube.YtSearchFilter.SONGS).allSongs)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failed.incrementAndGet(); null
                        }
                        _import.value = ImportState.Matching(list.title, list.art, done.incrementAndGet(), total)
                        t to hit
                    }
                }
            }.map { it.await() }
        }
        // Mostly errors means the connection, not the songs: say so instead of saving a playlist full of holes.
        if (failed.get() * 2 > total) return ImportState.Failed("Lost the connection while looking for the songs. Try again.")
        val found = matched.mapNotNull { it.second }.distinctBy { it.videoId }
        if (found.isEmpty()) return ImportState.Failed("None of the songs in “${list.title}” could be found.")
        val id = "import:${list.id}"
        val from = listOf("From " + if (list.source == "File") "a file" else list.source, list.by.takeIf { it.isNotBlank() && it != list.source }?.let { "by $it" })
        c.savedLists.save(com.sonora.player.data.SavedList(id, list.title, from.filterNotNull().joinToString(" "), list.art ?: found.first().thumbnail, found, System.currentTimeMillis()))
        return ImportState.Done(list.title, list.source, list.art ?: found.first().thumbnail, found.size, matched.filter { it.second == null }.map { it.first }, savedId = id, capped = list.capped)
    }

    /** Writes a playlist of songs on the phone to [uri] as an M3U8 file other players can open. */
    fun exportPlaylist(uri: Uri, name: String, songs: List<Song>) = viewModelScope.launch {
        val ok = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                c.app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(com.sonora.player.data.PlaylistImport.toM3u(name, songs).toByteArray()) }
            }.isSuccess
        }
        com.sonora.player.ui.fluid.Island.say(c.app, if (ok) "Playlist exported" else "Couldn't save the file")
    }

    /** A YouTube Music playlist or album with all of its songs (its page only loads a long one as you scroll). */
    private suspend fun wholeList(browseId: String): Pair<com.sonora.player.youtube.YtPage, List<YtSong>> {
        val first = yt.browse(browseId)
        val out = LinkedHashMap<String, YtSong>()
        first.allSongs.forEach { out[it.videoId] = it }
        var token = first.continuation
        var pages = 0
        while (token != null && pages < 50 && out.size < 5000) {
            val more = yt.more(token)
            more.allSongs.forEach { out[it.videoId] = it }
            token = more.continuation?.takeIf { it != token }
            pages++
        }
        return first to out.values.toList()
    }

    /** Saves a YouTube Music playlist or album into Library, or takes it out again. */
    fun toggleSaveYt(browseId: String, title: String, subtitle: String, art: String?, songs: List<YtSong>) {
        val id = "yt:$browseId"
        if (c.savedLists.isSaved(id)) { c.savedLists.remove(id); com.sonora.player.ui.fluid.Island.say(c.app, "Removed from your library") }
        else {
            // Saved straight away with what's loaded, so the heart fills at once; then the rest of a long playlist
            // (the page only loads it as you scroll) is fetched and the saved copy completed.
            c.savedLists.save(com.sonora.player.data.SavedList(id, title, subtitle, art, songs, System.currentTimeMillis()))
            com.sonora.player.ui.fluid.Island.say(c.app, "Saved to your library")
            viewModelScope.launch {
                val all = runCatching { wholeList(browseId).second }.getOrNull() ?: return@launch
                val now = c.savedLists.get(id) ?: return@launch
                if (all.size > now.songs.size) c.savedLists.save(now.copy(songs = all))
            }
        }
    }

    fun playSkyMix(label: String, query: String, say: String = "Sky Mix · $label") = viewModelScope.launch {
        // Sky Mix searches online; without internet, play what's saved instead.
        if (!online.value) { shuffleOffline(); return@launch }
        // The Play build has no YouTube: the sky's mood plays as a matching radio station.
        if (!com.sonora.player.BuildConfig.YOUTUBE) { playRadioMood(label, query); return@launch }
        val langs = suggestionLangs()
val queries = if (langs.isEmpty()) listOf(query) else langs.map { "$query $it" } + query
        val pools = kotlinx.coroutines.coroutineScope {
            queries.map { q ->
                async { runCatching { yt.search(q, com.sonora.player.youtube.YtSearchFilter.SONGS).allSongs }.getOrDefault(emptyList()) }
            }.map { it.await() }
        }
        // Interleave the languages so the mix feels like you, then add a few of your own favourites' radio.
        val mixed = ArrayList<YtSong>()
        for (i in 0 until 20) for (p in pools) p.getOrNull(i)?.let { mixed += it }
        val songs = mixed.distinctBy { it.videoId }.filter { !it.isVideo || it.durationSec in 60..600 }.take(40)
        if (songs.isNotEmpty()) {
            playYt(songs)
            com.sonora.player.ui.fluid.Island.say(c.app, say)
        }
    }

    // ---- Fit my trip: a mix whose length matches your journey
    fun fitTrip(minutes: Int) = viewModelScope.launch(Dispatchers.Default) {
        val target = minutes * 60_000L
        val f = _feed.value
        val pool = (listOfNotNull(f.crossApp) + f.dailyMixes + listOfNotNull(f.discover, f.because)).flatMap { it.tracks }
            .plus(likedTracks.value).distinctBy { it.key }
            .filter { it.durationMs in 90_000..480_000 }
            .shuffled()
        if (pool.isEmpty()) return@launch
        val favKeys = likedTracks.value.map { it.key }.toSet()
        val picked = ArrayList<com.sonora.player.data.Track>()
        var total = 0L
        // Fill greedily, leaving room for a closing favourite.
        for (t in pool) {
            if (total + t.durationMs > target - 150_000) continue
            picked += t; total += t.durationMs
            if (total > target - 300_000) break
        }
        val remaining = target - total
        val closer = pool.filter { it !in picked }.minByOrNull { kotlin.math.abs(it.durationMs - remaining) + if (it.key in favKeys) 0 else 30_000 }
        if (closer != null) { picked += closer; total += closer.durationMs }
        val diff = (total - target) / 1000
        kotlinx.coroutines.withContext(Dispatchers.Main) {
            playTracks(picked)
            com.sonora.player.ui.fluid.Island.say(c.app, "${picked.size} songs · ${total / 60_000} min" + (if (kotlin.math.abs(diff) <= 90) " · ends right as you arrive" else ""))
        }
    }

    // ---- On this day: what you played a year ago (Radioly history + imported apps)
    private val _onThisDay = MutableStateFlow<List<com.sonora.player.data.Track>>(emptyList())
    val onThisDay: StateFlow<List<com.sonora.player.data.Track>> = _onThisDay

    fun loadOnThisDay() = viewModelScope.launch(Dispatchers.Default) {
        val center = System.currentTimeMillis() - 365L * 86_400_000
        val from = center - 18 * 3_600_000L
        val to = center + 18 * 3_600_000L
        val own = runCatching { c.history.since(from) }.getOrDefault(emptyList()).filter { it.playedAt <= to && !it.skipped }
        val tracks = own.distinctBy { it.mediaId }.mapNotNull { e ->
            e.mediaId.toLongOrNull()?.let { id -> return@mapNotNull c.library.song(id)?.let { com.sonora.player.data.Track.Local(it) } }
            YtIds.videoId(e.mediaId)?.let { vid -> yt.song(vid)?.let { com.sonora.player.data.Track.Online(it) } }
        }.take(15)
        _onThisDay.value = tracks
    }

    // ---- Song Story: your personal history with a song, across Radioly and imported apps
    suspend fun songStory(mediaId: String?, title: String, artist: String): SongStory = kotlinx.coroutines.withContext(Dispatchers.Default) {
        val own = c.history.since(0).filter { (mediaId != null && it.mediaId == mediaId) }
        val norm = { s: String -> s.lowercase().filter { it.isLetterOrDigit() } }
        val nt = norm(com.sonora.player.lyrics.LyricsRepository.cleanTitle(title))
        val na = norm(artist.substringBefore(","))
        val ext = c.external.since(0).filter { norm(com.sonora.player.lyrics.LyricsRepository.cleanTitle(it.title)) == nt && (na.isBlank() || norm(it.artist).contains(na) || na.contains(norm(it.artist))) }
        data class P(val at: Long, val ms: Long, val src: String, val skipped: Boolean)
        val plays = own.map { P(it.playedAt, it.listenedMs, if (it.mediaId.startsWith("yt:")) "Radioly (YouTube Music)" else "Radioly", it.skipped) } +
            ext.map { P(it.playedAt, it.msPlayed, it.source, false) }
        val heard = plays.filter { !it.skipped }
        val cal = java.util.Calendar.getInstance()
        val byPart = heard.groupBy { p ->
            cal.timeInMillis = p.at
            when (cal.get(java.util.Calendar.HOUR_OF_DAY)) { in 5..11 -> "in the morning"; in 12..16 -> "in the afternoon"; in 17..21 -> "in the evening"; else -> "late at night" }
        }
        // Rank among everything you've played (Radioly only, for a fair comparison).
        val all = c.history.since(0).filter { !it.skipped }.groupingBy { it.mediaId }.eachCount()
        val mine = all[mediaId] ?: 0
        val rank = if (mine == 0) null else all.values.count { it > mine } + 1
        SongStory(
            plays = heard.size,
            minutes = (plays.sumOf { it.ms } / 60_000).toInt(),
            first = plays.minByOrNull { it.at }?.let { it.at to it.src },
            last = plays.maxByOrNull { it.at }?.at,
            sources = plays.groupingBy { it.src }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value },
            favouriteTime = byPart.maxByOrNull { it.value.size }?.key,
            skips = plays.count { it.skipped },
            rank = rank,
            ofSongs = all.size,
        )
    }

    /** Driving mode voice search: plays the best matching songs for what was said. */
    fun playVoiceQuery(q: String) = viewModelScope.launch {
        val songs = runCatching { yt.search(q, com.sonora.player.youtube.YtSearchFilter.SONGS).allSongs }.getOrDefault(emptyList())
        if (songs.isNotEmpty()) playYt(songs.take(25))
    }

    fun loadTrending() = viewModelScope.launch {
        for (code in listOf("IN", "ZZ")) {
            if (_trending.value[code].isNullOrEmpty()) {
                runCatching { yt.topSongs(code) }.onSuccess { list -> if (list.isNotEmpty()) _trending.update { it + (code to list) } }
            }
        }
    }

    /**
     * Apple Music's and Spotify's most played songs and albums, each found in YouTube Music so it can play here.
     * Ones that can't be found for certain are left out; the rest keep their chart order.
     */
    fun loadCharts() {
        if (!com.sonora.player.BuildConfig.YOUTUBE || chartsJob?.isActive == true) return
        if (_chartSongs.value.isNotEmpty() && System.currentTimeMillis() - chartsAt < 6 * 3_600_000L) return
        chartsJob = viewModelScope.launch {
            val gate = kotlinx.coroutines.sync.Semaphore(4)
            suspend fun songs(entries: List<com.sonora.player.data.ChartEntry>) = kotlinx.coroutines.coroutineScope {
                entries.map { e ->
                    async {
                        gate.withPermit {
                            runCatching { com.sonora.player.data.AppleCharts.match(e, yt.search("${e.title} ${e.artist}", com.sonora.player.youtube.YtSearchFilter.SONGS).allSongs) }.getOrNull()
                        }
                    }
                }.mapNotNull { it.await() }.distinctBy { it.videoId }
            }
            suspend fun albums(entries: List<com.sonora.player.data.ChartEntry>) = kotlinx.coroutines.coroutineScope {
                entries.map { e ->
                    async {
                        gate.withPermit {
                            runCatching {
                                val found = yt.search("${e.title} ${e.artist}", com.sonora.player.youtube.YtSearchFilter.ALBUMS)
                                    .shelves.flatMap { it.items }.filterIsInstance<com.sonora.player.youtube.YtCollection>()
                                com.sonora.player.data.AppleCharts.matchAlbum(e, found)
                            }.getOrNull()
                        }
                    }
                }.mapNotNull { it.await() }.distinctBy { it.browseId }
            }
            // Each service on its own, so one being slow or down doesn't hold the other's shelf back.
            launch {
                songs(runCatching { c.appleCharts.songs() }.getOrDefault(emptyList())).takeIf { it.size >= 4 }?.let { list -> _chartSongs.update { it + ("apple" to list) }; chartsAt = System.currentTimeMillis() }
                albums(runCatching { c.appleCharts.albums() }.getOrDefault(emptyList())).takeIf { it.size >= 3 }?.let { list -> _chartAlbums.update { it + ("apple" to list) } }
            }
            launch {
                songs(runCatching { c.spotifyCharts.songs() }.getOrDefault(emptyList())).takeIf { it.size >= 4 }?.let { list -> _chartSongs.update { it + ("spotify" to list) }; chartsAt = System.currentTimeMillis() }
                albums(runCatching { c.spotifyCharts.albums() }.getOrDefault(emptyList())).takeIf { it.size >= 3 }?.let { list -> _chartAlbums.update { it + ("spotify" to list) } }
            }
        }
    }

    /** Your YouTube Music account history, as listen events (approximate times from the Today / Yesterday shelves). */
    private var ytHistory: List<com.sonora.player.data.db.PlayEventEntity> = emptyList()

    private fun historyEvents(page: YtPage): List<com.sonora.player.data.db.PlayEventEntity> {
        val now = System.currentTimeMillis()
        var order = 0
        return page.shelves.flatMap { shelf ->
            val daysAgo = when (shelf.title.trim().lowercase()) {
                "today" -> 0
                "yesterday" -> 1
                "this week" -> 3
                "last week" -> 9
                else -> 20
            }
            shelf.songs.map { s ->
                com.sonora.player.data.db.PlayEventEntity(
                    mediaId = s.mediaId, title = s.title, artist = s.artistNames, album = s.album?.name, artUri = s.thumbnail,
                    durationMs = s.durationSec * 1000L, playedAt = now - daysAgo * 86_400_000L - (order++) * 120_000L,
                    listenedMs = (s.durationSec * 1000L).coerceIn(120_000L, 600_000L), skipped = false, // played, length unknown: at most 10 min
                )
            }
        }
    }

    /** "Recently played": Radioly's own history merged with your YouTube Music history, newest first. */
    /** A playable track for something in your listening history (phone song or YouTube Music). */
    // ------------------------------------------------------------ Right now (generated Home)

    /** Your own listening over the last six weeks, for the context engine (refreshed after every listen). */
    private val nowHistory = MutableStateFlow<List<com.sonora.player.data.db.PlayEventEntity>>(emptyList())
    /** When the audio output last changed type (headphones in/out). A flow, so the cards are made again once it's set. */
    private val outputSince = MutableStateFlow(System.currentTimeMillis())
    private val nowTick = kotlinx.coroutines.flow.flow { while (true) { emit(System.currentTimeMillis()); kotlinx.coroutines.delay(60_000) } }

    init {
        viewModelScope.launch(Dispatchers.Default) {
            c.history.observeCount().collect {
                nowHistory.value = runCatching { c.history.since(System.currentTimeMillis() - 45L * 86_400_000) }.getOrDefault(emptyList())
            }
        }
        viewModelScope.launch {
            c.output.state.map { it.type }.distinctUntilChanged().collect { outputSince.value = System.currentTimeMillis() }
        }
    }

    /**
     * This moment as Radioly sees it (time, weather, where the sound goes, connection, your habits, your library),
     * worked out once and shared by every part of the app that adapts to it.
     */
    private val nowInput: StateFlow<com.sonora.player.data.NowInput?> = kotlinx.coroutines.flow.combine(
        kotlinx.coroutines.flow.combine(
            nowTick,
            player.distinctUntilChanged { a, b -> a.mediaId == b.mediaId && a.isPlaying == b.isPlaying && a.title == b.title },
            c.output.state, online, weather,
        ) { now, p, out, on, w -> listOf(now, p, out, on, w) },
        // outputSince is an input (not read on the side): the headphones' arrival and its timestamp are set by
        // different collectors, and reading it on the side could see the old time and miss "Headphones connected".
        nowHistory, songs, outputSince,
        // Deferred: the liked and downloaded lists are declared further down this class.
        kotlinx.coroutines.flow.flow { emitAll(kotlinx.coroutines.flow.combine(likedKeys, downloadedKeys) { l, d -> l to d }) },
    ) { a, history, lib, since, keys ->
        val now = System.currentTimeMillis()
        com.sonora.player.data.NowInput(
            now = now,
            player = a[1] as com.sonora.player.playback.PlayerState,
            output = a[2] as com.sonora.player.playback.OutputInfo,
            outputSince = since,
            online = a[3] as Boolean,
            weather = a[4] as com.sonora.player.data.Weather?,
            history = history,
            newSongs = lib.filter { now / 1000 - it.dateAddedSec < 3 * 86_400 }.sortedByDescending { it.dateAddedSec }.take(30),
            library = lib,
            liked = keys.first,
            downloaded = keys.second,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), null)

    private fun <T> fromMoment(empty: T, make: (com.sonora.player.data.NowInput) -> T): StateFlow<T> =
        nowInput.map { i -> i?.let { runCatching { make(it) }.getOrDefault(empty) } ?: empty }
            .flowOn(Dispatchers.Default).stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), empty)

    /** Home's "Right now": a few cards generated for this moment by [com.sonora.player.data.ContextEngine]. */
    val nowCards: StateFlow<List<com.sonora.player.data.NowCard>> = fromMoment(emptyList(), com.sonora.player.data.ContextEngine::generate)
    /** What Radioly noticed about this moment (the chips over "Right now"). */
    val nowSignals: StateFlow<List<com.sonora.player.data.Signal>> = fromMoment(emptyList(), com.sonora.player.data.ContextEngine::signals)
    /** Searches that fit this moment, for the top of Search. */
    val searchIdeas: StateFlow<List<com.sonora.player.data.SearchIdea>> = fromMoment(emptyList(), com.sonora.player.data.ContextEngine::searchIdeas)
    /** Each part of the app's card for this moment (Library, Liked songs, Downloads). */
    val libraryHint: StateFlow<com.sonora.player.data.NowCard?> = fromMoment(null) { com.sonora.player.data.ContextEngine.hint(com.sonora.player.data.Section.LIBRARY, it) }
    val likedHint: StateFlow<com.sonora.player.data.NowCard?> = fromMoment(null) { com.sonora.player.data.ContextEngine.hint(com.sonora.player.data.Section.LIKED, it) }
    val downloadsHint: StateFlow<com.sonora.player.data.NowCard?> = fromMoment(null) { com.sonora.player.data.ContextEngine.hint(com.sonora.player.data.Section.DOWNLOADS, it) }

    /** Does what a "Right now" card offers; [onRecap] opens the yearly Recap (the card only ever offers it). */
    fun runNow(card: com.sonora.player.data.NowCard, onRecap: () -> Unit = {}) {
        when (val a = card.action) {
            com.sonora.player.data.NowAction.YearRecap -> onRecap()
            com.sonora.player.data.NowAction.Resume -> c.playerConnection.togglePlay()
            is com.sonora.player.data.NowAction.Songs -> play(a.songs)
            is com.sonora.player.data.NowAction.Events -> viewModelScope.launch {
                val tracks = kotlinx.coroutines.withContext(Dispatchers.Default) { a.events.mapNotNull(::trackOf) }
                if (tracks.isNotEmpty()) playTracks(tracks, shuffle = true)
            }
            is com.sonora.player.data.NowAction.Sky -> {
                playSkyMix(a.label, a.query)
                a.sleepMinutes?.let { c.playerConnection.setSleepTimer(it) }
            }
        }
    }

    private val likedKeys: kotlinx.coroutines.flow.Flow<Set<String>> by lazy {
        likedTracks.map { l -> l.mapTo(HashSet()) { it.key } }.distinctUntilChanged()
    }
    private val downloadedKeys: kotlinx.coroutines.flow.Flow<Set<String>> by lazy {
        downloadedTracks.map { l -> l.mapTo(HashSet()) { it.key } }.distinctUntilChanged()
    }

    fun trackOf(e: com.sonora.player.data.db.PlayEventEntity): com.sonora.player.data.Track? {
        e.mediaId.toLongOrNull()?.let { id -> return c.library.song(id)?.let { com.sonora.player.data.Track.Local(it) } }
        val vid = YtIds.videoId(e.mediaId) ?: return null
        val song = yt.song(vid) ?: YtSong(
            videoId = vid, title = e.title, artists = listOf(com.sonora.player.youtube.YtRef(e.artist, null)), album = null,
            durationSec = (e.durationMs / 1000).toInt(), thumbnail = e.artUri,
        )
        return com.sonora.player.data.Track.Online(song)
    }

    fun refreshRecent() = viewModelScope.launch(Dispatchers.Default) {
        val now = System.currentTimeMillis()
        val own = runCatching { c.history.since(now - 30L * 86_400_000) }.getOrDefault(emptyList()).filter { !it.skipped }
        val merged = (own + ytHistory).sortedByDescending { it.playedAt }.distinctBy { it.mediaId }.take(24)
        val tracks = merged.mapNotNull(::trackOf)
        _feed.update { it.copy(recent = tracks) }
    }

    init {
        // Keep Home alive: refresh "Recently played" after each listen, and rebuild mixes every few listens.
        viewModelScope.launch {
            var base = -1
            c.history.observeCount().collect { count ->
                if (base < 0) { base = count; return@collect }
                refreshRecent()
                if (count - base >= 3) { base = count; loadFeed(force = true) }
            }
        }
    }

    /** A song known by name (shared, or recognised) as one this phone can play. */
    suspend fun findShared(s: com.sonora.player.data.SharedSong): com.sonora.player.data.Track? = c.finder.find(s)

    suspend fun findAllShared(list: List<com.sonora.player.data.SharedSong>): List<com.sonora.player.data.Track> {
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        return kotlinx.coroutines.coroutineScope { list.map { s -> async { gate.withPermit { c.finder.find(s) } } }.mapNotNull { it.await() } }
    }

    fun playTracks(tracks: List<com.sonora.player.data.Track>, index: Int = 0, shuffle: Boolean = false) {
        yt.remember(tracks.filterIsInstance<com.sonora.player.data.Track.Online>().map { it.song })
        if (!online.value) {
            // Offline: only what's on the phone or downloaded can play; start from the tapped song if it can.
            val chosen = tracks.getOrNull(index)
            // You tapped a particular song that needs the internet: say so rather than play a different one.
            if (index > 0 && chosen != null && !playableOffline(chosen)) {
                offlineToast("You're offline, and \u201c${chosen.title}\u201d isn't downloaded"); return
            }
            val ok = tracks.filter { playableOffline(it) }
            if (ok.isEmpty()) { offlineToast("You're offline. Download songs to play them without internet."); return }
            if (ok.size < tracks.size) offlineToast("You're offline: playing ${ok.size} downloaded song${if (ok.size == 1) "" else "s"}")
            c.playerConnection.playItems(ok.map { it.mediaItem() }, ok.indexOf(chosen).coerceAtLeast(0), shuffle)
            return
        }
        c.playerConnection.playItems(tracks.map { it.mediaItem() }, index, shuffle)
    }

    /** Everything that plays without internet: downloads first, then the phone's own music, shuffled. */
    fun shuffleOffline() {
        val all = downloadedTracks.value + songs.value.map { com.sonora.player.data.Track.Local(it) }
        if (all.isEmpty()) { offlineToast("Nothing saved on this phone yet"); return }
        viewModelScope.launch {
            val items = kotlinx.coroutines.withContext(Dispatchers.Default) { all.shuffled().map { it.mediaItem() } }
            c.playerConnection.playItems(items, 0, false)
        }
    }

    // ------------------------------------------------------------ Smart Shuffle, downloads, Replay

    /**
     * Spotify-style Smart Shuffle: shuffles the list and slips a fitting recommendation in after every few songs
     * (radio from the list's own songs), so a familiar playlist keeps surprising you.
     */
    fun smartShuffle(tracks: List<com.sonora.player.data.Track>) = viewModelScope.launch {
        if (tracks.isEmpty()) return@launch
        val base = tracks.shuffled()
        playTracks(base, 0)
        val keys = base.map { it.key }.toSet()
        val seeds = base.filterIsInstance<com.sonora.player.data.Track.Online>().take(3).map { it.song.videoId }
            .ifEmpty {
                base.take(2).mapNotNull { t ->
                    runCatching { yt.search("${t.title} ${t.artist}", com.sonora.player.youtube.YtSearchFilter.SONGS).allSongs.firstOrNull()?.videoId }.getOrNull()
                }
            }
        // Fitting picks for this list, ranked for your taste, in a light shuffle so they don't cluster.
        val recs = runCatching { c.mixes.nextFor(seeds, keys, base.size / 3 + 1, mode = com.sonora.player.data.Recommender.Mode.SIMILAR) }
            .getOrDefault(emptyList()).shuffled()
        // Insert from the back so earlier positions stay valid: one recommendation after every 3 songs.
        recs.mapIndexed { k, s -> (k + 1) * 3 to s }.filter { it.first <= base.size }.asReversed().forEach { (pos, s) ->
            c.playerConnection.insertItems(pos, listOf(s.toMediaItem()))
        }
    }

    val downloads = c.downloads
    val downloadStates = c.downloads.states

    val downloadedTracks: StateFlow<List<com.sonora.player.data.Track>> = combine(c.downloads.states, yt.metaLoaded) { st, _ -> st }.map { st ->
        yt.knownSongs().filter { st[it.videoId] == com.sonora.player.playback.DlState.DONE }.map { com.sonora.player.data.Track.Online(it) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Covers of downloaded songs come from the internet: save each one to the image cache while online, so the
    // artwork still shows when you're offline (new downloads, and any downloaded before this was added).
    private val savedArt = HashSet<String>()

    init {
        // Back online (and staying online for a few seconds, so a flaky signal doesn't refetch every blip): reload
        // only what couldn't load while offline. Declared down here, below everything it touches.
        viewModelScope.launch {
            online.drop(1).collectLatest { now ->
                if (!now) return@collectLatest
                kotlinx.coroutines.delay(3_000)
                val f = _feed.value
                if (f.offline || f.ytHome == null || f.dailyMixes.isEmpty()) loadFeed(force = true)
                if (trending.value.isEmpty()) loadTrending()
                loadCharts()
                if (weather.value == null) refreshWeather(force = true)
            }
        }
        viewModelScope.launch {
            combine(online, downloadedTracks) { on, tracks -> on to tracks }.collect { (on, tracks) ->
                if (!on) return@collect
                val loader = coil3.SingletonImageLoader.get(c.app)
                tracks.forEach { t ->
                    val art = t.art ?: return@forEach
                    if (savedArt.add(art.toString())) loader.enqueue(coil3.request.ImageRequest.Builder(c.app).data(art).build())
                }
            }
        }
    }

    suspend fun replay(days: Int?): ReplayStats = kotlinx.coroutines.withContext(Dispatchers.Default) {
        val now = System.currentTimeMillis()
        val since = if (days == null) 0L else now - days * 86_400_000L
        val events = c.history.since(since)
        val listens = events.filter { !it.skipped }
        val minutes = events.sumOf { it.listenedMs } / 60_000
        val topSongs = listens.groupBy { it.mediaId }.map { (_, e) -> e.first() to e.size }.sortedByDescending { it.second }.take(10)
        val artistMs = HashMap<String, Long>()
        val artistArt = HashMap<String, String?>()
        for (e in listens) for (a in com.sonora.player.data.splitArtists(e.artist)) {
            artistMs[a] = (artistMs[a] ?: 0L) + e.listenedMs
            artistArt.putIfAbsent(a, e.artUri)
        }
        val byHour = IntArray(24)
        val cal = java.util.Calendar.getInstance()
        val dayKeys = HashSet<Int>()
        for (e in events) {
            cal.timeInMillis = e.playedAt
            byHour[cal.get(java.util.Calendar.HOUR_OF_DAY)] += (e.listenedMs / 60_000).toInt()
            dayKeys += cal.get(java.util.Calendar.YEAR) * 1000 + cal.get(java.util.Calendar.DAY_OF_YEAR)
        }
        val profile = com.sonora.player.data.TasteAnalyzer.analyze(events, now)
        ReplayStats(
            minutes = minutes,
            plays = listens.size,
            uniqueSongs = listens.map { it.mediaId }.distinct().size,
            topSongs = topSongs,
            topArtists = artistMs.entries.sortedByDescending { it.value }.take(10).map { Triple(it.key, (it.value / 60_000).toInt(), artistArt[it.key]) },
            byHour = byHour.toList(),
            topVibe = profile.vibes.firstOrNull()?.name,
            topLanguage = profile.languages.firstOrNull()?.name,
            activeDays = dayKeys.size,
            skipRate = if (events.isEmpty()) 0 else events.count { it.skipped } * 100 / events.size,
        )
    }

    /**
     * The yearly Recap: this year's listening from Radioly, imported apps and the YouTube Music account history the
     * home feed already read. Worked out once, off the main thread, when the Recap opens (nothing runs before that).
     */
    @Volatile private var recapHistoryPage: com.sonora.player.youtube.YtPage? = null

    suspend fun yearRecap(): com.sonora.player.data.Recap = kotlinx.coroutines.withContext(Dispatchers.Default) {
        val own = runCatching { c.history.since(0) }.getOrDefault(emptyList())
        val ext = runCatching { c.external.since(0) }.getOrDefault(emptyList())
        com.sonora.player.data.RecapEngine.compute(own, ext, recapAccountHistory())
    }

    /**
     * The YouTube Music account history for the Recap, read fresh (briefly) so each shelf ("Today", "Last week",
     * "October"…) can date its songs; without the internet, the history the home feed already read, roughly dated.
     */
    private suspend fun recapAccountHistory(): List<com.sonora.player.data.AccountListen> {
        // The last page read is kept, so a slow or failed read the next time gives the same Recap, not a rougher one.
        val page = (if (ytSignedIn.value && online.value) {
            kotlinx.coroutines.withTimeoutOrNull(6_000) { runCatching { yt.browse(com.sonora.player.youtube.YtBrowse.HISTORY) }.getOrNull() }
        } else null)?.also { recapHistoryPage = it } ?: recapHistoryPage
        if (page == null) {
            val roughly = System.currentTimeMillis() - 35L * 86_400_000
            return ytHistory.map { com.sonora.player.data.AccountListen(it, com.sonora.player.data.Dated.ROUGH, roughly) }
        }
        val shelves = page.shelves.map { shelf ->
            shelf.title to shelf.songs.map { s ->
                com.sonora.player.data.db.PlayEventEntity(
                    mediaId = s.mediaId, title = s.title, artist = s.artistNames, album = s.album?.name, artUri = s.thumbnail,
                    durationMs = s.durationSec * 1000L, playedAt = 0L,
                    listenedMs = (s.durationSec * 1000L).coerceIn(120_000L, 600_000L), skipped = false, // played, length unknown: at most 10 min
                )
            }
        }
        return com.sonora.player.data.RecapEngine.datedHistory(shelves)
    }

    /**
     * The Recap's soundtrack: plays [track] from [startMs] in (so a story starts on a part you'd recognise), with
     * [then] queued after it so the music carries on. Quietly does nothing when it can't play right now (offline and
     * not downloaded) rather than saying so on every story. Returns whether it started.
     */
    fun playRecapSong(track: com.sonora.player.data.Track, startMs: Long, then: List<com.sonora.player.data.Track>): Boolean {
        val on = online.value
        if (!on && !playableOffline(track)) return false
        val queue = listOf(track) + then.filter { it.key != track.key && (on || playableOffline(it)) }.distinctBy { it.key }
        yt.remember(queue.filterIsInstance<com.sonora.player.data.Track.Online>().map { it.song })
        c.playerConnection.playItems(queue.map { it.mediaItem() }, 0, false)
        if (startMs > 0) c.playerConnection.seekTo(startMs)
        return true
    }

    /** Liked songs from both sources: phone favourites and liked YouTube tracks. */
    val likedTracks: StateFlow<List<com.sonora.player.data.Track>> = combine(songs, favorites, yt.liked, yt.metaLoaded) { songs, favs, ytLiked, _ ->
        val local = songs.filter { it.id in favs }.map { com.sonora.player.data.Track.Local(it) }
        // YouTube Music's own order (newest like first), then songs hearted in Radioly that YouTube doesn't list yet.
        val ordered = ytLiked.filter { YtIds.statsId(it.mediaId) in favs }
        val seen = ordered.map { it.videoId }.toHashSet()
        val extra = yt.knownSongs().filter { it.videoId !in seen && YtIds.statsId(it.mediaId) in favs }
        (ordered + extra).map { com.sonora.player.data.Track.Online(it) } + local
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun playYt(songs: List<YtSong>, index: Int = 0, shuffle: Boolean = false) {
        yt.remember(songs)
        if (!online.value) return playTracks(songs.map { com.sonora.player.data.Track.Online(it) }, index, shuffle)
        c.playerConnection.playItems(songs.map { it.toMediaItem() }, index, shuffle)
    }

    /** Brings back a queue that was replaced or cleared. */
    fun bringBack(q: com.sonora.player.playback.PastQueue) = viewModelScope.launch {
        c.library.ensureLoaded()
        // Right after a cold start the details of online songs are still being read in.
        if (q.ids.any { YtIds.isYouTube(it) }) kotlinx.coroutines.withTimeoutOrNull(3000) { yt.metaLoaded.first { it } }
        val found = kotlinx.coroutines.withContext(Dispatchers.Default) {
            com.sonora.player.playback.PastQueues.playable(q) { id, title ->
                val songId = id.toLongOrNull()
                val videoId = YtIds.videoId(id)
                when {
                    songId != null -> c.library.song(songId)?.takeIf { title.isEmpty() || it.title == title }?.toMediaItem()
                    videoId != null && !yt.song(videoId)?.title.isNullOrBlank() -> yt.mediaItem(videoId)
                    // The player finds the rest itself, from what was saved with them.
                    else -> com.sonora.player.playback.QueueDetails.item(id, q.details[id], title)
                }
            }
        }
        if (found == null) {
            c.pastQueues.forget(q)
            com.sonora.player.ui.fluid.Island.say(c.app, "Those songs aren't on your phone any more")
        } else c.playerConnection.bringBack(q, found.first, found.second, found.third)
    }

    fun playNextYt(song: YtSong) { yt.remember(listOf(song)); c.playerConnection.playNextItems(listOf(song.toMediaItem())) }
    fun addToQueueYt(song: YtSong) { yt.remember(listOf(song)); c.playerConnection.addItems(listOf(song.toMediaItem())) }

    /** Plays the song now and fills the queue with YouTube Music's radio for it. */
    fun startRadio(song: YtSong) = viewModelScope.launch {
        playYt(listOf(song))
        // Song radio, re-ranked for your taste (no slowed/8D re-uploads, jukeboxes or artists you keep skipping).
        val radio = runCatching { c.mixes.nextFor(listOf(song.videoId), setOf(song.mediaId), 30, mode = com.sonora.player.data.Recommender.Mode.SIMILAR) }
            .getOrDefault(emptyList())
        c.playerConnection.addItems(radio.map { it.toMediaItem() }, byYou = false)
    }

    /**
     * Mirrors the account's liked songs into Radioly's hearts: new likes are added, and songs unliked on YouTube
     * since the last sync are un-hearted. Songs hearted only in Radioly are left alone.
     */
    private suspend fun syncYtLikes() {
        val before = yt.liked.value.map { it.videoId }.toSet()
        val now = yt.syncLiked() ?: return
        val nowIds = now.map { it.videoId }.toSet()
        fun ids(v: Collection<String>) = v.mapNotNull { YtIds.statsId(YtIds.mediaId(it)) }
        c.stats.setFavorites(ids(nowIds), true)
        c.stats.setFavorites(ids(before - nowIds), false)
    }

    fun isYtFavorite(song: YtSong) = YtIds.statsId(song.mediaId) in favorites.value

    fun toggleYtFavorite(song: YtSong) = toggleFavoriteMedia(song.mediaId)

    /** A Song stand-in for the YouTube track that's playing, so lyrics and stats work the same way. */
    fun nowPlayingAsSong(): Song? {
        val s = c.playerConnection.state.value
        song(s.songId)?.let { return it }
        val id = YtIds.statsId(s.mediaId) ?: return null
        return Song(
            id = id, title = s.title, artist = s.artist, album = s.album, albumId = -1, artistId = -1, albumArtist = null,
            durationMs = s.durationMs, trackNumber = 0, year = 0, dateAddedSec = 0, path = "", mimeType = "", sizeBytes = 0,
            bitrate = 0, genre = null,
        )
    }
}

@Immutable
data class HomeFeed(
    val profile: com.sonora.player.data.TasteProfile = com.sonora.player.data.TasteProfile(),
    val dailyMixes: List<com.sonora.player.data.SmartMix> = emptyList(),
    val because: com.sonora.player.data.SmartMix? = null,
    val discover: com.sonora.player.data.SmartMix? = null,
    val tasteShelves: List<com.sonora.player.data.TasteShelf> = emptyList(),
    val ytPlaylists: List<com.sonora.player.youtube.YtCollection> = emptyList(),
    val ytHome: YtPage? = null,
    val recent: List<com.sonora.player.data.Track> = emptyList(),
    val crossApp: com.sonora.player.data.SmartMix? = null,
    val loadingMixes: Boolean = true,
    val offline: Boolean = false,
)

@Immutable
data class ReplayStats(
    val minutes: Long,
    val plays: Int,
    val uniqueSongs: Int,
    val topSongs: List<Pair<com.sonora.player.data.db.PlayEventEntity, Int>>,
    /** name, minutes, artwork */
    val topArtists: List<Triple<String, Int, String?>>,
    val byHour: List<Int>,
    val topVibe: String?,
    val topLanguage: String?,
    val activeDays: Int,
    val skipRate: Int,
)

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val data: T) : Load<T>
    data class Error(val message: String) : Load<Nothing>
}

/** A Moods & genres card filled live from YouTube Music. */
@Immutable
data class MoodCard(
    val covers: List<String>,
    val artists: List<String>,
    val playlistId: String?,
    val playlistTitle: String?,
    val songs: List<YtSong>,
)

/** Your history with one song. */
@Immutable
data class SongStory(
    val plays: Int,
    val minutes: Int,
    val first: Pair<Long, String>?,
    val last: Long?,
    val sources: List<Pair<String, Int>>,
    val favouriteTime: String?,
    val skips: Int,
    val rank: Int?,
    val ofSongs: Int,
)
