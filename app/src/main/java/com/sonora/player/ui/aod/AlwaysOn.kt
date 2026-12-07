package com.sonora.player.ui.aod

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.dreams.DreamService
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.composables.icons.lucide.R as L
import com.sonora.player.SonoraApp
import com.sonora.player.data.Song
import com.sonora.player.lyrics.Lyrics
import com.sonora.player.ui.theme.appFontFamily
import com.sonora.player.ui.components.Artwork
import com.sonora.player.youtube.YtIds
import kotlinx.coroutines.delay
import java.util.Date
import kotlin.random.Random

/**
 * Radioly's always-on face: a big clock, the song and the line being sung, on pure black so an OLED screen stays
 * almost entirely off. Everything drifts a few pixels every minute so nothing burns in. Used both as an Activity (from
 * the player or Settings) and as Android's screen saver while charging ([SonoraDream]).
 */
@Composable
fun AlwaysOnFace(onClose: (() -> Unit)?) {
    val context = LocalContext.current
    val c = remember { (context.applicationContext as SonoraApp).container }
    val state by c.playerConnection.state.collectAsState()
    val volt = Color(0xFFEFFF1A)
    val dim = Color(0xFFB8B8B8)

    // Clock, ticking once a second (cheap: one Text).
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(1000L - value % 1000L) } }
    val is24 = remember { DateFormat.is24HourFormat(context) }
    val time = remember(now / 60_000, is24) { DateFormat.format(if (is24) "HH:mm" else "h:mm", Date(now)).toString() }
    val date = remember(now / 3_600_000) { DateFormat.format("EEEE, d MMMM", Date(now)).toString() }

    // Burn-in protection: the whole face moves to a new spot every minute.
    var shift by remember { mutableStateOf(0 to 0) }
    LaunchedEffect(now / 60_000) { shift = Random.nextInt(-14, 15) to Random.nextInt(-22, 23) }
    val dx by animateDpAsState(shift.first.dp, tween(2400), label = "dx")
    val dy by animateDpAsState(shift.second.dp, tween(2400), label = "dy")

    // The line being sung right now (synced lyrics only).
    var lyrics by remember { mutableStateOf<Lyrics?>(null) }
    LaunchedEffect(state.mediaId) {
        lyrics = null
        val song = state.songId?.let { c.library.song(it) } ?: YtIds.statsId(state.mediaId)?.let { id ->
            Song(
                id = id, title = state.title, artist = state.artist, album = state.album, albumId = -1, artistId = -1,
                albumArtist = null, durationMs = state.durationMs, trackNumber = 0, year = 0, dateAddedSec = 0, path = "",
                mimeType = "", sizeBytes = 0, bitrate = 0, genre = null,
            )
        }
        if (song != null) lyrics = runCatching { c.lyrics.load(song) }.getOrNull()?.takeIf { it.synced }
    }
    var pos by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.isPlaying, lyrics) {
        while (true) { pos = c.playerConnection.positionMs; if (!state.isPlaying || lyrics == null) break; delay(250) }
    }
    val line = lyrics?.let { l -> l.lines.getOrNull(l.indexAt(pos))?.text?.takeIf { it.isNotBlank() } }

    val fontName = c.settings.state.collectAsState().value.fontStyle
    val font = remember(fontName) { appFontFamily(fontName) }
    val clock: @Composable () -> Unit = {
        Text(time, color = Color.White.copy(alpha = 0.9f), fontSize = 92.sp, fontWeight = FontWeight.Light, fontFamily = font, letterSpacing = (-2).sp)
        Text(date, color = dim, fontSize = 17.sp, fontFamily = font)
    }
    val song: @Composable (art: androidx.compose.ui.unit.Dp) -> Unit = { art ->
            if (state.hasMedia) {
                Artwork(state.artUri, Modifier.size(art).alpha(0.72f), RoundedCornerShape(22.dp))
                Spacer(Modifier.height(if (art < 150.dp) 14.dp else 22.dp))
                Text(
                    state.title, color = Color.White.copy(alpha = 0.92f), fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                    fontFamily = font, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                )
                Text(
                    listOf(state.artist, state.album).filter { it.isNotBlank() }.joinToString(" · "),
                    color = dim, fontSize = 15.sp, fontFamily = font, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                )
                Box(Modifier.fillMaxWidth().height(72.dp).padding(top = 14.dp), contentAlignment = Alignment.TopCenter) {
                    if (line != null) Text(
                        line, color = volt.copy(alpha = 0.85f), fontSize = 19.sp, fontFamily = font, fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    AodButton(L.drawable.lucide_ic_skip_back, "Previous", 26) { c.playerConnection.previous() }
                    AodButton(if (state.isPlaying) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, "Play/pause", 34) { c.playerConnection.togglePlay() }
                    AodButton(L.drawable.lucide_ic_skip_forward, "Next", 26) { c.playerConnection.next() }
                }
            } else {
                Text("Nothing playing", color = dim, fontSize = 16.sp, fontFamily = font)
            }
    }
    val closeHint: @Composable () -> Unit = {
        if (onClose != null) Text("Tap anywhere to close", color = Color.White.copy(alpha = 0.28f), fontSize = 12.sp, fontFamily = font)
    }
    val landscape = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .clickable(remember { MutableInteractionSource() }, indication = null) { onClose?.invoke() },
    ) {
        // Sideways (a phone on its charger, a dashboard mount): the clock on the left, the song on the right, so
        // neither is pushed off the screen.
        if (landscape) Row(
            Modifier.fillMaxSize().offset(dx, dy).padding(horizontal = 40.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                clock()
                Spacer(Modifier.height(18.dp))
                closeHint()
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { song(110.dp) }
        } else Column(
            Modifier.fillMaxSize().offset(dx, dy).padding(horizontal = 32.dp, vertical = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.6f))
            clock()
            Spacer(Modifier.weight(1f))
            song(150.dp)
            Spacer(Modifier.weight(0.5f))
            closeHint()
        }
    }
}

/**
 * Always-On for the road: your next turn big at the top, the live map in the middle, the song and big controls at
 * the bottom, on black. Keeps the screen on at your normal brightness so it reads in daylight.
 */
@Composable
fun DriveAlwaysOnFace(onClose: () -> Unit) {
    val context = LocalContext.current
    val c = remember { (context.applicationContext as SonoraApp).container }
    val state by c.playerConnection.state.collectAsState()
    val journey by com.sonora.player.ui.drive.NavJourney.state.collectAsState()
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(1000L - value % 1000L) } }
    val is24 = remember { DateFormat.is24HourFormat(context) }
    val time = remember(now / 60_000, is24) { DateFormat.format(if (is24) "HH:mm" else "h:mm", Date(now)).toString() }
    val located = remember { com.sonora.player.ui.drive.hasLocation(context) }
    androidx.compose.runtime.DisposableEffect(located) {
        if (located) com.sonora.player.ui.drive.DriveSession.start(context, c.http)
        onDispose { if (located) com.sonora.player.ui.drive.DriveSession.stop() }
    }
    val trip by com.sonora.player.ui.drive.Trip.state.collectAsState()
    val trafficKey = com.sonora.player.ui.drive.trafficKey(c.settings.state.collectAsState().value)
    val fontName = c.settings.state.collectAsState().value.fontStyle
    val font = remember(fontName) { appFontFamily(fontName) }
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(time, color = Color.White.copy(alpha = 0.9f), fontSize = 44.sp, fontWeight = FontWeight.Light, fontFamily = font)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(L.drawable.lucide_ic_x), "Close", tint = Color.White, modifier = Modifier.size(22.dp)) }
        }
    }
    val route: @Composable () -> Unit = {
        journey?.let { com.sonora.player.ui.drive.JourneyCard(it, Modifier.fillMaxWidth(), large = true) }
        trip?.let { com.sonora.player.ui.drive.TripBar(it, Modifier.fillMaxWidth().padding(top = 8.dp)) }
    }
    val map: @Composable (Modifier) -> Unit = { m ->
        Box(m.clip(RoundedCornerShape(24.dp))) {
            com.sonora.player.ui.drive.LiveMap(Modifier.fillMaxSize(), trafficKey = trafficKey)
            Column(Modifier.align(Alignment.TopStart).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                com.sonora.player.ui.drive.LiveWeatherChip()
                com.sonora.player.ui.drive.LiveRiderChip()
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                com.sonora.player.ui.drive.LiveAlertBanner()
                com.sonora.player.ui.drive.LiveSpeedBadge(large = true)
            }
        }
    }
    val music: @Composable () -> Unit = {
        if (state.hasMedia) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(state.artUri, Modifier.size(64.dp), RoundedCornerShape(14.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(state.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, fontFamily = font, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.artist, color = Color(0xFFB8B8B8), fontSize = 16.sp, fontFamily = font, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                AodButton(L.drawable.lucide_ic_skip_back, "Previous", 36) { c.playerConnection.previous() }
                AodButton(if (state.isPlaying) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, "Play/pause", 50) { c.playerConnection.togglePlay() }
                AodButton(L.drawable.lucide_ic_skip_forward, "Next", 36) { c.playerConnection.next() }
            }
        }
    }
    val landscape = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    if (landscape) Row(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        // Sideways on a dashboard mount: the map as tall as the screen on the left, the rest on the right.
        if (located) map(Modifier.weight(1.25f).fillMaxHeight())
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            header()
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { route() }
            Spacer(Modifier.height(8.dp))
            music()
        }
    } else Column(Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 16.dp, vertical = 30.dp)) {
        header()
        Spacer(Modifier.height(10.dp))
        route()
        Spacer(Modifier.height(10.dp))
        if (located) map(Modifier.fillMaxWidth().weight(1f)) else Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(14.dp))
        music()
    }
}

@Composable
private fun AodButton(icon: Int, label: String, size: Int, onClick: () -> Unit) {
    Box(
        Modifier.size((size + 30).dp).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icon), label, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(size.dp)) }
}

/** Full-screen Always-On view, opened from the player or Settings. Shows over the lock screen and keeps the screen on, dimmed. */
class AlwaysOnActivity : ComponentActivity() {
    private val c get() = (application as SonoraApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val drive = intent.getBooleanExtra(EXTRA_DRIVE, false)
        // On the road it has to read in daylight: keep your normal brightness there.
        if (!drive) window.attributes = window.attributes.apply { screenBrightness = 0.12f }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        c.playerConnection.attach(this)
        setContent { if (drive) DriveAlwaysOnFace { finish() } else AlwaysOnFace(onClose = { finish() }) }
    }

    override fun onDestroy() {
        c.playerConnection.detach(this)
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_DRIVE = "drive"
        fun open(context: Context, drive: Boolean = false) =
            context.startActivity(Intent(context, AlwaysOnActivity::class.java).putExtra(EXTRA_DRIVE, drive))
    }
}

/** The same face as Android's screen saver (Settings → Display → Screen saver → Radioly), shown while charging or docked. */
class SonoraDream : DreamService(), LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    private val c get() = (application as SonoraApp).container

    override fun onCreate() {
        super.onCreate()
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true // the buttons work; Back or the power key leaves
        isFullscreen = true
        isScreenBright = false
        c.playerConnection.attach(this)
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@SonoraDream)
            setViewTreeSavedStateRegistryOwner(this@SonoraDream)
            setContent { AlwaysOnFace(onClose = null) }
        }
        setContentView(view)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        registry.currentState = Lifecycle.State.RESUMED
    }

    override fun onDreamingStopped() {
        registry.currentState = Lifecycle.State.CREATED
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        registry.currentState = Lifecycle.State.DESTROYED
        c.playerConnection.detach(this)
        super.onDetachedFromWindow()
    }
}
