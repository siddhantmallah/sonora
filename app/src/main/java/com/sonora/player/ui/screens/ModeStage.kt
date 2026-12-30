package com.sonora.player.ui.screens

import android.app.Activity
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.composables.icons.lucide.R as L
import com.sonora.player.playback.PlayerConnection
import com.sonora.player.playback.PlayerState
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.drive.Glyph
import com.sonora.player.ui.drive.GlyphShape
import com.sonora.player.ui.drive.pressable
import com.sonora.player.youtube.hiResThumb
import kotlinx.coroutines.delay

/**
 * A mode as its own full-screen page. Each is built round the one thing you need while doing it: Gym is a timer the
 * whole screen shows, Office the time you'll finish, Party the cover and what's next, Chill only the picture, Love
 * the words of the song, Sleep a clock and a line to drag. No scenery: everything on a page is the music or a control.
 */
@Composable
fun ModeStageScreen(vm: MainViewModel, actions: UiActions, mode: HomeMode) {
    val context = LocalContext.current
    val view = LocalView.current
    // Pages say when what's under the status bar is bright, so its icons go dark.
    var bright by remember { mutableStateOf(false) }
    val insets = remember { (context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) } }
    // The page runs under Android's buttons too, without the grey strip it puts behind them.
    val window = (context as? Activity)?.window
    DisposableEffect(Unit) {
        val wasNav = insets?.isAppearanceLightNavigationBars
        val wasStrip = if (Build.VERSION.SDK_INT >= 29) window?.isNavigationBarContrastEnforced else null
        if (Build.VERSION.SDK_INT >= 29) window?.isNavigationBarContrastEnforced = false
        onDispose {
            if (wasNav != null) insets.isAppearanceLightNavigationBars = wasNav
            if (wasStrip != null && Build.VERSION.SDK_INT >= 29) window?.isNavigationBarContrastEnforced = wasStrip
        }
    }
    DisposableEffect(Unit) {
        view.keepScreenOn = mode != HomeMode.SLEEP
        val was = insets?.isAppearanceLightStatusBars
        onDispose {
            view.keepScreenOn = false
            if (was != null) insets.isAppearanceLightStatusBars = was
        }
    }
    LaunchedEffect(bright) {
        // Again after the page transition: the screen we came from resets the icons when it closes.
        repeat(4) {
            insets?.isAppearanceLightStatusBars = bright
            // Gym's colour is at the bottom of the screen until the very end of each count.
            insets?.isAppearanceLightNavigationBars = bright || mode == HomeMode.GYM
            delay(500)
        }
    }
    val onClose: () -> Unit = { actions.back() }
    val onEnd: () -> Unit = { ModeClocks.end(mode); vm.setHomeMode(null); actions.back() }
    val onBright: (Boolean) -> Unit = { bright = it }
    when (mode) {
        HomeMode.GYM -> GymScreen(vm, onClose, onEnd, onBright)
        HomeMode.OFFICE -> OfficeScreen(vm, onClose, onEnd, onBright)
        HomeMode.PARTY -> PartyScreen(vm, onClose, onEnd)
        HomeMode.LOVE -> LoveScreen(vm, onClose, onEnd)
        HomeMode.SLEEP -> SleepScreen(vm, onClose, onEnd)
        else -> ChillScreen(vm, onClose, onEnd)
    }
}

// ------------------------------------------------------------------ shared by the pages

/** The time now, read every [everyMs]. */
@Composable
internal fun rememberNow(everyMs: Long): State<Long> =
    produceState(System.currentTimeMillis(), everyMs) { while (true) { value = System.currentTimeMillis(); delay(everyMs) } }

/** Leave the page on the left, end the mode on the right; nothing else. */
@Composable
internal fun ModeBar(mode: HomeMode, ink: Color, onClose: () -> Unit, onEnd: () -> Unit) {
    // Pulled out by the space round the icon and the word, so both line up with the page's margins.
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.offset(x = (-13).dp).size(52.dp).pressable("Leave ${mode.label} mode's page", onClose), contentAlignment = Alignment.Center) {
            LIcon(L.drawable.lucide_ic_chevron_down, "Back", tint = ink, size = 26.dp)
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.offset(x = 14.dp).height(52.dp).pressable("End ${mode.label} mode", onEnd).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text("End", color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** What's playing, with pause and next, in the page's own ink. */
@Composable
internal fun ModeSong(state: PlayerState, conn: PlayerConnection, mode: HomeMode, ink: Color, cover: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (cover) {
            Artwork(state.artUri, Modifier.size(54.dp), RoundedCornerShape(10.dp))
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(modeTitle(state, mode), color = ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (state.artist.isNotBlank()) Text(state.artist, color = ink.copy(alpha = 0.65f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        ModeButtons(state.isPlaying, conn, ink)
    }
}

@Composable
internal fun ModeButtons(playing: Boolean, conn: PlayerConnection, ink: Color, previous: Boolean = false) {
    Row(Modifier.offset(x = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (previous) ModeGlyph(Glyph.PREVIOUS, "Previous", ink, 26) { conn.previous() }
        ModeGlyph(if (playing) Glyph.PAUSE else Glyph.PLAY, if (playing) "Pause" else "Play", ink, 30) { conn.togglePlay() }
        ModeGlyph(Glyph.NEXT, "Next", ink, 26) { conn.next() }
    }
}

@Composable
private fun ModeGlyph(kind: Glyph, label: String, ink: Color, size: Int, onClick: () -> Unit) {
    Box(
        Modifier.size(54.dp).pressable(label, onClick).then(Modifier.describedAs(label)),
        contentAlignment = Alignment.Center,
    ) { GlyphShape(kind, ink, Modifier.size(size.dp)) }
}

internal fun modeTitle(state: PlayerState, mode: HomeMode) = state.title.ifBlank { "Finding ${mode.label.lowercase()} music…" }

/** The cover at a size that holds up across the whole screen. */
internal fun bigCover(uri: Uri?): Uri? =
    if (uri?.scheme == "https" || uri?.scheme == "http") hiResThumb(uri.toString(), 1200)?.let(Uri::parse) else uri

private val STILL = Regex("^https?://i\\d*\\.ytimg\\.com/vi(?:_webp)?/([\\w-]{11})/")

/** The large version of a YouTube video's still, or null when [url] isn't one. */
internal fun largeStill(url: String): String? =
    STILL.find(url)?.let { "https://i.ytimg.com/vi/${it.groupValues[1]}/maxresdefault.jpg" }
