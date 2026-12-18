package com.sonora.player.ui.player

import android.net.Uri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.sonora.player.ui.components.LIcon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import com.composables.icons.lucide.R as L

/**
 * The player's Record page: the song's cover is the sleeve, and the record lives inside it. Press play and the record
 * slides out, spins up to 33⅓ and the tonearm swings over and sets down on the groove; the needle creeps in toward the
 * label as the song goes on, so where the arm sits is how far in you are. Pause and the record spins down, the arm
 * lifts and goes back to its rest, the record slips half back into the sleeve. Drag across the record to move the
 * needle (seek; a light tick every 15 seconds), tap the label or the sleeve to play or pause.
 * Everything that moves is read while drawing, so the spin never recomposes the page.
 */
@Composable
fun RecordPage(
    artUri: Uri?,
    position: State<Long>,
    durationMs: Long,
    isPlaying: Boolean,
    colors: List<Color>,
    seekable: Boolean,
    onSeek: (Long) -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = remember(colors) { needleColor(colors) }
    val vinylTarget = remember(colors) { vinylColors(colors) }
    val vDeep by androidx.compose.animation.animateColorAsState(vinylTarget.deep, androidx.compose.animation.core.tween(900), label = "vDeep")
    val vBody by androidx.compose.animation.animateColorAsState(vinylTarget.body, androidx.compose.animation.core.tween(900), label = "vBody")
    val vEdge by androidx.compose.animation.animateColorAsState(vinylTarget.edge, androidx.compose.animation.core.tween(900), label = "vEdge")
    val vinyl = Vinyl(vDeep, vBody, vEdge)
    val grain = remember { grainBitmap() }
    val haptics = LocalHapticFeedback.current
    // Where your finger has the needle while dragging, and where it was let go until the player catches up there
    // (the position is polled, so without this the arm would flick back for a moment after a seek).
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    var held by remember { mutableStateOf<Pair<Float, Long>?>(null) }
    val duration by rememberUpdatedState(durationMs)
    val canSeek = seekable && durationMs > 0
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentToggle by rememberUpdatedState(onToggle)
    val playing = rememberUpdatedState(isPlaying)

    fun frac(): Float {
        dragFrac?.let { return it }
        if (!seekable) return 0.12f
        val d = duration
        val now = if (d > 0) (position.value.toFloat() / d).coerceIn(0f, 1f) else 0f
        held?.let { (f, at) ->
            if (android.os.SystemClock.uptimeMillis() - at < 1500 && abs(now - f) > 0.004f) return f
        }
        return now
    }

    // The platter: spins up quickly and runs down slowly, like a real one.
    val angle = remember { mutableFloatStateOf(0f) }
    val speed = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = -1L
        while (true) {
            if (!playing.value && speed.floatValue < 0.5f) {
                speed.floatValue = 0f
                snapshotFlow { playing.value }.first { it }
                last = -1L
            }
            withFrameNanos { n ->
                if (last > 0) {
                    val dt = ((n - last) / 1e9f).coerceAtMost(0.05f)
                    val target = if (playing.value) RPM_DEG else 0f
                    val k = if (target > speed.floatValue) 3.2f else 1.3f
                    speed.floatValue += (target - speed.floatValue) * (dt * k).coerceAtMost(1f)
                    angle.floatValue = (angle.floatValue + speed.floatValue * dt) % 360f
                }
                last = n
            }
        }
    }
    // Out of the sleeve while playing (or while you're cueing), half back in when paused; the arm follows a beat later.
    val slide = animateFloatAsState(if (isPlaying || dragFrac != null) 1f else 0f, spring(dampingRatio = 0.82f, stiffness = 140f), label = "slide")
    val armDown = animateFloatAsState(
        if (isPlaying || dragFrac != null) 1f else 0f,
        if (isPlaying) tween(700, delayMillis = 260, easing = FastOutSlowInEasing) else tween(520, easing = FastOutSlowInEasing),
        label = "arm",
    )

    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight - 40.dp).coerceAtLeast(140.dp)
        val density = LocalDensity.current
        val d = with(density) { side.toPx() }
        val g = remember(d) { Geometry(d) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(side)
                    .semantics { contentDescription = "Record. Drag across it to move the needle; tap the label to play or pause" }
                    .pointerInput(canSeek, g) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val c = g.recordCenter(slide.value)
                            val r = (down.position - c).getDistance()
                            // The record only where you can see it: the part behind the sleeve belongs to the sleeve.
                            val overSleeve = down.position.x < g.sleeve && abs(down.position.y - d / 2) < g.sleeve / 2
                            val onRecord = !overSleeve && r > g.labelR + 4f && r < g.recordR * 1.04f
                            if (canSeek && onRecord) {
                                // Cueing: the needle goes where your finger is, measured from the middle of the record.
                                down.consume()
                                var f = g.fracAt(r)
                                dragFrac = f
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                var step = (f * duration / 15_000).toInt()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    ch.consume()
                                    if (!ch.pressed) break
                                    f = g.fracAt((ch.position - g.recordCenter(slide.value)).getDistance())
                                    dragFrac = f
                                    val st = (f * duration / 15_000).toInt()
                                    if (st != step) { step = st; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                }
                                held = f to android.os.SystemClock.uptimeMillis()
                                dragFrac = null
                                currentOnSeek((f * duration).toLong())
                            } else {
                                // A tap on the label or the sleeve plays or pauses; a swipe is left to the pager.
                                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                                if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                                val onLabel = (up.position - g.recordCenter(slide.value)).getDistance() < g.labelR
                                val onSleeve = up.position.x < g.sleeve && abs(up.position.y - d / 2) < g.sleeve / 2
                                if (onLabel || onSleeve) { up.consume(); currentToggle() }
                            }
                        }
                    },
            ) {
                // ---- The record, behind the sleeve.
                Canvas(Modifier.fillMaxSize()) {
                    val c = g.recordCenter(slide.value)
                    val outer = g.recordR
                    drawCircle(Color.Black.copy(alpha = 0.35f), outer + 6f, c + Offset(6f, 10f))
                    // Coloured vinyl pressed in the cover's own shade: deep in the middle, light coming through
                    // toward the rim, with a darker band where the lead-out grooves are.
                    drawCircle(
                        Brush.radialGradient(
                            0f to vinyl.deep, (g.labelR / outer) to vinyl.deep, 0.62f to vinyl.body, 0.93f to vinyl.edge, 0.965f to vinyl.deep, 1f to vinyl.body,
                            center = c, radius = outer,
                        ),
                        outer, c,
                    )
                    rotate(angle.floatValue, c) {
                        drawCircle(ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated)), outer, c, alpha = 0.16f)
                    }
                    // Grooves, with the quiet gaps between tracks a little brighter.
                    var gr = g.labelR + g.groove * 3
                    var i = 0
                    while (gr < outer - g.groove * 2) {
                        val gap = i % 23 == 0
                        drawCircle(
                            if (gap) Color.Black.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.035f), gr, c,
                            style = Stroke(if (gap) 2f else 1f),
                        )
                        gr += g.groove; i++
                    }
                    // The light stays where it is while the record turns under it.
                    drawCircle(
                        Brush.sweepGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.10f), Color.Transparent, Color.Transparent, Color.White.copy(alpha = 0.07f), Color.Transparent),
                            c,
                        ),
                        outer, c,
                    )
                    // Where the needle is: a thin ring in the cover's colour.
                    val f = frac()
                    if (armDown.value > 0.02f) drawCircle(accent.copy(alpha = 0.35f * armDown.value), g.radiusAt(f), c, style = Stroke(2.5f))
                    drawCircle(Color.White.copy(alpha = 0.06f), outer - 0.5f, c, style = Stroke(1f))
                }
                // ---- The label: the cover, turning with the record.
                val labelDp = with(density) { (g.labelR * 2).toDp() }
                Box(
                    Modifier
                        .offset { val c = g.recordCenter(slide.value); IntOffset((c.x - g.labelR).toInt(), (c.y - g.labelR).toInt()) }
                        .size(labelDp)
                        .graphicsLayer { rotationZ = angle.floatValue }
                        .clip(CircleShape)
                        .background(Brush.linearGradient(colors.ifEmpty { listOf(Color.DarkGray, Color.Black) })),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artUri != null) coil3.compose.AsyncImage(
                        model = artUri, contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(Modifier.fillMaxSize().border(3.dp, Color(0xFF1A1917), CircleShape))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFE8E4DC)))
                }
                // ---- The sleeve: the cover, worn a little, open on the right where the record comes out.
                val sleeveDp = with(density) { g.sleeve.toDp() }
                Box(
                    Modifier.align(Alignment.CenterStart).size(sleeveDp)
                        .shadow(18.dp, RoundedCornerShape(3.dp), clip = false)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Brush.linearGradient(colors.ifEmpty { listOf(Color.DarkGray, Color.Black) })),
                ) {
                    if (artUri != null) coil3.compose.AsyncImage(
                        model = artUri, contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Canvas(Modifier.fillMaxSize()) {
                        val w = size.width
                        // Ring wear: the record inside has rubbed a faint circle into the card.
                        drawCircle(Color.White.copy(alpha = 0.07f), w * 0.46f, center, style = Stroke(w * 0.02f))
                        drawRect(ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated)), alpha = 0.06f, blendMode = androidx.compose.ui.graphics.BlendMode.Overlay)
                        // The opening, and a soft edge of light along the top.
                        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.28f)), w * 0.86f, w))
                        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.Transparent), 0f, w * 0.18f))
                    }
                    if (!isPlaying) Box(Modifier.align(Alignment.BottomStart).padding(10.dp).size(34.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                        LIcon(L.drawable.lucide_ic_play, null, tint = Color.White, size = 16.dp)
                    }
                }
                // ---- The tonearm, over everything.
                Canvas(Modifier.fillMaxSize()) {
                    val c = g.recordCenter(slide.value)
                    val target = g.armAngleFor(c, g.radiusAt(frac()))
                    val a = REST + (target - REST) * armDown.value
                    val dir = Offset(-sin(a), cos(a))
                    val tip = g.pivot + dir * g.arm
                    val lift = (1f - armDown.value) * 5f
                    // Shadow first, offset by how high the arm is lifted.
                    val sh = Offset(5f + lift, 8f + lift)
                    drawLine(Color.Black.copy(alpha = 0.3f), g.pivot + sh, tip + sh, g.armW, StrokeCap.Round)
                    // Counterweight, behind the pivot.
                    val back = g.pivot - dir * g.arm * 0.22f
                    drawLine(Color(0xFF9A9A9A), g.pivot, back, g.armW * 1.1f, StrokeCap.Round)
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFEDEDED), Color(0xFF6E6E6E)), back - Offset(4f, 4f), g.armW * 2.4f), g.armW * 2f, back)
                    // The arm: brushed metal with a line of light down it.
                    drawLine(Color(0xFFBDBDBD), g.pivot, tip, g.armW, StrokeCap.Round)
                    drawLine(Color.White.copy(alpha = 0.75f), g.pivot, tip, g.armW * 0.3f, StrokeCap.Round)
                    // Headshell: a short block angled in at the tip, the cartridge in the cover's colour.
                    val head = Offset(-sin(a + 0.45f), cos(a + 0.45f))
                    val headEnd = tip + head * g.armW * 5f
                    drawLine(Color(0xFF2A2A2A), tip, headEnd, g.armW * 2.6f, StrokeCap.Square)
                    drawLine(accent, tip + head * g.armW * 1.5f, headEnd, g.armW * 1.4f, StrokeCap.Square)
                    // The pivot base.
                    drawCircle(Brush.radialGradient(listOf(Color(0xFF5A5A5A), Color(0xFF1C1C1C)), g.pivot, g.armW * 6f), g.armW * 5.5f, g.pivot)
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFF2F2F2), Color(0xFF8A8A8A)), g.pivot - Offset(3f, 3f), g.armW * 3f), g.armW * 2.6f, g.pivot)
                }
            }
            Spacer(Modifier.height(12.dp))
            // While cueing: where you'd land. Otherwise empty (the seek bar below already shows the time).
            val shown = dragFrac
            Text(
                when {
                    !seekable -> "Live"
                    shown != null -> "${clock((shown * durationMs).toLong())} / ${clock(durationMs)}"
                    else -> ""
                },
                color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.labelLarge.merge(TextStyle(fontFeatureSettings = "tnum")),
                modifier = Modifier.height(20.dp),
            )
        }
    }
}

/** Degrees a second at 33⅓ rpm. */
private const val RPM_DEG = 200f

/** The arm's resting angle: straight down from the pivot, off the record. */
private const val REST = 0f

/** Where everything sits, for a square of side [d] pixels. */
private class Geometry(val d: Float) {
    val sleeve = d * 0.64f
    val recordR = sleeve * 0.48f
    val labelR = recordR * 0.34f
    val groove = recordR * 0.012f
    val pivot = Offset(d * 0.95f, d * 0.12f)
    val arm = d * 0.45f
    val armW = d * 0.012f
    private val outerGroove = recordR * 0.93f
    private val innerGroove = labelR * 1.12f

    /** The record's centre: tucked in the sleeve at 0, slid out at 1. */
    fun recordCenter(slide: Float) = Offset(sleeve / 2 + sleeve * (0.18f + 0.38f * slide), d / 2)
    fun radiusAt(f: Float) = outerGroove + (innerGroove - outerGroove) * f.coerceIn(0f, 1f)
    fun fracAt(r: Float) = ((outerGroove - r) / (outerGroove - innerGroove)).coerceIn(0f, 1f)

    /** The arm angle (0 straight down, swinging left) at which the needle first reaches [r] from the record's centre. */
    fun armAngleFor(c: Offset, r: Float): Float {
        fun dist(a: Float) = (pivot + Offset(-sin(a), cos(a)) * arm - c).getDistance()
        var lo = 0f
        var hi = 0f
        val step = 0.02f
        var a = 0f
        while (a < 1.6f) {
            if (dist(a) <= r) { hi = a; break }
            lo = a; a += step
        }
        if (hi == 0f) return lo
        repeat(12) { val m = (lo + hi) / 2; if (dist(m) <= r) hi = m else lo = m }
        return hi
    }
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** The three shades of a coloured pressing. */
private data class Vinyl(val deep: Color, val body: Color, val edge: Color)

/**
 * A record pressed in the cover's colour: its most colourful shade, darkened enough that the grooves and the light
 * still read, and lighter toward the rim where a coloured pressing lets light through. A grey or black-and-white
 * cover gets classic black vinyl.
 */
private fun vinylColors(colors: List<Color>): Vinyl {
    fun chroma(c: Color) = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
    val best = colors.maxByOrNull(::chroma)
    if (best == null || chroma(best) < 0.16f) return Vinyl(Color(0xFF0C0B0B), Color(0xFF151414), Color(0xFF1E1D1C))
    fun dark(k: Float) = androidx.compose.ui.graphics.lerp(best, Color.Black, k)
    return Vinyl(dark(0.78f), dark(0.55f), dark(0.30f))
}

/** The cover's most colourful shade, lifted so it reads on the black vinyl; amber when the cover is grey. */
private fun needleColor(colors: List<Color>): Color {
    fun chroma(c: Color) = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
    val best = colors.maxByOrNull(::chroma)
    if (best == null || chroma(best) < 0.18f) return Color(0xFFF5B83D)
    var c: Color = best
    var i = 0
    while (c.luminance() < 0.4f && i < 6) { c = androidx.compose.ui.graphics.lerp(c, Color.White, 0.2f); i++ }
    return c
}

/** A small tile of grey speckle, repeated across the vinyl. */
private fun grainBitmap(): ImageBitmap {
    val n = 128
    val rnd = java.util.Random(7)
    val px = IntArray(n * n) {
        val v = rnd.nextInt(256)
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
    return android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}
