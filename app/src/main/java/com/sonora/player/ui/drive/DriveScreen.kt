package com.sonora.player.ui.drive

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import com.sonora.player.ui.player.glassPill
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.blur
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.LocalFavorites
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import com.composables.icons.lucide.R as L

/** Set by MainActivity: shrink Radioly into a picture-in-picture window (Map mode). */
var enterMapMode: (() -> Unit)? = null
/** Whether leaving the app should automatically switch to Map mode (true while Driving mode is open). */
var autoMapMode: Boolean = false
/** Radioly is opening one of its own screens or dialogs (not leaving the app): no Map mode for that. */
var leavingInApp: Boolean = false

/**
 * Driving mode: a glanceable, high-contrast screen with very large controls, swipe-to-skip, voice search,
 * one-tap mixes and Map mode (a floating player over your navigation app). Keeps the screen on.
 */
@Composable
fun DriveScreen(vm: MainViewModel, actions: UiActions) {
    val state by vm.player.collectAsStateWithLifecycle()
    val feed by vm.feed.collectAsStateWithLifecycle()
    val output by vm.output.collectAsStateWithLifecycle()
    val favorites = LocalFavorites.current
    val context = LocalContext.current
    val view = LocalView.current
    val conn = vm.c.playerConnection

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        autoMapMode = true
        // Light status-bar icons on the dark driving screen.
        val window = (context as? Activity)?.window
        val insets = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val wasLight = insets?.isAppearanceLightStatusBars
        insets?.isAppearanceLightStatusBars = false
        onDispose {
            view.keepScreenOn = false
            autoMapMode = false
            if (wasLight != null) insets.isAppearanceLightStatusBars = wasLight
        }
    }
    // Re-apply once the page transition settles: the screen we came from resets the icons when it closes.
    LaunchedEffect(Unit) {
        delay(700)
        (context as? Activity)?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = false }
    }

    val clock by produceState(System.currentTimeMillis()) { while (true) { delay(15_000); value = System.currentTimeMillis() } }
    val palette by com.sonora.player.ui.player.rememberArtPalette(state.artUri, listOf(Color(0xFF3A4E8C), Color(0xFF1C2540), Color(0xFF6D5BD0)))
    // Same tone as the player: the album's darkest colour, deepened so white text always reads.
    val baseTarget = remember(palette) { lerp(palette.minBy { it.luminance() }, Color.Black, 0.55f) }
    val base by animateColorAsState(baseTarget, tween(700), label = "driveBase")
    val bright = remember(palette) { palette.map { lerp(it, Color.White, 0.35f) }.let { if (it.size > 1) it else it + it } }

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == Activity.RESULT_OK && !text.isNullOrBlank()) vm.playVoiceQuery(text)
    }
    val openMaps: () -> Unit = {
        // Map mode: Radioly floats over the map.
        enterMapMode?.invoke()
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    val weather by vm.weather.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshWeather() }
    // Today's sky colour (same as Home's hero), deepened a little so the big controls stay readable.
    val skyTarget = remember(clock / 600_000, weather) { lerp(com.sonora.player.ui.screens.skyWash(clock, weather), Color.Black, 0.35f) }
    val sky by animateColorAsState(skyTarget, tween(900), label = "driveSky")

    // Live map + the journey your navigation app is guiding.
    val journey by NavJourney.state.collectAsStateWithLifecycle()
    var located by remember { mutableStateOf(hasLocation(context)) }
    var precise by remember { mutableStateOf(hasPreciseLocation(context)) }
    var navAccess by remember { mutableStateOf(NavJourney.hasAccess(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        located = hasLocation(context)
        precise = hasPreciseLocation(context)
        navAccess = NavJourney.hasAccess(context)
        NavJourney.reconnect(context)
        onPauseOrDispose { }
    }
    var askedPrecise by remember { mutableStateOf(false) }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        located = hasLocation(context)
        precise = hasPreciseLocation(context)
        // Denied for good: Android no longer shows the dialog, so "Show a live map" would do nothing. Go to settings.
        if (!located && locationBlocked(context)) openAppSettings(context)
    }
    // Precise location: Android asks once more; after that only the app's settings page can turn it on.
    val askPrecise: () -> Unit = {
        if (!askedPrecise) {
            askedPrecise = true
            leavingInApp = true; askLocation.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
        } else runCatching {
            context.startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
    val showMap = located
    // GPS speed, speed limits, sensors, weather and tolls ahead: only while Driving mode is on screen.
    // Tied to the screen being visible (Map mode's floating window counts), not just open: before, GPS, sensors and
    // the speed-limit / weather / toll lookups kept running after you left Radioly with Driving mode still open.
    androidx.lifecycle.compose.LifecycleStartEffect(located) {
        if (located) DriveSession.start(context, vm.c.http)
        onStopOrDispose { if (located) DriveSession.stop() }
    }
    // Precise location just allowed: listen to the GPS now, not only the approximate position.
    LaunchedEffect(precise) { if (precise && located) DriveSession.restart(context, vm.c.http) }
    val trip by Trip.state.collectAsStateWithLifecycle()
    val appSettings by vm.settings.collectAsStateWithLifecycle()
    var whereTo by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(base)) {
        // The artwork, blurred softly into the lower half, under today's sky at the top — like Home's hero.
        Artwork(state.artUri, Modifier.fillMaxSize().blur(56.dp).graphicsLayer { alpha = 0.35f }, RoundedCornerShape(0.dp))
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to sky, 0.30f to sky.copy(alpha = 0.75f), 0.55f to base.copy(alpha = 0.75f), 1f to base,
                ),
            ),
        )
        // Pieces of the screen, laid out one above the other in portrait and side by side in landscape (where the
        // controls under the map would leave it no height at all).
        val topBar: @Composable () -> Unit = {
            // Top bar: one piece of dark glass (exit · where to · Map mode).
            DriveTopBar(
                title = if (showMap) trip?.dest?.name ?: "Where to?" else "Driving",
                subtitle = trip?.let { t -> "${DriveSession.km(t.remainingM.toFloat())} · ${duration(t.remainingS)}" },
                searchable = showMap,
                onExit = { actions.back() }, onSearch = { whereTo = true }, onMap = openMaps,
            )
        }
        // The live map, with your next turn on top of it and the time in the corner.
        val mapPane: @Composable (Modifier) -> Unit = { m ->
            Box(m.clip(RoundedCornerShape(26.dp))) {
                LiveMap(Modifier.fillMaxSize(), trafficKey = trafficKey(appSettings))
                // Top: weather here and the rider readout (Google Maps' own pop-up can sit over this briefly).
                Column(Modifier.align(Alignment.TopStart).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LiveWeatherChip()
                    LiveRiderChip()
                }
                // Live traffic works out of the box (Radioly's built-in key); the chip just turns it on and off.
                val trafficLive = trafficKey(appSettings) != null
                if (hasBuiltInTraffic || appSettings.tomtomKey.isNotBlank()) Text(
                    if (trafficLive) "Traffic on" else "Traffic off",
                    color = if (trafficLive) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(50))
                        .background(if (trafficLive) Color(0xFF34C759) else Color.Black.copy(alpha = 0.68f))
                        .clickable { vm.c.settings.set(com.sonora.player.data.SettingsRepository.Keys.trafficOn, !appSettings.trafficOn) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
                // Bottom (clear of Google's pop-up): warnings, your next turn, your trip, speed and limit.
                Column(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!precise) PreciseLocationChip(onClick = askPrecise)
                    LiveAlertBanner()
                    val j = journey
                    if (j != null) JourneyCard(j, Modifier.fillMaxWidth())
                    trip?.let { TripBar(it, Modifier.fillMaxWidth()) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiveSpeedBadge()
                        Spacer(Modifier.weight(1f))
                        if (j == null && !navAccess) JourneyAccessChip()
                        else Text(
                            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(clock)), color = Color.White, fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.6f))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
        val skyHeader: @Composable () -> Unit = {
            Column {
                // Home-style sky header: the time big, then the day, weather and air at a glance.
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.Bottom) {
                    Text(
                        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(clock)),
                        color = Color.White, fontSize = 56.sp, lineHeight = 58.sp, fontWeight = FontWeight.Light,
                    )
                    Spacer(Modifier.weight(1f))
                    weather?.let { w ->
                        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 8.dp)) {
                            Text("${w.tempC.toInt()}° ${w.kind.label}", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            w.aqi?.let { Text("AQI $it · ${com.sonora.player.data.aqiLabel(it)}", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                }
                Text(
                    java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale.getDefault()).format(Date(clock)) +
                        (weather?.place?.let { " · $it" } ?: ""),
                    color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyLarge,
                )
                journey?.let { JourneyCard(it, Modifier.fillMaxWidth().padding(top = 12.dp)) }
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.glassPill(RoundedCornerShape(50))
                            .clickable { leavingInApp = true; askLocation.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LIcon(L.drawable.lucide_ic_map, null, tint = Color.White, size = 18.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Show a live map", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (!navAccess && journey == null) JourneyAccessChip()
                }
            }
        }
        val nowPlaying: @Composable (Boolean) -> Unit = { compact ->
                // Now playing: swipe the artwork to skip.
                var drag by remember { mutableFloatStateOf(0f) }
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp)
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = { if (drag < -120f) conn.next() else if (drag > 120f) conn.previous(); drag = 0f },
                                onDragCancel = { drag = 0f },
                            ) { ch, dx -> ch.consume(); drag += dx }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(
                        state.artUri,
                        Modifier.size(if (compact) 84.dp else 132.dp)
                            .graphicsLayer {
                                translationX = drag * 0.4f; alpha = 1f - (kotlin.math.abs(drag) / 600f).coerceAtMost(0.5f)
                                shadowElevation = 18.dp.toPx(); shape = RoundedCornerShape(18.dp); clip = true
                            },
                        RoundedCornerShape(18.dp),
                    )
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            state.title.ifBlank { "Nothing playing" }, color = Color.White,
                            fontSize = if (compact) 24.sp else 30.sp, lineHeight = if (compact) 28.sp else 34.sp,
                            fontWeight = FontWeight.Bold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(state.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LIcon(
                                if (output.deviceName != null) L.drawable.lucide_ic_bluetooth else L.drawable.lucide_ic_smartphone, null,
                                tint = Color.White.copy(alpha = 0.55f), size = 15.dp,
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                output.deviceName ?: output.type.label, color = Color.White.copy(alpha = 0.55f),
                                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
        }
        val actionStrip: @Composable () -> Unit = {
            val liked = state.mediaId?.let { com.sonora.player.youtube.YtIds.statsId(it) ?: it.toLongOrNull() }?.let { it in favorites } == true
            ActionStrip(
                listOf(
                    DriveAction(if (liked) "Liked" else "Like", L.drawable.lucide_ic_heart, if (liked) Color(0xFFFF375F) else Color.White) {
                        vm.toggleFavoriteMedia(state.mediaId)
                    },
                    DriveAction("Voice", L.drawable.lucide_ic_mic) {
                        runCatching {
                            voice.launch(
                                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say a song, artist or mood"),
                            )
                        }
                    },
                    DriveAction("Always-On", L.drawable.lucide_ic_clock) { com.sonora.player.ui.aod.AlwaysOnActivity.open(context, drive = true) },
                    DriveAction("Maps", L.drawable.lucide_ic_navigation, onClick = openMaps),
                ),
            )

        }
        val landscape = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
        if (landscape) Row(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().displayCutoutPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        ) {
            // Left: the map (or the sky) under the top bar, as tall as the screen allows.
            Column(Modifier.weight(1.15f).fillMaxHeight()) {
                topBar()
                if (showMap) mapPane(Modifier.fillMaxWidth().weight(1f))
                else Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { skyHeader() }
            }
            Spacer(Modifier.width(18.dp))
            // Right: the song, the controls and the actions.
            Column(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp)) {
                nowPlaying(true)
                Spacer(Modifier.height(12.dp))
                ProgressLine(vm, bright)
                Transport(
                    playing = state.isPlaying, compact = true,
                    onPrevious = { conn.previous() }, onToggle = { conn.togglePlay() }, onNext = { conn.next() },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                actionStrip()
            }
        } else Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
            topBar()
            if (showMap) mapPane(Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp)) else skyHeader()

            nowPlaying(showMap)
            Spacer(Modifier.height(if (showMap) 12.dp else 20.dp))
            // Progress in the album's colours, like the player's seek bar.
            ProgressLine(vm, bright)

            // Transport: solid shapes, the play button a white disc.
            Transport(
                playing = state.isPlaying, compact = showMap,
                onPrevious = { conn.previous() }, onToggle = { conn.togglePlay() }, onNext = { conn.next() },
                modifier = Modifier.fillMaxWidth().then(if (showMap) Modifier.height(140.dp) else Modifier.weight(1f)),
            )


            actionStrip()

            // One-tap music for the road.
            val mixes = buildList {
                feed.crossApp?.let { add(it) }
                addAll(feed.dailyMixes)
                feed.discover?.let { add(it) }
            }
            if (mixes.isNotEmpty() && !showMap) {
                Text(
                    "FOR THE ROAD", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
                )
                LazyRow(contentPadding = PaddingValues(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(mixes, key = { it.id }) { m ->
                        Row(
                            Modifier.height(76.dp).glassPill(RoundedCornerShape(18.dp))
                                .clickable { vm.playTracks(m.tracks) }.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Artwork(m.covers.firstOrNull(), Modifier.fillMaxHeight().aspectRatio(1f), RoundedCornerShape(11.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(m.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(end = 10.dp))
                        }
                    }
                }
            } else Spacer(Modifier.height(14.dp))
        }
        if (whereTo) WhereToSheet(appSettings.tomtomKey.ifBlank { com.sonora.player.BuildConfig.TOMTOM_KEY }.ifBlank { null }) { whereTo = false }
    }
}

/** The song's progress, updated once a second here only (not by redrawing all of Driving mode). */
@Composable
private fun ProgressLine(vm: MainViewModel, colors: List<Color>) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val progress by produceState(0f, state.mediaId, state.isPlaying, state.durationMs) {
        while (true) {
            value = if (state.durationMs > 0) (conn.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
            delay(1000)
        }
    }
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.15f))) {
        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Brush.horizontalGradient(colors)))
    }
}

/** Shown on the map when Radioly only has your approximate location: no speed, and the map can't follow you. */
@Composable
private fun PreciseLocationChip(onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFFFFC233)).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LIcon(L.drawable.lucide_ic_navigation, null, tint = Color.Black, size = 18.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            "Turn on precise location for your speed and the live map", color = Color.Black,
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
        )
    }
}

/** The four transport shapes, drawn solid (filled, softly rounded) rather than as outline icons. */
internal enum class Glyph { PLAY, PAUSE, NEXT, PREVIOUS }

@Composable
internal fun GlyphShape(kind: Glyph, color: Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val round = w * 0.07f
        val corners = androidx.compose.ui.graphics.drawscope.Stroke(round * 2, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        fun triangle(left: Float, right: Float, top: Float, bottom: Float, pointRight: Boolean) {
            val p = androidx.compose.ui.graphics.Path().apply {
                if (pointRight) { moveTo(left, top); lineTo(right, (top + bottom) / 2); lineTo(left, bottom) }
                else { moveTo(right, top); lineTo(left, (top + bottom) / 2); lineTo(right, bottom) }
                close()
            }
            // Filled, then stroked with round joins: a triangle with soft corners.
            drawPath(p, color)
            drawPath(p, color, style = corners)
        }
        when (kind) {
            Glyph.PLAY -> triangle(w * 0.24f, w * 0.86f, h * 0.14f, h * 0.86f, true)
            Glyph.PAUSE -> {
                val bw = w * 0.22f
                val r = androidx.compose.ui.geometry.CornerRadius(bw * 0.32f)
                drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.20f, h * 0.14f), androidx.compose.ui.geometry.Size(bw, h * 0.72f), r)
                drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.58f, h * 0.14f), androidx.compose.ui.geometry.Size(bw, h * 0.72f), r)
            }
            Glyph.NEXT, Glyph.PREVIOUS -> {
                val right = kind == Glyph.NEXT
                val bar = w * 0.11f
                if (right) {
                    triangle(w * 0.12f, w * 0.70f, h * 0.18f, h * 0.82f, true)
                    drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.76f, h * 0.16f), androidx.compose.ui.geometry.Size(bar, h * 0.68f), androidx.compose.ui.geometry.CornerRadius(bar / 2))
                } else {
                    triangle(w * 0.30f, w * 0.88f, h * 0.18f, h * 0.82f, false)
                    drawRoundRect(color, androidx.compose.ui.geometry.Offset(w * 0.13f, h * 0.16f), androidx.compose.ui.geometry.Size(bar, h * 0.68f), androidx.compose.ui.geometry.CornerRadius(bar / 2))
                }
            }
        }
    }
}

/** Tap feedback for the big controls: a quick springy shrink and a light tick, no ripple. */
@Composable
internal fun Modifier.pressable(label: String, onClick: () -> Unit): Modifier {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val k by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 0.88f else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 700f), label = "press",
    )
    val view = LocalView.current
    return this
        .graphicsLayer { scaleX = k; scaleY = k }
        .clickable(source, indication = null, onClickLabel = label) {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        }
}

/** Previous / play-pause / next: solid shapes, the play button a white disc with a soft shadow. */
@Composable
internal fun Transport(playing: Boolean, compact: Boolean, onPrevious: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit, modifier: Modifier) {
    val disc = if (compact) 104.dp else 128.dp
    val side = if (compact) 40.dp else 48.dp
    Row(modifier, horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(side * 2).pressable("Previous", onPrevious), contentAlignment = Alignment.Center) {
            GlyphShape(Glyph.PREVIOUS, Color.White, Modifier.size(side))
        }
        Box(
            Modifier.size(disc).pressable("Play or pause", onToggle)
                .graphicsLayer { shadowElevation = 20.dp.toPx(); shape = CircleShape; clip = true }
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            GlyphShape(if (playing) Glyph.PAUSE else Glyph.PLAY, Color(0xFF0B0B0F), Modifier.size(disc * 0.40f))
        }
        Box(Modifier.size(side * 2).pressable("Next", onNext), contentAlignment = Alignment.Center) {
            GlyphShape(Glyph.NEXT, Color.White, Modifier.size(side))
        }
    }
}

/**
 * The top bar as one piece of dark glass, like a car's search bar: leave on the left, where you're going in the
 * middle (tap to search), Map mode on the right, split by hairlines.
 */
@Composable
private fun DriveTopBar(title: String, subtitle: String?, searchable: Boolean, onExit: () -> Unit, onSearch: () -> Unit, onMap: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).height(58.dp).clip(shape)
            .background(Color.Black.copy(alpha = 0.40f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.fillMaxHeight().width(60.dp).pressable("Exit driving mode", onExit), contentAlignment = Alignment.Center) {
            LIcon(L.drawable.lucide_ic_chevron_down, null, tint = Color.White, size = 24.dp)
        }
        Box(Modifier.width(1.dp).height(26.dp).background(Color.White.copy(alpha = 0.14f)))
        Row(
            Modifier.weight(1f).fillMaxHeight().then(if (searchable) Modifier.clickable(onClick = onSearch) else Modifier).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LIcon(if (searchable) L.drawable.lucide_ic_search else L.drawable.lucide_ic_car, null, tint = Color.White.copy(alpha = 0.7f), size = 18.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitle?.let { Text(it, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Box(Modifier.width(1.dp).height(26.dp).background(Color.White.copy(alpha = 0.14f)))
        Box(Modifier.fillMaxHeight().width(60.dp).pressable("Map mode", onMap), contentAlignment = Alignment.Center) {
            LIcon(L.drawable.lucide_ic_map, null, tint = Color.White, size = 22.dp)
        }
    }
}

/** One action in the bottom bar. */
private class DriveAction(val label: String, val icon: Int, val tint: Color = Color.White, val onClick: () -> Unit)

/** The actions as one segmented strip of glass (not four separate cards): icon over a small label, hairlines between. */
@Composable
private fun ActionStrip(items: List<DriveAction>) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier.fillMaxWidth().height(76.dp).clip(shape)
            .background(Color.Black.copy(alpha = 0.32f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, a ->
            if (i > 0) Box(Modifier.width(1.dp).height(30.dp).background(Color.White.copy(alpha = 0.10f)))
            Column(
                Modifier.weight(1f).fillMaxHeight().pressable(a.label, a.onClick),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                LIcon(a.icon, null, tint = a.tint, size = 24.dp)
                Spacer(Modifier.height(6.dp))
                Text(
                    a.label, color = if (a.tint == Color.White) Color.White.copy(alpha = 0.85f) else a.tint,
                    fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
                )
            }
        }
    }
}

/** What the floating Map-mode window shows: artwork, title and progress (controls are the window's buttons). */
@Composable
fun MapModeWindow(vm: MainViewModel) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val progress by produceState(0f, state.mediaId, state.isPlaying, state.durationMs) {
        while (true) {
            value = if (state.durationMs > 0) (conn.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
            delay(1000)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Artwork(state.artUri, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
            Text(state.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(state.artist, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.25f))) {
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color.White))
            }
        }
    }
}
