package com.sonora.player.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.sonora.player.data.Sky
import com.sonora.player.data.Weather
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * The weather that's actually happening outside, drawn over Home's sky: rain, drizzle, snow, fog and lightning,
 * slanted by the real wind, and the odd shooting star on clear nights. Everything is a pure function of the sky
 * clock, so it costs nothing while the sky isn't moving.
 */

enum class DayPart { DAWN, DAY, DUSK, NIGHT }

// Small deterministic hash -> [0, 1).
private fun rnd(a: Int, b: Int = 0): Float {
    var h = a * 374761393 + b * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    h = h xor (h ushr 16)
    return (h and 0x7fffffff) / 2147483648f
}

/** Live weather over the sky. [time] is the sky clock (seconds). */
@Composable
fun SkyLife(weather: Weather?, part: DayPart, time: State<Float>, modifier: Modifier = Modifier) {
    val kind = weather?.kind
    // Nothing to draw (most of the time): no canvas at all.
    val drawsSomething = kind == Sky.RAIN || kind == Sky.DRIZZLE || kind == Sky.STORM || kind == Sky.SNOW || kind == Sky.FOG ||
        (part == DayPart.NIGHT && (kind == null || kind == Sky.CLEAR || kind == Sky.PARTLY))
    if (!drawsSomething) return
    // Wind: where it blows *to*, as a horizontal push (-1..1) for rain and snow.
    val windPush = remember(weather?.windKmh, weather?.windFromDeg) {
        val w = weather ?: return@remember 0f
        val toward = Math.toRadians(w.windFromDeg + 180.0)
        (kotlin.math.sin(toward) * min(1.0, w.windKmh / 40.0)).toFloat()
    }
    val path = remember { Path() }
    Canvas(modifier) {
        val t = time.value
        val d = density
        when (kind) {
            Sky.RAIN -> drawRain(t, 150, 1.0f, windPush, d)
            Sky.DRIZZLE -> drawRain(t, 70, 0.55f, windPush, d)
            Sky.STORM -> { drawRain(t, 200, 1.25f, windPush, d); drawLightning(t, path, d) }
            Sky.SNOW -> drawSnow(t, 90, windPush, d)
            Sky.FOG -> drawFog(t)
            else -> drawShootingStar(t, d)
        }
    }
}

/** Rain: thin streaks falling fast, slanted by the wind. [heavy] scales speed, length and opacity. */
private fun DrawScope.drawRain(t: Float, count: Int, heavy: Float, wind: Float, d: Float) {
    val w = size.width
    val h = size.height
    val slant = 0.18f + wind * 0.45f
    val len = 16f * d * heavy
    for (i in 0 until count) {
        val depth = 0.5f + rnd(i, 41) * 0.5f
        val speed = (520f + 380f * depth) * d * heavy
        val y0 = rnd(i, 42) * h
        val y = ((y0 + t * speed) % (h + len)) - len
        val x = ((rnd(i, 43) * (w + 200f * d) - 100f * d) + (y + len) * slant + w * 4f) % (w + 120f * d) - 60f * d
        drawLine(
            Color(0xFFDCE7F5).copy(alpha = (0.16f + 0.22f * depth) * min(1f, heavy)),
            Offset(x, y), Offset(x + len * slant * depth, y + len * depth), max(1f, 1.1f * d * depth), StrokeCap.Round,
        )
    }
}

/** Snow: soft flakes drifting down and swaying. */
private fun DrawScope.drawSnow(t: Float, count: Int, wind: Float, d: Float) {
    val w = size.width
    val h = size.height
    for (i in 0 until count) {
        val depth = 0.4f + rnd(i, 51) * 0.6f
        val speed = (18f + 34f * depth) * d
        val y = (rnd(i, 52) * h + t * speed) % (h + 10f * d) - 5f * d
        val sway = sin(t * (0.6f + rnd(i, 53)) + i) * 14f * d
        val x = ((rnd(i, 54) * w + sway + t * wind * 30f * d) % w + w) % w
        drawCircle(Color.White.copy(alpha = 0.45f + 0.45f * depth), (1.1f + 2.2f * depth) * d, Offset(x, y))
    }
}

/** Fog: wide soft bands drifting slowly across. */
private fun DrawScope.drawFog(t: Float) {
    val w = size.width
    val h = size.height
    for (i in 0 until 4) {
        val y = h * (0.25f + i * 0.17f)
        val drift = ((t * (6f + i * 3f) + i * 300f) % (w * 2f)) - w * 0.5f
        drawRect(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.08f), Color.Transparent),
                center = Offset(drift, y), radius = w * 0.75f,
            ),
            topLeft = Offset(0f, y - h * 0.22f), size = androidx.compose.ui.geometry.Size(w, h * 0.44f),
        )
    }
}

/** Thunderstorm: a bright flicker over the whole sky and a jagged bolt, every several seconds. */
private fun DrawScope.drawLightning(t: Float, path: Path, d: Float) {
    val slotLen = 9f
    val slot = floor(t / slotLen).toInt()
    val at = rnd(slot, 61) * (slotLen - 1.5f)
    val k = t - slot * slotLen - at
    if (k < 0f || k > 0.6f) return
    // Two quick flickers, then a fade.
    val flash = when {
        k < 0.06f -> 1f
        k < 0.12f -> 0.25f
        k < 0.18f -> 0.85f
        else -> (1f - (k - 0.18f) / 0.42f).coerceIn(0f, 1f) * 0.5f
    }
    drawRect(Color(0xFFE8ECFF).copy(alpha = 0.32f * flash))
    if (k < 0.22f) {
        val w = size.width
        val h = size.height
        var x = w * (0.2f + rnd(slot, 62) * 0.6f)
        var y = 0f
        path.reset()
        path.moveTo(x, y)
        var seg = 0
        while (y < h * 0.7f && seg < 14) {
            x += (rnd(slot * 17 + seg, 63) - 0.5f) * 46f * d
            y += (18f + rnd(slot * 17 + seg, 64) * 26f) * d
            path.lineTo(x, y)
            seg++
        }
        drawPath(path, Color.White.copy(alpha = 0.9f * flash), style = Stroke(2.2f * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, Color(0xFFB9C6FF).copy(alpha = 0.35f * flash), style = Stroke(7f * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Clear nights: now and then a shooting star streaks across. */
private fun DrawScope.drawShootingStar(t: Float, d: Float) {
    val slotLen = 13f
    val slot = floor(t / slotLen).toInt()
    if (rnd(slot, 71) > 0.55f) return
    val at = rnd(slot, 72) * (slotLen - 1.2f)
    val k = (t - slot * slotLen - at) / 0.9f
    if (k < 0f || k > 1f) return
    val w = size.width
    val h = size.height
    val sx = w * (0.15f + rnd(slot, 73) * 0.7f)
    val sy = h * (0.08f + rnd(slot, 74) * 0.25f)
    val dx = (if (rnd(slot, 75) > 0.5f) 1f else -1f) * 170f * d
    val dy = 70f * d
    val head = Offset(sx + dx * k, sy + dy * k)
    val tail = Offset(sx + dx * max(0f, k - 0.35f), sy + dy * max(0f, k - 0.35f))
    val a = sin(k * PI.toFloat())
    drawLine(
        Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.9f * a)), start = tail, end = head),
        tail, head, 1.6f * d, StrokeCap.Round,
    )
    drawCircle(Color.White.copy(alpha = a), 1.6f * d, head)
}
