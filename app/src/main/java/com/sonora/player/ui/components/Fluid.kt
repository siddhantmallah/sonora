package com.sonora.player.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Fluid shapes: glass that looks poured rather than cut. Corners are rounded both ways, so a card can have a bite
 * taken out of it (with soft inner corners) for a button to sit in, and a bubble can flow out of the screen's edge.
 */

/**
 * A closed outline through [points], each corner rounded by its radius in [radii] (px). Works for outer and inner
 * corners alike: an inner corner gets a soft fillet. A radius is limited by its edges, sharing an edge with the
 * neighbouring corner when that one is rounded too.
 */
fun roundedPolygon(points: List<Offset>, radii: List<Float>): Path {
    val n = points.size
    val path = Path()
    if (n < 3) return path
    val k = 0.5523f // a cubic that matches a quarter circle
    fun len(a: Offset, b: Offset) = hypot(b.x - a.x, b.y - a.y)
    val r = FloatArray(n) { i ->
        val p = points[(i - 1 + n) % n]; val v = points[i]; val nx = points[(i + 1) % n]
        val prevShare = if (radii[(i - 1 + n) % n] > 0f) 0.5f else 1f
        val nextShare = if (radii[(i + 1) % n] > 0f) 0.5f else 1f
        min(radii[i], min(len(p, v) * prevShare, len(v, nx) * nextShare)).coerceAtLeast(0f)
    }
    for (i in 0..n) {
        val idx = i % n
        val p = points[(idx - 1 + n) % n]; val v = points[idx]; val nx = points[(idx + 1) % n]
        val a = v + (p - v) * (r[idx] / len(p, v).coerceAtLeast(0.001f))
        val b = v + (nx - v) * (r[idx] / len(v, nx).coerceAtLeast(0.001f))
        if (i == 0) path.moveTo(b.x, b.y)
        else {
            path.lineTo(a.x, a.y)
            if (r[idx] > 0f) path.cubicTo(
                a.x + (v.x - a.x) * k, a.y + (v.y - a.y) * k,
                b.x + (v.x - b.x) * k, b.y + (v.y - b.y) * k,
                b.x, b.y,
            )
        }
    }
    path.close()
    return path
}

/**
 * A rounded card with a soft bite out of its top-end and/or bottom-end corner, for a button or a label to nest in,
 * like a drop that has pulled back from it.
 */
class NotchShape(
    private val corner: Dp,
    private val fillet: Dp,
    private val topEnd: Pair<Dp, Dp>? = null,
    private val bottomEnd: Pair<Dp, Dp>? = null,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val w = size.width; val h = size.height
        val c = corner.toPx(); val f = fillet.toPx()
        val pts = ArrayList<Offset>(8); val rs = ArrayList<Float>(8)
        fun add(x: Float, y: Float, r: Float) { pts += Offset(x, y); rs += r }
        add(0f, 0f, c)
        if (topEnd != null) {
            val nw = topEnd.first.toPx(); val nh = topEnd.second.toPx()
            add(w - nw, 0f, c); add(w - nw, nh, f); add(w, nh, c)
        } else add(w, 0f, c)
        if (bottomEnd != null) {
            val nw = bottomEnd.first.toPx(); val nh = bottomEnd.second.toPx()
            add(w, h - nh, c); add(w - nw, h - nh, f); add(w - nw, h, c)
        } else add(w, h, c)
        add(0f, h, c)
        var path = roundedPolygon(pts, rs)
        if (layoutDirection == LayoutDirection.Rtl) {
            path = Path().apply { addPath(path) }.also { it.transform(androidx.compose.ui.graphics.Matrix().apply { scale(-1f, 1f); translate(-w, 0f) }) }
        }
        Outline.Generic(path)
    }
}

/**
 * A bubble glued to the screen's end edge: a pill whose end flares into the edge with soft fillets, the way a drop
 * clings to glass. [fillet] is the flare's size in px.
 */
class EdgeBubbleShape(private val fillet: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width; val h = size.height
        val f = min(fillet, h / 4f)
        val body = h - 2 * f
        val path = roundedPolygon(
            listOf(Offset(w, 0f), Offset(w, f), Offset(0f, f), Offset(0f, h - f), Offset(w, h - f), Offset(w, h)),
            listOf(0f, f, body / 2, body / 2, f, 0f),
        )
        if (layoutDirection == LayoutDirection.Rtl) path.transform(androidx.compose.ui.graphics.Matrix().apply { scale(-1f, 1f); translate(-w, 0f) })
        return Outline.Generic(path)
    }
}

/**
 * A bubble that squeezes out of the screen's end edge like liquid, settles with a wobble, and draws back in when you
 * swipe it away. [visible] false pours it back into the edge.
 */
@Composable
fun BoxScope.EdgeBubble(
    visible: Boolean,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    label: String,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val grow = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val flare = with(density) { 12.dp.toPx() }
    // Swiped back toward the edge it came out of: rightward, or leftward when the layout is mirrored.
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    LaunchedEffect(visible) {
        if (visible) {
            delay(450)
            // Out it comes, overshooting a little like a drop let go.
            grow.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 170f))
            // Two soft pulses so it catches the eye, then it rests.
            repeat(2) {
                delay(2600)
                grow.animateTo(0.9f, tween(220))
                grow.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = 260f))
            }
        } else grow.animateTo(0f, tween(260))
    }
    if (!visible && grow.value == 0f) return
    Box(
        modifier.align(Alignment.TopEnd)
            // Measured at full size, shown at the current share of its width: it pours out from the edge.
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                val g = grow.value.coerceAtLeast(0f)
                val w = (p.width * g).roundToInt().coerceAtLeast(0)
                // The slot is [w] wide at the end edge; the bubble starts at the slot's start, so the rest of it is
                // still past the edge, off screen. Overshooting (w wider than the bubble) keeps it glued to the edge.
                layout(w, p.height) { p.placeRelative((w - p.width).coerceAtLeast(0), 0) }
            }
            .graphicsLayer {
                // A touch of squash as it stretches: taller when narrow, settling round.
                val g = grow.value
                scaleY = 1f + (1f - g.coerceIn(0f, 1f)) * 0.18f + (g - 1f).coerceAtLeast(0f) * -0.25f
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f)
            }
            .shadow(10.dp, EdgeBubbleShape(flare), clip = false, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
            .background(color, EdgeBubbleShape(flare))
            .clip(EdgeBubbleShape(flare))
            .pointerInput(rtl) {
                var dx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dx = 0f },
                    onDragEnd = { if (dx > 40f) scope.launch { grow.animateTo(0f, tween(220)); onDismiss() } else scope.launch { grow.animateTo(1f, spring(dampingRatio = 0.5f)) } },
                ) { ch, d -> ch.consume(); dx += if (rtl) -d else d; scope.launch { grow.snapTo((1f - dx.coerceAtLeast(0f) / 400f).coerceIn(0.2f, 1f)) } }
            }
            // The swipe away, for TalkBack.
            .semantics { dismiss("Dismiss") { scope.launch { grow.animateTo(0f, tween(220)); onDismiss() }; true } }
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 22.dp, top = 12.dp + with(density) { flare.toDp() }, bottom = 12.dp + with(density) { flare.toDp() })
                .graphicsLayer { alpha = ((grow.value - 0.55f) / 0.45f).coerceIn(0f, 1f) },
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

// ---------------------------------------------------------------- liquid motion

/** Calls [onChange] when a finger lands on this element and lifts off, without taking the touch from its click. */
fun Modifier.onPressChange(onChange: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        onChange(true)
        waitForUpOrCancellation()
        onChange(false)
    }
}

/**
 * Surface tension for a bite and the button nested in it: 0 at rest, rising to 1 while the button is pressed (the
 * bite closes in around it) and springing back with a wobble when let go. It also ripples once whenever [pulse]
 * changes (play turning to pause, say).
 */
@Composable
fun rememberSurfaceTension(pressed: Boolean, pulse: Any? = null): androidx.compose.runtime.State<Float> {
    val a = remember { Animatable(0f) }
    LaunchedEffect(pressed) {
        if (pressed) a.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 900f))
        else a.animateTo(0f, spring(dampingRatio = 0.32f, stiffness = 300f))
    }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(pulse) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        a.animateTo(0.7f, tween(90))
        a.animateTo(0f, spring(dampingRatio = 0.3f, stiffness = 260f))
    }
    return a.asState()
}

/**
 * Two drops joined by a neck of liquid that thins as they pull apart: the end of a pill ([fieldRight], radius
 * [r] about [cy]) and a circle of the same radius centred at [cx]. Nothing is drawn once they've parted.
 */
fun androidx.compose.ui.graphics.drawscope.DrawScope.liquidNeck(fieldRight: Float, cx: Float, cy: Float, r: Float, color: Color, breakGap: Float) {
    val x1 = fieldRight - r
    val d = cx - x1
    val gap = d - 2 * r
    if (gap > breakGap || d <= 0f) return
    // Full thickness while overlapping, pinching to nothing at the break.
    val w = (r * (1f - ((gap + r * 0.6f) / (breakGap + r * 0.6f)).coerceIn(0f, 1f))).let { it * it / r }
    if (w < 0.5f) return
    val th = Math.toRadians(52.0)
    val cs = (r * kotlin.math.cos(th)).toFloat(); val sn = (r * kotlin.math.sin(th)).toFloat()
    val xm = (x1 + cx) / 2
    val p = Path().apply {
        moveTo(x1 + cs, cy - sn)
        quadraticTo(xm, 2 * (cy - w) - (cy - sn), cx - cs, cy - sn)
        lineTo(cx - cs, cy + sn)
        quadraticTo(xm, 2 * (cy + w) - (cy + sn), x1 + cs, cy + sn)
        close()
    }
    drawPath(p, color)
}

/**
 * A pill whose end is scooped out in a round cradle, with soft fillets where the scoop meets the edges, so a round
 * button can sit in it, half in and half out, centred on the pill's end. [bite] is the cradle's radius (the button's
 * radius plus the gap around it), [fillet] the rounding where it meets the top and bottom.
 */
class CradleShape(private val bite: Dp, private val fillet: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val w = size.width; val h = size.height
        val r = h / 2
        val cy = h / 2
        val rb = bite.toPx().coerceAtLeast(r + 1f)
        val cx = w
        val half = kotlin.math.sqrt(rb * rb - r * r)          // where the cradle cuts the top and bottom edges
        val xTop = cx - half
        val f = min(fillet.toPx(), half).coerceAtLeast(0f)
        val theta0 = Math.toDegrees(kotlin.math.atan2(-r.toDouble(), -half.toDouble())).toFloat() // e.g. -118°
        val delta = Math.toDegrees((f / rb).toDouble()).toFloat()
        val start = theta0 - delta
        val sweep = -(360f + 2 * start)
        fun pt(deg: Float) = Offset(cx + rb * kotlin.math.cos(Math.toRadians(deg.toDouble())).toFloat(), cy + rb * kotlin.math.sin(Math.toRadians(deg.toDouble())).toFloat())
        val b1 = pt(start); val b2 = pt(-start)
        val path = Path().apply {
            moveTo(r, 0f)
            lineTo(xTop - f, 0f)
            quadraticTo(xTop, 0f, b1.x, b1.y)
            arcTo(androidx.compose.ui.geometry.Rect(cx - rb, cy - rb, cx + rb, cy + rb), start, sweep, false)
            quadraticTo(xTop, h, xTop - f, h)
            lineTo(r, h)
            arcTo(androidx.compose.ui.geometry.Rect(0f, 0f, 2 * r, h), 90f, 180f, false)
            close()
        }
        if (layoutDirection == LayoutDirection.Rtl) path.transform(androidx.compose.ui.graphics.Matrix().apply { scale(-1f, 1f); translate(-w, 0f) })
        Outline.Generic(path)
    }
}

// ---------------------------------------------------------------- what the moat says

/**
 * A ring of light in the moat between a bite and the round button nested in it, so the gap says something: how far
 * through the song you are, or how long until the next one. Drawn behind the button and centred on it; [radius] (px)
 * follows the liquid, so the ring is squeezed under the button when the bite closes in around it.
 */
fun Modifier.moatRing(
    progress: () -> Float,
    color: () -> Color,
    track: Color,
    radius: androidx.compose.ui.unit.Density.() -> Float,
    stroke: Dp = 2.5.dp,
    /** When given, the ring swells and glows with the music. */
    pulse: com.sonora.player.ui.fluid.MusicPulse? = null,
    /** The ring's own soft glow. Off when the surface around it carries the light instead. */
    glow: Boolean = true,
): Modifier = this.then(
    Modifier.drawBehind {
        val r = radius(this)
        if (r <= 0f) return@drawBehind
        val level = if (pulse != null && pulse.enabled) pulse.level.floatValue else 0f
        val beat = if (pulse != null && pulse.enabled) pulse.beat.floatValue else 0f
        val s = stroke.toPx() * (1f + 0.5f * level)
        // A soft glow of the ring's colour that breathes with the beat.
        if (glow && level > 0.02f) drawCircle(
            color().copy(alpha = 0.22f * level + 0.18f * beat), r, center,
            style = androidx.compose.ui.graphics.drawscope.Stroke(s * 3.2f),
        )
        drawCircle(track, r, center, style = androidx.compose.ui.graphics.drawscope.Stroke(s))
        val p = progress().coerceIn(0f, 1f)
        if (p > 0.002f) drawArc(
            color(), -90f, 360f * p, useCenter = false,
            topLeft = Offset(center.x - r, center.y - r), size = Size(2 * r, 2 * r),
            style = androidx.compose.ui.graphics.drawscope.Stroke(s, cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
    },
)

/**
 * 0 while the music plays, easing to 1 when it pauses: a paused bite settles in a little closer around its button,
 * like liquid coming to rest, and opens again with a wobble when the music starts.
 */
@Composable
fun rememberSettle(playing: Boolean): androidx.compose.runtime.State<Float> =
    androidx.compose.animation.core.animateFloatAsState(
        if (playing) 0f else 1f,
        if (playing) spring(dampingRatio = 0.4f, stiffness = 220f) else spring(dampingRatio = 0.9f, stiffness = 120f),
        label = "settle",
    )
