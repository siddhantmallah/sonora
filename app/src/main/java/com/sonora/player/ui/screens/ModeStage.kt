package com.sonora.player.ui.screens

import android.app.Activity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.bounceClick
import com.sonora.player.ui.player.LiveAudio
import com.sonora.player.ui.player.rememberLiveAudio
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A mode as its own full-screen player, the way Driving mode is: the music keeps going, and the screen becomes the
 * thing you're doing. Gym is an interval clock like the one on a gym wall; Party a booth showing what's on and what's
 * next, lit in the cover's colours; Office a focus timer; Chill a breathing guide; Love soft drifting light; Sleep a
 * dim bedside clock with the sleep timer as a dial. Everything that moves follows the song's own beat (the beat grid the visualizer uses).
 */
@Composable
fun ModeStageScreen(vm: MainViewModel, actions: UiActions, mode: HomeMode) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val context = LocalContext.current
    val view = LocalView.current
    val live = rememberLiveAudio(state.isPlaying)
    DisposableEffect(Unit) {
        view.keepScreenOn = mode != HomeMode.SLEEP
        val window = (context as? Activity)?.window
        val insets = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val wasLight = insets?.isAppearanceLightStatusBars
        insets?.isAppearanceLightStatusBars = false
        onDispose {
            view.keepScreenOn = false
            if (wasLight != null) insets.isAppearanceLightStatusBars = wasLight
        }
    }
    LaunchedEffect(Unit) {
        delay(700)
        (context as? Activity)?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = false }
    }
    val time by produceState(0f) {
        var start = -1L
        while (true) withInfiniteAnimationFrameNanos { n -> if (start < 0) start = n; value = (n - start) / 1e9f }
    }
    val scene = remember(mode) { SceneState() }
    val onEnd: () -> Unit = { vm.setHomeMode(null); actions.back() }
    // Gym, Party and Sleep are screens of their own; the others share the scene-and-card layout below.
    when (mode) {
        HomeMode.GYM -> { GymScreen(vm, live, scene, time, onClose = { actions.back() }, onEnd = onEnd); return }
        HomeMode.PARTY -> { PartyScreen(vm, live, scene, time, onClose = { actions.back() }, onEnd = onEnd); return }
        HomeMode.SLEEP -> { SleepScreen(vm, live, scene, time, onClose = { actions.back() }, onEnd = onEnd); return }
        else -> Unit
    }

    Box(Modifier.fillMaxSize().background(mode.colors.first())) {
        // The scene: drawn from the music, every frame.
        Canvas(Modifier.fillMaxSize()) {
            live.frame.longValue
            scene.step(live, time)
            when (mode) {
                HomeMode.OFFICE -> drawOffice(scene, mode, time)
                HomeMode.CHILL -> drawChill(scene, mode, time)
                HomeMode.LOVE -> drawLove(scene, mode, time)
                else -> drawChill(scene, mode, time)
            }
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
            StageTopBar(mode, scene, onClose = { actions.back() }, onEnd = { vm.setHomeMode(null); actions.back() })
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (mode) {
                    HomeMode.OFFICE -> FocusTimer(mode)
                    HomeMode.CHILL -> Breathe(scene, mode)
                    HomeMode.LOVE -> Lines(scene, mode, LOVE_LINES)
                    else -> Lines(scene, mode, CHILL_LINES)
                }
            }
            StageNowPlaying(vm, mode)
            Spacer(Modifier.height(12.dp))
        }
    }
}

// ------------------------------------------------------------------ the beat, for the scenes

/** What the scenes read each frame: the beat (from the song's grid when it has one), the bar, the energy. */
internal class SceneState {
    var beat = 0f
    var down = 0f
    var bass = 0f
    var energy = 0f
    var beats = 0
    var bars = 0
    var phase = 0f
    var bpm = 0f
    var high = 0f
    /** Which beat of the bar this is, 0 on the downbeat. */
    var inBar = 0
    val bands = FloatArray(16)
    private var seen = -1
    private var lastT = 0f
    private var lastKick = 0f
    private val gaps = FloatArray(12)
    private var gapN = 0

    fun step(live: LiveAudio, t: Float) {
        val a = live.analyzer
        val dt = (t - lastT).coerceIn(0f, 0.05f)
        lastT = t
        beat = max(0f, beat - dt * 4f)
        down = max(0f, down - dt * 1.6f)
        bass += (a.bass - bass) * min(1f, dt * 18f)
        var hi = 0f
        for (i in 0 until 16) {
            var s = 0f
            for (k in 0 until 4) s += a.bands[i * 4 + k]
            bands[i] += (s / 4f - bands[i]) * min(1f, dt * 20f)
            if (i >= 10) hi += bands[i]
        }
        high = hi / 6f
        energy += ((a.bass * 0.6f + high * 0.4f) - energy) * min(1f, dt * 4f)
        val g = a.grid
        if (g != null) {
            bpm = g.bpm.toFloat()
            phase = a.gridPhase
            if (seen < 0) seen = a.gridBeats
            if (a.gridBeats != seen) {
                seen = a.gridBeats
                beat = 1f; beats++
                if (a.gridDown) { down = 1f; bars++; inBar = 0 } else inBar = (inBar + 1) % 4
            }
        } else {
            seen = -1
            // No grid yet: the bass hits are the beats, and the tempo is read from the gaps between them.
            if (a.beat > 0.6f && t - lastKick > 0.25f) {
                val gap = t - lastKick
                if (gap in 0.3f..1.2f) {
                    gaps[gapN % gaps.size] = gap; gapN++
                    if (gapN >= 6) {
                        val sorted = gaps.copyOf(minOf(gapN, gaps.size)).sorted()
                        var b = 60f / sorted[sorted.size / 2]
                        while (b < 75f) b *= 2f
                        while (b > 180f) b /= 2f
                        bpm = b
                    }
                }
                lastKick = t
                beat = 1f; beats++
                inBar = beats % 4
                if (inBar == 0) { down = 1f; bars++ }
            }
            phase = ((t - lastKick) / 0.5f).coerceIn(0f, 1f)
        }
    }
}

// ------------------------------------------------------------------ scenes

private fun DrawScope.drawOffice(s: SceneState, m: HomeMode, t: Float) {
    val w = size.width; val h = size.height
    drawRect(Brush.verticalGradient(listOf(Color(0xFF071215), Color(0xFF0F2A2D), Color(0xFF0A1C1F))))
    // Slow aurora bands, hardly moving: something to rest the eyes on.
    for (k in 0 until 3) {
        val path = Path()
        val base = h * (0.25f + 0.18f * k)
        path.moveTo(0f, base)
        var x = 0f
        while (x <= w) {
            val y = base + sin(x / w * 3f + t * 0.08f * (k + 1) + k) * h * 0.05f + s.bands[k * 3] * h * 0.02f
            path.lineTo(x, y); x += w / 40f
        }
        path.lineTo(w, h); path.lineTo(0f, h); path.close()
        drawPath(path, Brush.verticalGradient(listOf(m.accent.copy(alpha = 0.10f), Color.Transparent), base - h * 0.05f, base + h * 0.4f))
    }
}

private fun DrawScope.drawChill(s: SceneState, m: HomeMode, t: Float) {
    val w = size.width; val h = size.height
    drawRect(Brush.verticalGradient(m.colors))
    // Sea swell: layered waves, the front ones lifted by the bass.
    for (k in 0 until 5) {
        val path = Path()
        val base = h * (0.62f + 0.07f * k)
        path.moveTo(0f, h)
        var x = 0f
        while (x <= w) {
            val y = base + sin(x / w * (2f + k) * PI.toFloat() + t * (0.25f + 0.08f * k)) * h * (0.012f + 0.006f * k) * (1f + s.bass * 1.5f)
            path.lineTo(x, y); x += w / 48f
        }
        path.lineTo(w, h); path.close()
        drawPath(path, Color.White.copy(alpha = 0.05f + 0.03f * k))
    }
}

private fun DrawScope.drawLove(s: SceneState, m: HomeMode, t: Float) {
    val w = size.width; val h = size.height
    drawRect(Brush.verticalGradient(m.colors))
    // Bokeh rising slowly, swelling on the beat.
    for (i in 0 until 34) {
        val seed = (i * 6151 % 1000) / 1000f
        val y = h - ((t * (14f + seed * 22f) + seed * h * 3) % (h * 1.2f))
        val x = w * seed + sin(t * 0.4f + i) * 24f
        val r = (10f + seed * 40f) * (1f + 0.25f * s.beat)
        drawCircle(Brush.radialGradient(listOf(Color(0xFFFFD1DC).copy(alpha = 0.35f), Color.Transparent), Offset(x, y), r), r, Offset(x, y))
    }
}

// ------------------------------------------------------------------ what each mode puts in the middle

private val LOVE_LINES = listOf("Slow it down", "Just the two of you", "Stay a little longer", "This one's for you")
private val CHILL_LINES = listOf("Nothing to do", "Let it drift", "Easy does it")

@Composable
private fun FocusTimer(m: HomeMode) {
    // 25 minutes of focus, 5 of rest, round and round, until you pause it.
    var running by rememberSaveable { mutableStateOf(true) }
    var anchor by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var banked by rememberSaveable { mutableLongStateOf(0L) }
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(500); value = System.currentTimeMillis() } }
    val spent = banked + if (running) now - anchor else 0L
    val cycle = 30 * 60_000L
    val inCycle = spent % cycle
    val focus = inCycle < 25 * 60_000L
    val left = if (focus) 25 * 60_000L - inCycle else cycle - inCycle
    val total = if (focus) 25 * 60_000f else 5 * 60_000f
    val sessions = (spent / cycle).toInt()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(230.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawArc(Color.White.copy(alpha = 0.08f), 0f, 360f, false, style = Stroke(6.dp.toPx()))
                drawArc(if (focus) m.accent else Color(0xFFFFC46B), -90f, 360f * (left / total), false, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(clock((left / 1000).toInt()), color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Light)
                Text(if (focus) "Focus" else "Short break", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.titleSmall)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (running) "Pause" else "Resume") {
                if (running) { banked += System.currentTimeMillis() - anchor; running = false } else { anchor = System.currentTimeMillis(); running = true }
            }
            Chip("Reset") { banked = 0; anchor = System.currentTimeMillis(); running = true }
            if (sessions > 0) Chip("$sessions done") {}
        }
    }
}

@Composable
private fun Breathe(s: SceneState, m: HomeMode) {
    // In for four, hold for two, out for six.
    val t by produceState(0f) {
        var start = -1L
        while (true) withInfiniteAnimationFrameNanos { n -> if (start < 0) start = n; value = ((n - start) / 1e9f) % 12f }
    }
    val (label, k) = when {
        t < 4f -> "Breathe in" to (t / 4f)
        t < 6f -> "Hold" to 1f
        else -> "Breathe out" to (1f - (t - 6f) / 6f)
    }
    val ease = (0.5f - 0.5f * cos(k * PI.toFloat()))
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2 * (0.45f + 0.5f * ease)
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.35f), m.accent.copy(alpha = 0.1f)), center, r), r)
                drawCircle(Color.White.copy(alpha = 0.6f), r, style = Stroke(2.dp.toPx()))
            }
            Text(label, color = Color.White, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun Lines(s: SceneState, m: HomeMode, lines: List<String>) {
    val line = lines[(s.bars / 8) % lines.size]
    AnimatedContent(line, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "lines") { l ->
        Text(
            l, color = Color.White, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.displaySmall.copy(fontFamily = com.sonora.player.ui.theme.EditorialSerif),
        )
    }
}

// ------------------------------------------------------------------ frame

@Composable
private fun StageTopBar(mode: HomeMode, s: SceneState, onClose: () -> Unit, onEnd: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(42.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).bounceClick("Close", Color.White, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { LIcon(L.drawable.lucide_ic_chevron_down, null, tint = Color.White, size = 22.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("${mode.label} mode", color = Color.White, style = MaterialTheme.typography.titleMedium.copy(fontFamily = com.sonora.player.ui.theme.EditorialSerif, fontSize = 24.sp))
            Text(mode.line, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Chip("End") { onEnd() }
    }
}

@Composable
private fun StageNowPlaying(vm: MainViewModel, mode: HomeMode) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    var drag by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color.Black.copy(alpha = 0.35f))
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(28.dp)).padding(16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = { if (drag < -120f) conn.next() else if (drag > 120f) conn.previous(); drag = 0f },
                    onDragCancel = { drag = 0f },
                ) { ch, dx -> ch.consume(); drag += dx }
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(
                state.artUri, Modifier.size(64.dp).graphicsLayer { translationX = drag * 0.4f; alpha = 1f - (abs(drag) / 600f).coerceAtMost(0.5f) },
                RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(state.title.ifBlank { "Starting ${mode.label} music…" }, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state.artist, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(12.dp))
        val pos by produceState(0L, state.isPlaying) { while (true) { value = conn.positionMs; delay(500) } }
        val f = if (state.durationMs > 0) (pos.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.15f))) {
            Box(Modifier.fillMaxWidth(f).height(4.dp).background(mode.accent))
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).bounceClick("Previous", Color.White) { conn.previous() }, contentAlignment = Alignment.Center) {
                LIcon(L.drawable.lucide_ic_skip_back, null, tint = Color.White, size = 30.dp)
            }
            Box(Modifier.size(76.dp).clip(CircleShape).background(Color.White).bounceClick(if (state.isPlaying) "Pause" else "Play", mode.accent) { conn.togglePlay() }, contentAlignment = Alignment.Center) {
                LIcon(if (state.isPlaying) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, null, tint = Color.Black, size = 34.dp)
            }
            Box(Modifier.size(56.dp).bounceClick("Next", Color.White) { conn.next() }, contentAlignment = Alignment.Center) {
                LIcon(L.drawable.lucide_ic_skip_forward, null, tint = Color.White, size = 30.dp)
            }
        }
    }
}

@Composable
private fun Chip(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.14f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
            .bounceClick(text, Color.White, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge) }
}

internal fun clock(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
