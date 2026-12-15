package com.sonora.player.ui.dj

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.playback.DeckEq
import com.sonora.player.playback.DeckInfo
import com.sonora.player.playback.DjDesk
import com.sonora.player.playback.DjState
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.bounceClick
import com.sonora.player.ui.theme.EditorialSerif
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val DeckA = Color(0xFFFFB25C)
private val DeckB = Color(0xFF5CD6FF)
private val Blue = Color(0xFF1F4BFF)
private val Glass = Color.White.copy(alpha = 0.10f)
private val GlassLine = Color.White.copy(alpha = 0.20f)

/**
 * The DJ decks. Deck A is the song playing; deck B, the next one (or any song from Up next). Sync puts B on A's tempo
 * and its bars on A's bars; Start drops it in on A's next downbeat; the slide fader crossfades (equal power); each
 * deck has HI, MID and LOW (turn fully left to kill the band) and a filter (left low-pass, right high-pass); Echo out
 * throws A into an echo and slides over. With the fader fully on B, B takes over seamlessly and the next song waits
 * on B. Every mix you finish here is kept, and the automatic mixer learns from them: how long you mix, how you move
 * the fader, when you swap the bass.
 */
@Composable
fun DjScreen(vm: MainViewModel, actions: UiActions) {
    val st by DjDesk.state.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        DjDesk.mixer?.setManual(true)
        onDispose { DjDesk.mixer?.setManual(false) }
    }
    // Playheads, read every frame so the waveforms glide.
    var posA by remember { mutableLongStateOf(0L) }
    var posB by remember { mutableLongStateOf(0L) }
    var rateB by remember { mutableFloatStateOf(1f) }
    var rateA by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            val m = DjDesk.mixer ?: continue
            posA = m.djPosition(false); posB = m.djPosition(true)
            rateA = m.djRate(false); rateB = m.djRate(true)
        }
    }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(Modifier.fillMaxSize().background(Color(0xFF07080C))) {
        // The two covers, blurred, crossfading with the fader: the room changes colour as the song does.
        Backdrop(st)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top + 8.dp, bottom = bottom + 16.dp),
        ) {
            TopBar(st, onBack = actions::back)
            if (st.a.mediaId == null) {
                Empty(actions)
                return@Column
            }
            Spacer(Modifier.height(10.dp))
            // ---- Both waveforms, playheads in the middle, beats ticked: when they line up, you're in sync.
            DeckWave(st.a, posA, rateA, DeckA, "A")
            Spacer(Modifier.height(6.dp))
            DeckWave(st.b, posB, rateB, DeckB, "B")
            Spacer(Modifier.height(16.dp))
            // ---- The decks.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DeckCard(
                    st.a, "A", DeckA, st.eqA, Modifier.weight(1f),
                    onEq = { DjDesk.mixer?.djEq(false, it) },
                    playLabel = if (st.a.playing) "Pause deck A" else "Play deck A", playing = st.a.playing,
                    onPlay = { vm.c.playerConnection.togglePlay() },
                )
                DeckCard(
                    st.b, "B", DeckB, st.eqB, Modifier.weight(1f),
                    onEq = { DjDesk.mixer?.djEq(true, it) },
                    playLabel = if (st.b.playing) "Pause deck B" else "Play deck B", playing = st.b.playing,
                    onPlay = { DjDesk.mixer?.djPlayB() },
                    tempo = if (st.b.mediaId != null && !st.synced) { change -> DjDesk.mixer?.djTempoB(change) } else null,
                )
            }
            Spacer(Modifier.height(18.dp))
            // ---- Cue · Start · Hand over, like a player's transport.
            Transport(st)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Half or double time counts: a 70 BPM song syncs with a 140.
                val stretch = if (st.a.bpm > 0 && st.b.bpm > 0) listOf(1f, 0.5f, 2f).minOf { abs(kotlin.math.ln(st.a.bpm * it / st.b.bpm)) } else Float.NaN
                val canSync = !stretch.isNaN() && kotlin.math.exp(stretch) - 1f <= com.sonora.player.playback.MixAnalysis.MAX_SHORT_STRETCH.toFloat() * 1.5f
                Chip(
                    when {
                        st.synced -> "Synced"
                        st.a.wave == null || (st.b.mediaId != null && st.b.wave == null) -> "Reading the beat…"
                        stretch.isNaN() -> "No beat to sync"
                        !canSync -> "Tempos too far apart"
                        else -> "Sync"
                    },
                    L.drawable.lucide_ic_audio_waveform, on = st.synced, enabled = canSync, modifier = Modifier.weight(1f),
                ) { DjDesk.mixer?.djSync() }
                Chip("Echo out", L.drawable.lucide_ic_waves, on = st.echoing, enabled = st.bStarted, modifier = Modifier.weight(1f)) { DjDesk.mixer?.djEchoOut() }
            }
            Spacer(Modifier.height(18.dp))
            // ---- The crossfader: a glass slide from A's cover to B's.
            SlideFader(st.fader, st.a.art, st.b.art, Modifier.padding(horizontal = 16.dp)) { DjDesk.mixer?.djFader(it) }
            Spacer(Modifier.height(22.dp))
            // ---- Up next: tap a song to put it on deck B.
            Text(
                "Up next", color = Color.White, modifier = Modifier.padding(start = 20.dp, bottom = 10.dp),
                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = EditorialSerif, fontSize = 28.sp),
            )
            if (st.upNext.isEmpty()) Text(
                "Add songs to the queue to mix into them.", color = Color.White.copy(alpha = 0.6f),
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp),
            ) else LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(st.upNext, key = { it.index }) { u ->
                    val on = u.index == st.bIndex
                    Column(
                        Modifier.width(92.dp).bounceClick("Put ${u.title} on deck B", bounded = true, scaleDown = 0.94f, shape = RoundedCornerShape(16.dp)) {
                            DjDesk.mixer?.djLoad(u.index)
                        },
                    ) {
                        Artwork(
                            u.art,
                            Modifier.size(92.dp).then(if (on) Modifier.border(2.dp, DeckB, RoundedCornerShape(16.dp)) else Modifier),
                            RoundedCornerShape(16.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(u.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                        Text(if (on) "On deck B" else u.artist, color = if (on) DeckB else Color.White.copy(alpha = 0.55f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                if (st.learned == 0) "Every mix you finish here teaches the automatic mixer how you mix."
                else "Learned from ${st.learned} of your mixes: the automatic mixer now mixes your way.",
                color = Color.White.copy(alpha = 0.55f), modifier = Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = EditorialSerif, fontStyle = FontStyle.Italic, fontSize = 17.sp),
            )
        }
    }
}

@Composable
private fun Backdrop(st: DjState) {
    Box(Modifier.fillMaxSize()) {
        Artwork(st.a.art, Modifier.fillMaxSize().blur(60.dp).graphicsLayer { alpha = 0.55f * (1f - st.fader * 0.8f) }, RoundedCornerShape(0.dp))
        if (st.b.art != null) Artwork(st.b.art, Modifier.fillMaxSize().blur(60.dp).graphicsLayer { alpha = 0.55f * st.fader }, RoundedCornerShape(0.dp))
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.4f to Color.Black.copy(alpha = 0.55f), 1f to Color.Black.copy(alpha = 0.88f)),
            ),
        )
    }
}

@Composable
private fun TopBar(st: DjState, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassCircle(L.drawable.lucide_ic_chevron_left, "Back", 44.dp, onClick = onBack)
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("The Decks", color = Color.White, style = MaterialTheme.typography.headlineMedium.copy(fontFamily = EditorialSerif, fontSize = 32.sp))
            Text(
                when {
                    st.handingOver -> "Handing over…"
                    st.armed -> "B drops on the next bar"
                    st.synced -> "Beats locked"
                    else -> "Mix by hand"
                },
                color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.labelMedium,
            )
        }
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.size(44.dp))
    }
}

@Composable
private fun Empty(actions: UiActions) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(80.dp))
        Text("Play something first", color = Color.White, style = MaterialTheme.typography.headlineMedium.copy(fontFamily = EditorialSerif, fontSize = 34.sp))
        Spacer(Modifier.height(8.dp))
        Text("The song that's playing goes on deck A, the next one on deck B.", color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        GlassPill("Back", L.drawable.lucide_ic_chevron_left, onClick = actions::back)
    }
}

/** A deck's waveform scrolling past a fixed playhead, its beats ticked (bars taller). B is drawn at its own speed. */
@Composable
private fun DeckWave(info: DeckInfo, pos: Long, rate: Float, color: Color, label: String) {
    val path = remember { Path() }
    val beats = remember { Path() }
    Box(Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 12.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.35f))) {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Deck $label waveform" }) {
            val w = size.width; val h = size.height
            val mid = h / 2
            // Twelve seconds of deck A across the width; B scrolls faster or slower with its tempo, so beats line up.
            val px = w / 12_000f / rate.coerceIn(0.5f, 2f)
            val wave = info.wave
            path.reset()
            if (wave != null) {
                var x = 0f
                val step = 2.5f * density
                while (x < w) {
                    val ms = pos + ((x - w / 2) / px).toLong()
                    val v = wave.at(ms)
                    if (v >= 0f) { val a = (0.06f + v * 0.86f) * mid; path.moveTo(x, mid - a); path.lineTo(x, mid + a) }
                    x += step
                }
                // Played part dimmer, the rest in the deck's colour.
                drawPath(path, Brush.horizontalGradient(0f to color.copy(alpha = 0.35f), 0.5f to color.copy(alpha = 0.35f), 0.5f to color, 1f to color, startX = 0f, endX = w), style = Stroke(1.6f * density, cap = StrokeCap.Round))
            } else {
                drawLine(color.copy(alpha = 0.3f), Offset(0f, mid), Offset(w, mid), strokeWidth = 1f * density)
            }
            info.grid?.let { g ->
                beats.reset()
                var b = g.beatAtOrAfter(pos - (w / 2 / px).toDouble())
                val end = pos + (w / 2 / px)
                var guard = 0
                while (b < end && guard++ < 200) {
                    val x = w / 2 + ((b - pos) * px).toFloat()
                    val bar = g.downbeatAtOrAfter(b - 1) <= b + 1
                    val t = if (bar) h * 0.5f else h * 0.18f
                    beats.moveTo(x, 0f); beats.lineTo(x, t * 0.5f)
                    beats.moveTo(x, h); beats.lineTo(x, h - t * 0.5f)
                    b += g.periodMs
                }
                drawPath(beats, Color.White.copy(alpha = 0.55f), style = Stroke(1.2f * density))
            }
            drawLine(Color.White, Offset(w / 2, 0f), Offset(w / 2, h), strokeWidth = 2f * density)
        }
        Text(
            label, color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
        )
    }
}

@Composable
private fun DeckCard(
    info: DeckInfo, label: String, color: Color, eq: DeckEq, modifier: Modifier,
    onEq: (DeckEq) -> Unit, playLabel: String, playing: Boolean, onPlay: () -> Unit,
    tempo: ((Float) -> Unit)? = null,
) {
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).background(Glass).border(1.dp, GlassLine, RoundedCornerShape(24.dp)).padding(10.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Artwork(info.art, Modifier.fillMaxSize().shadow(10.dp, RoundedCornerShape(18.dp)), RoundedCornerShape(18.dp), L.drawable.lucide_ic_disc_3)
            // The deck letter and its tempo, on glass over the cover.
            Text(
                label + (if (info.bpm > 0) "  ·  %.1f BPM".format(info.bpm * info.rate) else ""), color = Color.White,
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(8.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 9.dp, vertical = 4.dp),
            )
            Box(Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
                GlassCircle(if (playing) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, playLabel, 46.dp, solid = playing, tint = color, onClick = onPlay)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(info.title.ifBlank { if (label == "B") "Nothing loaded" else "—" }, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(info.artist, color = Color.White.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
        if (info.rate != 1f || tempo != null) {
            Text(
                "Tempo %+.1f%%".format((info.rate - 1f) * 100f), color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Knob("HI", eq.high, color) { onEq(eq.copy(high = it)) }
            Knob("MID", eq.mid, color) { onEq(eq.copy(mid = it)) }
            Knob("LOW", eq.low, color) { onEq(eq.copy(low = it)) }
            Knob("FILTER", eq.filter, Color.White) { onEq(eq.copy(filter = it)) }
        }
        if (tempo != null) {
            Spacer(Modifier.height(10.dp))
            TempoBar((info.rate - 1f) / 0.08f, color) { tempo(it * 0.08f) }
        }
    }
}

/** A rotary knob, -1..1 with 0 at the top: drag up or down to turn it, double-tap to centre it. */
@Composable
private fun Knob(label: String, value: Float, color: Color, onChange: (Float) -> Unit) {
    val v by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier.size(34.dp)
                .semantics {
                    contentDescription = label
                    stateDescription = if (abs(value) < 0.02f) "centre" else "%+d%%".format((value * 100).toInt())
                    progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(value, -1f..1f)
                    setProgress { change(it.coerceIn(-1f, 1f)); true }
                }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { change(0f) }) }
                .pointerInput(Unit) {
                    // Follows the finger from where it was when you touched it (the engine's echo of each turn
                    // arrives a little later, and adding to that would lose most of the movement).
                    var raw = 0f
                    detectVerticalDragGestures(onDragStart = { raw = v }) { ch, dy ->
                        ch.consume()
                        raw = (raw - dy / (110f * density)).coerceIn(-1f, 1f)
                        // A little detent at the centre.
                        change(if (abs(raw) < 0.04f) 0f else raw)
                    }
                },
        ) {
            val r = size.minDimension / 2
            val c = Offset(size.width / 2, size.height / 2)
            drawCircle(Color.Black.copy(alpha = 0.45f), r, c)
            drawCircle(GlassLine, r, c, style = Stroke(1f * density))
            val sw = 2.6f * density
            val arcR = r - sw
            val tl = Offset(c.x - arcR, c.y - arcR)
            val sz = Size(arcR * 2, arcR * 2)
            drawArc(Color.White.copy(alpha = 0.12f), 135f, 270f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            drawArc(color, 270f, value * 135f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            val ang = ((270f + value * 135f) * PI / 180f).toFloat()
            drawLine(Color.White, c, Offset(c.x + cos(ang) * (r * 0.55f), c.y + sin(ang) * (r * 0.55f)), strokeWidth = 2f * density, cap = StrokeCap.Round)
        }
        Spacer(Modifier.height(3.dp))
        Text(label, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.8.sp))
    }
}

/** Deck B's tempo, ±8 %: drag along; double-tap for its own tempo. */
@Composable
private fun TempoBar(value: Float, color: Color, onChange: (Float) -> Unit) {
    val v by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    Canvas(
        Modifier.fillMaxWidth().height(22.dp)
            .semantics {
                contentDescription = "Deck B tempo"
                progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(value, -1f..1f)
                setProgress { change(it.coerceIn(-1f, 1f)); true }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { change(0f) }) }
            .pointerInput(Unit) {
                var raw = 0f
                detectHorizontalDragGestures(onDragStart = { raw = v }) { ch, dx ->
                    ch.consume()
                    raw = (raw + dx / (size.width / 2f)).coerceIn(-1f, 1f)
                    change(if (abs(raw) < 0.03f) 0f else raw)
                }
            },
    ) {
        val y = size.height / 2
        drawLine(Color.White.copy(alpha = 0.15f), Offset(0f, y), Offset(size.width, y), strokeWidth = 3f * density, cap = StrokeCap.Round)
        drawLine(Color.White.copy(alpha = 0.4f), Offset(size.width / 2, y - 6 * density), Offset(size.width / 2, y + 6 * density), strokeWidth = 1f * density)
        val x = size.width / 2 + value * size.width / 2
        drawLine(color, Offset(size.width / 2, y), Offset(x, y), strokeWidth = 3f * density, cap = StrokeCap.Round)
        drawCircle(Color.White, 7f * density, Offset(x, y))
    }
}

/** Cue · Start · Hand over: round buttons either side of a wide blue Start, like a player's. */
@Composable
private fun Transport(st: DjState) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassCircle(L.drawable.lucide_ic_skip_back, "Cue deck B (back to its first beat)", 56.dp, enabled = st.b.mediaId != null && st.fader <= 0.05f) { DjDesk.mixer?.djCueB() }
        Spacer(Modifier.width(12.dp))
        val label = when {
            st.b.mediaId == null -> "Nothing on B"
            st.armed -> "Waiting for the bar"
            st.bStarted && st.b.playing -> "Pause B"
            st.bStarted -> "Resume B"
            st.synced -> "Drop B on the beat"
            else -> "Start B"
        }
        val pulse by animateFloatAsState(if (st.armed) 1f else 0f, tween(300), label = "armed")
        val shape = RoundedCornerShape(50)
        Row(
            Modifier.weight(1f).height(60.dp).shadow(16.dp, shape, ambientColor = Blue, spotColor = Blue).clip(shape)
                .background(if (st.b.mediaId == null) Color.White.copy(alpha = 0.12f) else Blue.copy(alpha = 1f - pulse * 0.25f))
                .bounceClick(label, bounded = true, scaleDown = 0.97f, shape = shape) { DjDesk.mixer?.djPlayB() },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            LIcon(if (st.bStarted && st.b.playing) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, null, tint = Color.White, size = 18.dp)
        }
        Spacer(Modifier.width(12.dp))
        GlassCircle(L.drawable.lucide_ic_skip_forward, "Hand over to deck B now", 56.dp, enabled = st.bStarted) { DjDesk.mixer?.djHandOver() }
    }
}

/**
 * The crossfader as a glass slide: A's cover at the left end, B's at the right, a white thumb you drag across, and
 * chevrons pointing the way it's going.
 */
@Composable
private fun SlideFader(value: Float, artA: android.net.Uri?, artB: android.net.Uri?, modifier: Modifier, onChange: (Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val v by rememberUpdatedState(value)
    val shape = RoundedCornerShape(50)
    BoxWithConstraints(
        modifier.fillMaxWidth().height(68.dp).clip(shape).background(Glass).border(1.dp, GlassLine, shape)
            .pointerInput(Unit) {
                // Drag anywhere along it: the fader moves with your finger from where it was.
                var raw = 0f
                val travel = size.width - (56 + 12) * density
                detectHorizontalDragGestures(onDragStart = { raw = v }) { ch, dx ->
                    ch.consume()
                    raw = (raw + dx / travel).coerceIn(0f, 1f)
                    change(raw)
                }
            }
            .semantics {
                contentDescription = "Crossfader, deck A to deck B"
                progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(value, 0f..1f)
                setProgress { change(it.coerceIn(0f, 1f)); true }
            },
    ) {
        val thumb = 56.dp
        val pad = 6.dp
        val travel = maxWidth - thumb - pad * 2
        // The two ends.
        Artwork(artA, Modifier.align(Alignment.CenterStart).padding(start = pad).size(thumb).graphicsLayer { alpha = 0.55f }, CircleShape)
        Artwork(artB, Modifier.align(Alignment.CenterEnd).padding(end = pad).size(thumb).graphicsLayer { alpha = 0.55f }, CircleShape)
        // Chevrons in the middle.
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
            for (i in 0..2) LIcon(L.drawable.lucide_ic_chevron_right, null, tint = Color.White.copy(alpha = 0.25f + 0.25f * i * (1f - value)), size = 16.dp)
            Spacer(Modifier.width(8.dp))
            Text(if (value < 0.02f) "Slide to mix" else if (value > 0.98f) "On B" else "${(value * 100).toInt()}%", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
        }
        // The thumb.
        Box(
            Modifier.align(Alignment.CenterStart).offset(x = pad + travel * value).size(thumb).shadow(10.dp, CircleShape).clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color.White, Color(0xFFDDE3F0)))),
            contentAlignment = Alignment.Center,
        ) { LIcon(L.drawable.lucide_ic_music, null, tint = Color(0xFF111111), size = 20.dp) }
    }
}

@Composable
private fun Chip(label: String, icon: Int, on: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier.height(48.dp).clip(shape).background(if (on) Blue else Glass).border(1.dp, if (on) Blue else GlassLine, shape)
            .then(if (enabled) Modifier.bounceClick(label, bounded = true, scaleDown = 0.96f, shape = shape, onClick = onClick) else Modifier)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f },
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        LIcon(icon, null, tint = Color.White, size = 16.dp)
        Spacer(Modifier.width(8.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GlassPill(label: String, icon: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.height(52.dp).clip(shape).background(Glass).border(1.dp, GlassLine, shape)
            .bounceClick(label, bounded = true, scaleDown = 0.96f, shape = shape, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LIcon(icon, null, tint = Color.White, size = 18.dp)
        Spacer(Modifier.width(8.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun GlassCircle(icon: Int, label: String, size: Dp, solid: Boolean = false, tint: Color = Color.White, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (solid) tint else Color.Black.copy(alpha = 0.35f)).border(1.dp, GlassLine, CircleShape)
            .then(if (enabled) Modifier.bounceClick(label, bounded = true, scaleDown = 0.9f, shape = CircleShape, onClick = onClick) else Modifier)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f },
        contentAlignment = Alignment.Center,
    ) { LIcon(icon, label, tint = if (solid) Color(0xFF111111) else Color.White, size = size * 0.38f) }
}
