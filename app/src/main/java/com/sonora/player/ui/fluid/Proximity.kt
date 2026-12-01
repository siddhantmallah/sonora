package com.sonora.player.ui.fluid

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/*
 * Air gestures: the proximity sensor (the little eye beside the front camera that turns the screen off during calls)
 * as a way to play music without touching the phone. Wave a hand over the top of the phone to skip; hold it there to
 * pause or play. The liquid answers before the gesture is done: a drop reaches out of the screen edge right under the
 * sensor (the top in portrait, the left or right edge in landscape, wherever the sensor ended up), every piece of goo
 * on screen swells a little towards your hand, and the drop flicks away (skip) or fills into a ring (pause).
 */

/** What a hand over the sensor meant. */
enum class AirGesture { WAVE, HOLD }

object AirGestures {
    private val _events = MutableSharedFlow<AirGesture>(extraBufferCapacity = 4)
    /** Every finished air gesture. Screens that own a "next" of their own (the Recap's stories) listen here. */
    val events: SharedFlow<AirGesture> = _events.asSharedFlow()

    /**
     * Set while a screen consumes waves itself (the Recap steps through its stories), so the app doesn't also skip
     * the song. Holds still pause and play.
     */
    @Volatile var waveOwner: Any? = null

    internal fun emit(g: AirGesture) { _events.tryEmit(g) }
}

/** How close a hand is to the sensor, 0 (none) to 1 (covering it), smoothed for drawing. Swells goo on screen. */
val LocalHandNear = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(0f) }

private const val WAVE_MIN_MS = 60L
private const val WAVE_MAX_MS = 900L
private const val HOLD_MS = 1100L
/** Covered longer than this is a pocket, a bag or a phone lying face down: not a gesture. */
private const val COVERED_MS = 4500L

/**
 * Listens to the proximity sensor while [enabled] and the app is on screen, turns hands into [AirGesture]s, and
 * draws the liquid that answers them over [content]. [onGesture] gets each gesture (after [AirGestures.events]).
 */
@Composable
fun AirGestureHost(enabled: Boolean, onGesture: (AirGesture) -> Unit, content: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current
    val near = remember { mutableStateOf(false) }
    val nearSince = remember { mutableStateOf(0L) }
    // The drop's life: reach (0..1, how far it's out), hold progress (0..1), and what it finally did.
    val reach = remember { Animatable(0f) }
    val hold = remember { Animatable(0f) }
    var done by remember { mutableStateOf<AirGesture?>(null) }
    var doneTick by remember { mutableIntStateOf(0) }
    val flick = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val gesture = androidx.compose.runtime.rememberUpdatedState(onGesture)

    DisposableEffect(enabled, lifecycle) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        if (!enabled || sm == null || sensor == null) return@DisposableEffect onDispose { }
        // Binary sensors report 0 (near) or their max range (far); ranging ones report centimetres.
        val threshold = if (sensor.maximumRange <= 10f) sensor.maximumRange * 0.99f else 4f
        var first = true
        var holdFired = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val isNear = e.values[0] < threshold
                // The first reading only says how things are now (a phone that's already covered isn't a gesture).
                if (first) { first = false; near.value = false; if (isNear) nearSince.value = -1L; return }
                if (isNear == near.value) return
                val now = android.os.SystemClock.uptimeMillis()
                if (isNear) {
                    near.value = true; nearSince.value = now; holdFired = false
                    scope.launch {
                        reach.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 260f))
                    }
                    val mine = now
                    scope.launch {
                        hold.snapTo(0f)
                        delay(250)
                        if (!near.value || nearSince.value != mine) return@launch
                        hold.animateTo(1f, tween((HOLD_MS - 250).toInt(), easing = LinearEasing))
                        if (near.value && nearSince.value == mine && !holdFired) {
                            holdFired = true
                            done = AirGesture.HOLD; doneTick++
                            AirGestures.emit(AirGesture.HOLD)
                            gesture.value(AirGesture.HOLD)
                        }
                        // Still covered long after: it's in a pocket or face down. Let the drop sink back quietly.
                        delay(COVERED_MS - HOLD_MS)
                        if (near.value && nearSince.value == mine) { reach.animateTo(0f, tween(400)); hold.snapTo(0f) }
                    }
                } else {
                    val held = now - nearSince.value
                    near.value = false
                    val wasCovered = nearSince.value <= 0
                    nearSince.value = 0L
                    if (!wasCovered && !holdFired && held in WAVE_MIN_MS..WAVE_MAX_MS) {
                        done = AirGesture.WAVE; doneTick++
                        AirGestures.emit(AirGesture.WAVE)
                        gesture.value(AirGesture.WAVE)
                    }
                    scope.launch { hold.animateTo(0f, tween(220)) }
                    scope.launch { reach.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 200f)) }
                }
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            when (ev) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> { first = true; sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) }
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                    sm.unregisterListener(listener); near.value = false
                    scope.launch { reach.snapTo(0f); hold.snapTo(0f) }
                }
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); sm.unregisterListener(listener) }
    }
    // A finished gesture: the drop flicks off sideways (skip) or pops with a ring (pause/play).
    LaunchedEffect(doneTick) {
        if (doneTick == 0) return@LaunchedEffect
        flick.snapTo(0f)
        flick.animateTo(1f, tween(620))
        flick.snapTo(0f)
    }
    val hand = remember { derivedHand(reach) }
    androidx.compose.runtime.CompositionLocalProvider(LocalHandNear provides hand) {
        Box(Modifier.fillMaxSize()) {
            content()
            if (enabled) AirDrop(reach, hold, flick, done)
        }
    }
}

private fun derivedHand(a: Animatable<Float, *>): State<Float> = androidx.compose.runtime.derivedStateOf { a.value.coerceIn(0f, 1.2f) }

/** Which screen edge the sensor sits on now: 0 top, 1 left, 2 right, 3 bottom. */
@Composable
private fun sensorEdge(): Int {
    val context = LocalContext.current
    LocalConfiguration.current // re-read on rotation
    val rot = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 30) context.display?.rotation else null
    }.getOrNull() ?: Surface.ROTATION_0
    return when (rot) {
        Surface.ROTATION_90 -> 1
        Surface.ROTATION_270 -> 2
        Surface.ROTATION_180 -> 3
        else -> 0
    }
}

/**
 * The liquid that answers a hand: a drop reaching out of the screen edge under the sensor, a ring filling around
 * it while you hold, then a flick (skip) or a pop (pause/play).
 */
@Composable
private fun AirDrop(reach: Animatable<Float, *>, hold: Animatable<Float, *>, flick: Animatable<Float, *>, done: AirGesture?) {
    val edge = sensorEdge()
    Canvas(Modifier.fillMaxSize()) {
        val r = reach.value
        val f = flick.value
        if (r < 0.01f && f <= 0f) return@Canvas
        // Work in "portrait" space (sensor at the top) and rotate onto the real edge.
        val (w, h) = if (edge == 1 || edge == 2) size.height to size.width else size.width to size.height
        val deg = when (edge) { 1 -> -90f; 2 -> 90f; 3 -> 180f; else -> 0f }
        rotate(deg, pivot = Offset(size.width / 2f, size.height / 2f)) {
            translate((size.width - w) / 2f, (size.height - h) / 2f) {
                val ink = Color(0xFF0D0D0F)
                val dropR = 30.dp.toPx() * r.coerceAtLeast(0f)
                val cx = w / 2f
                // The neck: the screen's edge pulled down into the drop.
                val base = 0f
                val cy = base + 8.dp.toPx() + dropR * 1.25f
                val neck = Path().apply {
                    val nw = dropR * 1.6f + 10.dp.toPx() * r
                    moveTo(cx - nw, base)
                    cubicTo(cx - nw * 0.35f, base, cx - dropR * 0.55f, cy - dropR * 0.6f, cx - dropR * 0.9f, cy)
                    lineTo(cx + dropR * 0.9f, cy)
                    cubicTo(cx + dropR * 0.55f, cy - dropR * 0.6f, cx + nw * 0.35f, base, cx + nw, base)
                    close()
                }
                // (Nothing to draw once the drop has shrunk away; a zero-size gradient would also throw.)
                if ((f <= 0f || done == AirGesture.HOLD) && dropR > 1f) {
                    drawPath(neck, ink)
                    drawCircle(ink, dropR, Offset(cx, cy))
                    // A bead of light where the hand is.
                    drawCircle(
                        Brush.radialGradient(listOf(Color.White.copy(alpha = 0.22f * r.coerceIn(0f, 1f)), Color.Transparent), Offset(cx, cy - dropR * 0.3f), dropR),
                        dropR, Offset(cx, cy),
                    )
                    // The hold ring fills clockwise; when it closes, music pauses or plays.
                    val p = hold.value
                    if (p > 0f && dropR > 6f) {
                        val rr = dropR * 0.62f
                        drawCircle(Color.White.copy(alpha = 0.18f), rr, Offset(cx, cy), style = Stroke(2.5.dp.toPx()))
                        drawArc(
                            Color.White, -90f, 360f * p, false, Offset(cx - rr, cy - rr), Size(rr * 2, rr * 2),
                            style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round),
                        )
                    } else if (dropR > 10f) {
                        // Two little arcs: "wave".
                        for (i in 0..1) {
                            val rr = dropR * (0.28f + i * 0.2f)
                            drawArc(
                                Color.White.copy(alpha = 0.75f - i * 0.25f), 200f, 140f, false,
                                Offset(cx - rr, cy - rr + dropR * 0.1f), Size(rr * 2, rr * 2), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                }
                if (f > 0f) {
                    val e = 1f - (1f - f) * (1f - f)
                    val alpha = (1f - f).coerceIn(0f, 1f)
                    if (done == AirGesture.WAVE) {
                        // The drop leaves the edge and flies off to the side, stretching as it goes, with a "next" mark.
                        val fx = cx + e * w * 0.45f
                        val fy = 40.dp.toPx() + e * 10.dp.toPx()
                        val rr = 26.dp.toPx() * (1f - 0.3f * e)
                        drawOval(ink.copy(alpha = alpha), Offset(fx - rr * (1f + e), fy - rr * (1f - 0.25f * e)), Size(rr * 2 * (1f + e), rr * 2 * (1f - 0.25f * e)))
                        val k = rr * 0.38f
                        val ic = Color.White.copy(alpha = alpha)
                        val tri = Path().apply { moveTo(fx - k, fy - k); lineTo(fx + k * 0.6f, fy); lineTo(fx - k, fy + k); close() }
                        drawPath(tri, ic)
                        drawLine(ic, Offset(fx + k * 0.85f, fy - k), Offset(fx + k * 0.85f, fy + k), 2.5.dp.toPx(), StrokeCap.Round)
                    } else {
                        // A pop: a ring that spreads and fades from where the drop was.
                        val rr = 30.dp.toPx() * (1f + e * 1.6f)
                        val py = 8.dp.toPx() + 30.dp.toPx() * 1.25f
                        drawCircle(ink.copy(alpha = alpha * 0.9f), rr, Offset(cx, py), style = Stroke(6.dp.toPx() * (1f - e) + 1f))
                    }
                }
            }
        }
    }
}
