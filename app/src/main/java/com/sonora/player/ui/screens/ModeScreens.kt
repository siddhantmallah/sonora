package com.sonora.player.ui.screens

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.drive.Glyph
import com.sonora.player.ui.drive.GlyphShape
import com.sonora.player.ui.drive.Transport
import com.sonora.player.ui.drive.pressable
import com.sonora.player.ui.player.LiveAudio
import com.sonora.player.ui.player.rememberArtPalette
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ================================================================== Gym: the interval clock on the wall

private val WORK = Color(0xFFFF3B30)
private val REST = Color(0xFF30D158)
private val READY = Color(0xFFFFB020)

/** Work and rest in seconds, and how many rounds (0 = until you stop); null is a plain stopwatch. */
private data class Plan(val name: String, val work: Int, val rest: Int, val rounds: Int)

private val PLANS = listOf<Plan?>(
    null,
    Plan("30/30", 30, 30, 0),
    Plan("40/20", 40, 20, 0),
    Plan("45/15", 45, 15, 0),
    Plan("Tabata", 20, 10, 8),
)

private const val GET_READY = 5

/**
 * Gym mode as the segment display every gym has on the wall: a stopwatch, or work and rest intervals with a short
 * count-in, rounds ticked off underneath. The tempo strip shows the song's beat, bar by bar, to lift or step to.
 */
@Composable
internal fun GymScreen(vm: MainViewModel, live: LiveAudio, scene: SceneState, time: Float, onClose: () -> Unit, onEnd: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val haptic = LocalHapticFeedback.current
    var started by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var planIx by rememberSaveable { mutableIntStateOf(2) }
    val plan = PLANS[planIx]
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(100); value = System.currentTimeMillis() } }
    val elapsed = ((now - started) / 1000).toInt().coerceAtLeast(0)

    // Where the workout is.
    val phase: String
    val shown: Int
    val total: Int
    val round: Int
    val done: Boolean
    if (plan == null) {
        phase = "Time"; shown = elapsed; total = 0; round = 0; done = false
    } else if (elapsed < GET_READY) {
        phase = "Get ready"; shown = GET_READY - elapsed; total = GET_READY; round = 1; done = false
    } else {
        val t = elapsed - GET_READY
        val cycle = plan.work + plan.rest
        val r = t / cycle
        done = plan.rounds > 0 && r >= plan.rounds
        round = if (done) plan.rounds else r + 1
        val inCycle = t % cycle
        val working = inCycle < plan.work
        phase = when { done -> "Done"; working -> "Work"; else -> "Rest" }
        shown = when { done -> 0; working -> plan.work - inCycle; else -> cycle - inCycle }
        total = if (working) plan.work else plan.rest
    }
    val tone = when (phase) { "Work" -> WORK; "Rest" -> REST; "Get ready" -> READY; "Done" -> REST; else -> WORK }
    val toneAnim by animateColorAsState(tone, tween(350), label = "gymTone")
    // A buzz on every change, and on each of the last three seconds.
    LaunchedEffect(phase, round) { if (plan != null) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    LaunchedEffect(shown) { if (plan != null && shown in 1..3 && phase != "Done") haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    val songs = remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(state.mediaId) { state.mediaId?.let { songs.value = songs.value + it } }

    Box(Modifier.fillMaxSize().background(Color(0xFF0A0A0B))) {
        // The room: dark, washed faintly in the phase's colour, which pulses in the last seconds of a phase.
        Canvas(Modifier.fillMaxSize()) {
            live.frame.longValue
            scene.step(live, time)
            val urgent = plan != null && shown in 1..3 && phase != "Done"
            val pulse = if (urgent) (1f - (now % 1000) / 1000f) else 0f
            drawRect(Brush.verticalGradient(listOf(toneAnim.copy(alpha = 0.16f + 0.18f * pulse), Color.Transparent), 0f, size.height * 0.6f))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
            StageBar("Gym", plan?.let { if (it.rounds > 0) "${it.name} · ${it.rounds} rounds" else "${it.name} intervals" } ?: "Stopwatch", onClose, onEnd)
            Spacer(Modifier.height(20.dp))
            // The phase and the round, then the big digits.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(toneAnim))
                Spacer(Modifier.width(10.dp))
                Text(phase.uppercase(), color = toneAnim, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Spacer(Modifier.weight(1f))
                if (plan != null && phase != "Get ready") Text(
                    if (plan.rounds > 0) "ROUND $round / ${plan.rounds}" else "ROUND $round",
                    color = Color.White.copy(alpha = 0.6f), fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp,
                )
            }
            Spacer(Modifier.height(12.dp))
            SegmentClock(shown, toneAnim, Modifier.fillMaxWidth().aspectRatio(2.25f))
            Spacer(Modifier.height(14.dp))
            // How far through this phase.
            if (plan != null && total > 0) {
                val f by animateFloatAsState(if (phase == "Done") 1f else 1f - (shown - 1).coerceAtLeast(0) / total.toFloat(), tween(900), label = "phaseBar")
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.08f))) {
                    Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(toneAnim))
                }
                Spacer(Modifier.height(12.dp))
                // Rounds done.
                val count = if (plan.rounds > 0) plan.rounds else (round + 3).coerceAtLeast(8).coerceAtMost(16)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                    repeat(count) { i ->
                        val past = i < round - 1 || phase == "Done"
                        val current = i == round - 1 && phase != "Done" && phase != "Get ready"
                        Box(
                            Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp))
                                .background(if (past) Color.White.copy(alpha = 0.75f) else if (current) toneAnim else Color.White.copy(alpha = 0.1f)),
                        )
                    }
                }
            } else {
                Text(
                    "${clock(elapsed)} in · ${songs.value.size} ${if (songs.value.size == 1) "song" else "songs"}",
                    color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp,
                )
            }
            Spacer(Modifier.height(22.dp))
            TempoStrip(scene, live, toneAnim)
            Spacer(Modifier.height(18.dp))
            // The plans, as one segmented control.
            Row(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.07f)).padding(4.dp),
            ) {
                PLANS.forEachIndexed { i, p ->
                    val sel = i == planIx
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(50))
                            .background(if (sel) Color.White else Color.Transparent)
                            .clickable { planIx = i; started = System.currentTimeMillis() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(p?.name ?: "Clock", color = if (sel) Color.Black else Color.White.copy(alpha = 0.75f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Restart", color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(50))
                    .clickable { started = System.currentTimeMillis() }.padding(horizontal = 14.dp, vertical = 8.dp),
            )
            Spacer(Modifier.weight(1f))
            NowLine(state.artUri, state.title, state.artist, "Starting gym music…")
            Transport(state.isPlaying, compact = true, onPrevious = { conn.previous() }, onToggle = { conn.togglePlay() }, onNext = { conn.next() }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }
    }
}

/** The scene's numbers, read a few times a second (they change every frame, and text needn't). */
@Composable
private fun rememberReadout(scene: SceneState): State<Pair<Int, Int>> =
    produceState(0 to 0, scene) { while (true) { value = scene.bpm.roundToInt() to scene.bars; delay(400) } }

/** The song's tempo as four lights, one per beat of the bar, with the BPM: something to time reps or steps to. */
@Composable
private fun TempoStrip(scene: SceneState, live: LiveAudio, tone: Color) {
    val (bpm, _) = rememberReadout(scene).value
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.weight(1f).height(30.dp)) {
            live.frame.longValue
            val gap = 6.dp.toPx()
            val w = (size.width - gap * 3) / 4
            for (i in 0 until 4) {
                val on = scene.beats > 0 && i == scene.inBar
                val c = if (on) tone.copy(alpha = 0.35f + 0.65f * scene.beat) else Color.White.copy(alpha = 0.08f)
                drawRoundRect(c, Offset(i * (w + gap), 0f), Size(w, size.height), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(76.dp)) {
            Text(if (bpm > 0) "$bpm" else "—", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text("BPM", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** MM:SS on a seven-segment display, unlit segments faintly showing like the real thing. */
@Composable
private fun SegmentClock(seconds: Int, lit: Color, modifier: Modifier) {
    val s = seconds.coerceAtLeast(0)
    val mm = (s / 60) % 100
    val digits = intArrayOf(mm / 10, mm % 10, (s % 60) / 10, s % 10)
    Canvas(modifier.semantics { contentDescription = clock(s) }) {
        val colonW = size.width * 0.07f
        val gap = size.width * 0.03f
        val dw = (size.width - colonW - gap * 4) / 4
        val dh = size.height
        val t = dw * 0.17f
        var x = 0f
        for (i in 0 until 4) {
            if (i == 2) {
                // The colon, blinking with the seconds.
                val r = t * 0.62f
                val cx = x + colonW / 2
                val on = lit.copy(alpha = 0.95f)
                drawCircle(on, r, Offset(cx, dh * 0.32f))
                drawCircle(on, r, Offset(cx, dh * 0.68f))
                x += colonW + gap
            }
            drawDigit(digits[i], x, 0f, dw, dh, t, lit, Color.White.copy(alpha = 0.05f), hideLeadingZero = i == 0 && digits[0] == 0)
            x += dw + gap
        }
    }
}

private val SEGMENTS = arrayOf(
    "abcdef", "bc", "abged", "abgcd", "fgbc", "afgcd", "afgedc", "abc", "abcdefg", "abcdfg",
)

private fun DrawScope.drawDigit(n: Int, x: Float, y: Float, w: Float, h: Float, t: Float, on: Color, off: Color, hideLeadingZero: Boolean) {
    val lit = if (hideLeadingZero) "" else SEGMENTS[n]
    val g = t * 0.18f // the hairline between segments
    val mid = y + h / 2
    fun hSeg(cy: Float) = Path().apply {
        val x1 = x + g; val x2 = x + w - g
        moveTo(x1, cy); lineTo(x1 + t / 2, cy - t / 2); lineTo(x2 - t / 2, cy - t / 2); lineTo(x2, cy); lineTo(x2 - t / 2, cy + t / 2); lineTo(x1 + t / 2, cy + t / 2); close()
    }
    fun vSeg(cx: Float, y1: Float, y2: Float) = Path().apply {
        val a = y1 + g; val b = y2 - g
        moveTo(cx, a); lineTo(cx + t / 2, a + t / 2); lineTo(cx + t / 2, b - t / 2); lineTo(cx, b); lineTo(cx - t / 2, b - t / 2); lineTo(cx - t / 2, a + t / 2); close()
    }
    val top = y + t / 2; val bottom = y + h - t / 2
    val left = x + t / 2; val right = x + w - t / 2
    val paths = mapOf(
        'a' to hSeg(top), 'g' to hSeg(mid), 'd' to hSeg(bottom),
        'f' to vSeg(left, top, mid), 'b' to vSeg(right, top, mid),
        'e' to vSeg(left, mid, bottom), 'c' to vSeg(right, mid, bottom),
    )
    for ((k, p) in paths) {
        val isOn = k in lit
        if (isOn) drawPath(p, on.copy(alpha = 0.25f), style = Stroke(t * 0.5f)) // a little glow
        drawPath(p, if (isOn) on else off)
    }
}

// ================================================================== Party: the booth

/**
 * Party mode as the DJ booth: what's on, big, and what's coming up, which you can jump to. The room is lit in the
 * cover's own colours, with the lead colour moving on each bar and swelling with the kick, never strobing.
 */
@Composable
internal fun PartyScreen(vm: MainViewModel, live: LiveAudio, scene: SceneState, time: Float, onClose: () -> Unit, onEnd: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val palette by rememberArtPalette(state.artUri, listOf(Color(0xFFFF2D95), Color(0xFF7B2DFF), Color(0xFF2DD4FF), Color(0xFFFFB020)))
    val lights = List(4) { i -> animateColorAsState(palette.getOrElse(i) { palette.first() }, tween(1200), label = "light$i").value }
    val upNext = remember(state.queue, state.currentIndex) {
        if (state.currentIndex < 0) emptyList() else state.queue.drop(state.currentIndex + 1).take(3)
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF050407))) {
        Artwork(state.artUri, Modifier.fillMaxSize().blur(70.dp).graphicsLayer { alpha = 0.28f }, RoundedCornerShape(0.dp))
        Canvas(Modifier.fillMaxSize()) {
            live.frame.longValue
            scene.step(live, time)
            val w = size.width; val h = size.height
            // Three wash lights from the rig; the lead one moves along each bar and swells with the kick.
            for (k in 0 until 3) {
                val col = lights[(scene.bars + k) % 4]
                val lead = k == 0
                val x = w * (0.18f + 0.32f * k) + sin(time * 0.35f + k * 2.1f) * w * 0.08f
                val y = h * (0.10f + 0.04f * k)
                val r = w * (if (lead) 0.85f else 0.6f) * (1f + (if (lead) 0.10f else 0.04f) * scene.beat)
                val a = (if (lead) 0.42f else 0.24f) + 0.18f * scene.bass
                drawCircle(Brush.radialGradient(listOf(col.copy(alpha = a), Color.Transparent), Offset(x, y), r), r, Offset(x, y))
            }
            // Floor glow, from the bass.
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, lights[1].copy(alpha = 0.10f + 0.22f * scene.bass)), h * 0.7f, h))
            // The bottom stays dark enough for the controls.
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)), h * 0.55f, h))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
            StageBar("Party", "Lit by what's playing", onClose, onEnd)
            Spacer(Modifier.height(16.dp))
            // The cover, nudged by the kick.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth, maxHeight) * 0.92f
                Box(
                    Modifier.size(side).graphicsLayer {
                        live.frame.longValue
                        val k = 1f + 0.018f * scene.beat
                        scaleX = k; scaleY = k
                        shadowElevation = 30.dp.toPx(); shape = RoundedCornerShape(22.dp); clip = true
                    },
                ) { Artwork(state.artUri, Modifier.fillMaxSize(), RoundedCornerShape(22.dp)) }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                state.title.ifBlank { "Starting party music…" }, color = Color.White, fontSize = 30.sp, lineHeight = 34.sp,
                fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(state.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            // The deck readout: tempo, bar and the beat.
            val (bpm, bars) = rememberReadout(scene).value
            Row(verticalAlignment = Alignment.CenterVertically) {
                Readout(if (bpm > 0) "$bpm" else "—", "BPM")
                Spacer(Modifier.width(18.dp))
                Readout("$bars", "BAR")
                Spacer(Modifier.width(18.dp))
                Canvas(Modifier.width(76.dp).height(14.dp)) {
                    live.frame.longValue
                    val gap = 4.dp.toPx()
                    val w = (size.width - gap * 3) / 4
                    for (i in 0 until 4) {
                        val on = i == scene.inBar
                        drawRoundRect(
                            if (on) lights[0].copy(alpha = 0.5f + 0.5f * scene.beat) else Color.White.copy(alpha = 0.12f),
                            Offset(i * (w + gap), 0f), Size(w, size.height), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
                        )
                    }
                }
            }
            if (upNext.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("UP NEXT", color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Spacer(Modifier.height(6.dp))
                upNext.forEach { e ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { conn.skipTo(e.index) }.padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(e.artUri, Modifier.size(40.dp), RoundedCornerShape(8.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(e.artist, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        LIcon(L.drawable.lucide_ic_play, "Play now", tint = Color.White.copy(alpha = 0.6f), size = 16.dp)
                    }
                }
            }
            Transport(state.isPlaying, compact = true, onPrevious = { conn.previous() }, onToggle = { conn.togglePlay() }, onNext = { conn.next() }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }
    }
}

@Composable
private fun Readout(value: String, label: String) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.width(5.dp))
        Text(label, color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, modifier = Modifier.padding(bottom = 3.dp))
    }
}

// ================================================================== Sleep: the bedside

private val EMBER = Color(0xFFFFA25C)

/**
 * Sleep mode as a bedside clock: black, the time in a dim warm colour that drifts a little so it never burns in, and
 * the sleep timer as a dial you turn with a finger. The screen dims itself after a few seconds; touch it to see.
 */
@Composable
internal fun SleepScreen(vm: MainViewModel, live: LiveAudio, scene: SceneState, time: Float, onClose: () -> Unit, onEnd: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val context = LocalContext.current
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(1000); value = System.currentTimeMillis() } }
    // Dim the screen itself when left alone; a touch brings it back for a while.
    var touchedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val awake = now - touchedAt < 8_000
    val window = (context as? Activity)?.window
    LaunchedEffect(awake) {
        window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = if (awake) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else 0.01f } }
    }
    DisposableEffect(Unit) {
        onDispose { window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } } }
    }
    val dim by animateFloatAsState(if (awake) 1f else 0.45f, tween(1500), label = "sleepDim")
    // The clock wanders a few pixels each minute.
    val minute = now / 60_000
    val drift = IntOffset(((minute * 37) % 23 - 11).toInt(), ((minute * 53) % 31 - 15).toInt())
    val endsAt = state.sleepEndsAt
    val running = endsAt > now

    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            awaitEachGesture { awaitFirstDown(requireUnconsumed = false); touchedAt = System.currentTimeMillis() }
        },
    ) {
        // An ember low on the screen that sinks as the timer runs out.
        Canvas(Modifier.fillMaxSize()) {
            val left = if (running) ((endsAt - now) / 3_600_000f).coerceIn(0.15f, 1f) else 0.5f
            val c = Offset(size.width / 2, size.height * 1.05f)
            val r = size.width * (0.7f + 0.4f * left)
            drawCircle(Brush.radialGradient(listOf(EMBER.copy(alpha = 0.16f * left * dim), Color.Transparent), c, r), r, c)
        }
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp).graphicsLayer { alpha = dim },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StageBar("Sleep", if (running) "The music will fade out" else "Set when the music stops", onClose, onEnd, dimmed = true)
            Spacer(Modifier.weight(0.6f))
            Column(Modifier.offset { drift }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now)),
                    color = EMBER.copy(alpha = 0.8f), fontSize = 84.sp, fontWeight = FontWeight.Thin, letterSpacing = (-2).sp,
                )
                Text(
                    java.text.SimpleDateFormat("EEEE", java.util.Locale.getDefault()).format(Date(now)),
                    color = EMBER.copy(alpha = 0.45f), fontSize = 16.sp,
                )
            }
            Spacer(Modifier.weight(0.5f))
            SleepDial(
                endsAt = endsAt, now = now,
                onSet = { min -> conn.setSleepTimer(min); touchedAt = System.currentTimeMillis() },
                modifier = Modifier.size(250.dp),
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SleepChip(if (state.sleepEndOfTrack) "After this song ✓" else "After this song") { conn.setSleepTimer(0, endOfTrack = true) }
                if (running || state.sleepEndOfTrack) SleepChip("Off") { conn.setSleepTimer(0) }
            }
            Spacer(Modifier.weight(0.5f))
            // What's playing, quietly, with play and pause.
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.title.ifBlank { "Starting sleep music…" }, color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.artist, color = Color.White.copy(alpha = 0.4f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    Modifier.size(56.dp).clip(CircleShape).border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape).pressable("Play or pause") { conn.togglePlay() },
                    contentAlignment = Alignment.Center,
                ) { GlyphShape(if (state.isPlaying) Glyph.PAUSE else Glyph.PLAY, Color.White.copy(alpha = 0.8f), Modifier.size(20.dp)) }
                Spacer(Modifier.width(10.dp))
                Box(Modifier.size(56.dp).pressable("Next") { conn.next() }, contentAlignment = Alignment.Center) {
                    GlyphShape(Glyph.NEXT, Color.White.copy(alpha = 0.6f), Modifier.size(20.dp))
                }
            }
        }
    }
}

/**
 * The sleep timer as a dial: drag round it to set up to 90 minutes in fives; let go and it's set. While it runs the
 * arc is the time left, shrinking.
 */
@Composable
private fun SleepDial(endsAt: Long, now: Long, onSet: (Int) -> Unit, modifier: Modifier) {
    val haptic = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf<Int?>(null) }
    val running = endsAt > now
    val leftMin = if (running) (endsAt - now) / 60_000f else 0f
    val shownMin = dragging?.toFloat() ?: leftMin
    val sweep by animateFloatAsState(360f * (shownMin / 90f).coerceIn(0f, 1f), tween(if (dragging != null) 60 else 600), label = "dial")
    Box(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val c = Offset(size.width / 2f, size.height / 2f)
                fun minutesAt(p: Offset): Int {
                    var a = Math.toDegrees(atan2((p.x - c.x).toDouble(), (c.y - p.y).toDouble())).toFloat()
                    if (a < 0) a += 360f
                    return ((a / 360f * 90f / 5f).roundToInt() * 5).coerceIn(5, 90)
                }
                var m = minutesAt(down.position)
                dragging = m
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    ch.consume()
                    val n = minutesAt(ch.position)
                    if (n != m) { m = n; dragging = n; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                }
                dragging = null
                onSet(m)
            }
        }.semantics { contentDescription = "Sleep timer dial. Drag around to set the minutes" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 10.dp.toPx()
            val r = size.minDimension / 2 - stroke
            // Ticks every five minutes, longer each quarter hour.
            for (i in 0 until 18) {
                val a = (i * 20f - 90f) * (PI / 180).toFloat()
                val long = i % 3 == 0
                val r1 = r - stroke * (if (long) 1.9f else 1.4f)
                val r2 = r - stroke * 0.9f
                drawLine(
                    Color.White.copy(alpha = if (long) 0.35f else 0.15f),
                    center + Offset(cos(a) * r1, sin(a) * r1), center + Offset(cos(a) * r2, sin(a) * r2),
                    strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round,
                )
            }
            drawCircle(Color.White.copy(alpha = 0.07f), r, style = Stroke(stroke))
            if (sweep > 0.5f) {
                drawArc(
                    EMBER.copy(alpha = 0.85f), -90f, sweep, false,
                    topLeft = center - Offset(r, r), size = Size(r * 2, r * 2), style = Stroke(stroke, cap = StrokeCap.Round),
                )
                val a = (sweep - 90f) * (PI / 180).toFloat()
                drawCircle(Color(0xFFFFE2C8), stroke * 0.95f, center + Offset(cos(a) * r, sin(a) * r))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val d = dragging
            if (d != null || running) {
                val mins = d ?: kotlin.math.ceil(leftMin).toInt()
                Text("$mins", color = Color.White.copy(alpha = 0.9f), fontSize = 52.sp, fontWeight = FontWeight.Light)
                Text("min", color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp)
                val at = Calendar.getInstance().apply { timeInMillis = if (d != null) now + d * 60_000L else endsAt }
                Text(
                    "fades out at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(at.time),
                    color = EMBER.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp),
                )
            } else {
                Text("Off", color = Color.White.copy(alpha = 0.85f), fontSize = 40.sp, fontWeight = FontWeight.Light)
                Text("Turn the dial", color = Color.White.copy(alpha = 0.45f), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SleepChip(text: String, onClick: () -> Unit) {
    Text(
        text, color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

// ================================================================== shared

/** Drive's top bar, for the mode screens: leave · what this is · end the mode. */
@Composable
private fun StageBar(title: String, subtitle: String, onClose: () -> Unit, onEnd: () -> Unit, dimmed: Boolean = false) {
    val shape = RoundedCornerShape(50)
    val ink = Color.White.copy(alpha = if (dimmed) 0.7f else 1f)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).height(58.dp).clip(shape)
            .background(Color.White.copy(alpha = if (dimmed) 0.04f else 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.fillMaxHeight().width(60.dp).pressable("Leave ${title.lowercase()} mode", onClose), contentAlignment = Alignment.Center) {
            LIcon(L.drawable.lucide_ic_chevron_down, null, tint = ink, size = 24.dp)
        }
        Box(Modifier.width(1.dp).height(26.dp).background(Color.White.copy(alpha = 0.12f)))
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = ink.copy(alpha = 0.55f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.width(1.dp).height(26.dp).background(Color.White.copy(alpha = 0.12f)))
        Box(Modifier.fillMaxHeight().padding(horizontal = 20.dp).pressable("End ${title.lowercase()} mode", onEnd), contentAlignment = Alignment.Center) {
            Text("End", color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun NowLine(art: android.net.Uri?, title: String, artist: String, placeholder: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Artwork(art, Modifier.size(52.dp), RoundedCornerShape(10.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title.ifBlank { placeholder }, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artist, color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
