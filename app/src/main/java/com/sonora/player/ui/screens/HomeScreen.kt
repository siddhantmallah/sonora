package com.sonora.player.ui.screens

import com.sonora.player.ui.fluid.sharedCover
import com.sonora.player.ui.fluid.flowing
import com.sonora.player.ui.fluid.liquidPress
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.sonora.player.ui.fluid.LiquidRefresh
import com.sonora.player.ui.fluid.flowItem
import com.sonora.player.ui.fluid.breathe
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.border
import androidx.compose.ui.geometry.Offset
import com.sonora.player.ui.components.bounceClick
import com.sonora.player.ui.components.onPressChange
import com.sonora.player.ui.components.moatRing
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.zIndex
import androidx.compose.runtime.setValue
import androidx.compose.animation.togetherWith
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.data.HomeSection
import com.sonora.player.data.Album
import com.sonora.player.data.SmartMix
import com.sonora.player.data.Track
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.SmartPlaylists
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.HeartRed
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.LocalNowPlayingId
import com.sonora.player.ui.components.MadeWithLove
import com.sonora.player.ui.components.NowPlayingArtwork
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import com.sonora.player.ui.youtube.YtCard
import com.sonora.player.ui.youtube.shelves
import com.sonora.player.youtube.hiResThumb
import java.util.Calendar
import com.composables.icons.lucide.R as L
import com.sonora.player.ui.components.EdgeBubble
import com.sonora.player.ui.components.WhatsNewUi

@Composable
fun HomeScreen(vm: MainViewModel, actions: UiActions) {
    // A mode (Gym, Party…) lends Home its accent: buttons, the refresher, the playing row.
    val homeSettings by vm.settings.collectAsStateWithLifecycle()
    val mode = remember(homeSettings.homeMode) { HomeMode.parse(homeSettings.homeMode) }
    val cs = MaterialTheme.colorScheme
    val accent = mode?.takeIf { it != HomeMode.SKY }?.accent
    val scheme = remember(cs, accent) {
        if (accent == null) cs else cs.copy(primary = accent, onPrimary = Color.White, primaryContainer = accent, onPrimaryContainer = Color.White)
    }
    MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        HomeBody(vm, actions, mode)
    }
}

@Composable
private fun HomeBody(vm: MainViewModel, actions: UiActions, mode: HomeMode?) {
    val nowState by vm.player.collectAsStateWithLifecycle()
    val djOn = vm.settings.collectAsStateWithLifecycle().value.djMode
    val feed by vm.feed.collectAsStateWithLifecycle()
    val albums by vm.albums.collectAsStateWithLifecycle()
    // Sorted once per library change, not every time the page recomposes.
    val recentAlbums = remember(albums) { albums.sortedByDescending { it.dateAddedSec }.take(16) }
    val songs by vm.songs.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val likedArtists by vm.likedArtists.collectAsStateWithLifecycle()
    val likedSongs by vm.likedTracks.collectAsStateWithLifecycle()
    val account by vm.ytAccount.collectAsStateWithLifecycle()
    val signedIn by vm.ytSignedIn.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val downloaded by vm.downloadedTracks.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadFeed(); vm.refreshWeather(); vm.loadTrending(); vm.loadCharts() }
    val weather by vm.weather.collectAsStateWithLifecycle()
    val trending by vm.trending.collectAsStateWithLifecycle()
    val chartSongs by vm.chartSongs.collectAsStateWithLifecycle()
    // The other services' charts are found through YouTube Music: once its own chart has come in, it's reachable,
    // so this is the moment to try them again if they failed before (it does nothing when they're already loaded).
    LaunchedEffect(trending.isNotEmpty()) { if (trending.isNotEmpty()) vm.loadCharts() }
    val chartAlbums by vm.chartAlbums.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var hasLocation by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(vm.c.ambient.hasPermission()) }
    var locationNote by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val askLocation = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasLocation = granted
        if (granted) vm.refreshWeather(force = true)
        // Denied for good: the dialog won't show again, so take you to Radioly's settings page instead.
        else if (com.sonora.player.ui.drive.locationBlocked(context)) com.sonora.player.ui.drive.openAppSettings(context)
    }
    if (locationNote) com.sonora.player.ui.components.AppDialog(
        onDismissRequest = { locationNote = false },
        title = { Text("Use your location?") },
        text = {
            Text(
                "Radioly uses your approximate location, only while you use the app, to show the weather, sky and air " +
                    "quality on Home and, if you turn it on in Settings, mixes for places " +
                    "like the gym or the beach. Your coordinates are sent to Open-Meteo for the weather and to " +
                    "OpenStreetMap for places, never to us, and aren't stored anywhere but your phone.",
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                locationNote = false
                askLocation.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
            }) { Text("Continue") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { locationNote = false }) { Text("Not now") } },
    )
    // Allowed (or taken away) in Android's settings while Radioly was in the background.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        val now = vm.c.ambient.hasPermission()
        if (now && !hasLocation) vm.refreshWeather(force = true)
        hasLocation = now
        onPauseOrDispose { }
    }
    val firstName = account?.name?.takeIf { signedIn }?.trim()?.split(Regex("\\s+"))?.firstOrNull()
        ?.lowercase()?.replaceFirstChar { it.uppercase() }?.takeIf { it.length in 2..14 }
    val newReleases by vm.newReleases.collectAsStateWithLifecycle()
    val concerts by vm.concerts.collectAsStateWithLifecycle()
    val homeOrder = vm.settings.collectAsStateWithLifecycle().value.homeLayout
    val homeLayout = remember(homeOrder) { com.sonora.player.data.HomeLayout.parse(homeOrder) }
    val onThisDay by vm.onThisDay.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadOnThisDay() }
    val profile = feed.profile
    val list = androidx.compose.foundation.lazy.rememberLazyListState()

    // White status-bar icons while the sky hero is on screen; the theme's own once it scrolls away.
    val view = androidx.compose.ui.platform.LocalView.current
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // Read as the page closes: the theme may have been switched since it opened (Settings).
    val darkNow by androidx.compose.runtime.rememberUpdatedState(darkTheme)
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            (view.context as? android.app.Activity)?.window?.let { w ->
                androidx.core.view.WindowCompat.getInsetsController(w, view).isAppearanceLightStatusBars = !darkNow
            }
        }
    }
    val tabActive = com.sonora.player.ui.fluid.LocalTabActive.current
    // The open (dark) player owns the status bar: Home leaves the icons alone under it, and sets them again once it
    // has gone (after an activity recreation with the player open, Home is built after it and would win otherwise).
    val playerShowing = com.sonora.player.ui.components.LocalPlayerShowing.current
    LaunchedEffect(list, darkTheme, tabActive) {
        fun setLight(light: Boolean) {
            (view.context as? android.app.Activity)?.window?.let { w ->
                androidx.core.view.WindowCompat.getInsetsController(w, view).isAppearanceLightStatusBars = light
            }
        }
        // Swiped away to Search or Library (Home stays built beside them): the theme's icons, not the sky's.
        if (!tabActive) {
            androidx.compose.runtime.snapshotFlow { playerShowing.value }.collect { if (!it) setLight(!darkTheme) }
            return@LaunchedEffect
        }
        // Re-apply after the page transition: the screen we came from resets the icons when it closes.
        launch {
            kotlinx.coroutines.delay(700)
            val overSky = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 600
            if (!playerShowing.value) setLight(!overSky && !darkTheme)
        }
        androidx.compose.runtime.snapshotFlow { (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 600) to playerShowing.value }
            .collect { (overSky, showing) -> if (!showing) setLight(!overSky && !darkTheme) }
    }

    val refreshState = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    val refreshing = feed.loadingMixes && feed.ytHome != null
    val jelly = com.sonora.player.ui.fluid.rememberJelly()
    // Home stays built beside Search in the tabs pager: off-screen, its playing bars rest.
    val onScreen = androidx.compose.runtime.rememberUpdatedState(tabActive)
    androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.components.LocalOnScreen provides onScreen) {
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { vm.loadFeed(force = true) },
        modifier = Modifier.fillMaxSize(),
        state = refreshState,
        // Liquid: a drop drawn out of the top edge as you pull.
        indicator = { LiquidRefresh(refreshState, refreshing, MaterialTheme.colorScheme.primaryContainer) },
    ) {
        // The sky carries on behind the first rows (under the tiles), following the scroll, so it never just stops.
        val skyNow by androidx.compose.runtime.produceState(System.currentTimeMillis()) {
            while (true) { kotlinx.coroutines.delay(60_000); value = System.currentTimeMillis() }
        }
        val skyBase = remember(skyNow / 60_000, weather) { skyFloor(skyNow, weather) }
        val floor = androidx.compose.animation.animateColorAsState(
            mode?.takeIf { it != HomeMode.SKY }?.floor ?: skyBase, androidx.compose.animation.core.tween(700), label = "floor",
        ).value
        val page = MaterialTheme.colorScheme.background
        // Where you are, as a mood (refreshed every few minutes; nothing without location or with it turned off).
        val placeSettings by vm.settings.collectAsStateWithLifecycle()
        val place by androidx.compose.runtime.produceState<com.sonora.player.data.PlaceMood?>(
            null, placeSettings.placeMixes, placeSettings.homePlace, placeSettings.officePlace,
        ) {
            while (true) {
                value = runCatching { com.sonora.player.data.PlaceSense.detect(context, vm.c.http, vm.c.settings.state.value) }.getOrNull()
                kotlinx.coroutines.delay(5 * 60_000)
            }
        }
        // Heights of the first rows under the sky, remembered as they scroll past, so the sky's tint can be carried
        // down to where the hero ends even after it has left the screen.
        val rowHeights = remember { IntArray(8) }
        // Where the greeting and the weather line end; the "New in…" bubble goes below them.
        var greetingBottom by remember { mutableStateOf(190.dp) }
        val wideScreen = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
        LazyColumn(
            // Flinging stretches the rows apart a little, like liquid, and they spring back together.
            Modifier.fillMaxSize().nestedScroll(jelly.connection).drawBehind {
                val first = list.layoutInfo.visibleItemsInfo.firstOrNull() ?: return@drawBehind
                // Where the hero ends, from whichever of the first rows is on screen.
                val items = list.layoutInfo.visibleItemsInfo
                items.forEach { if (it.index in 1 until rowHeights.size) rowHeights[it.index] = it.size }
                if (first.index >= rowHeights.size) return@drawBehind
                val heroEnd = if (first.index == 0) first.offset + first.size else {
                    // The hero ended above the screen: subtract the rows between it and the first one we see.
                    var y = first.offset
                    for (i in 1 until first.index) { if (rowHeights[i] == 0) return@drawBehind; y -= rowHeights[i] }
                    y
                }
                drawSkyCarry(heroEnd.toFloat(), floor, page)
            },
            state = list, contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace()),
        ) {
            // ---- Sky hero: the greeting and the weather in a line, then the Modes; the sky follows the real sun.
            item(key = "sky") {
                SkyBanner(
                    weather = weather,
                    firstName = firstName,
                    avatar = account?.photo?.takeIf { signedIn },
                    hasLocation = hasLocation,
                    onAvatar = actions::settings,
                    onEnableWeather = {
                        // Play build: say plainly what location is used for before Android asks (prominent disclosure).
                        if (com.sonora.player.BuildConfig.PLAY) locationNote = true
                        else askLocation.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    },
                    mode = mode,
                    nowArt = nowState.artUri?.let { u ->
                        // A YouTube cover at its biggest, so the photo isn't soft across the whole hero.
                        com.sonora.player.youtube.hiResThumb(u.toString(), 1080)?.let(android.net.Uri::parse) ?: u
                    },
                    onDj = if (djOn) actions::dj else null,
                    onGreetingBottom = { greetingBottom = it },
                    onLeaveMode = { vm.setHomeMode(null) },
                    onMode = { m, skyLabel, skyQuery ->
                        // Tapping the mode that's on opens its screen again (Sky has none: it leaves).
                        if (m == mode) { if (m == HomeMode.SKY) vm.setHomeMode(null) else if (m == HomeMode.TRAVEL) actions.drive() else actions.modeStage(m) }
                        else {
                            vm.setHomeMode(m)
                            if (m == HomeMode.SKY) vm.playSkyMix(skyLabel, skyQuery)
                            else vm.playModeMix(m)
                            // Travel is Driving mode: big buttons for the road.
                            if (m == HomeMode.TRAVEL) actions.drive()
                            // Every other mode takes over the screen the same way: its own player.
                            else if (m != HomeMode.SKY) actions.modeStage(m)
                        }
                    },
                    // Drawn above the rows below it, so its sunlight can spill over them.
                    modifier = Modifier.zIndex(1f),
                )
            }

            // Each part of Home, put on the page below in the order you've chosen (Settings › Arrange Home).
            val parts = HashMap<HomeSection, () -> Unit>()

            // ---- No mode on: ask what it's for, and the DJ makes the playlist.
            parts[HomeSection.DJ] = {
                if (mode == null && online) flowItem(list, jelly, key = "ask-dj") { AskDjCard(vm, Modifier.padding(top = 4.dp, bottom = 8.dp)) }
            }

            // ---- Right now: cards generated for this moment (your habits, the hour, the weather, your headphones).
            parts[HomeSection.NOW] = {
                flowItem(list, jelly, key = "now") { com.sonora.player.ui.fluid.NowStack(vm, onRecap = actions::recap) }
            }

            parts[HomeSection.PLACE] = {
                if (online) place?.let { p ->
                    flowItem(list, jelly, key = "place") {
                        PlaceCard(p, firstName) { vm.playSkyMix(p.mix, p.query) }
                    }
                }
            }

            // ---- Top picks
            parts[HomeSection.PICKS] = {
                val picks = buildList {
                    feed.crossApp?.let { add("Across your apps" to it) }
                    // Four or fewer mixes all go here; a row of "More mixes" with one card in it looks broken.
                    feed.dailyMixes.take(if (feed.dailyMixes.size <= 4) 4 else 3).forEach { add("Made for you" to it) }
                    feed.discover?.let { add("New to you" to it) }
                }
                if (online && picks.isNotEmpty()) {
                    flowItem(list, jelly, key = "picks-header", contentType = "header") { HomeHeader("Top picks") }
                    flowItem(list, jelly, key = "picks") {
                        val pager = androidx.compose.foundation.pager.rememberPagerState { picks.size }
                        val dragging by pager.interactionSource.collectIsDraggedAsState()
                        val covered = com.sonora.player.ui.components.LocalPlayerCovering.current.value
                        // Home stays built beside Search: no rotating while it's off-screen.
                        val tabActive = com.sonora.player.ui.fluid.LocalTabActive.current
                        // Gently rotates through your picks; pauses while you're touching it or the player covers it.
                        LaunchedEffect(pager, dragging, picks.size, covered, tabActive) {
                            if (dragging || covered || !tabActive || picks.size < 2) return@LaunchedEffect
                            while (true) {
                                kotlinx.coroutines.delay(7_000)
                                pager.animateScrollToPage((pager.currentPage + 1) % picks.size, animationSpec = androidx.compose.animation.core.tween(700))
                            }
                        }
                        androidx.compose.foundation.pager.HorizontalPager(
                            pager,
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            pageSpacing = 12.dp,
                            pageSize = androidx.compose.foundation.pager.PageSize.Fixed(236.dp),
                        ) { page ->
                            val (label, mix) = picks[page]
                            TopPickCard(label, mix, vm) { vm.playTracks(mix.tracks) }
                        }
                    }
                } else if (online && feed.loadingMixes && !profile.isEmpty) {
                    flowItem(list, jelly, key = "picks-loading") { LoadingRow() }
                }
            }

            // ---- Recently played (Radioly + your YouTube Music history)
            // Offline, only what can still play.
            parts[HomeSection.RECENT] = {
                val recent = if (online) feed.recent else feed.recent.filter { vm.playableOffline(it) }
                if (recent.isNotEmpty()) {
                    flowItem(list, jelly, key = "recent-header", contentType = "header") { HomeHeader("Recently played") }
                    flowItem(list, jelly, key = "recent") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(recent, key = { _, t -> "recent-${t.key}" }) { i, t -> TrackCard(t) { vm.playTracks(recent, i) } }
                        }
                    }
                }
            }

            // ---- Your artists: the ones you've hearted, then the ones you play most, as colour cards (the deck is a tap away).
            parts[HomeSection.ARTISTS] = {
                flowItem(list, jelly, key = "your-artists") { YourArtistsShelf(vm, actions) }
            }

            // ---- New from your artists, and their concerts nearby
            parts[HomeSection.NEW_RELEASES] = {
                if (online && newReleases.isNotEmpty()) flowItem(list, jelly, key = "new-releases") { NewReleasesShelf(newReleases, vm, actions) }
            }
            parts[HomeSection.CONCERTS] = {
                if (concerts.isNotEmpty()) flowItem(list, jelly, key = "concerts") { ConcertsShelf(concerts) }
            }

            // ---- On this day: what you played a year ago
            parts[HomeSection.ON_THIS_DAY] = {
                if (onThisDay.isNotEmpty()) {
                    flowItem(list, jelly, key = "otd-header", contentType = "header") { HomeHeader("On this day, a year ago") }
                    flowItem(list, jelly, key = "otd") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(onThisDay, key = { _, t -> "otd-${t.key}" }) { i, t -> TrackCard(t) { vm.playTracks(onThisDay, i) } }
                        }
                    }
                }
            }

            // ---- Fit my trip: a mix that ends when you arrive
            parts[HomeSection.TRIP] = {
                if (online && !profile.isEmpty) flowItem(list, jelly, key = "trip") { FitTripCard(vm) }
            }

            // ---- Top songs: YouTube Music's charts, and Apple Music's and Spotify's found here to play
            parts[HomeSection.TOP_SONGS] = {
                val songCharts = trending + chartSongs
                if (online && songCharts.isNotEmpty()) {
                    flowItem(list, jelly, key = "trending") {
                        TrendingSection("Top songs", songCharts, listOf("IN" to "India", "ZZ" to "Global", "apple" to "Apple Music", "spotify" to "Spotify"), vm)
                    }
                }
            }

            parts[HomeSection.TOP_ALBUMS] = {
                if (online && chartAlbums.isNotEmpty()) flowItem(list, jelly, key = "top-albums") { TopAlbumsSection(chartAlbums, vm, actions) }
            }

            // ---- Made for you
            parts[HomeSection.MIXES] = {
                val made = if (feed.dailyMixes.size <= 4) emptyList() else feed.dailyMixes.drop(3)
                if (online && made.isNotEmpty()) {
                    flowItem(list, jelly, key = "made-header", contentType = "header") { HomeHeader("More mixes for you") }
                    flowItem(list, jelly, key = "made") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(made, key = { it.id }) { m -> MixCard(m) { vm.playTracks(m.tracks) } }
                        }
                    }
                }
            }

            // ---- Because you listened to…
            parts[HomeSection.BECAUSE] = {
                if (online) feed.because?.let { mix ->
                    flowItem(list, jelly, key = "because-header", contentType = "header") { HomeHeader(mix.subtitle) }
                    flowItem(list, jelly, key = "because") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(mix.tracks.take(20), key = { _, t -> t.key }) { i, t -> TrackCard(t) { vm.playTracks(mix.tracks, i) } }
                        }
                    }
                }
            }

            // ---- Live radio: stations for this part of the day, and the most played where you are.
            parts[HomeSection.RADIO] = {
                if (online) flowItem(list, jelly, key = "radio") { HomeRadio(vm, actions) }
            }

            // ---- Podcasts: the episode you're partway through, your shows, or what's top here.
            parts[HomeSection.PODCASTS] = {
                if (online) flowItem(list, jelly, key = "podcasts") { com.sonora.player.ui.podcast.HomePodcasts(vm, actions) }
            }

            // ---- Your playlists (YouTube + phone)
            // Offline, only the phone's own playlists (YouTube ones need the internet).
            parts[HomeSection.PLAYLISTS] = {
                val ytLists = if (online) feed.ytPlaylists else emptyList()
                if (ytLists.isNotEmpty() || playlists.isNotEmpty()) {
                    flowItem(list, jelly, key = "playlists-header", contentType = "header") {
                        HomeHeader("Your playlists") { com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = actions::libraryTab) { Text("Library") } }
                    }
                    flowItem(list, jelly, key = "playlists") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(ytLists, key = { "yt-${it.browseId}" }) { p -> YtCard(p, vm, actions) }
                            items(playlists, key = { "pl-${it.id}" }) { p ->
                                Column(Modifier.width(140.dp).clickable { actions.playlist(p.id) }) {
                                    Box(
                                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                        contentAlignment = Alignment.Center,
                                    ) { LIcon(L.drawable.lucide_ic_list_music, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 36.dp) }
                                    Spacer(Modifier.height(6.dp))
                                    Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    Text("${p.songCount} songs", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            // ---- Taste-matched playlists
            parts[HomeSection.TASTE] = {
                if (online) feed.tasteShelves.forEach { shelf ->
                    flowItem(list, jelly, key = "taste-${shelf.title}") { HomeHeader(shelf.title) }
                    flowItem(list, jelly, key = "taste-row-${shelf.title}") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            // Search results can repeat a playlist; a repeated key would crash the row (and Home with it).
                            items(shelf.playlists.distinctBy { it.browseId }, key = { it.browseId }) { p -> YtCard(p, vm, actions) }
                        }
                    }
                }
            }

            // ---- YouTube Music feed (Listen again, Quick picks, charts…)
            parts[HomeSection.FEED] = {
                if (online) feed.ytHome?.let { page -> shelves(page.shelves, vm, actions, homeStyle = true) }
                if (online && feed.ytHome == null && feed.loadingMixes) flowItem(list, jelly, key = "feed-loading") { LoadingRow() }
                if (online && feed.offline && feed.ytHome == null) {
                    flowItem(list, jelly, key = "offline") {
                        Text(
                            "You're offline. Your phone's music is below, and online mixes will appear when you reconnect.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            }

            // ---- On this phone
            parts[HomeSection.ADDED] = {
                if (albums.isNotEmpty()) {
                    flowItem(list, jelly, key = "added-header", contentType = "header") {
                        HomeHeader("Recently added") {
                            com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = { actions.playlist(SmartPlaylists.RECENTLY_ADDED) }) { Text("See all") }
                        }
                    }
                    flowItem(list, jelly, key = "added") { AlbumRow(recentAlbums, actions) }
                }
            }

            val offlineMusic = {
                // ---- No connection: what still plays.
                if (!online) {
                    flowItem(list, jelly, key = "offline-card") { OfflineCard(downloaded.size, songs.size, onDownloads = actions::downloads, onShuffle = vm::shuffleOffline) }
                    if (downloaded.isNotEmpty()) {
                        flowItem(list, jelly, key = "offline-dl-header", contentType = "header") {
                            HomeHeader("Downloaded") {
                                com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = actions::downloads) { Text("See all") }
                            }
                        }
                        flowItem(list, jelly, key = "offline-dl") {
                            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                itemsIndexed(downloaded.take(30), key = { _, t -> "odl-${t.key}" }) { i, t -> TrackCard(t) { vm.playTracks(downloaded, i) } }
                            }
                        }
                    }
                }
            }
            val shown = homeLayout.shown
            if (HomeSection.NOW !in shown) offlineMusic()
            shown.forEach { section ->
                parts[section]?.invoke()
                if (section == HomeSection.NOW) offlineMusic()
            }

            if (com.sonora.player.BuildConfig.YOUTUBE && online && !signedIn) {
                flowItem(list, jelly, key = "signin") {
                    Surface(
                        onClick = actions::ytLogin,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            LIcon(L.drawable.lucide_ic_log_in, null, size = 22.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Sign in to YouTube Music", style = MaterialTheme.typography.titleMedium)
                                Text("Playlists, likes and history", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            flowItem(list, jelly, key = "love") { MadeWithLove() }
        }
        // Once the sky scrolls away, a frosted strip keeps the status bar readable over the content.
        val overSky by androidx.compose.runtime.remember {
            androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 600 }
        }
        val scrim by androidx.compose.animation.core.animateFloatAsState(if (overSky) 0f else 0.96f, label = "statusScrim")
        // Just updated: a bubble flows out of the edge, over the sky, offering what's new. It sits under the greeting,
        // clear of the weather line; held sideways there's no room there, and the lines are too short to reach it.
        val bubbleY = if (wideScreen) 100.dp else greetingBottom
        val screenH = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
        run {
            EdgeBubble(
                visible = WhatsNewUi.bubble && overSky,
                modifier = Modifier.padding(top = bubbleY),
                label = "See what's new",
                onClick = { WhatsNewUi.show(androidx.compose.ui.geometry.Offset(0.92f, ((bubbleY + 30.dp) / screenH).coerceIn(0f, 1f))) },
                onDismiss = { WhatsNewUi.bubble = false; com.sonora.player.data.WhatsNew.markSeen(context) },
            ) {
                Box(Modifier.size(8.dp).background(com.sonora.player.ui.theme.Brand.Pink, CircleShape))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("New in ${com.sonora.player.BuildConfig.VERSION_NAME}", color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text("See what's new", color = Color.Black.copy(alpha = 0.55f), style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.width(8.dp))
                LIcon(L.drawable.lucide_ic_chevron_right, null, tint = Color.Black.copy(alpha = 0.6f), size = 16.dp)
            }
        }
        // The fade is read only while drawing, so it doesn't rebuild the whole page every frame.
        val scrimColor = MaterialTheme.colorScheme.background
        val barH = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        Box(
            Modifier.fillMaxWidth().height(barH + 18.dp)
                .drawBehind {
                    val solid = barH.toPx() / size.height
                    drawRect(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to scrimColor.copy(alpha = scrim), solid to scrimColor.copy(alpha = scrim), 1f to scrimColor.copy(alpha = 0f),
                        ),
                    )
                },
        )
    }
    }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Good evening"
}

internal class ShortcutItem(val title: String, val art: Uri?, val liked: Boolean = false, val replay: Boolean = false, val icon: Int? = null, val sub: String? = null, val onClick: () -> Unit)

@Composable
internal fun ShortcutTile(item: ShortcutItem, modifier: Modifier) {
    Surface(
        onClick = item.onClick,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.height(56.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.liked) {
                Box(
                    Modifier.size(56.dp).background(HeartRed),
                    contentAlignment = Alignment.Center,
                ) { LIcon(L.drawable.lucide_ic_heart, null, tint = Color.White, size = 24.dp) }
            } else if (item.icon != null) {
                Box(Modifier.size(56.dp).background(Color(0xFF1C2333)), contentAlignment = Alignment.Center) {
                    LIcon(item.icon, null, tint = Color.White, size = 24.dp)
                }
            } else if (item.replay) {
                Box(
                    Modifier.size(56.dp).background(com.sonora.player.ui.theme.Brand.Violet),
                    contentAlignment = Alignment.Center,
                ) { LIcon(L.drawable.lucide_ic_rotate_ccw, null, tint = Color.White, size = 24.dp) }
            } else {
                Artwork(item.art, Modifier.size(56.dp), RoundedCornerShape(0.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(item.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 8.dp))
        }
    }
}

/** 2×2 artwork collage (or a single cover when there are fewer than four). */
@Composable
fun MixCollage(covers: List<Uri?>, modifier: Modifier) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val half = maxWidth / 2
        if (covers.size >= 4) {
            Column {
                Row { Artwork(covers[0], Modifier.size(half), RoundedCornerShape(0.dp)); Artwork(covers[1], Modifier.size(half), RoundedCornerShape(0.dp)) }
                Row { Artwork(covers[2], Modifier.size(half), RoundedCornerShape(0.dp)); Artwork(covers[3], Modifier.size(half), RoundedCornerShape(0.dp)) }
            }
        } else {
            Artwork(covers.firstOrNull(), Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
        }
    }
}

/**
 * Apple-Music-style "Top Picks" card: the whole card takes its colours from the mix's artwork, with a big collage,
 * bold title and a play button.
 */
@Composable
private fun TopPickCard(label: String, mix: SmartMix, vm: MainViewModel, onPlay: () -> Unit) {
    // Is this mix what's playing? Then the button in the bite is its play/pause, and the bite's moat shows how far
    // through the mix you are.
    val player by vm.player.collectAsStateWithLifecycle()
    val ids = remember(mix) { mix.tracks.mapTo(HashSet()) { it.mediaItem().mediaId } }
    // Only when the queue IS this mix (its opening songs are the mix's songs), not any queue that happens to hold the
    // current song: mixes are made from your own library, so a song played from elsewhere is often in one, and
    // the same song can sit in two mixes. Kept in play order, so the ring is right with shuffle on too.
    val queue = player.queue
    val mine = remember(ids, queue) {
        val head = queue.filter { it.index < ids.size }
        val inMix = head.filter { it.mediaId in ids }
        if (inMix.isNotEmpty() && inMix.size * 4 >= head.size * 3) inMix else emptyList()
    }
    val at = mine.indexOfFirst { it.index == player.currentIndex }.takeIf { it >= 0 }
    val total = mine.size
    val here = at != null
    val conn = vm.c.playerConnection
    val mixProgress = androidx.compose.runtime.produceState(0f, at, total, player.isPlaying, player.durationMs) {
        while (at != null) {
            val song = if (player.durationMs > 0) (conn.positionMs.toFloat() / player.durationMs).coerceIn(0f, 1f) else 0f
            value = (at + song) / total.coerceAtLeast(1)
            if (!player.isPlaying) break
            kotlinx.coroutines.delay(1000)
        }
    }
    val fallback = listOf(com.sonora.player.ui.theme.Brand.Violet, com.sonora.player.ui.theme.Brand.Indigo, com.sonora.player.ui.theme.Brand.Pink, com.sonora.player.ui.theme.Brand.Coral)
    val colors by com.sonora.player.ui.player.rememberArtPalette(mix.covers.firstOrNull(), fallback)
    val top by androidx.compose.animation.animateColorAsState(androidx.compose.ui.graphics.lerp(colors.getOrElse(0) { fallback[0] }, Color.Black, 0.15f), label = "pickTop")
    val bottom by androidx.compose.animation.animateColorAsState(androidx.compose.ui.graphics.lerp(colors.getOrElse(1) { fallback[1] }, Color.Black, 0.55f), label = "pickBottom")
    // Fluid glass: the card is poured around a soft bite in its corner, and the play button sits in the bite.
    val notch = 62.dp
    var pressed by remember { androidx.compose.runtime.mutableStateOf(false) }
    val tension by com.sonora.player.ui.components.rememberSurfaceTension(pressed, here && player.isPlaying)
    val settle by com.sonora.player.ui.components.rememberSettle(!here || player.isPlaying)
    val bite = notch - (7f * tension + 3f * settle).dp
    val shape = com.sonora.player.ui.components.NotchShape(corner = 24.dp, fillet = (16f + 6f * tension).dp, bottomEnd = bite to bite)
    val ink = MaterialTheme.colorScheme.onBackground
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clip(shape)
                .background(Brush.verticalGradient(listOf(top, bottom)))
                .drawBehind {
                    // A wash of the artwork's own light across the glass.
                    drawCircle(
                        Brush.radialGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent), center = Offset(size.width * 0.15f, 0f), radius = size.width),
                        radius = size.width, center = Offset(size.width * 0.15f, 0f),
                    )
                }
                .border(0.8.dp, Color.White.copy(alpha = 0.22f), shape)
                .liquidPress(0.975f)
                .clickable(onClick = onPlay)
                .padding(14.dp),
        ) {
            Text(label, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(10.dp))
            MixCollage(
                mix.covers,
                Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp)),
            )
            Spacer(Modifier.height(14.dp))
            Column(Modifier.padding(end = notch - 8.dp)) {
                Text(mix.title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(mix.subtitle, color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // The play button, nested in the card's bite: while this mix plays it pauses and resumes it instead of
        // starting it over, and the moat around it fills as you get through the mix.
        val playingHere = here && player.isPlaying
        val ringColor = colors.getOrElse(0) { fallback[0] }
        Box(
            Modifier.align(Alignment.BottomEnd).size(notch - 10.dp)
                .moatRing(
                    progress = { mixProgress.value }, color = { ringColor }, track = ink.copy(alpha = 0.12f),
                    radius = { if (here) (26.dp + (bite - 52.dp) / 2).toPx() else 0f }, stroke = 3.dp,
                    pulse = if (here) com.sonora.player.ui.fluid.LocalPulse.current else null,
                )
                .then(if (here) Modifier.breathe(com.sonora.player.ui.fluid.LocalPulse.current, amount = 0.05f, kick = 0.04f) else Modifier)
                .then(Modifier.onPressChange { pressed = it })
                .bounceClick(
                    if (playingHere) "Pause ${mix.title}" else if (here) "Resume ${mix.title}" else "Play ${mix.title}",
                    shape = CircleShape,
                    onClick = { if (here) conn.togglePlay() else onPlay() },
                )
                .background(ink, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.animation.Crossfade(playingHere, label = "pickPlay") { p ->
                LIcon(if (p) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, null, tint = MaterialTheme.colorScheme.background, size = 20.dp)
            }
        }
    }
}


/** Mix cover: 2×2 artwork collage with a colour wash and the mix name. */
@Composable
fun MixCard(mix: SmartMix, onClick: () -> Unit) {
    Column(Modifier.width(160.dp).flowing().liquidPress().clickable(onClick = onClick)) {
        Box(Modifier.size(160.dp).clip(RoundedCornerShape(12.dp))) {
            val covers = mix.covers
            if (covers.size >= 4) {
                Column {
                    Row { Artwork(covers[0], Modifier.size(80.dp), RoundedCornerShape(0.dp)); Artwork(covers[1], Modifier.size(80.dp), RoundedCornerShape(0.dp)) }
                    Row { Artwork(covers[2], Modifier.size(80.dp), RoundedCornerShape(0.dp)); Artwork(covers[3], Modifier.size(80.dp), RoundedCornerShape(0.dp)) }
                }
            } else {
                Artwork(covers.firstOrNull(), Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(mix.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        Text(mix.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun TrackCard(track: Track, onClick: () -> Unit) {
    val current = LocalNowPlayingId.current == track.key
    Column(Modifier.width(140.dp).flowing().liquidPress().clickable(onClick = onClick)) {
        if (current) NowPlayingArtwork(track.art, Modifier.size(140.dp), RoundedCornerShape(12.dp))
        else Artwork(track.art, Modifier.size(140.dp), RoundedCornerShape(12.dp))
        Spacer(Modifier.height(6.dp))
        // The artist sits right under the title; a one-line title leaves its spare line below them, so the row's
        // height doesn't change as cards scroll in.
        var short by remember(track.title) { androidx.compose.runtime.mutableStateOf(false) }
        Text(
            track.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge,
            onTextLayout = { short = it.lineCount < 2 },
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (short) Text("", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun LoadingRow() {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
}

@Composable
fun AlbumRow(albums: List<Album>, actions: UiActions) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(albums, key = { it.id }) { album -> AlbumCard(album, Modifier.width(140.dp)) { actions.album(album.id) } }
    }
}

@Composable
fun AlbumCard(album: Album, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // Only the tab on screen offers its covers to fly: Home's "Recently added" and Library's grid are built side by
    // side in the tabs pager, and two live covers with one key make the page fly from (and back to) the wrong one.
    val coverKey = "album:${album.id}".takeIf { com.sonora.player.ui.fluid.LocalTabActive.current }
    Column(modifier.flowing().liquidPress().clickable(onClick = onClick)) {
        Artwork(album.artUri, Modifier.fillMaxWidth().aspectRatio(1f).sharedCover(coverKey), RoundedCornerShape(12.dp), L.drawable.lucide_ic_disc_3)
        Spacer(Modifier.height(6.dp))
        Text(album.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        Text(
            album.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
    }
}

/** The switch between charts: one pill each, the chosen one filled. */
@Composable
private fun ChartChips(options: List<Pair<String, String>>, selected: String, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (code, label) ->
            val sel = selected == code
            Text(
                label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1,
                color = if (sel) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.clip(RoundedCornerShape(50))
                    .background(if (sel) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                    .clickable(onClickLabel = "Show $label") { onSelect(code) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

/** The albums most played on Apple Music and Spotify, as cards that open the album. */
@Composable
private fun TopAlbumsSection(charts: Map<String, List<com.sonora.player.youtube.YtCollection>>, vm: MainViewModel, actions: UiActions) {
    val options = listOf("apple" to "Apple Music", "spotify" to "Spotify").filter { !charts[it.first].isNullOrEmpty() }
    if (options.isEmpty()) return
    var picked by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(options.first().first) }
    val source = if (options.any { it.first == picked }) picked else options.first().first
    Column {
        if (options.size > 1) HomeHeader("Top albums") { ChartChips(options, source, Modifier.padding(end = 8.dp)) { picked = it } }
        else HomeHeader("Top albums on ${options.first().second}")
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(charts[source].orEmpty(), key = { "$source-${it.browseId}" }) { a -> com.sonora.player.ui.youtube.YtCard(a, vm, actions) }
        }
    }
}

/** A top-songs chart as a swipeable numbered list; with more than one chart in [charts], [labels] become a switch. */
@Composable
private fun TrendingSection(title: String, charts: Map<String, List<com.sonora.player.youtube.YtSong>>, labels: List<Pair<String, String>>, vm: MainViewModel) {
    var picked by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(labels.first().first) }
    // The first chart that has loaded stands in until the picked one has.
    val region = if (!charts[picked].isNullOrEmpty()) picked else labels.firstOrNull { !charts[it.first].isNullOrEmpty() }?.first ?: picked
    val list = charts[region].orEmpty()
    val nowPlaying = LocalNowPlayingId.current
    Column {
        val options = labels.filter { !charts[it.first].isNullOrEmpty() }
        // Two fit beside the heading; more get a row of their own under it.
        if (options.size == 2) HomeHeader(title) { ChartChips(options, region, Modifier.padding(end = 8.dp)) { picked = it } }
        else {
            HomeHeader(title)
            if (options.size > 2) ChartChips(options, region, Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { picked = it }
        }
        androidx.compose.animation.AnimatedContent(
            list, label = "trending",
            transitionSpec = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)) },
        ) { songs ->
            val rows = 4
            // One column per screen width in portrait; sideways, columns of a readable width side by side.
            val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp - 52.dp
            val colWidth = if (com.sonora.player.ui.components.isLandscapeWide()) minOf(screenW, 380.dp) else screenW
            androidx.compose.foundation.lazy.grid.LazyHorizontalGrid(
                androidx.compose.foundation.lazy.grid.GridCells.Fixed(rows),
                modifier = Modifier.fillMaxWidth().height(66.dp * rows),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(songs.size, key = { songs[it].videoId }) { i ->
                    val s = songs[i]
                    val current = nowPlaying == s.mediaId
                    // Like an artist's top songs: the place in big pale type (red while it plays), the song, its cover.
                    Row(
                        Modifier.width(colWidth).height(66.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Play ${s.title}") { vm.playYt(songs, i) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${i + 1}", maxLines = 1, softWrap = false, modifier = Modifier.width(54.dp),
                            color = if (current) Color(0xFFE5243B) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
                            style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Black, fontSize = 40.sp, lineHeight = 40.sp, letterSpacing = (-2).sp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                                color = if (current) Color(0xFFE5243B) else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(s.artistNames, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        com.sonora.player.ui.youtube.DownloadButton(s, vm)
                        Spacer(Modifier.width(6.dp))
                        Artwork(com.sonora.player.youtube.hiResThumb(s.thumbnail, 160)?.let(Uri::parse), Modifier.size(48.dp), RoundedCornerShape(8.dp))
                    }
                }
            }
        }
    }
}

/** "Fit my trip": pick how long your journey is and get a mix that ends right as you arrive. */
@Composable
private fun FitTripCard(vm: MainViewModel) {
    // A flat colour tile in the hero's voice: the question in big type, the lengths as white pills.
    val bg = Color(0xFF1F6F6B)
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 28.dp).clip(RoundedCornerShape(16.dp))
            .background(bg).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Fit my trip", color = Color.White,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black, fontSize = 34.sp, lineHeight = 34.sp, letterSpacing = (-1.2).sp),
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(4.dp))
                Text("Your music, ending right as you arrive", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
            }
            com.sonora.player.ui.fluid.DrivingCar(40.dp, color = Color.White)
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(15, 30, 45, 60, 90).forEach { m ->
                Text(
                    if (m < 60) "$m min" else "${m / 60}${if (m % 60 == 30) ".5" else ""} h",
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = bg,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).background(Color.White)
                        .clickable(onClickLabel = "A mix for a $m minute trip") { vm.fitTrip(m) }.padding(vertical = 10.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

/** "You're at the beach, Sid": a mix for the place you're at, one tap to play. */
@Composable
private fun PlaceCard(p: com.sonora.player.data.PlaceMood, firstName: String?, onPlay: () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(shape).background(MaterialTheme.colorScheme.surface).clickable(onClick = onPlay)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) { Text(p.kind.emoji, fontSize = androidx.compose.ui.unit.TextUnit(24f, androidx.compose.ui.unit.TextUnitType.Sp)) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                p.where + (firstName?.let { ", $it" } ?: ""), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                p.mix + (p.name?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { LIcon(L.drawable.lucide_ic_play, "Play ${p.mix}", tint = MaterialTheme.colorScheme.onPrimaryContainer, size = 20.dp) }
    }
}


/** Home's radio: a shelf for this part of the day and one of the stations most played in your country. */
@Composable
private fun HomeRadio(vm: MainViewModel, actions: com.sonora.player.ui.UiActions) {
    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val (label, mood) = when (hour) {
        in 5..11 -> "Morning radio" to "fresh morning songs"
        in 12..16 -> "Afternoon radio" to "feel good afternoon songs"
        in 17..21 -> "Evening radio" to "evening chill songs"
        else -> "Late-night radio" to "late night songs"
    }
    val country = remember { java.util.Locale.getDefault().country.takeIf { it.length == 2 } }
    val forNow by androidx.compose.runtime.produceState(emptyList<com.sonora.player.data.Station>(), mood) {
        value = vm.c.radio.byTags(com.sonora.player.data.RadioMoods.tagsFor(mood), limit = 16)
    }
    val near by androidx.compose.runtime.produceState(emptyList<com.sonora.player.data.Station>(), country) {
        value = vm.c.radio.top(country, limit = 16)
    }
    val place = remember(country) { country?.let { java.util.Locale("", it).displayCountry }?.takeIf { it.isNotBlank() } }
    Column {
        if (forNow.isNotEmpty()) com.sonora.player.ui.radio.RadioShelf(label, forNow, vm, onSeeAll = actions::radio)
        if (near.isNotEmpty()) com.sonora.player.ui.radio.RadioShelf(if (place != null) "Popular in $place" else "Popular radio", near, vm, onSeeAll = actions::radio)
    }
}

/** Shown at the top of Home without internet: what still plays, one tap to play it. */
@Composable
private fun OfflineCard(downloads: Int, onPhone: Int, onDownloads: () -> Unit, onShuffle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            LIcon(L.drawable.lucide_ic_wifi_off, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, size = 22.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("You're offline", style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Text(
                listOfNotNull(
                    downloads.takeIf { it > 0 }?.let { "$it downloaded" },
                    onPhone.takeIf { it > 0 }?.let { "$it on this phone" },
                ).joinToString(" · ").ifBlank { if (com.sonora.player.BuildConfig.YOUTUBE) "Download songs to play them anywhere" else "Songs saved on this phone play anywhere" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (downloads + onPhone > 0) com.sonora.player.ui.components.AppButton(small = true, onClick = onShuffle) {
            LIcon(L.drawable.lucide_ic_shuffle, null, size = 16.dp); Spacer(Modifier.width(6.dp)); Text("Shuffle")
        } else if (com.sonora.player.BuildConfig.YOUTUBE) com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = onDownloads) { Text("Downloads") }
    }
}

/**
 * Home's section titles: heavier and bigger than the rest of the app's, in the same big-type voice as the hero and
 * the tab titles, with an optional action on the right.
 */
@Composable
internal fun HomeHeader(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 28.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Long titles ("Because you listened to …") step down a size and wrap to a second line instead of being cut
        // off mid-word.
        val long = title.length > 20
        Box(Modifier.weight(1f).padding(end = 8.dp)) {
            com.sonora.player.ui.components.LiveHeading(
                title, maxLines = 2, weight = 900f,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Black, fontSize = if (long) 22.sp else 26.sp, lineHeight = if (long) 26.sp else 30.sp,
                    letterSpacing = if (long) (-0.5).sp else (-0.8).sp,
                ),
            )
        }
        action?.invoke()
    }
}
