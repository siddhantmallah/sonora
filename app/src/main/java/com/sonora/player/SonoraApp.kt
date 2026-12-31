package com.sonora.player

import android.app.Application
import android.content.Context
import com.sonora.player.data.LibraryRepository
import com.sonora.player.data.PlaylistRepository
import com.sonora.player.data.SettingsRepository
import com.sonora.player.data.StatsRepository
import com.sonora.player.data.db.SonoraDatabase
import com.sonora.player.lyrics.LyricsRepository
import com.sonora.player.playback.AudioEffectsController
import com.sonora.player.playback.AudioOutputMonitor
import com.sonora.player.playback.PlayerConnection
import com.sonora.player.playback.QueueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import coil3.request.crossfade

class SonoraApp : Application(), coil3.SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    /**
     * One image loader for the whole app: covers fade in quickly instead of popping in while you scroll, and a
     * bigger memory cache keeps covers you scrolled past ready when you scroll back.
     */
    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader =
        coil3.ImageLoader.Builder(context)
            .crossfade(120)
            .memoryCache { coil3.memory.MemoryCache.Builder().maxSizePercent(context, 0.3).build() }
            .build()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.alarms.schedule() // Android drops alarms when an app is force-stopped or restored to a new phone
        // Build Home's sky (shader + moon photo) in the background so opening Home never waits on it.
        Thread { com.sonora.player.ui.screens.preloadSky(this) }.apply { priority = Thread.MIN_PRIORITY }.start()
    }
}

/** Hand-rolled dependency container: one instance per process, shared by UI, service and widgets. */
class AppContainer(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(app, scope)
    private val database = SonoraDatabase.build(app)
    val library = LibraryRepository(app, settings, scope)
    val tagEditor = com.sonora.player.data.TagEditor(app)
    val stats = StatsRepository(database.statsDao(), scope)
    val playlists = PlaylistRepository(database.playlistDao())
    val artistLikes = com.sonora.player.data.ArtistLikes(database.likedArtistDao(), scope)
    // Lazy: it shares the HTTP client and YouTube Music, which are set up further down.
    val lyrics by lazy {
        LyricsRepository(
            database.lyricsDao(), settings, http, app.getSharedPreferences("lyrics_misses", android.content.Context.MODE_PRIVATE),
            youtube = if (com.sonora.player.BuildConfig.YOUTUBE) { t, a, d -> youtube.lyrics(t, a, d) } else null,
        )
    }
    val history = database.historyDao()
    val external = database.externalDao()
    val connections by lazy { com.sonora.player.data.ConnectionsRepository(app, http, external) }
    val effects = AudioEffectsController(app, settings, scope)
    val output = AudioOutputMonitor(app)
    /** A sound of its own for each speaker and pair of headphones. */
    val soundProfiles = com.sonora.player.playback.SoundProfiles(app, settings, output, scope)
    /** How much and how loud you listen on headphones. */
    val hearing by lazy { com.sonora.player.playback.Hearing(app) }
    val queueStore = QueueStore(app)
    /** Queues you replaced or cleared, to bring back. */
    val pastQueues = com.sonora.player.playback.PastQueues(app, scope)
    /** The music alarm. */
    val alarms = com.sonora.player.alarm.AlarmStore(app)
    val audioTap = com.sonora.player.playback.AudioTap()
    /** Live settings for Radioly's audio stage (Enhance, pre-amp, balance, mono). */
    val dsp = com.sonora.player.playback.DspParams()

    val http: okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    val youtube = com.sonora.player.youtube.YouTubeRepository(app, http, scope).also { yt ->
        yt.keep = { id -> downloads.states.value.containsKey(id) }
    }
    val mixes = com.sonora.player.data.MixEngine(youtube, library, history, stats, artistLikes)
    val ambient by lazy { com.sonora.player.data.AmbientRepository(app, http) }
    /** Internet radio from the open Radio Browser directory (both builds). */
    val radio = com.sonora.player.data.RadioRepository(app, http, scope)
    /** Podcasts: Apple's directory to find shows, each show's own RSS feed for its episodes (both builds). */
    val podcasts = com.sonora.player.data.PodcastRepository(app, http, scope)
    /** Genre, release date and © line for albums and songs, from Apple's public catalogue search. */
    val facts = com.sonora.player.data.MusicFactsRepository(http)
    val appleCharts = com.sonora.player.data.AppleCharts(http)
    val spotifyCharts = com.sonora.player.data.SpotifyCharts(http)
    /** What a song's words mean, line by line. */
    val translator = com.sonora.player.lyrics.LyricsTranslator(java.io.File(app.filesDir, "translations"), http)
    /** New music from the artists you've hearted, and their concerts near you. */
    val newReleases = com.sonora.player.data.NewReleases(app, http)
    val concerts = com.sonora.player.data.Concerts(http)
    /** Radioly's own services: naming a song, listening together, shared playlists and profiles. */
    val cloud = com.sonora.player.data.Cloud(http)
    val finder = com.sonora.player.data.TrackFinder(youtube) { library.songs.value }
    val sharedLists by lazy { com.sonora.player.data.SharedLists(app, cloud) }
    val playlistImport = com.sonora.player.data.PlaylistImport(http)
    /** Online playlists and albums you saved, and the DJ's mixes you kept. */
    val savedLists = com.sonora.player.data.SavedLists(app, youtube, scope)
    /** Playlists from Radioly's DJ (a language model behind radioly.in). */
    val askDj = com.sonora.player.data.AskDj(http)
    /** Self-update from GitHub Releases. */
    val updater by lazy { com.sonora.player.data.Updater(app, http) }

    @get:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val mediaDatabase: androidx.media3.database.StandaloneDatabaseProvider by lazy {
        androidx.media3.database.StandaloneDatabaseProvider(app)
    }

    /** Disk cache for streamed audio so replays and seeks don't re-download. */
    @get:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val mediaCache: androidx.media3.datasource.cache.SimpleCache by lazy {
        androidx.media3.datasource.cache.SimpleCache(
            java.io.File(app.cacheDir, "media"),
            androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(512L * 1024 * 1024),
            mediaDatabase,
        )
    }

    /** Video artwork, kept apart from the music so videos never push songs out of the cache. */
    @get:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val videoArtCache: androidx.media3.datasource.cache.SimpleCache by lazy {
        androidx.media3.datasource.cache.SimpleCache(
            java.io.File(app.cacheDir, "video_art"),
            androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(200L * 1024 * 1024),
            mediaDatabase,
        )
    }

    /** Whether there's a working internet connection, live. */
    val network by lazy { com.sonora.player.data.NetworkMonitor(app) }

    /** Offline downloads of YouTube Music tracks. */
    val downloads: com.sonora.player.playback.Downloads by lazy {
        com.sonora.player.playback.Downloads(app, http, mediaDatabase, youtube)
    }

    val scrobbler = com.sonora.player.playback.Scrobbler(http, settings)
    val playerConnection = PlayerConnection(app, pastQueues)
    val together by lazy { com.sonora.player.data.Together(cloud, playerConnection, scope, finder::find) }
}

val Context.container: AppContainer
    get() = (applicationContext as SonoraApp).container
