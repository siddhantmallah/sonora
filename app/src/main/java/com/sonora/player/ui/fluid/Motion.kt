package com.sonora.player.ui.fluid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/*
 * How Radioly moves: pages pour out of where you touched, cards give under your finger and wobble back, lists stretch
 * like liquid when you fling them and ease rows in as they arrive. All of it is springs, so nothing stops dead.
 */

// ---------------------------------------------------------------- where you last touched

/** The last place a finger came down on the screen (window pixels); pages pour out from there. */
object TouchOrigin {
    @Volatile var x = Float.NaN
    @Volatile var y = Float.NaN
    @Volatile var at = 0L
}

/** Notes every touch (without taking it), for [TouchOrigin]. Put it on the app's root. */
fun Modifier.trackTouchOrigin(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        TouchOrigin.x = down.position.x
        TouchOrigin.y = down.position.y
        TouchOrigin.at = System.currentTimeMillis()
    }
}

// ---------------------------------------------------------------- pages that pour in

/**
 * A drop with a living edge: a circle of [radius] around [center] whose rim ripples (less and less as it grows),
 * like liquid spreading over glass.
 */
class LiquidRevealShape(private val center: Offset, private val radius: Float, private val wobble: Float, private val phase: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        val n = 72
        for (i in 0..n) {
            val a = (i.toFloat() / n) * 2f * PI.toFloat()
            val r = radius * (1f + wobble * (0.55f * sin(3 * a + phase) + 0.3f * sin(5 * a - phase * 1.3f) + 0.15f * sin(8 * a + phase * 0.7f)))
            val x = center.x + r * cos(a)
            val y = center.y + r * sin(a)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return Outline.Generic(path)
    }
}

/**
 * Pours a newly opened page out of the spot you tapped: it spreads as a drop with a rippling edge and settles
 * full-screen. Only the first time the page opens (coming back to it, it's simply there).
 */
@Composable
fun PourIn(key: String, enabled: Boolean, content: @Composable () -> Unit) {
    val done = rememberSaveable(key) { booleanArrayOf(!enabled) }
    val t = remember { Animatable(if (done[0]) 1f else 0f) }
    val origin = remember { Offset(TouchOrigin.x, TouchOrigin.y).takeIf { !it.x.isNaN() && System.currentTimeMillis() - TouchOrigin.at < 1500 } }
    val windowPos = remember { floatArrayOf(0f, 0f) }
    LaunchedEffect(Unit) {
        if (done[0]) return@LaunchedEffect
        t.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 170f, visibilityThreshold = 0.001f))
        done[0] = true
    }
    Box(
        Modifier
            .onGloballyPositioned { c -> val b = c.boundsInWindow(); windowPos[0] = b.left; windowPos[1] = b.top }
            .graphicsLayer {
                val p = t.value
                if (p >= 0.999f) { clip = false; return@graphicsLayer }
                val w = size.width; val h = size.height
                // Not laid out yet: c / w below would make a NaN pivot.
                if (w <= 0f || h <= 0f) return@graphicsLayer
                val c = origin?.let { Offset(it.x - windowPos[0], it.y - windowPos[1]) } ?: Offset(w / 2, h * 0.6f)
                val far = listOf(Offset.Zero, Offset(w, 0f), Offset(0f, h), Offset(w, h)).maxOf { hypot(it.x - c.x, it.y - c.y) }
                clip = true
                shape = LiquidRevealShape(c, far * 1.08f * p + 24f * (1 - p), wobble = 0.09f * (1f - p), phase = p * 9f)
                // The page itself rises a touch as it spreads, then settles.
                val s = 0.94f + 0.06f * p
                scaleX = s; scaleY = s
                transformOrigin = TransformOrigin((c.x / w).coerceIn(0f, 1f), (c.y / h).coerceIn(0f, 1f))
            },
    ) { content() }
}

// ---------------------------------------------------------------- cards that give under your finger

/**
 * Liquid press for cards and rows: hold it and it sinks in a little; let go and it springs back with a wobble.
 * It waits a moment before sinking and lets go as soon as the finger moves, so scrolling a list never squashes it.
 */
fun Modifier.liquidPress(depth: Float = 0.965f): Modifier = composed {
    val k = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    this
        .pointerInput(Unit) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var sink: Job? = scope.launch { delay(70); k.animateTo(depth, spring(dampingRatio = 0.75f, stiffness = 900f)) }
                var lifted = false
                while (!lifted) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) lifted = true
                    else if (sink != null && (ch.position - down.position).getDistance() > slop) {
                        sink.cancel(); sink = null
                        scope.launch { k.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 500f)) }
                    }
                }
                sink?.cancel()
                // Let go: back past where it started, then settle, like a drop bouncing.
                scope.launch { k.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = 420f)) }
            }
        }
        .graphicsLayer { scaleX = k.value; scaleY = k.value }
}

// ---------------------------------------------------------------- lists that flow

/**
 * Jelly for a scrolling list: flinging it stretches the rows apart a little in the direction of travel, and they
 * close up again on a spring when it slows, as if the list were liquid. Feed it the list's scrolling with
 * [connection]; rows read [stretch] while drawing.
 */
@Stable
class Jelly {
    val stretch = mutableFloatStateOf(0f)
    internal val push = mutableFloatStateOf(0f)
    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y != 0f) push.floatValue = (push.floatValue + consumed.y * 0.35f).coerceIn(-90f, 90f)
            return Offset.Zero
        }
    }
}

val LocalJelly = compositionLocalOf<Jelly?> { null }

@Composable
fun rememberJelly(): Jelly {
    val jelly = remember { Jelly() }
    LaunchedEffect(jelly) {
        while (isActive) {
            // Rest (no frames at all) until the list is scrolled.
            androidx.compose.runtime.snapshotFlow { jelly.push.floatValue }.first { abs(it) >= 0.05f }
            var v = 0f
            while (isActive) {
                withFrameNanos { }
                // A spring pulling the stretch toward the scroll's push, while the push itself fades.
                val x = jelly.stretch.floatValue
                val target = jelly.push.floatValue
                v = (v + (target - x) * 0.18f) * 0.72f
                jelly.push.floatValue = target * 0.80f
                val nx = x + v
                if (abs(nx) < 0.05f && abs(jelly.push.floatValue) < 0.05f && abs(v) < 0.05f) {
                    jelly.stretch.floatValue = 0f
                    jelly.push.floatValue = 0f
                    break
                }
                jelly.stretch.floatValue = nx
            }
        }
    }
    return jelly
}

/**
 * A row in a flowing list: as it comes up from the bottom edge it rises and fades into place, and while the list is
 * flung it drifts with the [LocalJelly] stretch (rows further from the middle drift more). Everything happens while
 * drawing, so scrolling stays cheap.
 */
fun Modifier.flowItem(state: LazyListState, key: Any, jelly: Jelly?): Modifier = graphicsLayer {
    val info = state.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return@graphicsLayer
    val end = info.viewportEndOffset.toFloat()
    val start = info.viewportStartOffset.toFloat()
    val top = item.offset.toFloat()
    // Arriving at the bottom: rises and comes into focus over its first ~220 px on screen.
    val entering = ((end - top) / 220f).coerceIn(0f, 1f)
    val e = 1f - (1f - entering) * (1f - entering)
    translationY = (1f - e) * 48f
    alpha = 0.35f + 0.65f * e
    val s = 0.95f + 0.05f * e
    scaleX = s; scaleY = s
    transformOrigin = TransformOrigin(0.5f, 0f)
    if (jelly != null) {
        val mid = (start + end) / 2f
        val rel = ((top + item.size / 2f) - mid) / ((end - start) / 2f).coerceAtLeast(1f)
        translationY += jelly.stretch.floatValue * rel.coerceIn(-1.2f, 1.2f)
    }
}

/** `item { }` for a flowing list: the row eases in from the bottom and stretches with the list (see [flowItem]). */
fun LazyListScope.flowItem(state: LazyListState, jelly: Jelly?, key: Any, contentType: Any? = null, content: @Composable LazyItemScope.() -> Unit) {
    item(key = key, contentType = contentType) {
        Box(Modifier.flowItem(state, key, jelly)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalInFlow provides true) { content() }
        }
    }
}

/** True inside rows that already flow (Home's sections), so a row within one doesn't flow twice. */
val LocalInFlow = compositionLocalOf { false }

/**
 * Flowing for any row or card, wherever it is: it finds its own place on screen, rises into place as it comes up
 * from the bottom of the screen, and drifts with the page's [LocalJelly] stretch while lists are flung.
 */
fun Modifier.flowing(): Modifier = composed {
    if (LocalInFlow.current) return@composed this
    val jelly = LocalJelly.current
    val y = remember { androidx.compose.runtime.mutableFloatStateOf(Float.NaN) }
    val h = remember { floatArrayOf(0f) }
    val screen = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toFloat().coerceAtLeast(1f)
    this
        .onGloballyPositioned { c ->
            h[0] = c.size.height.toFloat()
            y.floatValue = c.boundsInWindow().top
        }
        .graphicsLayer {
            val top = y.floatValue
            if (top.isNaN()) return@graphicsLayer
            val entering = ((screen - top) / 220f).coerceIn(0f, 1f)
            val e = 1f - (1f - entering) * (1f - entering)
            translationY = (1f - e) * 40f
            alpha = 0.4f + 0.6f * e
            val s = 0.96f + 0.04f * e
            scaleX = s; scaleY = s
            transformOrigin = TransformOrigin(0.5f, 0f)
            if (jelly != null) {
                val rel = ((top + h[0] / 2f) - screen / 2f) / (screen / 2f)
                translationY += jelly.stretch.floatValue * rel.coerceIn(-1.2f, 1.2f)
            }
        }
}
