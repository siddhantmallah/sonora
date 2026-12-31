package com.sonora.player.ui.recap

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.accessibility.AccessibilityManager
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.sonora.player.R
import com.sonora.player.data.Recap
import com.sonora.player.data.RecapArtist
import com.sonora.player.data.RecapEngine
import com.sonora.player.data.RecapSong
import com.sonora.player.data.Track
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.bounceClick
import com.sonora.player.ui.fluid.LiquidRevealShape
import com.sonora.player.ui.fluid.LocalPulse
import com.sonora.player.ui.player.rememberArtPalette
import com.sonora.player.ui.theme.Brand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import com.composables.icons.lucide.R as L

/*
 * Your yearly Recap: the year in music as a run of full-screen stories, like the year-end recaps other apps do.
 *
 * It opens only when you tap "Show your Yearly Recap" (Home's December card, or the banner on Replay), and nothing
 * plays unless you ask: the first slide offers "Play with sound" or a silent "Start". With sound, each slide plays a
 * song of its own through the normal player (the top artist's favourite on the artist slide, the busiest month's on
 * the month slide…), starting a little way in, with the top songs queued behind so the music carries on. Slides move on by themselves every few seconds; tap the right side for the next one, the left for
 * the one before, hold anywhere to pause, and swipe down (or Back) to close. Every slide, and the summary card at
 * the end, can be shared as a picture with Radioly's name on it.
 *
 * The numbers are worked out once, off the main thread, when the page opens ([MainViewModel.yearRecap]); while the
 * Recap is closed nothing about it runs at all. With the phone's animations turned off, things simply fade in.
 */

/** How long a slide stays before the next one comes in. */
private const val SLIDE_MS = 7_000f

private enum class Slide {
    INTRO, MINUTES, SONG, TOP_SONGS, ON_REPEAT, ARTIST, TOP_ARTISTS, HOURS, WEEK, MONTHS, SEASONS, STREAK, DISCOVERIES,
    SOURCES, PERSONALITY, OUTRO,
}

/** The Recap, its top songs ready to play, and a playable track for every song a slide plays (by [RecapSong.key]). */
@Immutable
private data class RecapData(val recap: Recap, val tracks: List<Track>, val byKey: Map<String, Track>)

/** "How you listened" has something to say: more than one source, or songs that were new this year. */
private fun hasSources(r: Recap) = r.sources.size >= 2 || (r.historyBefore && r.newSongs > 0)

/** Only the slides there's something to say on: a short year gets a short Recap, never an empty slide. */
private fun slidesFor(r: Recap): List<Slide> = buildList {
    add(Slide.INTRO)
    add(Slide.MINUTES)
    if (r.songOfTheYear != null) add(Slide.SONG)
    if (r.topSongs.size >= 2) add(Slide.TOP_SONGS)
    if (r.onRepeat != null) add(Slide.ON_REPEAT)
    if (r.topArtists.isNotEmpty()) add(Slide.ARTIST)
    if (r.topArtists.size >= 2) add(Slide.TOP_ARTISTS)
    if (r.dayPart != null) add(Slide.HOURS)
    if (r.biggestDay != null && r.activeDays >= 3) add(Slide.WEEK)
    if (r.busiestMonth != null) add(Slide.MONTHS)
    if (r.seasons.count { it != null } >= 2) add(Slide.SEASONS)
    if (r.activeDays > 0) add(Slide.STREAK)
    if (r.newArtists > 0) add(Slide.DISCOVERIES)
    if (!r.empty && hasSources(r)) add(Slide.SOURCES)
    if (!r.empty) add(Slide.PERSONALITY)
    add(Slide.OUTRO)
}

/** The cover a slide takes its colours from. */
private fun artFor(s: Slide, r: Recap): String? = when (s) {
    Slide.INTRO, Slide.SONG, Slide.TOP_SONGS, Slide.OUTRO -> r.songOfTheYear?.art
    Slide.MINUTES, Slide.PERSONALITY -> r.topArtists.firstOrNull()?.art ?: r.songOfTheYear?.art
    Slide.ARTIST, Slide.TOP_ARTISTS -> r.topArtists.firstOrNull()?.art
    Slide.ON_REPEAT -> r.onRepeat?.song?.art ?: r.songOfTheYear?.art
    Slide.HOURS -> r.topSongs.getOrNull(1)?.art ?: r.songOfTheYear?.art
    Slide.WEEK -> r.biggestDay?.song?.art ?: r.topSongs.getOrNull(3)?.art ?: r.songOfTheYear?.art
    Slide.MONTHS -> r.topSongs.getOrNull(2)?.art ?: r.songOfTheYear?.art
    Slide.SEASONS -> r.seasons.lastOrNull { it != null }?.song?.art ?: r.songOfTheYear?.art
    Slide.STREAK -> r.firstSong?.art ?: r.songOfTheYear?.art
    Slide.DISCOVERIES -> r.discoveries.firstOrNull()?.art
    Slide.SOURCES -> r.bestFind?.art ?: r.topSongs.getOrNull(4)?.art ?: r.songOfTheYear?.art
}

/**
 * The song a slide plays with sound on: one that belongs to what it shows. Null keeps whatever is playing (the
 * intro, and the personality, which is about all of it).
 */
private fun songFor(s: Slide, r: Recap): RecapSong? = when (s) {
    Slide.INTRO, Slide.PERSONALITY -> null
    Slide.MINUTES, Slide.SONG, Slide.TOP_SONGS, Slide.OUTRO -> r.songOfTheYear
    Slide.ON_REPEAT -> r.onRepeat?.song
    Slide.ARTIST -> r.artistSong
    Slide.TOP_ARTISTS -> r.albumSong
    Slide.HOURS -> r.dayPartSong
    Slide.WEEK -> r.biggestDay?.song
    Slide.MONTHS -> r.monthSong
    Slide.SEASONS -> r.seasons.lastOrNull { it != null }?.song
    Slide.STREAK -> r.firstSong
    Slide.DISCOVERIES -> r.discoverySong
    Slide.SOURCES -> r.bestFind
}

/** Where a slide's song starts: about a third in (at most 45 s), past the intro, so it's a part you'd recognise. */
private fun startFor(track: Track, song: RecapSong?): Long {
    val d = max(track.durationMs, song?.event?.durationMs ?: 0L)
    return if (d >= 60_000L) min(d * 3 / 10, 45_000L) else 0L
}

/** What the soundtrack last started, and when (elapsed time), to tell your own pause from a song still loading. */
private class Soundtrack {
    var key: String? = null
    var at = 0L
    /** You asked for the music to carry on ("Play your top songs"), so closing the Recap leaves it playing. */
    var kept = false
}

/** Colours for slides without artwork, a different mood for each. */
private val moods = listOf(
    listOf(Brand.Violet, Brand.Pink, Brand.Coral),
    listOf(Color(0xFF0E7C86), Color(0xFF2B4FD8), Color(0xFF7CE0C3)),
    listOf(Brand.Gold, Brand.Coral, Brand.Pink),
    listOf(Brand.Indigo, Color(0xFF1A1240), Brand.Violet),
    listOf(Color(0xFFFF6B3D), Color(0xFF8A1C4A), Brand.Gold),
)

private val Ink = Color(0xFF0B0B10)

private fun artUri(s: String?): Uri? = s?.let { com.sonora.player.youtube.hiResThumb(it) }?.let(Uri::parse)

@Composable
fun RecapScreen(vm: MainViewModel, actions: UiActions) {
    val context = LocalContext.current
    // The phone's "remove animations": no movement beyond simple fades.
    val reduced = remember {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    // With TalkBack exploring the screen, slides wait for you instead of moving on while they're being read.
    val talkBack = remember {
        (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true
    }
    // null while counting; a failure leaves an empty-handed but working page rather than a crash.
    val data by produceState<Result<RecapData>?>(null) {
        value = runCatching {
            val r = vm.yearRecap()
            withContext(Dispatchers.Default) {
                // Every song a slide might play, made playable once, here, so switching songs costs nothing later.
                val songs = (r.topSongs + Slide.entries.mapNotNull { songFor(it, r) }).distinctBy { it.key }
                val byKey = songs.mapNotNull { s -> s.event?.let { e -> runCatching { vm.trackOf(e) }.getOrNull()?.let { s.key to it } } }.toMap()
                RecapData(r, r.topSongs.mapNotNull { byKey[it.key] }, byKey)
            }
        }
    }
    StoryBars()
    Box(Modifier.fillMaxSize().background(Ink)) {
        val d = data
        when {
            d == null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp)
                Spacer(Modifier.height(18.dp))
                Text("Putting your year together…", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyLarge)
            }
            d.isFailure -> Column(
                Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Your Recap didn't come together", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(10.dp))
                Text("Something went wrong reading your listening. Try again in a moment.", color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center)
                Spacer(Modifier.height(24.dp))
                Pill("Done", solid = true) { actions.back() }
            }
            else -> Stories(d.getOrThrow(), vm, actions, reduced, talkBack)
        }
    }
}

/** Light status- and navigation-bar icons over the dark stories, the screen kept awake; all put back on the way out. */
@Composable
private fun StoryBars() {
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        val w = (view.context as? Activity)?.window
        val c = w?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val status = c?.isAppearanceLightStatusBars
        val nav = c?.isAppearanceLightNavigationBars
        c?.isAppearanceLightStatusBars = false
        c?.isAppearanceLightNavigationBars = false
        onDispose {
            view.keepScreenOn = false
            if (status != null) c.isAppearanceLightStatusBars = status
            if (nav != null) c.isAppearanceLightNavigationBars = nav
        }
    }
    // Again once the page has poured in: the page underneath resets the icons when it leaves.
    LaunchedEffect(Unit) {
        delay(700)
        (view.context as? Activity)?.window?.let { w ->
            val c = androidx.core.view.WindowCompat.getInsetsController(w, view)
            c.isAppearanceLightStatusBars = false
            c.isAppearanceLightNavigationBars = false
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Stories(d: RecapData, vm: MainViewModel, actions: UiActions, reduced: Boolean, talkBack: Boolean) {
    val r = d.recap
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val slides = remember(r) { slidesFor(r) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    var started by rememberSaveable { mutableStateOf(false) }
    val at = index.coerceIn(0, slides.lastIndex)
    val slide = slides[at]
    // How far through this slide the timer is (0..1); read only while drawing the bars.
    val progress = remember { mutableFloatStateOf(0f) }
    var holding by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // Paused under the share sheet, or with the app in the background.
    val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)

    fun go(to: Int) {
        val t = to.coerceIn(0, slides.lastIndex)
        if (t > 0) started = true
        if (t != index) { index = t; progress.floatValue = 0f }
    }

    // A wave over the proximity sensor turns to the next story (instead of skipping the song) while the Recap is open.
    val owner = remember { Any() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        com.sonora.player.ui.fluid.AirGestures.waveOwner = owner
        onDispose { if (com.sonora.player.ui.fluid.AirGestures.waveOwner === owner) com.sonora.player.ui.fluid.AirGestures.waveOwner = null }
    }
    val goLatest by androidx.compose.runtime.rememberUpdatedState({ go(index + 1) })
    LaunchedEffect(Unit) {
        com.sonora.player.ui.fluid.AirGestures.events.collect { if (it == com.sonora.player.ui.fluid.AirGesture.WAVE) goLatest() }
    }

    // The soundtrack ("Play with sound" only): each slide plays its own song, switching as the slide changes. A song
    // that's already playing carries on; a slide with nothing playable keeps the current one. Silent "Start" plays nothing.
    var withSound by rememberSaveable { mutableStateOf(false) }
    val sound = remember { Soundtrack() }
    // The soundtrack belongs to the Recap: closing it stops the music it started (unless you chose to keep listening).
    val activity = androidx.activity.compose.LocalActivity.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            if (sound.key != null && !sound.kept && activity?.isChangingConfigurations != true) vm.c.playerConnection.pause()
        }
    }
    LaunchedEffect(at, withSound) {
        if (!withSound) return@LaunchedEffect
        // Nothing of the soundtrack has played yet: start with the top songs rather than wait for a playable slide.
        val song = songFor(slide, r)?.takeIf { it.key in d.byKey }
            ?: (if (sound.key == null) r.topSongs.firstOrNull { it.key in d.byKey } else null)
            ?: return@LaunchedEffect
        val track = d.byKey[song.key] ?: return@LaunchedEffect
        // Tapping quickly through several slides only plays where you stop.
        if (sound.key != null) delay(350)
        val p = vm.player.value
        // You paused it yourself (from the notification, say): the stories carry on quietly.
        if (sound.key != null && p.hasMedia && !p.isPlaying && !p.isBuffering && android.os.SystemClock.elapsedRealtime() - sound.at > 4_000) {
            withSound = false
            return@LaunchedEffect
        }
        // Already this song: let it carry on (unless it's just sitting paused from before the Recap opened).
        if (p.mediaId == track.key && (p.isPlaying || p.isBuffering || sound.key != null)) return@LaunchedEffect
        if (vm.playRecapSong(track, startFor(track, song), d.tracks)) {
            sound.key = track.key
            sound.at = android.os.SystemClock.elapsedRealtime()
        }
    }

    // The timer: counts this slide's seconds while nothing holds it, then moves on. It counts real time (frames),
    // not an animation, so the phone's animation speed can't make the slides race. The intro waits for a choice.
    val running = started && !holding && !dragging && !sharing && resumed && !talkBack && slide != Slide.INTRO
    LaunchedEffect(at, running) {
        if (!running) return@LaunchedEffect
        var last = 0L
        while (progress.floatValue < 1f) {
            withFrameNanos { now ->
                if (last != 0L) progress.floatValue = (progress.floatValue + (now - last) / 1_000_000f / SLIDE_MS).coerceAtMost(1f)
                last = now
            }
        }
        if (at < slides.lastIndex) go(at + 1)
    }

    val share: (GraphicsLayer, String) -> Unit = { layer, name ->
        if (!sharing) {
            sharing = true
            scope.launch {
                try { shareImage(context, layer, name) } finally { sharing = false }
            }
        }
    }

    // Colours: the slide's cover, turned a little each slide so neighbours with the same cover still differ.
    val fallback = moods[at % moods.size]
    val palette by rememberArtPalette(artUri(artFor(slide, r)), fallback)
    val colors = remember(palette, at) { palette.ifEmpty { fallback }.let { p -> List(3) { p[(it + at) % p.size] } } }

    val slideLayer = rememberGraphicsLayer()
    val cardLayer = rememberGraphicsLayer()
    val drag = remember { Animatable(0f) }
    val closeAt = with(LocalDensity.current) { 140.dp.toPx() }
    val chrome by androidx.compose.animation.core.animateFloatAsState(if (holding) 0f else 1f, tween(200), label = "recapChrome")

    Box(
        Modifier.fillMaxSize()
            // Swipe down to close: the stories follow your finger, shrinking a little, and go if pulled far enough.
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = {
                        dragging = false
                        if (drag.value > closeAt) actions.back() else scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f)) }
                    },
                    onDragCancel = { dragging = false; scope.launch { drag.animateTo(0f) } },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        scope.launch { drag.snapTo((drag.value + dy).coerceAtLeast(0f)) }
                    },
                )
            }
            .graphicsLayer {
                val d0 = drag.value
                if (d0 <= 0f) return@graphicsLayer
                translationY = d0 * 0.6f
                val s = 1f - (d0 / size.height).coerceIn(0f, 1f) * 0.12f
                scaleX = s; scaleY = s
                clip = true
                shape = RoundedCornerShape(28.dp)
            },
    ) {
        // Everything in here (backdrop, slide, Radioly's name) is what a shared slide looks like.
        Box(
            Modifier.fillMaxSize().drawWithContent {
                slideLayer.record { this@drawWithContent.drawContent() }
                drawLayer(slideLayer)
            },
        ) {
            Backdrop(colors, animate = !reduced)
            // Tap zones: the left third goes back, the rest goes on; holding either pauses.
            Row(Modifier.fillMaxSize()) {
                TapZone(Modifier.weight(0.3f).fillMaxHeight(), "Previous slide", { holding = it }) { go(at - 1) }
                TapZone(Modifier.weight(0.7f).fillMaxHeight(), "Next slide", { holding = it }) { go(at + 1) }
            }
            AnimatedContent(
                targetState = at,
                transitionSpec = {
                    val forward = targetState > initialState
                    if (reduced) fadeIn(tween(250)) togetherWith fadeOut(tween(200))
                    else (fadeIn(tween(380, delayMillis = 80)) + scaleIn(tween(460), initialScale = if (forward) 0.92f else 1.06f)) togetherWith
                        (fadeOut(tween(220)) + scaleOut(tween(320), targetScale = if (forward) 1.06f else 0.92f))
                },
                label = "recapSlide",
                // Read out when a slide changes, so TalkBack users hear each one as they move through.
                modifier = Modifier.fillMaxSize().semantics { liveRegion = LiveRegionMode.Polite },
            ) { i ->
                Box(
                    Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(top = 64.dp, bottom = 64.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when (slides[i]) {
                        Slide.INTRO -> IntroSlide(r, d.byKey.isNotEmpty(), reduced,
                            onSound = { sound.key = null; sound.kept = false; withSound = true; go(1) }, onStart = { withSound = false; go(1) })
                        Slide.MINUTES -> MinutesSlide(r, reduced)
                        Slide.SONG -> SongSlide(r, reduced)
                        Slide.TOP_SONGS -> TopSongsSlide(r, reduced)
                        Slide.ON_REPEAT -> OnRepeatSlide(r, reduced)
                        Slide.ARTIST -> ArtistSlide(r, reduced)
                        Slide.TOP_ARTISTS -> TopArtistsSlide(r, reduced)
                        Slide.HOURS -> HoursSlide(r, reduced)
                        Slide.WEEK -> WeekSlide(r, reduced)
                        Slide.MONTHS -> MonthsSlide(r, reduced)
                        Slide.SEASONS -> SeasonsSlide(r, reduced)
                        Slide.STREAK -> StreakSlide(r, reduced)
                        Slide.DISCOVERIES -> DiscoveriesSlide(r, reduced)
                        Slide.SOURCES -> SourcesSlide(r, reduced)
                        Slide.PERSONALITY -> PersonalitySlide(r, reduced)
                        Slide.OUTRO -> OutroSlide(
                            r, reduced, cardLayer, canPlay = d.tracks.isNotEmpty(),
                            onPlay = { sound.kept = true; vm.playTracks(d.tracks) },
                            onShare = { share(cardLayer, "sonora-recap-${r.year}.png") },
                            onDone = { actions.back() },
                        )
                    }
                }
            }
            Wordmark(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp))
        }

        // ---- The top bar: one segment per slide, then share and close. It steps aside while you hold.
        Column(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
                .graphicsLayer { alpha = chrome },
        ) {
            Segments(slides.size, at, progress)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SonoraLogo(40.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Your ${r.year} Recap", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                RoundIcon(L.drawable.lucide_ic_share_2, "Share this slide") { share(slideLayer, "sonora-recap-${r.year}-${at + 1}.png") }
                Spacer(Modifier.width(6.dp))
                RoundIcon(L.drawable.lucide_ic_x, "Close Recap") { actions.back() }
            }
        }
    }
}

// ------------------------------------------------------------------ the frame around the slides

/** One bar per slide: done ones full, this one filling as its time runs, the rest waiting. */
@Composable
private fun Segments(count: Int, index: Int, progress: State<Float>) {
    Canvas(
        Modifier.fillMaxWidth().height(3.dp).clearAndSetSemantics { contentDescription = "Slide ${index + 1} of $count" },
    ) {
        val gap = 4.dp.toPx()
        val w = (size.width - gap * (count - 1)) / count
        val h = size.height
        val rtl = layoutDirection == LayoutDirection.Rtl
        for (k in 0 until count) {
            val x = if (rtl) size.width - (k + 1) * w - k * gap else k * (w + gap)
            drawRoundRect(Color.White.copy(alpha = 0.3f), Offset(x, 0f), Size(w, h), CornerRadius(h / 2))
            val f = when { k < index -> 1f; k == index -> progress.value; else -> 0f }
            if (f > 0f) drawRoundRect(Color.White, Offset(if (rtl) x + w * (1 - f) else x, 0f), Size(w * f, h), CornerRadius(h / 2))
        }
    }
}

/** An invisible half of the screen you tap (or hold) to move through the stories, named for TalkBack. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TapZone(modifier: Modifier, label: String, onHold: (Boolean) -> Unit, onTap: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    LaunchedEffect(pressed) { onHold(pressed) }
    Box(
        modifier
            // A long press only pauses: letting go carries on from there instead of skipping ahead.
            .combinedClickable(
                interactionSource = source, indication = null, role = Role.Button,
                onClickLabel = label, onLongClickLabel = "Pause", onLongClick = {}, onClick = onTap,
            )
            .semantics { contentDescription = label },
    )
}

@Composable
private fun RoundIcon(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).bounceClick(label, rippleColor = Color.White, shape = CircleShape, onClick = onClick)
            .background(Color.White.copy(alpha = 0.14f), CircleShape),
        contentAlignment = Alignment.Center,
    ) { LIcon(icon, label, tint = Color.White, size = 18.dp) }
}

/** Radioly's sun, drawn from the launcher icon's own layers (the middle of the adaptive icon, as the launcher shows it). */
@Composable
internal fun SonoraLogo(size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.28f))) {
        val zoom = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.5f; scaleY = 1.5f }
        Image(painterResource(R.drawable.ic_launcher_background), null, zoom, contentScale = ContentScale.Crop)
        Image(painterResource(R.drawable.ic_launcher_foreground), null, zoom, contentScale = ContentScale.Fit)
    }
}

/** The logo and the name, at the foot of every slide (and so on every shared picture). */
@Composable
private fun Wordmark(modifier: Modifier = Modifier) {
    Row(modifier.clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
        SonoraLogo(36.dp)
        Spacer(Modifier.width(10.dp))
        Text("Radioly", color = Color.White.copy(alpha = 0.95f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, maxLines = 1)
    }
}

/**
 * The liquid backdrop: the slide's colours as soft fields drifting slowly (the same fields as Home's "Right now"
 * card), swelling a touch with the music when it's playing. Drawn at quarter size and scaled up, like the player's
 * background, so a full screen of gradients stays cheap. Still (only fading between slides) without animations.
 */
@Composable
private fun Backdrop(colors: List<Color>, animate: Boolean) {
    val c0 by animateColorAsState(colors[0], tween(900), label = "recapC0")
    val c1 by animateColorAsState(colors.getOrElse(1) { colors[0] }, tween(900), label = "recapC1")
    val c2 by animateColorAsState(colors.getOrElse(2) { colors[0] }, tween(900), label = "recapC2")
    val baseTarget = remember(colors) { lerp(colors.minBy { it.luminance() }, Color.Black, 0.62f) }
    val base by animateColorAsState(baseTarget, tween(900), label = "recapBase")
    val drift = remember { mutableFloatStateOf(0f) }
    val pulse = LocalPulse.current
    if (animate) LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last == 0L) last = now
                // ~30 updates a second is plenty for a slow drift.
                if (now - last >= 33_000_000L) {
                    // One turn every 18 s; wraps at 20π, where every field's cycle lines up (no jump).
                    drift.floatValue = (drift.floatValue + (now - last) / 18e9f * (2 * PI).toFloat()) % (20 * PI).toFloat()
                    last = now
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(base)) {
        Canvas(
            Modifier.fillMaxSize(0.25f).graphicsLayer {
                scaleX = 4f; scaleY = 4f
                transformOrigin = TransformOrigin(0f, 0f)
                compositingStrategy = CompositingStrategy.Offscreen
            },
        ) {
            val phase = drift.floatValue
            val level = if (pulse.enabled) pulse.level.floatValue else 0f
            val w = size.width
            val h = size.height
            drawRect(base)
            listOf(c0, c1, c2).forEachIndexed { i, c ->
                val a = phase + i * 2.1f
                val center = Offset(w * (0.5f + 0.4f * cos(a * (1 + i * 0.5f))), h * (0.45f + 0.36f * sin(a * (1.3f + i * 0.4f))))
                val r = max(w, h) * (0.62f - i * 0.08f) * (1f + 0.1f * level)
                drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.8f), c.copy(alpha = 0.2f), Color.Transparent), center, r), r, center)
            }
            // A veil so white words always read, deepest at the top and bottom where the bar and name sit.
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Black.copy(alpha = 0.12f), Color.Black.copy(alpha = 0.5f))))
        }
    }
}

// ------------------------------------------------------------------ motion helpers

/** 0 → 1 a moment after the slide appears (a spring that overshoots a touch; a short fade without animations). */
@Composable
private fun appear(delayMs: Int, reduced: Boolean): State<Float> {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (!reduced) delay(delayMs.toLong())
        a.animateTo(1f, if (reduced) tween(300) else spring(dampingRatio = 0.72f, stiffness = 120f))
    }
    return a.asState()
}

/** Comes in with [p]: fades in while moving up from [dy] (or across from [dx]); just fades without animations. */
private fun Modifier.enter(p: State<Float>, reduced: Boolean, dy: Dp = 36.dp, dx: Dp = 0.dp): Modifier = graphicsLayer {
    val v = p.value
    alpha = v.coerceIn(0f, 1f)
    if (!reduced) {
        translationY = (1f - v) * dy.toPx()
        translationX = (1f - v) * dx.toPx()
    }
}

/** Artwork flying in: from small, low and tilted, up into place. */
private fun Modifier.flyIn(p: State<Float>, reduced: Boolean, tilt: Float = -10f): Modifier = graphicsLayer {
    val v = p.value
    alpha = (v * 1.6f).coerceIn(0f, 1f)
    if (!reduced) {
        val s = 0.55f + 0.45f * v
        scaleX = s; scaleY = s
        translationY = (1f - v) * 220.dp.toPx()
        rotationZ = (1f - v) * tilt
    }
}

/** A big number counting up from zero (shown whole straight away without animations). TalkBack reads the total. */
@Composable
private fun BigCount(value: Long, reduced: Boolean, modifier: Modifier = Modifier, centered: Boolean = false, delayMs: Long = 250) {
    val nf = remember { NumberFormat.getIntegerInstance() }
    val final = remember(value) { nf.format(value) }
    val shown = remember { Animatable(if (reduced) value.toFloat() else 0f) }
    LaunchedEffect(value) {
        if (reduced) { shown.snapTo(value.toFloat()); return@LaunchedEffect }
        delay(delayMs)
        shown.animateTo(value.toFloat(), tween(if (value < 20) 900 else 1700, easing = FastOutSlowInEasing))
    }
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart) {
        // As big as fits the width: short numbers huge, long ones still on one line.
        val size = (maxWidth.value / (final.length.coerceAtLeast(2) * 0.62f)).coerceIn(44f, 124f).sp
        Text(
            nf.format(shown.value.roundToLong().coerceIn(0L, value)), color = Color.White,
            style = MaterialTheme.typography.displayLarge, fontSize = size, lineHeight = size, fontWeight = FontWeight.Black,
            maxLines = 1, modifier = Modifier.clearAndSetSemantics { contentDescription = final },
        )
    }
}

/** A cover. Drawn from a software bitmap, so a shared slide can be turned into a picture on every Android version. */
@Composable
private fun Cover(art: String?, modifier: Modifier, shape: Shape = RoundedCornerShape(12.dp), @DrawableRes fallback: Int = L.drawable.lucide_ic_music) {
    val context = LocalContext.current
    val uri = remember(art) { artUri(art) }
    Box(modifier.clip(shape).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        LIcon(fallback, null, tint = Color.White.copy(alpha = 0.6f))
        if (uri != null) AsyncImage(
            model = remember(uri) { ImageRequest.Builder(context).data(uri).allowHardware(false).build() },
            contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
        )
    }
}

/** The stories' buttons: a white pill for the main choice, glass for the other. */
@Composable
private fun Pill(text: String, solid: Boolean, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, onClick: () -> Unit) {
    val fg = if (solid) Color.Black else Color.White
    Row(
        modifier.heightIn(min = 50.dp)
            .bounceClick(rippleColor = fg, bounded = true, scaleDown = 0.95f, shape = RoundedCornerShape(50), onClick = onClick)
            .background(if (solid) Color.White else Color.White.copy(alpha = 0.16f))
            .border(0.8.dp, Color.White.copy(alpha = if (solid) 0f else 0.3f), RoundedCornerShape(50))
            .padding(horizontal = 22.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { LIcon(icon, null, tint = fg, size = 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, color = fg, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

// ------------------------------------------------------------------ words

private val Dim = Color.White.copy(alpha = 0.82f)

@Composable
private fun Lead(text: String, p: State<Float>, reduced: Boolean, modifier: Modifier = Modifier, center: Boolean = false) = Text(
    text, color = Dim, style = MaterialTheme.typography.titleLarge, textAlign = if (center) TextAlign.Center else TextAlign.Start,
    modifier = modifier.enter(p, reduced),
)

@Composable
private fun Headline(text: String, p: State<Float>, reduced: Boolean, modifier: Modifier = Modifier, center: Boolean = false, big: Boolean = false) = Text(
    text, color = Color.White,
    style = if (big) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineLarge,
    fontWeight = FontWeight.Black, textAlign = if (center) TextAlign.Center else TextAlign.Start,
    maxLines = 3, overflow = TextOverflow.Ellipsis,
    modifier = modifier.semantics { heading() }.enter(p, reduced, dy = 44.dp),
)

@Composable
private fun Body(text: String, p: State<Float>, reduced: Boolean, modifier: Modifier = Modifier, center: Boolean = false) = Text(
    text, color = Dim, style = MaterialTheme.typography.bodyLarge, textAlign = if (center) TextAlign.Center else TextAlign.Start,
    modifier = modifier.enter(p, reduced, dy = 20.dp),
)

private fun plural(n: Number, one: String, many: String) = "${NumberFormat.getIntegerInstance().format(n)} ${if (n.toLong() == 1L) one else many}"

private fun dayMonth(t: Long): String {
    val locale = Locale.getDefault()
    return SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale).format(Date(t))
}

private fun hourName(h: Int, is24: Boolean): String {
    val locale = Locale.getDefault()
    val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, 0) }
    return SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, if (is24) "Hm" else "ha"), locale).format(c.time)
}

private fun monthName(year: Int, m: Int): String =
    SimpleDateFormat("LLLL", Locale.getDefault()).format(Calendar.getInstance().apply { clear(); set(year, m, 1) }.time)

private fun monthShort(year: Int, m: Int): String =
    SimpleDateFormat("LLL", Locale.getDefault()).format(Calendar.getInstance().apply { clear(); set(year, m, 1) }.time)

/** A day of the week ([dow] as in Calendar, 1 = Sunday) in the phone's language: "EEEE" Monday, "EEEEE" M. */
private fun weekday(dow: Int, pattern: String): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, dow) }.time)

/** Where a listen came from, as the "How you listened" slide names it. */
private fun sourceLabel(s: String) = when (s) {
    "On this phone" -> "Songs on your phone"
    else -> s
}

/** "under a minute", "25 minutes", "2 hours", "3 h 20 min". */
private fun duration(minutes: Float): String {
    val m = minutes.roundToInt()
    return when {
        m < 1 -> "under a minute"
        m < 60 -> plural(m, "minute", "minutes")
        m % 60 == 0 -> plural(m / 60, "hour", "hours")
        else -> "${m / 60} h ${m % 60} min"
    }
}

// ------------------------------------------------------------------ the slides

@Composable
private fun IntroSlide(r: Recap, canPlay: Boolean, reduced: Boolean, onSound: () -> Unit, onStart: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), verticalArrangement = Arrangement.Center) {
        val arts = r.topSongs.take(5).map { it.art }
        if (arts.isNotEmpty()) CoverFan(arts, reduced, Modifier.fillMaxWidth().height(190.dp))
        else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Box(Modifier.flyIn(appear(100, reduced), reduced)) { SonoraLogo(112.dp) } }
        Spacer(Modifier.height(36.dp))
        Headline("Your ${r.year}\nin music", appear(250, reduced), reduced, big = true)
        Spacer(Modifier.height(14.dp))
        Body(
            when {
                r.empty -> "Radioly didn't hear much from you this year, so this one is short. Here's what there is."
                r.sparse -> "It was a quiet year in Radioly, so this one is short. Every listen is in here."
                else -> "What you played, when you played it, and who you kept coming back to."
            },
            appear(450, reduced), reduced,
        )
        Spacer(Modifier.height(30.dp))
        val buttons = appear(650, reduced)
        Column(Modifier.fillMaxWidth().enter(buttons, reduced), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (canPlay) Pill("Play with sound", solid = true, modifier = Modifier.fillMaxWidth(), icon = L.drawable.lucide_ic_volume_2, onClick = onSound)
            Pill("Start", solid = !canPlay, modifier = Modifier.fillMaxWidth(), onClick = onStart)
        }
    }
}

/** Your top covers flying in from below and settling into a fan. */
@Composable
private fun CoverFan(arts: List<String?>, reduced: Boolean, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val cover = min(maxHeight.value * 0.82f, maxWidth.value * 0.42f).dp
        // Where each cover sits: the song of the year (0) in the middle, the next ones fanning out to either side.
        val slots = listOf(0f, -1f, 1f, -2f, 2f)
        // Drawn outermost first, so the song of the year lands last, on top; the outer ones fly in first.
        arts.indices.reversed().forEach { i ->
            val slot = slots.getOrElse(i) { 0f }
            val p = appear(120 + (arts.size - 1 - i) * 110, reduced)
            Cover(
                arts[i],
                Modifier.offset(x = (slot * cover.value * 0.42f).dp, y = (kotlin.math.abs(slot) * 10f).dp)
                    .flyIn(p, reduced, tilt = -slot * 14f - 8f)
                    .graphicsLayer { if (!reduced) rotationZ = slot * 7f }
                    .size(cover),
                RoundedCornerShape(14.dp),
            )
        }
    }
}

@Composable
private fun MinutesSlide(r: Recap, reduced: Boolean) {
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), verticalArrangement = Arrangement.Center) {
        if (r.empty) {
            Headline("A quiet year", appear(100, reduced), reduced)
            Spacer(Modifier.height(14.dp))
            Body(
                "Radioly hasn't heard you play anything in ${r.year} yet. Play a few songs and come back: your Recap fills in as you listen.",
                appear(300, reduced), reduced,
            )
            return@Column
        }
        Lead("This year you listened for", appear(80, reduced), reduced)
        BigCount(r.minutes, reduced, Modifier.enter(appear(180, reduced), reduced))
        Text(
            if (r.minutes == 1L) "minute" else "minutes", color = Color.White, style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold, modifier = Modifier.enter(appear(280, reduced), reduced),
        )
        Spacer(Modifier.height(18.dp))
        val days = r.minutes / 1440
        val hours = r.minutes / 60
        Body(
            when {
                days >= 2 -> "That's more than $days whole days of music."
                hours >= 2 -> "That's about $hours hours of music."
                r.minutes >= 1 -> "Short and sweet, and every minute of it counted."
                else -> "Short listens, but every one of them is here."
            },
            appear(if (reduced) 0 else 1500, reduced), reduced,
        )
        Spacer(Modifier.height(22.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(plural(r.plays, "play", "plays"), plural(r.songs, "song", "songs"), plural(r.artists, "artist", "artists"))
                .forEachIndexed { i, s -> Chip(s, Modifier.enter(appear(1700 + i * 120, reduced), reduced, dy = 16.dp)) }
        }
        // (Where it came from has its own slide now, "How you listened".)
    }
}

@Composable
private fun Chip(text: String, modifier: Modifier = Modifier) = Text(
    text, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1,
    modifier = modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.16f)).padding(horizontal = 12.dp, vertical = 7.dp),
)

@Composable
private fun SongSlide(r: Recap, reduced: Boolean) {
    val s = r.songOfTheYear ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cover = min(maxWidth.value * 0.74f, maxHeight.value * 0.44f).coerceAtLeast(120f).dp
        Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Lead("Your song of the year", appear(80, reduced), reduced, center = true)
            Spacer(Modifier.height(22.dp))
            Cover(s.art, Modifier.flyIn(appear(220, reduced), reduced).size(cover), RoundedCornerShape(22.dp))
            Spacer(Modifier.height(24.dp))
            Headline(s.title, appear(520, reduced), reduced, center = true)
            Text(
                s.artist, color = Dim, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.enter(appear(620, reduced), reduced),
            )
            Spacer(Modifier.height(16.dp))
            Body(
                if (s.plays >= 2) {
                    "You played it ${s.plays} times" + (if (s.minutes > 0) ", ${plural(s.minutes, "minute", "minutes")} in all" else "") +
                        ". It first came on ${dayMonth(s.firstAt)}."
                } else "One play, and it was enough.",
                appear(820, reduced), reduced, center = true,
            )
        }
    }
}

@Composable
private fun TopSongsSlide(r: Recap, reduced: Boolean) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
        Headline("Your top songs", appear(80, reduced), reduced)
        Spacer(Modifier.height(20.dp))
        r.topSongs.take(5).forEachIndexed { i, s ->
            RankRow(i + 1, s.art, s.title, s.artist, plural(s.plays, "play", "plays"), RoundedCornerShape(10.dp),
                Modifier.enter(appear(220 + i * 140, reduced), reduced, dy = 0.dp, dx = 70.dp))
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun RankRow(rank: Int, art: String?, title: String, sub: String, trailing: String, shape: Shape, modifier: Modifier, @DrawableRes fallback: Int = L.drawable.lucide_ic_music) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("$rank", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black, modifier = Modifier.width(38.dp), maxLines = 1)
        Cover(art, Modifier.size(58.dp), shape, fallback)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, color = Dim, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text(trailing, color = Dim, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
private fun ArtistSlide(r: Recap, reduced: Boolean) {
    val a = r.topArtists.firstOrNull() ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val photo = min(maxWidth.value * 0.62f, maxHeight.value * 0.4f).coerceAtLeast(110f).dp
        Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Lead("Your top artist was", appear(80, reduced), reduced, center = true)
            Spacer(Modifier.height(24.dp))
            Box(contentAlignment = Alignment.Center) {
                if (!reduced) Ripples(photo)
                Cover(a.art, Modifier.flyIn(appear(220, reduced), reduced, tilt = 0f).size(photo), CircleShape, L.drawable.lucide_ic_mic_vocal)
            }
            Spacer(Modifier.height(26.dp))
            Headline(a.name, appear(520, reduced), reduced, center = true, big = true)
            Spacer(Modifier.height(6.dp))
            Text(
                "${plural(a.minutes, "minute", "minutes")} · ${plural(a.plays, "play", "plays")}", color = Dim,
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.enter(appear(640, reduced), reduced),
            )
            val pct = (a.share * 100).roundToInt()
            // How loyal: their share of your time, and in how many months you came back to them.
            val loyal = when {
                r.monthsSoFar < 3 || r.topArtistMonths < 2 -> null
                r.topArtistMonths >= r.monthsSoFar -> "Not one month went by without them."
                else -> "You came back to them in ${r.topArtistMonths} of the ${r.monthsSoFar} months."
            }
            val line = listOfNotNull(
                if (pct >= 1 && r.topArtists.size > 1) "That's $pct% of all the time you spent with artists this year." else null,
                loyal,
            ).joinToString(" ")
            if (line.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Body(line, appear(820, reduced), reduced, center = true)
            }
        }
    }
}

/** Soft rings spreading out from the artist's photo, like sound. */
@Composable
private fun Ripples(diameter: Dp) {
    val t = rememberInfiniteTransition(label = "recapRipples")
    val k by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "ripple")
    Canvas(Modifier.size(diameter * 1.6f)) {
        val base = diameter.toPx() / 2
        for (j in 0 until 3) {
            val f = (k + j / 3f) % 1f
            drawCircle(Color.White.copy(alpha = 0.22f * (1f - f)), radius = base * (1f + 0.6f * f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
        }
    }
}

@Composable
private fun TopArtistsSlide(r: Recap, reduced: Boolean) {
    val nf = remember { NumberFormat.getIntegerInstance() }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
        Headline("Your top artists", appear(80, reduced), reduced)
        Spacer(Modifier.height(20.dp))
        r.topArtists.take(5).forEachIndexed { i, a ->
            RankRow(i + 1, a.art, a.name, "", "${nf.format(a.minutes)} min", CircleShape,
                Modifier.enter(appear(220 + i * 140, reduced), reduced, dy = 0.dp, dx = 70.dp), L.drawable.lucide_ic_mic_vocal)
            Spacer(Modifier.height(10.dp))
        }
        r.topAlbum?.let { al ->
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().enter(appear(1000, reduced), reduced).clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.12f)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(al.art, Modifier.size(52.dp), RoundedCornerShape(8.dp), L.drawable.lucide_ic_disc_3)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(al.title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(al.artist, "your most played album, ${plural(al.plays, "play", "plays")}").filter { it.isNotBlank() }.joinToString(" · "),
                        color = Dim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun HoursSlide(r: Recap, reduced: Boolean) {
    val part = r.dayPart ?: return
    val context = LocalContext.current
    val is24 = remember { android.text.format.DateFormat.is24HourFormat(context) }
    val peak = r.peakHour
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
        Lead(if (part.title.first().lowercaseChar() in "aeiou") "You're an" else "You're a", appear(80, reduced), reduced)
        Headline(part.title, appear(200, reduced), reduced, big = true)
        Spacer(Modifier.height(12.dp))
        Body(part.line, appear(380, reduced), reduced)
        Spacer(Modifier.height(26.dp))
        val grow = remember { Animatable(if (reduced) 1f else 0f) }
        LaunchedEffect(Unit) { if (!reduced) { delay(500); grow.animateTo(1f, tween(1300, easing = FastOutSlowInEasing)) } }
        val peakText = peak?.let { "You listened most around ${hourName(it, is24)}." }
        Bars(
            r.byHour, peak, grow,
            Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = "Listening through the day. " + (peakText ?: "") },
        )
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            listOf(0, 6, 12, 18).forEach { h ->
                Text(hourName(h, is24), color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f).clearAndSetSemantics { })
            }
        }
        if (peakText != null) {
            Spacer(Modifier.height(18.dp))
            Text(peakText, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.enter(appear(1500, reduced), reduced).clearAndSetSemantics { })
        }
    }
}

/** Bars growing up from the floor, one after another; [highlight] stands out in white. */
@Composable
private fun Bars(values: List<Float>, highlight: Int?, grow: Animatable<Float, *>, modifier: Modifier) {
    val maxV = (values.maxOrNull() ?: 0f).coerceAtLeast(0.0001f)
    Canvas(modifier) {
        val n = values.size
        val slot = size.width / n
        val w = slot * 0.64f
        val g = grow.value
        values.forEachIndexed { k, v ->
            val rtl = layoutDirection == LayoutDirection.Rtl
            val x = if (rtl) size.width - (k + 1) * slot else k * slot
            drawRoundRect(Color.White.copy(alpha = 0.1f), Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2))
            // Each bar starts a little after the one before it.
            val own = ((g * 1.5f) - k / n.toFloat() * 0.5f).coerceIn(0f, 1f)
            val bh = (v / maxV) * size.height * own
            if (v > 0f && bh > 0f) {
                val h = bh.coerceAtLeast(w)
                drawRoundRect(
                    if (k == highlight) Color.White else Color.White.copy(alpha = 0.45f),
                    Offset(x, size.height - h), Size(w, h), CornerRadius(w / 2),
                )
            }
        }
    }
}

@Composable
private fun MonthsSlide(r: Recap, reduced: Boolean) {
    val m = r.busiestMonth ?: return
    val nf = remember { NumberFormat.getIntegerInstance() }
    // Only the months so far (all twelve in December), for "listened in N months".
    val active = r.byMonth.count { it > 0f }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
        Headline("${monthName(r.year, m)} was your biggest month", appear(100, reduced), reduced, big = true)
        Spacer(Modifier.height(12.dp))
        Body(
            "${nf.format(r.byMonth[m].roundToLong())} minutes of music that month alone." +
                (if (active >= 2) " You listened in $active of the 12 months." else ""),
            appear(320, reduced), reduced,
        )
        Spacer(Modifier.height(28.dp))
        val grow = remember { Animatable(if (reduced) 1f else 0f) }
        LaunchedEffect(Unit) { if (!reduced) { delay(450); grow.animateTo(1f, tween(1300, easing = FastOutSlowInEasing)) } }
        Bars(r.byMonth, m, grow, Modifier.fillMaxWidth().height(170.dp).clearAndSetSemantics { })
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            (0 until 12).forEach { k ->
                Text(
                    monthName(r.year, k).take(1).uppercase(), color = Color.White.copy(alpha = if (k == m) 1f else 0.6f),
                    style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Start,
                    modifier = Modifier.weight(1f).clearAndSetSemantics { },
                )
            }
        }
    }
}

@Composable
private fun StreakSlide(r: Recap, reduced: Boolean) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
        if (r.longestStreak >= 2) {
            Lead("Your longest streak", appear(80, reduced), reduced)
            BigCount(r.longestStreak.toLong(), reduced, Modifier.enter(appear(180, reduced), reduced))
            Text("days in a row", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.enter(appear(280, reduced), reduced))
            Spacer(Modifier.height(14.dp))
            val from = r.streakFrom
            val to = r.streakTo
            Body(
                (if (from != null && to != null) "From ${dayMonth(from)} to ${dayMonth(to)}, not one day without music. " else "") +
                    "Altogether you listened on ${plural(r.activeDays, "day", "days")} this year.",
                appear(if (reduced) 0 else 1300, reduced), reduced,
            )
        } else {
            Lead("You listened on", appear(80, reduced), reduced)
            BigCount(r.activeDays.toLong(), reduced, Modifier.enter(appear(180, reduced), reduced))
            Text(if (r.activeDays == 1) "day this year" else "days this year", color = Color.White, style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold, modifier = Modifier.enter(appear(280, reduced), reduced))
        }
        val first = r.firstSong
        val firstAt = r.firstSongAt
        if (first != null && firstAt != null) {
            Spacer(Modifier.height(30.dp))
            Row(
                Modifier.fillMaxWidth().flyIn(appear(if (reduced) 0 else 1500, reduced), reduced, tilt = 4f)
                    .clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.13f)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(first.art, Modifier.size(64.dp), RoundedCornerShape(10.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(first.title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(first.artist, color = Dim, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "Your first song of ${r.year}, on ${dayMonth(firstAt)} at ${android.text.format.DateFormat.getTimeFormat(context).format(Date(firstAt))}",
                        color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 2,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoveriesSlide(r: Recap, reduced: Boolean) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
        Lead("This year you found", appear(80, reduced), reduced)
        BigCount(r.newArtists.toLong(), reduced, Modifier.enter(appear(180, reduced), reduced))
        Text(if (r.newArtists == 1) "new artist" else "new artists", color = Color.White, style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold, modifier = Modifier.enter(appear(280, reduced), reduced))
        Spacer(Modifier.height(14.dp))
        Body(
            if (r.historyBefore) "Artists you had never played before ${r.year}. These are the ones you kept."
            else "This was Radioly's first year with you, so everyone you played counts as a discovery.",
            appear(if (reduced) 0 else 1200, reduced), reduced,
        )
        if (r.discoveries.isNotEmpty()) {
            Spacer(Modifier.height(28.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                r.discoveries.forEachIndexed { i, a -> Discovery(a, appear(1400 + i * 160, reduced), reduced, Modifier.weight(1f)) }
                // Keeps one or two discoveries the same size as three.
                repeat(3 - r.discoveries.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Discovery(a: RecapArtist, p: State<Float>, reduced: Boolean, modifier: Modifier) {
    Column(
        modifier.graphicsLayer {
            val v = p.value
            alpha = v.coerceIn(0f, 1f)
            if (!reduced) { val s = 0.4f + 0.6f * v; scaleX = s; scaleY = s }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Cover(a.art, Modifier.size(min(maxWidth.value, 96f).dp), CircleShape, L.drawable.lucide_ic_mic_vocal)
        }
        Spacer(Modifier.height(8.dp))
        Text(a.name, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** One song, played again and again on one day: its cover in a ring of dots, one popping in for every play. */
@Composable
private fun OnRepeatSlide(r: Recap, reduced: Boolean) {
    val rep = r.onRepeat ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cover = min(maxWidth.value * 0.42f, maxHeight.value * 0.19f).coerceAtLeast(72f).dp
        Column(
            Modifier.fillMaxSize().padding(horizontal = 28.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Lead("Your most on-repeat day", appear(80, reduced), reduced, center = true)
            Spacer(Modifier.height(18.dp))
            Box(contentAlignment = Alignment.Center) {
                RepeatRing(rep.plays, cover, reduced)
                Cover(rep.song.art, Modifier.flyIn(appear(220, reduced), reduced, tilt = 6f).size(cover), RoundedCornerShape(18.dp))
            }
            Spacer(Modifier.height(10.dp))
            BigCount(rep.plays.toLong(), reduced, Modifier.enter(appear(420, reduced), reduced), centered = true, delayMs = 600)
            Text(
                "times in one day", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, modifier = Modifier.enter(appear(520, reduced), reduced),
            )
            Spacer(Modifier.height(14.dp))
            Body(
                "On ${dayMonth(rep.day)} you played “${rep.song.title}” by ${rep.song.artist} ${rep.plays} times. Some days one song is all you need.",
                appear(if (reduced) 0 else 1500, reduced), reduced, center = true,
            )
        }
    }
}

/** A ring of dots around a cover, filling in one dot per play (up to 24), turning slowly once it's full. */
@Composable
private fun RepeatRing(plays: Int, cover: Dp, reduced: Boolean) {
    val n = plays.coerceIn(1, 24)
    val fill = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) { delay(600); fill.animateTo(1f, tween(1600, easing = LinearEasing)) } }
    val spin = if (reduced) remember { mutableFloatStateOf(0f) } else {
        val t = rememberInfiniteTransition(label = "recapRepeat")
        t.animateFloat(0f, 360f, infiniteRepeatable(tween(30_000, easing = LinearEasing)), label = "repeatSpin")
    }
    Canvas(Modifier.size(cover * 1.55f).clearAndSetSemantics { }.graphicsLayer { rotationZ = spin.value }) {
        val radius = cover.toPx() * 0.7f
        val dot = 4.5.dp.toPx()
        drawCircle(Color.White.copy(alpha = 0.12f), radius, center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()))
        val f = fill.value * n
        for (i in 0 until n) {
            val own = (f - i).coerceIn(0f, 1f)
            if (own <= 0f) continue
            val a = -PI / 2 + 2 * PI * i / n
            // Each dot pops a little bigger as it lands, then settles.
            val pop = 1f + 0.7f * sin(own * PI).toFloat()
            drawCircle(
                Color.White.copy(alpha = 0.9f * own), dot * pop,
                Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat()),
            )
        }
    }
}

/** Weekdays against weekends (bars for each day of the week, in the phone's order), and your biggest day. */
@Composable
private fun WeekSlide(r: Recap, reduced: Boolean) {
    val big = r.biggestDay ?: return
    val first = remember { Calendar.getInstance().firstDayOfWeek }
    // Calendar days (1 = Sunday) in the order the phone starts its week.
    val days = remember(first) { List(7) { (first - 1 + it) % 7 + 1 } }
    val values = remember(r, days) { days.map { r.byWeekday[it - 1] } }
    val top = values.indices.maxByOrNull { values[it] }?.takeIf { values[it] > 0f }
    val wd = r.weekdayAvg
    val we = r.weekendAvg
    val (headline, line) = when {
        // Too few days to compare: just the day you listened most.
        r.activeDays < 8 -> "Your week in music" to top?.let { "You listened most on ${weekday(days[it], "EEEE")}s." }
        we > wd * 1.2f -> "Weekends were for music" to
            "On an average Saturday or Sunday you listened for ${duration(we)}, against ${duration(wd)} on a weekday."
        wd > we * 1.2f -> "A weekday listener" to
            "Music kept your working week going: ${duration(wd)} on an average weekday, ${duration(we)} on a weekend day."
        else -> "Every day of the week" to "Weekday or weekend made no difference: about ${duration((wd * 5 + we * 2) / 7)} a day."
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val barsHeight = if (maxHeight < 560.dp) 90.dp else 120.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
            Headline(headline, appear(80, reduced), reduced)
            if (line != null) {
                Spacer(Modifier.height(12.dp))
                Body(line, appear(300, reduced), reduced)
            }
            Spacer(Modifier.height(24.dp))
            val grow = remember { Animatable(if (reduced) 1f else 0f) }
            LaunchedEffect(Unit) { if (!reduced) { delay(450); grow.animateTo(1f, tween(1200, easing = FastOutSlowInEasing)) } }
            Bars(values, top, grow, Modifier.fillMaxWidth().height(barsHeight).clearAndSetSemantics { })
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                days.forEachIndexed { k, d ->
                    Text(
                        weekday(d, "EEEEE"), color = Color.White.copy(alpha = if (k == top) 1f else 0.6f),
                        style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f).clearAndSetSemantics { },
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            Row(
                Modifier.fillMaxWidth().flyIn(appear(if (reduced) 0 else 1300, reduced), reduced, tilt = 4f)
                    .clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.13f)).padding(14.dp)
                    .semantics(mergeDescendants = true) { },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(big.song?.art, Modifier.size(64.dp), RoundedCornerShape(10.dp), L.drawable.lucide_ic_calendar)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Your biggest day", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                    Text(dayMonth(big.day), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(
                        duration(big.minutes.toFloat()) + " of music" + (big.song?.let { " · mostly “${it.title}”" } ?: ""),
                        color = Dim, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The song that led each quarter of the year, down a line that draws itself as they come in. */
@Composable
private fun SeasonsSlide(r: Recap, reduced: Boolean) {
    val quarters = r.seasons
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
        Lead("Your year, season by season", appear(80, reduced), reduced)
        Headline(if (quarters.size == 4) "A song for every season" else "A song for each season so far", appear(200, reduced), reduced)
        Spacer(Modifier.height(20.dp))
        quarters.forEachIndexed { i, q ->
            SeasonRow(r.year, i, q, first = i == 0, last = i == quarters.lastIndex, appear(420 + i * 240, reduced), reduced)
        }
    }
}

@Composable
private fun SeasonRow(year: Int, quarter: Int, s: com.sonora.player.data.SeasonSong?, first: Boolean, last: Boolean, p: State<Float>, reduced: Boolean) {
    val label = remember(year, quarter) { "${monthShort(year, quarter * 3)} – ${monthShort(year, quarter * 3 + 2)}" }
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
        // The timeline: a dot for this season and the line on to the next, drawn as the row arrives.
        Canvas(Modifier.width(26.dp).fillMaxHeight().clearAndSetSemantics { }) {
            val v = p.value.coerceIn(0f, 1f)
            val x = 8.dp.toPx()
            val cy = size.height / 2
            val stroke = 2.dp.toPx()
            if (!first) drawLine(Color.White.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, cy * v), stroke)
            if (!last) drawLine(Color.White.copy(alpha = 0.35f), Offset(x, cy), Offset(x, cy + (size.height - cy) * v), stroke)
            drawCircle(if (s != null) Color.White else Color.White.copy(alpha = 0.4f), 6.dp.toPx() * v, Offset(x, cy))
        }
        Row(
            Modifier.weight(1f).padding(vertical = 7.dp).enter(p, reduced, dy = 0.dp, dx = 60.dp).semantics(mergeDescendants = true) { },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(s?.song?.art, Modifier.size(58.dp), RoundedCornerShape(10.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(label, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                if (s != null) {
                    Text(s.song.title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${s.song.artist} · ${plural(s.plays, "play", "plays")}", color = Dim, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text("A quiet stretch", color = Dim, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                }
            }
        }
    }
}

/**
 * How you listened: where the music came from (YouTube Music, songs on the phone, other apps) as one bar filling
 * in, then the songs that were new this year, what YouTube Music added from outside Radioly, and skips.
 */
@Composable
private fun SourcesSlide(r: Recap, reduced: Boolean) {
    val nf = remember { NumberFormat.getIntegerInstance() }
    // At most three named sources; the rest together.
    val parts = remember(r) {
        val named = r.sources.take(3).map { sourceLabel(it.first) to it.second }
        val rest = r.sources.drop(3).sumOf { it.second }
        val all = if (rest > 0) named + ("Everything else" to rest) else named
        val total = all.sumOf { it.second }.coerceAtLeast(1L)
        all.map { (n, m) -> n to m.toFloat() / total }
    }
    val tiles = remember(r) {
        listOfNotNull(
            if (r.historyBefore && r.newSongs > 0) nf.format(r.newSongs) to (if (r.newSongs == 1) "song you'd never played before" else "songs you'd never played before") else null,
            if (r.accountListens > 0) nf.format(r.accountListens) to "played on YouTube Music outside Radioly" else null,
            if (r.started >= 20) "${(r.skipped * 100f / r.started).roundToInt()}%" to "of the songs you started, skipped" else null,
        ).take(2)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // A short screen leaves out the best-find card when there's already a lot on the slide.
        val roomy = maxHeight >= 560.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
            Lead("How you listened", appear(80, reduced), reduced)
            Headline(if (parts.size >= 2) "Where your music came from" else "New to your ears", appear(200, reduced), reduced)
            if (parts.size >= 2) {
                Spacer(Modifier.height(20.dp))
                val grow = remember { Animatable(if (reduced) 1f else 0f) }
                LaunchedEffect(Unit) { if (!reduced) { delay(450); grow.animateTo(1f, tween(1100, easing = FastOutSlowInEasing)) } }
                SourceBar(parts.map { it.second }, grow, Modifier.fillMaxWidth().height(22.dp))
                Spacer(Modifier.height(12.dp))
                parts.forEachIndexed { i, (name, share) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = if (roomy) 4.dp else 2.dp).enter(appear(700 + i * 120, reduced), reduced, dy = 0.dp, dx = 40.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(Color.White.copy(alpha = shade(i))))
                        Spacer(Modifier.width(10.dp))
                        Text(name, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(if (share < 0.01f) "<1%" else "${(share * 100).roundToInt()}%", color = Dim, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (tiles.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    tiles.forEachIndexed { i, (v, l) ->
                        Column(
                            Modifier.weight(1f).fillMaxHeight().enter(appear(1100 + i * 140, reduced), reduced, dy = 24.dp)
                                .clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.13f)).padding(14.dp)
                                .semantics(mergeDescendants = true) { },
                        ) {
                            // Short values only ("1,234", "18%"), so they fit the tile on one line.
                            Text(v, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, maxLines = 1)
                            Text(l, color = Dim, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                        }
                    }
                    if (tiles.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            val find = r.bestFind?.takeIf { r.historyBefore && it.plays >= 2 && (roomy || parts.size < 2 || tiles.isEmpty()) }
            if (find != null) {
                Spacer(Modifier.height(16.dp))
                Row(
                    Modifier.fillMaxWidth().flyIn(appear(if (reduced) 0 else 1500, reduced), reduced, tilt = 4f)
                        .clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.13f)).padding(12.dp)
                        .semantics(mergeDescendants = true) { },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(find.art, Modifier.size(56.dp), RoundedCornerShape(10.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Your best find", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                        Text(find.title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${find.artist} · first heard ${dayMonth(find.firstAt)}, ${plural(find.plays, "play", "plays")} since",
                            color = Dim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** White at a different strength for each source, strongest first. */
private fun shade(i: Int) = listOf(1f, 0.62f, 0.38f, 0.22f).getOrElse(i) { 0.22f }

/** One rounded bar split by [shares], filling in from the start as [grow] goes 0 → 1. */
@Composable
private fun SourceBar(shares: List<Float>, grow: Animatable<Float, *>, modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(50)).clearAndSetSemantics { }) {
        drawRect(Color.White.copy(alpha = 0.1f))
        val gap = 3.dp.toPx()
        val shown = size.width * grow.value
        val rtl = layoutDirection == LayoutDirection.Rtl
        var x = 0f
        shares.forEachIndexed { i, s ->
            val w = (size.width * s).coerceAtMost(shown - x)
            if (w > 0f) {
                val seg = (w - if (i < shares.lastIndex) gap else 0f).coerceAtLeast(0f)
                drawRect(Color.White.copy(alpha = shade(i)), Offset(if (rtl) size.width - x - seg else x, 0f), Size(seg, size.height))
            }
            x += size.width * s
        }
    }
}

@Composable
private fun PersonalitySlide(r: Recap, reduced: Boolean) {
    // A drop of liquid behind the name, its edge rippling slowly (the same rippling edge pages pour in with).
    val phase = if (reduced) remember { mutableFloatStateOf(0f) } else {
        val t = rememberInfiniteTransition(label = "recapDrop")
        t.animateFloat(0f, (20 * PI).toFloat(), infiniteRepeatable(tween(60_000, easing = LinearEasing)), label = "dropPhase")
    }
    val drop = appear(150, reduced)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val d = min(maxWidth.value * 0.92f, 380f).dp
            Box(
                Modifier.size(d).graphicsLayer {
                    val v = drop.value
                    alpha = v.coerceIn(0f, 1f) * 0.9f
                    if (!reduced) { scaleX = 0.6f + 0.4f * v; scaleY = 0.6f + 0.4f * v }
                    clip = true
                    shape = LiquidRevealShape(Offset(size.width / 2, size.height / 2), size.minDimension / 2 * 0.86f, 0.07f, phase.value)
                }.background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.05f)))),
            )
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Lead("As a listener, you're", appear(300, reduced), reduced, center = true)
            Spacer(Modifier.height(10.dp))
            Headline(r.personality.title, appear(480, reduced), reduced, center = true, big = true)
            Spacer(Modifier.height(16.dp))
            Body(r.personality.line, appear(760, reduced), reduced, center = true)
        }
    }
}

@Composable
private fun OutroSlide(
    r: Recap, reduced: Boolean, cardLayer: GraphicsLayer, canPlay: Boolean,
    onPlay: () -> Unit, onShare: () -> Unit, onDone: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.Center) {
        // On a short screen the card is scaled down to fit above the buttons, never cut off; it's still recorded (and
        // so shared) at its full size.
        FitHeight(Modifier.weight(1f, fill = false)) {
            SummaryCard(
                r,
                Modifier.flyIn(appear(100, reduced), reduced, tilt = -4f)
                    // Recorded as it's drawn, so Share sends exactly this card.
                    .drawWithContent {
                        cardLayer.record { this@drawWithContent.drawContent() }
                        drawLayer(cardLayer)
                    },
            )
        }
        Spacer(Modifier.height(18.dp))
        val buttons = appear(500, reduced)
        Column(Modifier.fillMaxWidth().enter(buttons, reduced), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (canPlay) Pill("Play your top songs", solid = true, modifier = Modifier.fillMaxWidth(), icon = L.drawable.lucide_ic_play, onClick = onPlay)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Share", solid = !canPlay, modifier = Modifier.weight(1f), icon = L.drawable.lucide_ic_share_2, onClick = onShare)
                Pill("Done", solid = false, modifier = Modifier.weight(1f), onClick = onDone)
            }
        }
    }
}

/** The year on one card: what you'd post. Radioly's logo and name are on it, so it's clear where it came from. */
@Composable
private fun SummaryCard(r: Recap, modifier: Modifier = Modifier) {
    val nf = remember { NumberFormat.getIntegerInstance() }
    val fallback = moods[0]
    val palette by rememberArtPalette(artUri(r.songOfTheYear?.art), fallback)
    val colors = palette.ifEmpty { fallback }
    val top = remember(colors) { lerp(colors[0], Color.Black, 0.35f) }
    val bottom = remember(colors) { lerp(colors.minBy { it.luminance() }, Color.Black, 0.7f) }
    Column(
        modifier.fillMaxWidth().widthIn(max = 460.dp).clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(top, bottom), start = Offset.Zero, end = Offset(0f, Float.POSITIVE_INFINITY)))
            .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(28.dp))
            .padding(20.dp)
            .semantics(mergeDescendants = true) { },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SonoraLogo(56.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Radioly", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, maxLines = 1)
                Text("My ${r.year} Recap", color = Dim, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        r.songOfTheYear?.let { s ->
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(s.art, Modifier.size(84.dp), RoundedCornerShape(14.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.title, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(s.artist, color = Dim, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("song of the year", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (r.topArtists.isNotEmpty() || r.topSongs.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TopList("Top artists", r.topArtists.take(5).map { it.name }, Modifier.weight(1f))
                TopList("Top songs", r.topSongs.take(5).map { it.title }, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Stat(nf.format(r.minutes), "minutes listened", Modifier.weight(1f))
            Stat(if (r.empty) "—" else r.personality.title.removePrefix("The "), "listening personality", Modifier.weight(1f))
        }
        r.dayPart?.let { p ->
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Stat(p.title, "time of day", Modifier.weight(1f))
                Stat(nf.format(r.artists), if (r.artists == 1) "artist" else "artists", Modifier.weight(1f))
            }
        }
        // The best of the rest, two at most: a song on repeat, the songs found this year, the longest streak.
        val extra = remember(r) {
            listOfNotNull(
                r.onRepeat?.let { "${it.plays}×" to "one song in one day" },
                if (r.historyBefore && r.newSongs > 0) nf.format(r.newSongs) to (if (r.newSongs == 1) "new song found" else "new songs found") else null,
                if (r.longestStreak >= 2) "${r.longestStreak} days" to "longest streak" else null,
            ).take(2)
        }
        if (extra.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                extra.forEach { (v, l) -> Stat(v, l, Modifier.weight(1f)) }
                if (extra.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * Lays its content out at its natural height and, when that's taller than the room there is, scales it down (from
 * the middle) to fit. The content is still measured and drawn at full size, so what it records is full size too.
 */
@Composable
private fun FitHeight(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val p = measurables.first().measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val room = if (constraints.hasBoundedHeight) constraints.maxHeight else p.height
        val h = min(p.height, room)
        val scale = if (p.height > room && p.height > 0) room / p.height.toFloat() else 1f
        layout(p.width, h) {
            p.placeWithLayer(0, (h - p.height) / 2) {
                scaleX = scale
                scaleY = scale
            }
        }
    }
}

@Composable
private fun TopList(title: String, items: List<String>, modifier: Modifier) {
    Column(modifier) {
        Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        items.forEachIndexed { i, s ->
            Text("${i + 1}  $s", color = Dim, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier) {
        // Longer values ("Afternoon drifter") wrap onto a second line and shrink to fit, rather than being cut off.
        Text(
            value, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black,
            maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = MaterialTheme.typography.titleLarge.fontSize * 1.05f,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = MaterialTheme.typography.titleLarge.fontSize),
        )
        Text(label, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
}

// ------------------------------------------------------------------ sharing

/**
 * Turns what [layer] last drew (a slide, or the summary card) into a PNG in the app's cache and offers it to the
 * share sheet, through the app's own FileProvider (cache/share, like Replay's card).
 */
internal suspend fun shareImage(context: Context, layer: GraphicsLayer, name: String, prompt: String = "Share your Recap") {
    if (layer.size == androidx.compose.ui.unit.IntSize.Zero) return
    val bmp = runCatching { layer.toImageBitmap().asAndroidBitmap() }.getOrNull() ?: return
    val file = withContext(Dispatchers.IO) {
        runCatching {
            File(context.cacheDir, "share").apply { mkdirs() }.let { dir ->
                File(dir, name).also { f -> f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
            }
        }.getOrNull()
    } ?: return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // Also as clip data, so the app picked in the sheet is allowed to read the picture on every Android version.
    send.clipData = ClipData.newRawUri(null, uri)
    runCatching { context.startActivity(Intent.createChooser(send, prompt)) }
}

// ------------------------------------------------------------------ the way in

/** December's way in from Replay: a bright banner that opens the Recap when tapped (it never opens by itself). */
@Composable
fun RecapBanner(modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val year = remember { RecapEngine.yearOf() }
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Brand.Violet, Brand.Pink, Brand.Coral)))
            .clickable(onClickLabel = "Show your Yearly Recap", onClick = onOpen)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SonoraLogo(30.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Your $year Recap is ready", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Your year in music, one story at a time", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Show your Yearly Recap", color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}
