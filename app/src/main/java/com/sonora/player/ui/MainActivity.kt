package com.sonora.player.ui

import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import com.sonora.player.ui.fluid.breathe
import com.sonora.player.ui.components.bounceClick
import com.sonora.player.ui.components.onPressChange
import com.sonora.player.ui.components.moatRing
import com.sonora.player.ui.fluid.LiquidIsland
import androidx.compose.ui.draw.clipToBounds
import com.sonora.player.ui.fluid.trackSwipe
import com.sonora.player.ui.fluid.morphDock
import com.sonora.player.ui.fluid.morphArt
import com.sonora.player.ui.fluid.trackTouchOrigin

import androidx.compose.animation.togetherWith
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.statusBarsPadding
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import dev.chrisbanes.haze.blur.hazeBlur
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.shadow
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawOutline
import com.sonora.player.ui.components.floatDp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sonora.player.container
import com.sonora.player.data.Song
import com.sonora.player.playback.PlayerConnection
import com.sonora.player.playback.PlayerState
import com.sonora.player.ui.components.AddToPlaylistDialog
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.SongActions
import com.sonora.player.ui.player.NowPlayingScreen
import com.sonora.player.ui.screens.AlbumScreen
import com.sonora.player.ui.screens.ArtistScreen
import com.sonora.player.ui.screens.CollectionScreen
import com.sonora.player.ui.screens.EqualizerScreen
import com.sonora.player.ui.screens.HomeScreen
import com.sonora.player.ui.screens.LibraryScreen
import com.sonora.player.ui.screens.PlaylistScreen
import com.sonora.player.ui.screens.SearchScreen
import com.sonora.player.ui.screens.SettingsScreen
import com.sonora.player.ui.theme.SonoraTheme
import com.sonora.player.ui.youtube.YouTubeScreen
import com.sonora.player.ui.youtube.YtBrowseScreen
import com.sonora.player.ui.youtube.YtLoginScreen
import kotlinx.coroutines.delay
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels { viewModelFactory { initializer { MainViewModel(container) } } }
    private val openPlayer = mutableStateOf(false)
    /** True while Radioly is the small Map-mode window (picture-in-picture). */
    private val inMapMode = mutableStateOf(false)

    private val pipReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            when (i.action) {
                PIP_PREV -> container.playerConnection.previous()
                PIP_TOGGLE -> container.playerConnection.togglePlay()
                PIP_NEXT -> container.playerConnection.next()
            }
        }
    }

    private fun pipAction(action: String, icon: Int, title: String, code: Int) = android.app.RemoteAction(
        android.graphics.drawable.Icon.createWithResource(this, icon), title, title,
        android.app.PendingIntent.getBroadcast(
            this, code, Intent(action).setPackage(packageName),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    )

    private fun pipParams(): android.app.PictureInPictureParams {
        val playing = container.playerConnection.state.value.isPlaying
        return android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational(1, 1))
            .setActions(
                listOf(
                    pipAction(PIP_PREV, com.composables.icons.lucide.R.drawable.lucide_ic_skip_back, "Previous", 1),
                    pipAction(PIP_TOGGLE, if (playing) com.composables.icons.lucide.R.drawable.lucide_ic_pause else com.composables.icons.lucide.R.drawable.lucide_ic_play, if (playing) "Pause" else "Play", 2),
                    pipAction(PIP_NEXT, com.composables.icons.lucide.R.drawable.lucide_ic_skip_forward, "Next", 3),
                ),
            )
            .apply { if (android.os.Build.VERSION.SDK_INT >= 31) setSeamlessResizeEnabled(true) }
            .build()
    }

    /** Map mode: shrink into a floating player so it sits on top of the navigation app. */
    private fun enterMapMode() {
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    /** This screen's Map-mode hook for Driving mode, kept so onDestroy clears only its own. */
    private val mapModeHook: () -> Unit = { enterMapMode() }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Leaving the app from Driving mode (Home, Recents) switches to Map mode automatically. Android calls this
        // for screens Radioly opens itself too (voice search, Always-On, the location and notification-access
        // pages): those must not shrink the app into a floating window.
        val ownScreen = com.sonora.player.ui.drive.leavingInApp
        com.sonora.player.ui.drive.leavingInApp = false
        if (com.sonora.player.ui.drive.autoMapMode && !ownScreen) enterMapMode()
    }

    // Every screen the app opens from here goes through this (startActivity, activity-result launchers).
    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        com.sonora.player.ui.drive.leavingInApp = true
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onResume() {
        super.onResume()
        com.sonora.player.ui.drive.leavingInApp = false
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inMapMode.value = isInPictureInPictureMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container.playerConnection.attach(this)
        // Only a fresh launch carries a request: a recreated activity (dark-mode switch, font size, restore after the
        // process was killed) gets the same old intent back and must not replay the file or reopen the player.
        if (savedInstanceState == null) handleIntent(intent)
        // Recreated with the player up (dark mode switching at sunset, a font-size change): it comes back open instead
        // of dropping you on the page underneath. Only while the music is still loaded (the process survived); after
        // the process was killed there may be nothing to open, and a lingering "open" would spring it up later.
        if (savedInstanceState?.getBoolean(STATE_PLAYER_OPEN) == true && container.playerConnection.state.value.hasMedia) {
            openPlayer.value = true
        }
        vm.syncConnections()
        androidx.core.content.ContextCompat.registerReceiver(
            this, pipReceiver,
            android.content.IntentFilter().apply { addAction(PIP_PREV); addAction(PIP_TOGGLE); addAction(PIP_NEXT) },
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        com.sonora.player.ui.drive.enterMapMode = mapModeHook
        // Keep the floating window's play/pause button in sync.
        lifecycleScope.launch {
            container.playerConnection.state.collect { st ->
                if (inMapMode.value) runCatching { setPictureInPictureParams(pipParams()) }
            }
        }
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val player by vm.player.collectAsStateWithLifecycle()
            // Fluid: the app takes on the colours of what's playing, and its glass breathes with the music.
            val accent = com.sonora.player.ui.fluid.rememberMusicAccent(player.artUri.takeIf { settings.musicTint && player.hasMedia })
            val animationsOn = androidx.compose.runtime.remember {
                android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
            }
            val pulse = com.sonora.player.ui.fluid.rememberMusicPulse(
                vm.c.audioTap, { vm.c.playerConnection.positionMs }, player.isPlaying, settings.breathe && animationsOn,
            )
            // Phone, open foldable, tablet, half-folded on a table: the layout follows the window and the fold.
            val windowLayout = rememberWindowLayout(this@MainActivity)
            SonoraTheme(settings, accent) {
              androidx.compose.runtime.CompositionLocalProvider(
                  com.sonora.player.ui.fluid.LocalPulse provides pulse,
                  LocalWindowLayout provides windowLayout,
              ) {
                // The app stays composed under the floating Map-mode window, so expanding it brings you straight
                // back to where you were (Driving mode), not to Home.
                // Air gestures: a wave over the sensor skips, a hand held there pauses or plays; the liquid answers
                // from the screen edge the sensor is on.
                com.sonora.player.ui.fluid.AirGestureHost(
                    enabled = settings.waveControl && !inMapMode.value,
                    onGesture = { g ->
                        val p = vm.player.value
                        when (g) {
                            com.sonora.player.ui.fluid.AirGesture.WAVE ->
                                if (com.sonora.player.ui.fluid.AirGestures.waveOwner == null && p.hasMedia) vm.c.playerConnection.next()
                            com.sonora.player.ui.fluid.AirGesture.HOLD -> if (p.hasMedia) vm.c.playerConnection.togglePlay()
                        }
                        window.decorView.performHapticFeedback(
                            if (android.os.Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.LONG_PRESS,
                        )
                    },
                ) {
                    SonoraAppUi(vm, openPlayer)
                    if (inMapMode.value) com.sonora.player.ui.drive.MapModeWindow(vm)
                    // Offers a newer release from GitHub (checked quietly, at most every few hours).
                    else {
                        if (com.sonora.player.BuildConfig.SELF_UPDATE) com.sonora.player.ui.components.UpdatePrompt(vm.c.updater)
                        // After an update: what's new and what's fixed (offered by a bubble on Home).
                        com.sonora.player.ui.components.WhatsNewHost()
                    }
                    // The liquid island: what just happened, poured out at the top and drawn back in.
                    com.sonora.player.ui.fluid.IslandEvents(vm)
                    LiquidIsland()
                }
              }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PLAYER_OPEN, openPlayer.value)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        container.playerConnection.connect()
        container.output.refresh()
        if (vm.hasPermission.value != container.library.checkPermission()) vm.refreshLibrary()
    }

    override fun onDestroy() {
        // Release only this screen's claim; the service stops itself when paused and no screen needs it.
        container.playerConnection.detach(this)
        runCatching { unregisterReceiver(pipReceiver) }
        // Only clear the hook if it's still ours: a newer screen may already have set its own.
        if (com.sonora.player.ui.drive.enterMapMode === mapModeHook) com.sonora.player.ui.drive.enterMapMode = null
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) {
            openPlayer.value = true
            intent.removeExtra(EXTRA_OPEN_PLAYER)
        }
        // From the now-playing pill or a long-press shortcut: where to go.
        intent.getStringExtra(EXTRA_TARGET)?.let { target ->
            if (target == "lyrics" || target == "queue") openPlayer.value = true
            DeepLink.target.value = target
            intent.removeExtra(EXTRA_TARGET)
        }
        val uri: Uri? = intent.data
        // radioly://room/CODE and radioly://list/CODE, from the pages at radioly.in.
        if (uri?.scheme == "radioly") {
            intent.data = null
            val code = com.sonora.player.data.Together.code(uri.lastPathSegment.orEmpty(), if (uri.host == "room") 6 else 12)
            if (code != null && uri.host in setOf("room", "list")) DeepLink.target.value = "${uri.host}:$code"
            return
        }
        // Spotify sign-in redirect (sonora://spotify-auth?code=…).
        if (uri?.scheme == "sonora" && uri.host == "spotify-auth") {
            intent.data = null
            vm.finishSpotify(uri)
            return
        }
        // A playlist link shared from Spotify, Apple Music or YouTube. Handled once, like the files below.
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            intent.action = null
            if (!text.isNullOrBlank()) { vm.importLink(text); DeepLink.target.value = "import" }
            return
        }
        if (intent.action == Intent.ACTION_VIEW && uri != null && isPlaylistFile(intent, uri)) {
            intent.data = null
            // The songs on the phone have to be read before the file's can be found among them.
            lifecycleScope.launch {
                kotlinx.coroutines.withTimeoutOrNull(8_000) { vm.loaded.first { it } }
                vm.importFile(uri)
                DeepLink.target.value = "import"
            }
            return
        }
        if (intent.action == Intent.ACTION_VIEW && uri != null) {
            // Handled once: the activity keeps this intent, so don't leave the file in it to be played again.
            intent.data = null
            lifecycleScope.launch {
                container.playerConnection.state.first { it.connected }
                // One of the songs in the library opens as that song, with its lyrics, heart and cover.
                val own = uri.takeIf { it.authority == android.provider.MediaStore.AUTHORITY }?.lastPathSegment?.toLongOrNull()?.let { id ->
                    kotlinx.coroutines.withTimeoutOrNull(4_000) { vm.loaded.first { it } }
                    vm.song(id)
                }
                if (own != null) vm.play(listOf(own)) else container.playerConnection.playUri(uri)
                openPlayer.value = true
            }
        }
    }

    /** An M3U playlist: file managers call these audio too, but there's nothing in them to play. */
    private fun isPlaylistFile(intent: Intent, uri: Uri): Boolean {
        val type = (intent.type ?: runCatching { contentResolver.getType(uri) }.getOrNull()).orEmpty().lowercase()
        if ("mpegurl" in type) return true
        val name = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()
        return name.lowercase().let { it.endsWith(".m3u") || it.endsWith(".m3u8") }
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "open_player"
        const val EXTRA_TARGET = "target"
        private const val STATE_PLAYER_OPEN = "player_open"
        private const val PIP_PREV = "sonora.pip.PREV"
        private const val PIP_TOGGLE = "sonora.pip.TOGGLE"
        private const val PIP_NEXT = "sonora.pip.NEXT"
    }
}

/** False in the Play build: no YouTube Music, downloads or sign-in there. */
private const val YT = com.sonora.player.BuildConfig.YOUTUBE

object Routes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    const val EQUALIZER = "equalizer"
    const val YOUTUBE = "youtube"
    const val YT_LOGIN = "yt_login"
    const val LIKED = "liked"
    const val DOWNLOADS = "downloads"
    const val REPLAY = "replay"
    const val CONNECTIONS = "connections"
    /** Bring in a playlist from another app by link, or from a file. */
    const val IMPORT = "import"
    /** The music alarm. */
    const val ALARM = "alarm"
    /** Songs stored twice. */
    const val DUPLICATES = "duplicates"
    /** Home's order. */
    const val HOME_LAYOUT = "home_layout"
    /** This week's headphone listening. */
    const val HEARING = "hearing"
    /** Name the song playing nearby. */
    const val IDENTIFY = "identify"
    /** Listen together, with or without a room's code to join. */
    const val TOGETHER = "together?code={code}"
    const val SHARED_LISTS = "shared_lists"
    const val SHARED_LIST = "shared_list/{code}"
    const val PROFILE = "profile"
    /** Edit the tags of a song on the phone ("song") or of all an album's songs ("album"). */
    const val TAGS = "tags/{kind}/{id}"
    const val DRIVE = "drive"
    const val DJ = "dj"
    /** A Home mode as its own full-screen player (Gym, Party, Office…). */
    const val MODE = "mode/{name}"
    /** An online playlist, album or DJ mix saved in Library. */
    const val SAVED = "saved/{id}"
    const val RECAP = "recap"
    const val RADIO = "radio"
    const val PODCASTS = "podcasts"
    const val PODCAST = "podcast/{feed}"
    /** Your artists as a deck of cards; the argument is the one to open on. */
    const val YOUR_ARTISTS = "your_artists/{start}"
}

/** A place to open, from the now-playing pill or a launcher shortcut: lyrics, queue, album, foryou, search, liked, aod, shuffle. */
object DeepLink {
    val target = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

/** Navigation + shared actions handed to every screen. */
class UiActions(
    val vm: MainViewModel,
    private val nav: NavHostController,
    val song: SongActions,
    val addToPlaylist: (List<Song>) -> Unit,
    val openPlayer: () -> Unit,
) {
    fun album(id: Long) = nav.navigate("album/$id")
    fun artist(name: String) {
        // A blank name would open "artist/" (no argument), which crashes the navigation.
        if (name.isBlank()) return
        nav.navigate("artist/${Uri.encode(name)}")
    }
    fun genre(name: String) = nav.navigate("genre/${Uri.encode(name)}")
    fun folder(path: String) = nav.navigate("folder/${Uri.encode(path)}")
    fun playlist(id: Long) = nav.navigate("playlist/$id")
    fun saved(id: String) = nav.navigate("saved/${Uri.encode(id)}")
    fun equalizer() = nav.navigate(Routes.EQUALIZER)
    fun back() = nav.popBackStack()
    fun albumOf(song: Song) = album(song.albumId)
    // YouTube pages exist only in the GitHub build; the Play build never offers them, and these do nothing there.
    fun yt(browseId: String) { if (YT) nav.navigate("yt/${Uri.encode(browseId)}") }
    fun ytLogin() { if (YT) nav.navigate(Routes.YT_LOGIN) }
    fun settings() = nav.navigate(Routes.SETTINGS) { launchSingleTop = true }
    fun youtubeTab() {
        if (!YT) return
        nav.navigate(Routes.YOUTUBE) {
            popUpTo(Routes.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    fun searchYouTube() = tab(Routes.SEARCH)
    fun liked() = nav.navigate(Routes.LIKED)
    fun downloads() { if (YT) nav.navigate(Routes.DOWNLOADS) }
    /** Internet radio: favourites, genres, stations near you (both builds). */
    fun radio() = nav.navigate(Routes.RADIO) { launchSingleTop = true }
    /** Podcasts: your shows, new episodes, Apple's charts and search (both builds). */
    fun podcasts() = nav.navigate(Routes.PODCASTS) { launchSingleTop = true }
    /** One show's page; [known] lets it draw the title and cover while the feed loads. */
    fun podcast(feedUrl: String, known: com.sonora.player.data.Podcast? = null) {
        known?.let { vm.c.podcasts.remember(it) }
        nav.navigate("podcast/${Uri.encode(feedUrl)}")
    }
    fun replay() = nav.navigate(Routes.REPLAY)
    fun connections() = nav.navigate(Routes.CONNECTIONS)
    fun editAlbumTags(id: Long) = nav.navigate("tags/album/$id") { launchSingleTop = true }
    /** Leaves the tag editor. New names can file the songs under another album; its old page would be empty. */
    fun tagsSaved(oldAlbum: Long, newAlbum: Long) {
        nav.popBackStack()
        val here = nav.currentBackStackEntry
        if (oldAlbum != newAlbum && here?.destination?.route == "album/{id}" && vm.albums.value.none { it.id == oldAlbum }) {
            nav.popBackStack()
            album(newAlbum)
        }
    }
    fun importPlaylist() = nav.navigate(Routes.IMPORT) { launchSingleTop = true }
    fun alarm() = nav.navigate(Routes.ALARM) { launchSingleTop = true }
    fun duplicates() = nav.navigate(Routes.DUPLICATES) { launchSingleTop = true }
    fun homeLayout() = nav.navigate(Routes.HOME_LAYOUT) { launchSingleTop = true }
    fun hearing() = nav.navigate(Routes.HEARING) { launchSingleTop = true }
    fun identify() = nav.navigate(Routes.IDENTIFY) { launchSingleTop = true }
    fun together(code: String? = null) = nav.navigate("together" + if (code != null) "?code=$code" else "") { launchSingleTop = true }
    fun sharedLists() = nav.navigate(Routes.SHARED_LISTS) { launchSingleTop = true }
    fun sharedList(code: String) = nav.navigate("shared_list/$code") { launchSingleTop = true }
    fun profile() = nav.navigate(Routes.PROFILE) { launchSingleTop = true }
    fun drive() = nav.navigate(Routes.DRIVE)
    /** A mode's own screen; single-top so picking it twice doesn't stack two. */
    fun modeStage(m: com.sonora.player.ui.screens.HomeMode) = nav.navigate("mode/${m.name}") { launchSingleTop = true }
    /** The DJ decks: mix by hand. */
    fun dj() = nav.navigate(Routes.DJ) { launchSingleTop = true }
    /** The yearly Recap (offered in December); single-top so a double tap doesn't stack two. */
    fun recap() = nav.navigate(Routes.RECAP) { launchSingleTop = true }
    /** The deck of your most played artists, opened on the [start]th. */
    fun yourArtists(start: Int = 0) = nav.navigate("your_artists/$start") { launchSingleTop = true }
    fun libraryTab() = tab(Routes.LIBRARY)

    /**
     * Switches bottom-nav tab. Home always pops straight back to the root (restoring saved state for the start
     * destination could bring back whatever was stacked on it, e.g. Settings).
     */
    fun tab(route: String) {
        // Home, Search and Library are one swipeable strip on the root page: go back to it, then flow across.
        val i = tabs.indexOfFirst { it.route == route }.coerceAtLeast(0)
        if (nav.currentBackStackEntry?.destination?.route != Routes.HOME) {
            if (!nav.popBackStack(Routes.HOME, inclusive = false)) nav.navigate(Routes.HOME)
        }
        tabPage?.invoke(i)
    }

    /** Moves the tab strip to a tab (set by the app shell). */
    internal var tabPage: ((Int) -> Unit)? = null

    /** True while Back belongs to the player (it's up and open); read in composition, so callers follow it. */
    internal var playerBack: () -> Boolean = { false }
}

private data class Tab(val route: String, val label: String, val icon: Int)

private val tabs = listOf(
    Tab(Routes.HOME, "Home", L.drawable.lucide_ic_house),
    Tab(Routes.SEARCH, "Search", L.drawable.lucide_ic_search),
    Tab(Routes.LIBRARY, "Library", L.drawable.lucide_ic_library),
)

@Composable
fun SonoraAppUi(vm: MainViewModel, openPlayerState: MutableState<Boolean>) {
    val nav = rememberNavController()
    // One liquid stretch for every page: flinging any list stretches its rows apart a little, then they settle.
    val pageJelly = com.sonora.player.ui.fluid.rememberJelly()
    // Driving mode takes over the whole screen: no dock, no status-bar gap.
    val currentRoute = nav.currentBackStackEntryAsState().value?.destination?.route
    val heroRoutes = remember { setOf("playlist/{id}", "genre/{name}", "folder/{path}", "yt/{id}", "album/{id}", "artist/{name}") }
    val immersive = currentRoute == Routes.DRIVE || currentRoute == Routes.DJ || currentRoute == Routes.MODE
    // Music playing and you're moving faster than 20 km/h: straight into Driving mode.
    val autoDriveOn = vm.settings.collectAsStateWithLifecycle().value.autoDrive
    val playingNow = vm.player.collectAsStateWithLifecycle().value.isPlaying
    // Home's sky runs up behind the status bar.
    val edgeToEdge = immersive || currentRoute == Routes.HOME || currentRoute == Routes.SEARCH || currentRoute == Routes.LIBRARY || currentRoute == Routes.SETTINGS || currentRoute == Routes.EQUALIZER || currentRoute == Routes.CONNECTIONS || currentRoute == Routes.IMPORT || currentRoute == Routes.ALARM || currentRoute == Routes.DUPLICATES || currentRoute == Routes.HOME_LAYOUT || currentRoute == Routes.HEARING || currentRoute == Routes.IDENTIFY || currentRoute == Routes.TOGETHER || currentRoute == Routes.SHARED_LISTS || currentRoute == Routes.SHARED_LIST || currentRoute == Routes.PROFILE || currentRoute == Routes.TAGS || currentRoute == Routes.LIKED || currentRoute == Routes.DOWNLOADS || currentRoute == Routes.REPLAY || currentRoute == Routes.RECAP || currentRoute == Routes.YOUR_ARTISTS || currentRoute in heroRoutes
    val player by vm.player.collectAsStateWithLifecycle()
    val hasPermission by vm.hasPermission.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    var showPlayer by openPlayerState
    var playlistTarget by remember { mutableStateOf<List<Song>?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val sheet = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(showPlayer, player.hasMedia) {
        sheet.animateTo(if (showPlayer && player.hasMedia) 1f else 0f, sheetSpring)
    }
    // Once the sheet has gone (dragged all the way down, or closed because the music ran out), the player counts
    // as closed, so the next tap on the mini player opens it again instead of finding it "already open".
    LaunchedEffect(Unit) {
        // drop(1): the first value is just "closed at start", which must not cancel an open request still waiting
        // for the music to load (opened from the notification on a cold start).
        androidx.compose.runtime.snapshotFlow { sheet.value > 0.001f }
            .drop(1)
            // (Unless it's already heading back up: a tap that just reopened it wins.)
            .collect { visible -> if (!visible && sheet.targetValue == 0f) showPlayer = false }
    }
    // Only flips when the sheet appears/disappears, so the shell doesn't recompose every animation frame.
    val sheetVisible by remember { androidx.compose.runtime.derivedStateOf { sheet.value > 0.001f } }
    // Fully open, the player hides everything underneath: skip drawing it and pause its animations.
    val covering = remember { androidx.compose.runtime.derivedStateOf { sheet.value >= 0.999f } }
    val showing = remember { androidx.compose.runtime.derivedStateOf { sheet.value > 0.001f } }
    // Counts reconnections, so artwork that failed while offline loads again once you're back online.
    val networkEpoch = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        var was = vm.online.value
        vm.online.collect { now -> if (now && !was) networkEpoch.intValue++; was = now }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.onPermissionsResult()
    }
    val requestPermissions = {
        val perms = buildList {
            add(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) requestPermissions() else vm.refreshLibrary()
    }

    com.sonora.player.ui.share.ShareCardHost()
    com.sonora.player.ui.player.LyricsTimingHost(vm)
    // Built once, so toggling a favourite doesn't hand every screen new actions (and recompose them all).
    // isFavorite reads the latest set; rows also read LocalFavorites, so their hearts still update.
    val songActions = remember(nav) {
        SongActions(
            onPlayNext = vm::playNext,
            onAddToQueue = vm::addToQueue,
            onAddToPlaylist = { playlistTarget = listOf(it) },
            onToggleFavorite = { vm.toggleFavorite(it.id) },
            isFavorite = { it.id in vm.favorites.value },
            onGoToAlbum = { nav.navigate("album/${it.albumId}") },
            onEditTags = { nav.navigate("tags/song/${it.id}") { launchSingleTop = true } },
            onGoToArtist = { if (it.primaryArtist.isNotBlank()) nav.navigate("artist/${Uri.encode(it.primaryArtist)}") },
        )
    }
    val actions = remember(nav, songActions) {
        UiActions(vm, nav, songActions, addToPlaylist = { playlistTarget = it }, openPlayer = { showPlayer = true })
    }
    // Home / Search / Library: one strip you can swipe across; the tab bar moves it with a soft spring.
    val tabPager = androidx.compose.foundation.pager.rememberPagerState { tabs.size }
    actions.tabPage = { i ->
        scope.launch {
            tabPager.animateScrollToPage(i, animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 300f))
        }
    }
    // Same condition as the player's own Back handler below.
    val playerHasBack = remember { androidx.compose.runtime.derivedStateOf { showPlayer && sheet.value > 0.001f } }
    actions.playerBack = { playerHasBack.value }
    com.sonora.player.ui.drive.AutoDriveWatcher(active = autoDriveOn && playingNow, inDrive = immersive) {
        showPlayer = false
        actions.drive()
    }
    // Opening the app while the alarm rings: its screen, in case notifications are off.
    val ringing by com.sonora.player.alarm.Ringing.state.collectAsStateWithLifecycle()
    val alarmContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(ringing != null) { if (ringing != null) com.sonora.player.alarm.AlarmActivity.open(alarmContext) }
    val deepLink by DeepLink.target.collectAsStateWithLifecycle()
    val appContext = androidx.compose.ui.platform.LocalContext.current
    // Recent searches are read in the background now, so the Search tab doesn't read them on the main thread.
    LaunchedEffect(Unit) { com.sonora.player.ui.screens.preloadSearchHistory(appContext) }
    LaunchedEffect(deepLink, player.hasMedia, currentRoute == null) {
        val target = deepLink ?: return@LaunchedEffect
        // Pages need the navigation graph, which isn't set until the NavHost is first laid out (and not at all
        // before music access is allowed): navigating sooner throws. Wait for it; this runs again once it's there.
        if (currentRoute == null && target in setOf("album", "foryou", "search", "liked", "import", "alarm", "hearing")) return@LaunchedEffect
        if (currentRoute == null && target.contains(':')) return@LaunchedEffect
        // "room:CODE" and "list:CODE", from a link.
        if (com.sonora.player.data.Cloud.together) {
            if (target.startsWith("room:")) { showPlayer = false; actions.together(target.substringAfter(':')) }
            if (target.startsWith("list:")) { showPlayer = false; actions.sharedList(target.substringAfter(':')) }
        }
        when (target) {
            // The player handles these itself once it's open. On a cold start the music is still being restored
            // (nothing loaded yet): give it a moment (this runs again, and returns above, once it's there) before
            // dropping the link, or the Lyrics / Queue shortcut would open the player on the cover.
            "lyrics", "queue" -> if (player.hasMedia) return@LaunchedEffect else delay(5000)
            "album" -> {
                showPlayer = false
                val local = vm.song(player.songId)
                if (local != null) actions.album(local.albumId)
                else player.youtubeId?.let { vm.yt.song(it) }?.album?.browseId?.let { actions.yt(it) }
            }
            "foryou" -> { showPlayer = false; actions.tab(Routes.HOME) }
            "search" -> { showPlayer = false; actions.tab(Routes.SEARCH) }
            "liked" -> { showPlayer = false; actions.liked() }
            // Already there: opening it again would close the old page, which clears the result it is showing.
            "import" -> { showPlayer = false; if (currentRoute != Routes.IMPORT) actions.importPlaylist() }
            "alarm" -> { showPlayer = false; actions.alarm() }
            "hearing" -> { showPlayer = false; actions.hearing() }
            "aod" -> com.sonora.player.ui.aod.AlwaysOnActivity.open(appContext)
            "shuffle" -> { vm.shuffleAll(); showPlayer = true }
        }
        DeepLink.target.value = null
    }

    androidx.compose.runtime.CompositionLocalProvider(
        com.sonora.player.ui.components.LocalIsPlaying provides player.isPlaying,
        com.sonora.player.ui.components.LocalNowPlayingId provides player.mediaId,
        com.sonora.player.ui.components.LocalFavorites provides favorites,
        com.sonora.player.ui.components.LocalPlayerCovering provides covering,
        com.sonora.player.ui.components.LocalPlayerShowing provides showing,
        com.sonora.player.ui.components.LocalNetworkEpoch provides networkEpoch,
    ) {
    // Sideways, the app goes full-screen (status bar hidden, swipe down to peek), like video and music apps;
    // otherwise the clock and icons would sit on mismatched side margins.
    val landscapeNow = wideLandscape()
    val rootView = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(landscapeNow) {
        (rootView.context as? android.app.Activity)?.window?.let { w ->
            val c = androidx.core.view.WindowCompat.getInsetsController(w, rootView)
            if (landscapeNow) {
                c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            } else {
                c.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            }
        }
    }
    // The player is always dark: while it covers the top of the screen the system-bar icons go light, and whatever
    // the page had set (Home's sky, the theme's own) comes back when it slides away.
    val playerUnderBars by remember { androidx.compose.runtime.derivedStateOf { sheet.value > 0.9f } }
    val savedBarIcons = remember { arrayOfNulls<Boolean>(2) }
    LaunchedEffect(playerUnderBars) {
        val w = (rootView.context as? android.app.Activity)?.window ?: return@LaunchedEffect
        val c = androidx.core.view.WindowCompat.getInsetsController(w, rootView)
        if (playerUnderBars) {
            if (savedBarIcons[0] == null) {
                savedBarIcons[0] = c.isAppearanceLightStatusBars
                savedBarIcons[1] = c.isAppearanceLightNavigationBars
            }
            c.isAppearanceLightStatusBars = false
            c.isAppearanceLightNavigationBars = false
        } else {
            savedBarIcons[0]?.let { c.isAppearanceLightStatusBars = it }
            savedBarIcons[1]?.let { c.isAppearanceLightNavigationBars = it }
            savedBarIcons[0] = null
            savedBarIcons[1] = null
        }
    }
    val haze = remember { dev.chrisbanes.haze.HazeState() }
    val bg = MaterialTheme.colorScheme.background
    val glass = remember(bg) {
        dev.chrisbanes.haze.blur.HazeBlurStyle {
            backgroundColor(bg)
            // Clear glass: a light tint, so the page behind shows through (blurred) instead of a frosted slab.
            colorEffects(listOf(dev.chrisbanes.haze.blur.HazeColorEffect.tint(bg.copy(alpha = 0.40f))))
            blurRadius(22.dp)
            noiseFactor(0.05f)
        }
    }
    // Scrolling down melts the mini player into the tab bar (one compact row); scrolling up brings the full dock back.
    val dockCollapsed = remember { mutableStateOf(false) }
    val collapseOnScroll = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (available.y < -14f) dockCollapsed.value = true
                else if (available.y > 14f) dockCollapsed.value = false
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    val routeNow by nav.currentBackStackEntryAsState()
    // Watched in an effect rather than read here, so a swipe between tabs doesn't recompose the whole shell mid-swipe.
    LaunchedEffect(routeNow?.destination?.route) {
        androidx.compose.runtime.snapshotFlow { tabPager.currentPage }.collect { dockCollapsed.value = false }
    }
    // Dragging the mini player grows it into the player under your finger; letting go finishes the move whichever
    // way it was heading (a flick up opens it even from a short drag).
    val screenHpx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toFloat().coerceAtLeast(1f)
    val sheetDrag = remember(screenHpx) {
        com.sonora.player.ui.fluid.SheetDrag(
            drag = { dy -> if (player.hasMedia) scope.launch { sheet.snapTo((sheet.value - dy / screenHpx).coerceIn(0f, 1f)) } },
            end = { v ->
                val open = sheet.value > 0.25f || v < -1000f
                showPlayer = open && vm.player.value.hasMedia
                scope.launch { sheet.animateTo(if (showPlayer) 1f else 0f, sheetSpring) }
            },
        )
    }
    // Tablets and open foldables: tabs in a rail down the side, the mini player floating over the page.
    val rail = LocalWindowLayout.current.useRail && !immersive && currentRoute != Routes.RECAP
    // Notes where each touch lands, so pages can pour out of the spot you tapped.
    // Test tags double as resource ids, so the startup benchmark (tools/baselineprofile) can find the mini player.
    Box(Modifier.fillMaxSize().background(bg).then(Modifier.trackTouchOrigin()).semantics { testTagsAsResourceId = true }) {
        Scaffold(
            // While the player slides over the app, only the strip still showing above it is painted (plus the
            // player's rounded corners): the GPU skips everything the player already covers.
            modifier = Modifier
                .graphicsLayer { alpha = if (covering.value) 0f else 1f },
            containerColor = bg,
            bottomBar = {
                // One floating glass dock (now playing + tabs); content scrolls underneath and shows through blurred.
                // (The yearly Recap is full-screen stories too: no dock over it.)
                if (!immersive && currentRoute != Routes.RECAP) androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.fluid.LocalSheetDrag provides sheetDrag, com.sonora.player.ui.fluid.LocalTabPager provides tabPager) {
                    if (rail) {
                        // Just the mini player, floating over the middle of the page (the tabs are in the rail).
                        if (player.hasMedia) Box(Modifier.fillMaxWidth().padding(start = RailWidth), contentAlignment = Alignment.Center) {
                            Box(Modifier.widthIn(max = 620.dp)) {
                                Dock(nav, actions, player, vm.c.playerConnection, haze, glass, miniAlpha = { 1f - sheet.value }, showTabs = false) { showPlayer = true }
                            }
                        }
                    } else Dock(
                        nav, actions, player, vm.c.playerConnection, haze, glass, miniAlpha = { 1f - sheet.value },
                        collapsed = dockCollapsed.value && player.hasMedia, onExpand = { dockCollapsed.value = false },
                    ) { showPlayer = true }
                }
            },
        ) { padding ->
            androidx.compose.runtime.CompositionLocalProvider(
                com.sonora.player.ui.components.LocalBottomBarPadding provides padding.calculateBottomPadding(),
            ) {
                // Only the top inset is applied: screens add the bar height to their own bottom padding.
                Box(
                    Modifier.fillMaxSize().hazeSource(haze)
                        .padding(top = if (edgeToEdge) 0.dp else padding.calculateTopPadding(), start = if (rail) RailWidth else 0.dp),
                ) {
                    if (!hasPermission) {
                        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()), contentAlignment = Alignment.Center) {
                            EmptyState(
                                L.drawable.lucide_ic_folder_open, "Allow access to your music",
                                "Radioly plays the songs stored on this phone. Nothing leaves your device.",
                            ) { com.sonora.player.ui.components.AppButton(onClick = requestPermissions) { Text("Allow access") } }
                        }
                    } else {
                        if (wideLandscape()) {
                            // Landscape: pages use the full width, edge to edge (a centred column, or padding for the
                            // camera hole on one side, left bare strips that cut off the sky, shelves and lists).
                            // Grids add columns instead of stretching (see isLandscapeWide).
                            Box(Modifier.fillMaxSize()) {
                                androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.fluid.LocalJelly provides pageJelly, com.sonora.player.ui.fluid.LocalTabPager provides tabPager) { AppNavHost(nav, actions, Modifier.fillMaxSize().nestedScroll(pageJelly.connection)) }
                            }
                        } else {
                            androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.fluid.LocalJelly provides pageJelly, com.sonora.player.ui.fluid.LocalTabPager provides tabPager) { AppNavHost(nav, actions, Modifier.fillMaxSize().nestedScroll(collapseOnScroll).nestedScroll(pageJelly.connection)) }
                        }
                    }
                }
            }
        }

        if (rail && hasPermission) androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.fluid.LocalTabPager provides tabPager) {
            NavRail(nav, actions, haze, glass, Modifier.graphicsLayer { alpha = if (covering.value) 0f else 1f })
        }

        // Player sheet: one continuous animation driven by `sheet` (0 = closed, 1 = open), so dragging and
        // releasing just carries on from wherever your finger left it.
        // The player is built ahead (a moment after there's music), asleep and not placed on screen, so the first
        // drag up from the mini player has nothing to build and starts moving on the very first frame.
        var playerWarm by remember { mutableStateOf(false) }
        LaunchedEffect(player.hasMedia) { if (player.hasMedia && !playerWarm) { delay(1200); playerWarm = true } }
        if (sheetVisible || (playerWarm && player.hasMedia)) {
            // Added when the player appears (not when it's built ahead, asleep), so it's the newest Back handler and
            // wins over the page underneath (Search clearing its query, the tab strip going Home, going back a page);
            // glass sheets inside the player still come first.
            if (sheetVisible) BackHandler(enabled = showPlayer) { showPlayer = false }
            androidx.compose.foundation.layout.BoxWithConstraints(
                Modifier.fillMaxSize().layout { m, c ->
                    val p = m.measure(c)
                    // Hidden: measured (so it's ready) but not placed, so it's neither drawn nor touchable.
                    layout(p.width, p.height) { if (sheetVisible) p.place(0, 0) }
                }
                    // ...nor reachable by TalkBack while it's asleep off screen.
                    .then(if (sheetVisible) Modifier else Modifier.clearAndSetSemantics { }),
            ) {
              androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.player.LocalPlayerAwake provides sheetVisible) {
                val h = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                NowPlayingScreen(
                    vm, actions,
                    onCollapse = { showPlayer = false },
                    onDrag = { dy -> scope.launch { sheet.snapTo((sheet.value - dy / h).coerceIn(0f, 1f)) } },
                    onDragEnd = { velocity ->
                        // Sets both the open state and the motion: a drag can start while the sheet is still on its
                        // way out (or in), so the two must never be left disagreeing.
                        val close = sheet.value < 0.82f || velocity > 1800f
                        showPlayer = !close
                        scope.launch { sheet.animateTo(if (close) 0f else 1f, sheetSpring) }
                    },
                    // Morph: the player is the dock's glass grown to fill the screen. Clipped to the growing glass,
                    // its top riding the glass's top edge, fading up from clear so the dock seems to swell into it.
                    coverAlpha = { ((sheet.value - 0.88f) / 0.1f).coerceIn(0f, 1f) },
                    modifier = Modifier.graphicsLayer {
                        val p = sheet.value.coerceIn(0f, 1f)
                        if (p >= 0.999f) { clip = false; translationY = 0f; alpha = 1f; return@graphicsLayer }
                        val r = com.sonora.player.ui.fluid.morphRect(p, size)
                        translationY = r.top
                        shape = com.sonora.player.ui.fluid.InsetRoundShape(
                            androidx.compose.ui.geometry.Rect(r.left, 0f, r.right, r.height),
                            androidx.compose.ui.util.lerp(com.sonora.player.ui.fluid.MorphGeom.dockRadius, 0f, com.sonora.player.ui.fluid.morphEase(p)),
                        )
                        clip = true
                        alpha = (p / 0.3f).coerceIn(0f, 1f)
                    },
                )
                // The cover flies from the mini player up into place (and back down when closing). Portrait only:
                // sideways the player has no full-width cover at the top (its cover sits beside the stage), and a
                // cover flown to the full width would sweep across the whole screen while the player opens.
                val coverW = constraints.maxWidth.toFloat()
                val playerLandscape = LocalWindowLayout.current.sideBySide
                if (!playerLandscape) com.sonora.player.ui.fluid.FlyingCover(player.artUri, { sheet.value }) {
                    androidx.compose.ui.geometry.Rect(0f, 0f, coverW, coverW / 0.92f)
                }
              }
            }
        }
    }
    }


    playlistTarget?.let { target ->
        AddToPlaylistDialog(
            playlists = playlists,
            onDismiss = { playlistTarget = null },
            onPick = { id -> vm.addToPlaylist(id, target.map { it.id }); playlistTarget = null },
            onCreate = { name -> vm.createPlaylist(name, target.map { it.id }); playlistTarget = null },
        )
    }
}

@Composable
private fun AppNavHost(nav: NavHostController, actions: UiActions, modifier: Modifier) {
    val vm = actions.vm
    // Tabs swap with a quick cross-fade; pages pushed on top slide in from the right and back out (iOS-style).
    val tabRoutes = setOf(Routes.HOME, Routes.SEARCH, Routes.LIBRARY)
    fun androidx.compose.animation.AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.betweenTabs() =
        initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes
    val backEase = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.2f, 1f)
    // Shared-element stage: covers fly from the card you tapped into the page it opens.
    @OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
    androidx.compose.animation.SharedTransitionLayout(modifier) {
    androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.fluid.LocalSharedScope provides this) {
    NavHost(
        nav, startDestination = Routes.HOME, modifier = Modifier.fillMaxSize(),
        enterTransition = {
            if (betweenTabs()) androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(160)) +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f), initialScale = 0.97f)
            // A page opened from a tap pours out of that spot (see PourIn); this only keeps the swap going while it
            // spreads, so the page underneath stays put until it's covered.
            else androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(650), initialAlpha = 0.999f)
        },
        exitTransition = {
            if (betweenTabs()) androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(80))
            // The page underneath sinks back a little as the new one pours over it.
            else androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(650, easing = backEase), targetScale = 0.94f)
        },
        // Going back is quick and plain: the page slides off fast, and the one underneath just slides back
        // into place (no slow fade-in).
        popEnterTransition = {
            if (betweenTabs()) androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(110))
            else androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(220, easing = backEase)) { -it / 5 }
        },
        popExitTransition = {
            if (betweenTabs()) androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(80))
            else androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(220, easing = backEase)) { it }
        },
    ) {
        page(Routes.HOME) { TabsPager(vm, actions) }
        // Search and Library live in the strip on the root page; a direct route there just flows to them.
        page(Routes.LIBRARY) { LaunchedEffect(Unit) { actions.tab(Routes.LIBRARY) } }
        page(Routes.SEARCH) { LaunchedEffect(Unit) { actions.tab(Routes.SEARCH) } }
        page(Routes.SETTINGS) { SettingsScreen(vm, actions) }
        page(Routes.EQUALIZER) { EqualizerScreen(vm, actions) }
        if (YT) {
            page(Routes.YOUTUBE) { YouTubeScreen(vm, actions) }
            page(Routes.YT_LOGIN) { YtLoginScreen(vm, actions) }
            page(Routes.DOWNLOADS) { com.sonora.player.ui.screens.DownloadsScreen(vm, actions) }
            page("yt/{id}") { YtBrowseScreen(vm, it.arguments?.getString("id").orEmpty(), actions) }
        }
        page(Routes.RADIO) { com.sonora.player.ui.radio.RadioScreen(vm, actions) }
        page(Routes.PODCASTS) { com.sonora.player.ui.podcast.PodcastsScreen(vm, actions) }
        page(Routes.PODCAST) { com.sonora.player.ui.podcast.PodcastShowScreen(vm, actions, Uri.decode(it.arguments?.getString("feed").orEmpty())) }
        page(Routes.LIKED) { com.sonora.player.ui.screens.LikedScreen(vm, actions) }
        page(Routes.REPLAY) { com.sonora.player.ui.screens.ReplayScreen(vm, actions) }
        page(Routes.IMPORT) { com.sonora.player.ui.screens.ImportScreen(vm, actions) }
        page(Routes.TAGS) {
            val id = it.arguments?.getString("id")?.toLongOrNull() ?: -1
            val whole = it.arguments?.getString("kind") == "album"
            val ids = remember(id) { if (whole) vm.albums.value.firstOrNull { a -> a.id == id }?.songs?.map { s -> s.id }.orEmpty() else listOf(id) }
            com.sonora.player.ui.screens.TagScreen(vm, actions, ids, whole)
        }
        page(Routes.ALARM) { com.sonora.player.ui.screens.AlarmScreen(vm, actions) }
        page(Routes.DUPLICATES) { com.sonora.player.ui.screens.DuplicatesScreen(vm, actions) }
        page(Routes.HOME_LAYOUT) { com.sonora.player.ui.screens.HomeLayoutScreen(vm, actions) }
        page(Routes.HEARING) { com.sonora.player.ui.screens.HearingScreen(vm, actions) }
        page(Routes.CONNECTIONS) { com.sonora.player.ui.screens.ConnectionsScreen(vm, actions) }
        page(Routes.DRIVE) { com.sonora.player.ui.drive.DriveScreen(vm, actions) }
        page(Routes.DJ) { com.sonora.player.ui.dj.DjScreen(vm, actions) }
        page(Routes.IDENTIFY) { com.sonora.player.ui.screens.IdentifyScreen(vm, actions) }
        page(Routes.TOGETHER, listOf(navArgument("code") { type = NavType.StringType; nullable = true; defaultValue = null })) { com.sonora.player.ui.screens.TogetherScreen(vm, actions, it.arguments?.getString("code")) }
        page(Routes.SHARED_LISTS) { com.sonora.player.ui.screens.SharedListsScreen(vm, actions) }
        page(Routes.SHARED_LIST) { com.sonora.player.ui.screens.SharedListScreen(vm, actions, it.arguments?.getString("code").orEmpty()) }
        page(Routes.PROFILE) { com.sonora.player.ui.screens.ProfileScreen(vm, actions) }
        page(Routes.SAVED) { com.sonora.player.ui.screens.SavedListScreen(vm, actions, Uri.decode(it.arguments?.getString("id").orEmpty())) }
        page(Routes.MODE) {
            val m = com.sonora.player.ui.screens.HomeMode.entries.firstOrNull { e -> e.name == it.arguments?.getString("name") }
            if (m != null) com.sonora.player.ui.screens.ModeStageScreen(vm, actions, m)
        }
        page(Routes.RECAP) { com.sonora.player.ui.recap.RecapScreen(vm, actions) }
        page(Routes.YOUR_ARTISTS, listOf(navArgument("start") { type = NavType.IntType })) {
            com.sonora.player.ui.screens.ArtistDeckScreen(vm, it.arguments?.getInt("start") ?: 0, actions)
        }
        page("album/{id}", listOf(navArgument("id") { type = NavType.LongType })) {
            AlbumScreen(vm, it.arguments?.getLong("id") ?: 0, actions)
        }
        page("artist/{name}") { ArtistScreen(vm, it.arguments?.getString("name").orEmpty(), actions) }
        page("genre/{name}") { entry ->
            val name = entry.arguments?.getString("name").orEmpty()
            val genres by vm.genres.collectAsStateWithLifecycle()
            CollectionScreen(name, "Genre", genres.firstOrNull { it.name == name }?.songs.orEmpty(), actions)
        }
        page("folder/{path}") { entry ->
            val path = entry.arguments?.getString("path").orEmpty()
            val folders by vm.folders.collectAsStateWithLifecycle()
            val folder = folders.firstOrNull { it.path == path }
            CollectionScreen(folder?.name ?: path.substringAfterLast('/'), path, folder?.songs.orEmpty(), actions)
        }
        page("playlist/{id}", listOf(navArgument("id") { type = NavType.LongType })) {
            PlaylistScreen(vm, it.arguments?.getLong("id") ?: 0, actions)
        }
    }
    }
    }
}

// Stiff and critically damped: the player snaps open/closed in about a quarter of a second, no bounce.
// Soft and quick, with the faintest settle: the glass lands rather than stops.
private val sheetSpring = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.86f, stiffness = 420f, visibilityThreshold = 0.002f)

/** Hairline rim that catches light along the top of glass capsules, like iOS. */
@Composable
private fun glassRim() = androidx.compose.ui.graphics.Brush.verticalGradient(
    listOf(
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f),
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
    ),
)

/** A phone held sideways: pages use the full width and a slim dock (tablets and open foldables get the rail). */
@Composable
private fun wideLandscape(): Boolean {
    val c = androidx.compose.ui.platform.LocalConfiguration.current
    val w = LocalWindowLayout.current
    return c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && w.isWide && !w.useRail
}

/**
 * The bottom dock: one frosted-glass panel holding the now-playing row (when something is loaded) above the tabs.
 * A single surface instead of two stacked pills; the hairline between them doubles as the progress line.
 */
@Composable
private fun Dock(
    nav: NavHostController,
    actions: UiActions,
    state: PlayerState,
    connection: PlayerConnection,
    haze: dev.chrisbanes.haze.HazeState,
    glass: dev.chrisbanes.haze.blur.HazeBlurStyle,
    miniAlpha: () -> Float,
    collapsed: Boolean = false,
    onExpand: () -> Unit = {},
    /** False beside the navigation rail: just the mini player. */
    showTabs: Boolean = true,
    onOpen: () -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    if (wideLandscape()) {
        // Landscape: one slim bar (song on the left, tabs on the right) so the page keeps its height.
        Box(Modifier.fillMaxWidth().navigationBarsPadding().displayCutoutPadding().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
            Row(
                (if (state.hasMedia) Modifier.widthIn(max = 760.dp).fillMaxWidth() else Modifier.width(284.dp)).padding(horizontal = 12.dp)
                    // The player grows out of this bar sideways too (else it'd grow from where the portrait dock was).
                    .morphDock(with(androidx.compose.ui.platform.LocalDensity.current) { 26.dp.toPx() })
                    .shadow(12.dp, shape, ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f), spotColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f))
                    .clip(shape)
                    .hazeBlur(dev.chrisbanes.haze.HazeInput.Sources(haze), glass)
                    .border(0.6.dp, glassRim(), shape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.hasMedia) Box(Modifier.weight(1f)) {
                    Box(Modifier.graphicsLayer { alpha = miniAlpha() }) { NowPlayingRow(state, connection, onOpen) }
                }
                Box(Modifier.width(260.dp)) { DockTabs(nav, actions) }
            }
        }
        return
    }
    androidx.compose.animation.AnimatedContent(
        collapsed,
        transitionSpec = {
            (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 40)) +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(280), initialScale = 0.94f)) togetherWith
                (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)) +
                    androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(200), targetScale = 0.96f)) using
                androidx.compose.animation.SizeTransform(clip = false)
        },
        label = "dock",
    ) { compact ->
        if (compact) {
            CollapsedDock(nav, actions, state, connection, haze, glass, miniAlpha, onExpand, onOpen)
        } else Box(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
        ) {
            // Fluid glass: play/pause sits in a bite out of the dock's top corner, and the bite closes in around it
            // while you press, then wobbles back like liquid (and ripples when play turns to pause).
            var pressed by remember { mutableStateOf(false) }
            val tension by com.sonora.player.ui.components.rememberSurfaceTension(pressed, state.isPlaying)
            // Paused, the bite settles in a little closer around the button, like liquid at rest.
            val settle by com.sonora.player.ui.components.rememberSettle(state.isPlaying)
            val bite = (64f - 7f * tension - 2f * settle).dp
            val pulse = com.sonora.player.ui.fluid.LocalPulse.current
            // While the music plays the button floats up out of its bite and sinks back, and the bite follows it,
            // shallower as it rises. Read only while drawing: the dock is redrawn, never recomposed, as it moves.
            val floating = com.sonora.player.ui.components.rememberMusicClock(state.isPlaying && state.hasMedia)
            val lift = { floating.floatDp(if (pulse.enabled) pulse.beat.floatValue else 0f) }
            val fillet = (16f + 6f * tension).dp
            fun dockShapeAt(liftDp: Float) = if (state.hasMedia) com.sonora.player.ui.components.NotchShape(26.dp, fillet, topEnd = bite to (bite - 2.dp - (2f * liftDp).dp))
                else shape
            val rim = glassRim()
            val artColors by com.sonora.player.ui.player.rememberArtPalette(state.artUri, listOf(MaterialTheme.colorScheme.primary))
            // The artwork's most colourful shades, made bright enough to read as light on any glass (dark brown
            // artwork would otherwise only muddy it).
            val glow = remember(artColors) {
                val hsv = FloatArray(3)
                val vivid = artColors.map { c ->
                    android.graphics.Color.colorToHSV(android.graphics.Color.argb(255, (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), hsv)
                    val sat = hsv[1]
                    hsv[1] = hsv[1].coerceAtLeast(0.55f); hsv[2] = hsv[2].coerceAtLeast(0.92f)
                    sat to androidx.compose.ui.graphics.Color(android.graphics.Color.HSVToColor(hsv))
                }.sortedByDescending { it.first }.map { it.second }
                vivid.ifEmpty { listOf(androidx.compose.ui.graphics.Color.White) }
            }
            Column(
                Modifier.fillMaxWidth()
                    .morphDock(with(androidx.compose.ui.platform.LocalDensity.current) { 26.dp.toPx() })
                    .graphicsLayer {
                        this.shape = dockShapeAt(lift()); clip = true
                        shadowElevation = 12.dp.toPx()
                        ambientShadowColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)
                        spotShadowColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)
                    }
                    .hazeBlur(dev.chrisbanes.haze.HazeInput.Sources(haze), glass)
                    // The song's colours pool out of the bite into the glass, over the song and the tabs alike,
                    // swelling with the music and flaring on each beat (like Up next in the player).
                    .drawBehind {
                        if (!state.hasMedia || !pulse.enabled) return@drawBehind
                        val level = pulse.level.floatValue
                        val beat = pulse.beat.floatValue
                        if (level < 0.004f && beat < 0.004f) return@drawBehind
                        val a = glow.getOrElse(0) { androidx.compose.ui.graphics.Color.White }
                        val b = glow.getOrElse(1) { a }
                        val c = androidx.compose.ui.geometry.Offset(size.width - bite.toPx() / 2, bite.toPx() / 2 - lift().dp.toPx())
                        val r1 = size.width * (0.40f + 0.10f * level + 0.06f * beat)
                        drawCircle(
                            androidx.compose.ui.graphics.Brush.radialGradient(listOf(a.copy(alpha = 0.16f + 0.30f * level + 0.20f * beat), androidx.compose.ui.graphics.Color.Transparent), c, r1),
                            r1, c,
                        )
                        // A second colour lower and further in, so the song and the tabs blend rather than band.
                        val c2 = androidx.compose.ui.geometry.Offset(size.width * 0.58f, size.height * 0.88f)
                        val r2 = size.width * (0.36f + 0.08f * level)
                        drawCircle(
                            androidx.compose.ui.graphics.Brush.radialGradient(listOf(b.copy(alpha = 0.10f + 0.20f * level + 0.12f * beat), androidx.compose.ui.graphics.Color.Transparent), c2, r2),
                            r2, c2,
                        )
                    }
                    // The rim, following the bite as it floats (inside the clip, so drawn twice as thick).
                    .drawWithContent {
                        drawContent()
                        drawOutline(dockShapeAt(lift()).createOutline(size, layoutDirection, this), rim, style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
                    }
                    .animateContentSize(androidx.compose.animation.core.spring(stiffness = 500f)),
            ) {
                if (state.hasMedia) {
                    Box(Modifier.graphicsLayer { alpha = miniAlpha() }) { NowPlayingRow(state, connection, onOpen, inBite = true) }
                }
                if (showTabs) DockTabs(nav, actions)
            }
            if (state.hasMedia) {
                val fill = MaterialTheme.colorScheme.onSurface
                val progress by rememberSongProgress(state, connection)
                val ring by rememberArtAccent(state.artUri)
                val ringTrack = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                Box(
                    Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 6.dp).size(52.dp)
                        .graphicsLayer { alpha = miniAlpha(); translationY = -lift().dp.toPx() }
                        // The moat around the button is the song's progress, in the artwork's colour.
                        .moatRing(
                            progress = { progress }, color = { ring }, track = ringTrack,
                            radius = { (26.dp + (bite - 59.dp) / 2).toPx() },
                            pulse = com.sonora.player.ui.fluid.LocalPulse.current,
                        )
                        // The button breathes with the music, inside its moat.
                        .then(Modifier.breathe(com.sonora.player.ui.fluid.LocalPulse.current, amount = 0.05f, kick = 0.04f))
                        .shadow(8.dp, CircleShape, ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f), spotColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f))
                        .onPressChange { pressed = it }
                        .bounceClick("Play or pause", shape = CircleShape) { connection.togglePlay() }
                        .background(fill, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.animation.Crossfade(state.isPlaying, label = "miniPlay") { playing ->
                        LIcon(if (playing) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, if (playing) "Pause" else "Play", tint = MaterialTheme.colorScheme.surface, size = 22.dp)
                    }
                }
            }
        }
    }
}

/**
 * The dock while you scroll down: one row of glass, the tab you're on (tap to bring the full tab bar back), the
 * mini player in the middle, and Search (or Home) on the right.
 */
@Composable
private fun CollapsedDock(
    nav: NavHostController,
    actions: UiActions,
    state: PlayerState,
    connection: PlayerConnection,
    haze: dev.chrisbanes.haze.HazeState,
    glass: dev.chrisbanes.haze.blur.HazeBlurStyle,
    miniAlpha: () -> Float,
    onExpand: () -> Unit,
    onOpen: () -> Unit,
) {
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    val stripPager = com.sonora.player.ui.fluid.LocalTabPager.current
    val here = (if (current == Routes.HOME && stripPager != null) tabs.getOrNull(stripPager.targetPage) else null)
        ?: tabs.firstOrNull { it.route == current } ?: tabs[0]
    val other = if (here.route == Routes.SEARCH) tabs[0] else tabs.first { it.route == Routes.SEARCH }
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 8.dp).height(60.dp)
            .graphicsLayer { alpha = miniAlpha() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        GlassBubble(Modifier.size(60.dp), CircleShape, haze, glass, onExpand) {
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) { LIcon(here.icon, "${here.label}: show all tabs", tint = MaterialTheme.colorScheme.onPrimaryContainer, size = 22.dp) }
        }
        // Fluid glass: play/pause rides in a round cradle scooped out of the pill's end, half in and half out; the
        // cradle closes in around it while pressed and wobbles back (and ripples when play turns to pause).
        var pressed by remember { mutableStateOf(false) }
        val tension by com.sonora.player.ui.components.rememberSurfaceTension(pressed, state.isPlaying)
        // Paused, the cradle settles in a little closer around the button, like liquid at rest.
        val settle by com.sonora.player.ui.components.rememberSettle(state.isPlaying)
        val cradleR = (36f - 5f * tension - 3f * settle).dp
        val cradle = com.sonora.player.ui.components.CradleShape(cradleR, (16f + 4f * tension).dp)
        val progress by rememberSongProgress(state, connection)
        val ring by rememberArtAccent(state.artUri)
        val ringTrack = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
        Box(Modifier.weight(1f).height(60.dp)) {
        GlassBubble(
            Modifier.fillMaxSize().padding(end = 26.dp).morphDock(with(androidx.compose.ui.platform.LocalDensity.current) { 30.dp.toPx() }),
            cradle, haze, glass, onOpen,
        ) {
            Row(Modifier.fillMaxSize().padding(start = 9.dp, end = 38.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(state.artUri, Modifier.size(42.dp).morphArt(), CircleShape)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    )
                    Text(
                        state.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        // From the bar's own ink: the theme's grey vanishes on the glass over a dark album page.
                        style = MaterialTheme.typography.bodySmall, color = androidx.compose.material3.LocalContentColor.current.copy(alpha = 0.72f),
                    )
                }
                Box(Modifier.size(44.dp).bounceClick("Next") { connection.next() }, contentAlignment = Alignment.Center) { LIcon(L.drawable.lucide_ic_skip_forward, "Next", size = 20.dp) }
            }
        }
            val fill = MaterialTheme.colorScheme.onSurface
            Box(
                Modifier.align(Alignment.CenterEnd).size(52.dp)
                    // The cradle's moat is the song's progress, in the artwork's colour; it sits halfway between the
                    // button and the glass, so it's squeezed in when the cradle closes around the button.
                    .moatRing(
                        progress = { progress }, color = { ring }, track = ringTrack,
                        radius = { ((26.dp + cradleR.coerceAtLeast(31.dp)) / 2).toPx() },
                        pulse = com.sonora.player.ui.fluid.LocalPulse.current,
                    )
                    .then(Modifier.breathe(com.sonora.player.ui.fluid.LocalPulse.current, amount = 0.05f, kick = 0.04f))
                    .shadow(8.dp, CircleShape, ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f), spotColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f))
                    .onPressChange { pressed = it }
                    .bounceClick("Play or pause", shape = CircleShape) { connection.togglePlay() }
                    .background(fill, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.animation.Crossfade(state.isPlaying, label = "miniPlayCompact") { playing ->
                    LIcon(if (playing) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, if (playing) "Pause" else "Play", tint = MaterialTheme.colorScheme.surface, size = 22.dp)
                }
            }
        }
        GlassBubble(Modifier.size(60.dp), CircleShape, haze, glass, { actions.tab(other.route) }) {
            LIcon(other.icon, other.label, size = 22.dp)
        }
    }
}

/** One piece of the collapsed dock: the same clear glass and rim as the full dock. */
@Composable
private fun GlassBubble(
    modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape,
    haze: dev.chrisbanes.haze.HazeState,
    glass: dev.chrisbanes.haze.blur.HazeBlurStyle,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .shadow(10.dp, shape, ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f), spotColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f))
            .clip(shape)
            .hazeBlur(dev.chrisbanes.haze.HazeInput.Sources(haze), glass)
            .border(0.6.dp, glassRim(), shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Width the navigation rail takes from the page (its glass plus the gap around it). */
private val RailWidth = 96.dp

/**
 * Tablets and open foldables: Home, Search and Library down the left in a glass rail, with Radio and Settings at the
 * bottom. The highlight is a drop that slides between tabs, and follows your finger while you swipe the pages.
 */
@Composable
private fun NavRail(
    nav: NavHostController,
    actions: UiActions,
    haze: dev.chrisbanes.haze.HazeState,
    glass: dev.chrisbanes.haze.blur.HazeBlurStyle,
    modifier: Modifier = Modifier,
) {
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    val pager = com.sonora.player.ui.fluid.LocalTabPager.current
    val lastTab = remember { intArrayOf(0) }
    val idx = if (current == Routes.HOME && pager != null) pager.targetPage else tabs.indexOfFirst { it.route == current }
    val onTab = idx >= 0 || current !in setOf(Routes.RADIO, Routes.PODCASTS, Routes.SETTINGS)
    val sel = if (idx >= 0) idx else lastTab[0]
    androidx.compose.runtime.SideEffect { lastTab[0] = sel }
    val settled by androidx.compose.animation.core.animateFloatAsState(
        sel.toFloat(), androidx.compose.animation.core.spring(dampingRatio = 0.72f, stiffness = 380f), label = "railDrop",
    )
    val shape = RoundedCornerShape(30.dp)
    val itemH = 68.dp
    val tint = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    Column(
        modifier.fillMaxHeight().width(RailWidth)
            .statusBarsPadding().navigationBarsPadding().displayCutoutPadding()
            .padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)
            .shadow(12.dp, shape, ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f), spotColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f))
            .clip(shape)
            .hazeBlur(dev.chrisbanes.haze.HazeInput.Sources(haze), glass)
            .border(0.6.dp, glassRim(), shape)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().height(itemH * tabs.size)) {
            // The drop: rides the pager while you swipe between the tabs, springs to a tab you tap.
            if (onTab) Box(
                Modifier.align(Alignment.TopCenter)
                    .offset {
                        val pos = if (current == Routes.HOME && pager != null) pager.currentPage + pager.currentPageOffsetFraction else settled
                        androidx.compose.ui.unit.IntOffset(0, (pos * itemH.toPx()).toInt() + 4.dp.roundToPx())
                    }
                    .size(56.dp, 34.dp)
                    .background(accent.copy(alpha = 0.22f), RoundedCornerShape(50)),
            )
            Column {
                tabs.forEachIndexed { i, t -> RailItem(t.icon, t.label, onTab && i == sel, tint, itemH) { actions.tab(t.route) } }
            }
        }
        Spacer(Modifier.weight(1f))
        RailItem(L.drawable.lucide_ic_radio, "Radio", current == Routes.RADIO, tint, itemH, highlight = accent) { actions.radio() }
        RailItem(L.drawable.lucide_ic_podcast, "Podcasts", current == Routes.PODCASTS, tint, itemH, highlight = accent) { actions.podcasts() }
        RailItem(L.drawable.lucide_ic_settings, "Settings", current == Routes.SETTINGS, tint, itemH, highlight = accent) { actions.settings() }
    }
}

@Composable
private fun RailItem(
    icon: Int,
    label: String,
    selected: Boolean,
    tint: androidx.compose.ui.graphics.Color,
    height: androidx.compose.ui.unit.Dp,
    highlight: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit,
) {
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (selected) 1f else 0.62f, label = "railItem")
    Column(
        Modifier.fillMaxWidth().height(height).bounceClick(label, shape = RoundedCornerShape(18.dp), onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.padding(top = 4.dp).size(56.dp, 34.dp)
                .then(if (selected && highlight != null) Modifier.background(highlight.copy(alpha = 0.22f), RoundedCornerShape(50)) else Modifier),
            contentAlignment = Alignment.Center,
        ) { LIcon(icon, null, tint = tint.copy(alpha = alpha), size = 22.dp) }
        Text(
            label, style = MaterialTheme.typography.labelMedium, color = tint.copy(alpha = alpha), maxLines = 1,
            fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
        )
    }
}

@Composable
private fun DockTabs(nav: NavHostController, actions: UiActions) {
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    // Off a tab (e.g. an album page), the last tab you were on stays selected. Remembered after composing,
    // never written during it.
    val lastTab = remember { intArrayOf(0) }
    val pager = com.sonora.player.ui.fluid.LocalTabPager.current
    val idx = if (current == Routes.HOME && pager != null) pager.targetPage else tabs.indexOfFirst { it.route == current }
    val sel = if (idx >= 0) idx else lastTab[0]
    androidx.compose.runtime.SideEffect { lastTab[0] = sel }
    // Waterline: the selected tab sits in a drop of water that flows to the tab you pick.
    val waterTabs = remember {
        tabs.mapIndexed { i, t ->
            com.sonora.player.ui.components.WaterTab(
                t.icon, t.label,
                when (i) { 0 -> com.sonora.player.ui.components.TabFx.HOP; 1 -> com.sonora.player.ui.components.TabFx.SPIN; else -> com.sonora.player.ui.components.TabFx.WAVE },
            )
        }
    }
    val dark = with(MaterialTheme.colorScheme.background) { (0.299f * red + 0.587f * green + 0.114f * blue) < 0.5f }
    com.sonora.player.ui.components.WaterlineTabs(
        waterTabs, sel, onSelect = { actions.tab(tabs[it].route) }, dark = dark,
        modifier = Modifier.fillMaxWidth().height(58.dp),
        // While you swipe between tabs, the drop flows along under your finger.
        follow = pager?.let { p -> { if (current == Routes.HOME) p.currentPage + p.currentPageOffsetFraction else Float.NaN } },
    )
}

/**
 * How far through the song you are (0..1). Polled often enough to look continuous, with no animation left running;
 * under the full player nothing in the dock can be seen, so it stops polling until the player is pulled down again.
 */
@Composable
private fun rememberSongProgress(state: PlayerState, connection: PlayerConnection): androidx.compose.runtime.State<Float> {
    val covered = com.sonora.player.ui.components.LocalPlayerCovering.current.value
    // Nor in the background (music playing with the app closed): nothing is drawn, so it rests until you're back.
    val onScreen = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
        .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    return produceState(0f, state.mediaId, state.isPlaying, state.durationMs, covered, onScreen) {
        while (true) {
            value = if (state.durationMs > 0) (connection.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
            if (!state.isPlaying || covered || !onScreen) break
            delay(250)
        }
    }
}

/** The artwork's first colourful shade (or Radioly's accent): the progress line and the ring in the dock's moat. */
@Composable
private fun rememberArtAccent(uri: android.net.Uri?): androidx.compose.runtime.State<androidx.compose.ui.graphics.Color> {
    val accent = MaterialTheme.colorScheme.primary
    val palette by com.sonora.player.ui.player.rememberArtPalette(uri, listOf(accent))
    val target = remember(palette, accent) {
        val hsv = FloatArray(3)
        palette.firstOrNull { c ->
            android.graphics.Color.colorToHSV(android.graphics.Color.argb((c.alpha * 255).toInt(), (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), hsv)
            hsv[1] > 0.22f && hsv[2] > 0.18f
        } ?: accent
    }
    return androidx.compose.animation.animateColorAsState(target, label = "artAccent")
}

@Composable
private fun NowPlayingRow(state: PlayerState, connection: PlayerConnection, onOpen: () -> Unit, inBite: Boolean = false) {
    val sheetDrag = com.sonora.player.ui.fluid.LocalSheetDrag.current
    // Polled often enough to look continuous, with no animation left running. Under the full player the
    // line can't be seen, so it stops polling until the player is pulled down again.
    val smooth = rememberSongProgress(state, connection)
    val palette by com.sonora.player.ui.player.rememberArtPalette(state.artUri, listOf(MaterialTheme.colorScheme.primary))
    // Swipe left/right: the song slides with your finger and the next one slides in beside it. Swipe up: the mini
    // player grows into the full player.
    val swipe = com.sonora.player.ui.fluid.rememberTrackSwipe(state, connection)
    Column(
        Modifier.fillMaxWidth()
            .testTag("miniPlayer")
            .clickable(onClickLabel = "Open the player", onClick = onOpen)
            .trackSwipe(swipe)
            .pointerInput(sheetDrag) {
                // Drag it up and the mini player grows into the full player under your finger.
                var dy = 0f
                val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = { dy = 0f; tracker.resetTracking() },
                    onDragEnd = {
                        val v = tracker.calculateVelocity().y
                        if (sheetDrag != null) sheetDrag.end(v) else if (dy < -50f) onOpen()
                    },
                    onDragCancel = { sheetDrag?.end(0f) },
                    onVerticalDrag = { ch, d ->
                        ch.consume(); dy += d
                        tracker.addPosition(ch.uptimeMillis, androidx.compose.ui.geometry.Offset(0f, dy))
                        sheetDrag?.drag(d)
                    },
                )
            },
    ) {
        Box(Modifier.fillMaxWidth().height(60.dp).clipToBounds()) {
        // The neighbour that slides in beside the current song while you swipe.
        val peek = if (swipe.offset.value < 0f) swipe.nextEntry else if (swipe.offset.value > 0f) swipe.prevEntry else null
        if (peek != null) Row(
            Modifier.fillMaxWidth().height(60.dp).padding(start = 10.dp, end = if (inBite) 66.dp else 4.dp)
                .graphicsLayer {
                    val o = swipe.offset.value
                    translationX = if (o < 0f) o + size.width else o - size.width
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(peek.artUri, Modifier.size(42.dp), RoundedCornerShape(8.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(peek.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Text(peek.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(
            Modifier.fillMaxWidth().height(60.dp).padding(start = 10.dp, end = if (inBite) 66.dp else 4.dp)
                .graphicsLayer { translationX = swipe.offset.value },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(state.artUri, Modifier.size(42.dp).then(Modifier.morphArt()), RoundedCornerShape(8.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    state.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                )
                Text(
                    state.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    // From the bar's own ink: the theme's grey vanishes on the glass over a dark album page.
                    style = MaterialTheme.typography.bodySmall, color = androidx.compose.material3.LocalContentColor.current.copy(alpha = 0.72f),
                )
            }
            if (!inBite) Box(Modifier.size(48.dp).bounceClick("Play or pause") { connection.togglePlay() }, contentAlignment = Alignment.Center) {
                LIcon(if (state.isPlaying) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, if (state.isPlaying) "Pause" else "Play", size = 24.dp)
            }
            Box(Modifier.size(48.dp).bounceClick("Next") { connection.next() }, contentAlignment = Alignment.Center) { LIcon(L.drawable.lucide_ic_skip_forward, "Next", size = 22.dp) }
        }
        }
        // Between the song and the tabs: the song's progress, a wave in the artwork's colours that flows with the music.
        // It runs under the title, from the text to the skip button, and stops short of the play button's bite.
        com.sonora.player.ui.components.MiniWaveLine(
            smooth, palette, state.isPlaying,
            Modifier.fillMaxWidth().padding(start = 64.dp, end = if (inBite) 70.dp else 8.dp).height(8.dp),
        )
    }
}

/**
 * Home, Search and Library side by side: swipe anywhere a list doesn't scroll sideways and the pages follow your
 * finger. A page in motion shrinks a touch and rounds its corners, like a card being slid, and settles flat.
 */
@Composable
private fun TabsPager(vm: MainViewModel, actions: UiActions) {
    val pager = com.sonora.player.ui.fluid.LocalTabPager.current ?: run { HomeScreen(vm, actions); return }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Back on Search or Library goes to Home first. Not while the player is up: Back closes the player. (The player's
    // handler is usually newer and wins anyway, but not when the strip is built after it: the activity recreated with
    // the player open, a notification opening it as the app starts.)
    BackHandler(enabled = pager.currentPage != 0 && !actions.playerBack()) { scope.launch { pager.animateScrollToPage(0) } }
    // The neighbouring tabs stay built, so a swipe never waits for a page to be made.
    androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }, beyondViewportPageCount = 1) { page ->
        androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.fluid.LocalTabActive provides (pager.currentPage == page)) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val off = (pager.currentPage - page) + pager.currentPageOffsetFraction
                        val a = kotlin.math.abs(off).coerceIn(0f, 1f)
                        if (a < 0.001f) { clip = false; return@graphicsLayer }
                        val k = (a * 4f).coerceAtMost(1f)
                        scaleX = 1f - 0.07f * a; scaleY = 1f - 0.07f * a
                        shape = RoundedCornerShape(30.dp.toPx() * k)
                        clip = true
                    }
                    .background(MaterialTheme.colorScheme.background),
            ) {
                when (page) {
                    0 -> HomeScreen(vm, actions)
                    1 -> SearchScreen(vm, actions)
                    else -> LibraryScreen(vm, actions)
                }
            }
        }
    }
}

/** A navigation destination drawn on the page colour, so it covers the page underneath while sliding. */
private fun androidx.navigation.NavGraphBuilder.page(
    route: String,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
    content: @Composable (androidx.navigation.NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry ->
    androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.fluid.LocalNavScope provides this) {
        // Pages (not the tabs) pour out of the spot you tapped to open them.
        com.sonora.player.ui.fluid.PourIn(entry.id, enabled = route !in setOf(Routes.HOME, Routes.SEARCH, Routes.LIBRARY)) {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    // Sideways with three-button navigation, the buttons sit at the side: keep the page clear of them.
                    // Not the camera: it's a small hole mid-edge, and keeping the whole edge clear for it leaves a blank
                    // strip down the page, cutting off the headers and rows.
                    .windowInsetsPadding(
                        androidx.compose.foundation.layout.WindowInsets.navigationBars
                            .only(androidx.compose.foundation.layout.WindowInsetsSides.Horizontal),
                    ),
            ) { content(entry) }
        }
    }
}
