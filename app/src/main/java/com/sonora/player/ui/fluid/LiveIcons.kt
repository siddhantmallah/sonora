package com.sonora.player.ui.fluid

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as L
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.LocalOnScreen
import com.sonora.player.ui.components.LocalPlayerCovering

/*
 * Icons that are alive: a heart that beats, a car that drives, an arrow that keeps landing. They only move while
 * they can be seen (on the page you're on, not under the player), so a page of them costs nothing off screen.
 */

/** A clock from 0 to 1 every [periodMs], or a still 0 while the icon can't be seen. */
@Composable
fun rememberLiveClock(periodMs: Int, label: String): State<Float> {
    val visible = LocalOnScreen.current.value && !LocalPlayerCovering.current.value
    if (!visible) return remember { mutableFloatStateOf(0f) }
    val t = rememberInfiniteTransition(label = label)
    return t.animateFloat(0f, 1f, infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Restart), label = label)
}

private fun heartPath(s: Float, cx: Float, cy: Float): Path {
    // A full, rounded heart on a 24-unit grid, centred on (cx, cy).
    val k = s / 24f
    fun x(v: Float) = cx + (v - 12f) * k
    fun y(v: Float) = cy + (v - 12.4f) * k
    return Path().apply {
        moveTo(x(12f), y(21f))
        cubicTo(x(12f), y(21f), x(2.5f), y(14.8f), x(2.5f), y(8.6f))
        cubicTo(x(2.5f), y(5.4f), x(5f), y(3f), x(8.1f), y(3f))
        cubicTo(x(9.9f), y(3f), x(11.2f), y(3.9f), x(12f), y(5.2f))
        cubicTo(x(12.8f), y(3.9f), x(14.1f), y(3f), x(15.9f), y(3f))
        cubicTo(x(19f), y(3f), x(21.5f), y(5.4f), x(21.5f), y(8.6f))
        cubicTo(x(21.5f), y(14.8f), x(12f), y(21f), x(12f), y(21f))
        close()
    }
}

/** Heartbeat shape over one period: lub (big), dub (smaller), then rest. */
private fun beat(t: Float): Float = when {
    t < 0.10f -> 1f + 0.20f * (t / 0.10f)
    t < 0.20f -> 1.20f - 0.26f * ((t - 0.10f) / 0.10f)
    t < 0.30f -> 0.94f + 0.18f * ((t - 0.20f) / 0.10f)
    t < 0.46f -> 1.12f - 0.12f * ((t - 0.30f) / 0.16f)
    else -> 1f
}

/**
 * A heart that beats (lub-dub, about 70 a minute), sending a soft ring out with each beat. [color] is the heart;
 * the ring is a lighter shade of it.
 */
@Composable
fun BeatingHeart(size: Dp, modifier: Modifier = Modifier, color: Color = com.sonora.player.ui.components.HeartRed, rings: Boolean = true) {
    val clock by rememberLiveClock(1150, "heartbeat")
    Canvas(modifier.size(size)) {
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val base = this.size.minDimension * 0.62f
        if (rings && clock > 0f && clock < 0.7f) {
            val p = clock / 0.7f
            drawCircle(
                color.copy(alpha = 0.55f * (1f - p)), radius = base * (0.45f + 0.55f * p), center = c,
                style = Stroke(1.6.dp.toPx() * (1f - p) + 0.4f),
            )
        }
        val s = beat(clock)
        scale(s, pivot = c) {
            val path = heartPath(base, c.x, c.y)
            drawPath(path, Brush.linearGradient(listOf(lighten(color, 0.28f), color), Offset(c.x - base / 2, c.y - base / 2), Offset(c.x + base / 2, c.y + base / 2)))
            // A small highlight, like light on something glossy.
            drawCircle(Color.White.copy(alpha = 0.45f), base * 0.07f, Offset(c.x - base * 0.22f, c.y - base * 0.16f))
        }
    }
}

private fun lighten(c: Color, f: Float) = Color(c.red + (1f - c.red) * f, c.green + (1f - c.green) * f, c.blue + (1f - c.blue) * f, c.alpha)

/**
 * A car on its way: the road's dashes slide under it, it rides a little suspension, and speed lines trail behind.
 * The car faces right (Lucide's car), so the road moves left.
 */
@Composable
fun DrivingCar(size: Dp, modifier: Modifier = Modifier, color: Color = Color.White) {
    val road by rememberLiveClock(520, "road")
    val bob by rememberLiveClock(380, "bob")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val y = h * 0.80f
            val dash = w * 0.16f
            val gap = w * 0.12f
            val step = dash + gap
            var x = -road * step - step
            while (x < w) {
                // Fade the road out towards the round button's edges.
                val mid = ((x + dash / 2f) / w - 0.5f) * 2f
                val a = (1f - mid * mid).coerceIn(0f, 1f) * 0.7f
                drawLine(color.copy(alpha = a), Offset(x, y), Offset(x + dash, y), 1.6.dp.toPx(), StrokeCap.Round)
                x += step
            }
            // Speed lines behind the car.
            for (i in 0..1) {
                val ph = ((road + i * 0.5f) % 1f)
                val ly = h * (0.42f + i * 0.14f)
                val lx = w * (0.20f - ph * 0.12f)
                drawLine(color.copy(alpha = 0.55f * (1f - ph)), Offset(lx - w * 0.10f, ly), Offset(lx, ly), 1.4.dp.toPx(), StrokeCap.Round)
            }
        }
        LIcon(
            L.drawable.lucide_ic_car, null, tint = color, size = size * 0.48f,
            modifier = Modifier.graphicsLayer {
                translationX = size.toPx() * 0.06f
                translationY = -size.toPx() * 0.05f + kotlin.math.sin(bob * 2f * Math.PI.toFloat()) * 0.7.dp.toPx()
                rotationZ = kotlin.math.sin(bob * 2f * Math.PI.toFloat() + 1f) * 1.2f
            },
        )
    }
}

/** An arrow that keeps dropping into its tray, for downloads. */
@Composable
fun LandingArrow(size: Dp, modifier: Modifier = Modifier, color: Color = Color.White) {
    val t by rememberLiveClock(1600, "landing")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        LIcon(
            L.drawable.lucide_ic_circle_arrow_down, null, tint = color, size = size * 0.82f,
            modifier = Modifier.graphicsLayer {
                val p = if (t < 0.35f) t / 0.35f else 1f
                val drop = kotlin.math.sin(p * Math.PI.toFloat())
                translationY = drop * size.toPx() * 0.08f
                scaleY = 1f - 0.05f * drop
            },
        )
    }
}

/** A replay arrow that turns back, now and then. */
@Composable
fun TurningReplay(size: Dp, modifier: Modifier = Modifier, color: Color = Color.White) {
    val t by rememberLiveClock(2600, "replay")
    LIcon(
        L.drawable.lucide_ic_rotate_ccw, null, tint = color, size = size,
        modifier = modifier.graphicsLayer {
            val p = if (t < 0.4f) t / 0.4f else 1f
            // Ease in-out, one turn back.
            val e = p * p * (3f - 2f * p)
            rotationZ = -360f * e
        },
    )
}
