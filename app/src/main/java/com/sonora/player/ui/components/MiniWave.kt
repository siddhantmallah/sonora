package com.sonora.player.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.sonora.player.ui.fluid.LocalPulse
import kotlin.math.PI
import kotlin.math.sin

/**
 * A clock for things that move only while the music plays and can be seen: seconds since it started, ticking every
 * frame while [running], under the full player it rests (nothing in the dock can be seen), and in the background.
 * [ease] goes from 0 to 1 when the music starts and back to 0 with a soft landing when it stops, so motion fades in and
 * out instead of starting and stopping dead.
 */
class MusicClock {
    val seconds = mutableFloatStateOf(0f)
    val ease = Animatable(0f)
}

@Composable
fun rememberMusicClock(playing: Boolean): MusicClock {
    val clock = remember { MusicClock() }
    val pulse = LocalPulse.current
    val covered = LocalPlayerCovering.current.value
    val onScreen = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    val moving = playing && pulse.enabled
    LaunchedEffect(moving) {
        clock.ease.animateTo(if (moving) 1f else 0f, if (moving) spring(dampingRatio = 0.7f, stiffness = 60f) else spring(dampingRatio = 1f, stiffness = 80f))
    }
    // Keeps ticking while it eases out after a pause, so the motion lands instead of freezing mid-air.
    val ticking = (moving || clock.ease.value > 0.001f) && !covered && onScreen
    LaunchedEffect(ticking) {
        if (!ticking) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) clock.seconds.floatValue += ((now - last) / 1e9f).coerceAtMost(0.05f)
                last = now
            }
        }
    }
    return clock
}

/**
 * How high the dock's play button floats out of its bite, in dp: a slow rise and fall (about one every 3.4 s) while
 * the music plays, lifted a touch more on each beat. 0 when paused or with animations off.
 */
fun MusicClock.floatDp(beat: Float): Float {
    val e = ease.value
    if (e <= 0f) return 0f
    val wave = 0.5f + 0.5f * sin(2f * PI.toFloat() * seconds.floatValue / 3.4f - PI.toFloat() / 2f)
    return e * (4.5f * wave + 1.5f * beat)
}

/**
 * The mini player's progress line in the style of Samsung's media controls: the part you've heard is a wave in the
 * artwork's colours that flows while the music plays and swells with it, then a small pill thumb, then a calm line.
 * Paused, the wave settles flat.
 */
@Composable
fun MiniWaveLine(
    progress: State<Float>,
    colors: List<Color>,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val pulse = LocalPulse.current
    val clock = rememberMusicClock(playing)
    val path = remember { Path() }
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val thumb = MaterialTheme.colorScheme.onSurface
    val gradient = remember(colors) {
        // Black-and-white artwork would give a grey wave: Radioly's own colours instead.
        val hsv = FloatArray(3)
        val colourful = colors.filter { c ->
            android.graphics.Color.colorToHSV(c.toArgb(), hsv)
            hsv[1] > 0.22f && hsv[2] > 0.18f
        }
        val src = colourful.ifEmpty {
            listOf(com.sonora.player.ui.theme.Brand.Violet, com.sonora.player.ui.theme.Brand.Pink, com.sonora.player.ui.theme.Brand.Coral)
        }
        val list = src.take(3).map { lerp(it, Color.White, 0.12f) }
        if (list.size > 1) list else list + list
    }
    Canvas(modifier) {
        val y = size.height / 2
        val p by progress
        val x = size.width * p.coerceIn(0f, 1f)
        val gap = 3.dp.toPx()
        val stroke = 2.5.dp.toPx()
        // What's left: a calm line that fades out at its end instead of stopping hard.
        if (x + gap < size.width) drawLine(
            Brush.horizontalGradient(
                0f to track, (1f - 28.dp.toPx() / size.width).coerceIn(0f, 1f) to track, 1f to track.copy(alpha = 0f),
                startX = 0f, endX = size.width,
            ),
            Offset(x + gap, y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round,
        )
        val end = x - gap
        if (end > 1f) {
            val level = if (pulse.enabled) pulse.level.floatValue else 0f
            val beat = if (pulse.enabled) pulse.beat.floatValue else 0f
            val a = clock.ease.value * (1.1.dp.toPx() + 1.3.dp.toPx() * level + 0.5.dp.toPx() * beat)
            val k = 2f * PI.toFloat() / 22.dp.toPx()
            val phase = clock.seconds.floatValue * 2f * PI.toFloat() * 0.8f
            val rampIn = 8.dp.toPx()
            val rampOut = 12.dp.toPx()
            path.reset()
            path.moveTo(0f, y)
            var px = 0f
            while (px < end) {
                px = (px + 2f).coerceAtMost(end)
                val t = smooth01(px / rampIn) * smooth01((end - px) / rampOut)
                path.lineTo(px, y + a * t * sin(px * k - phase))
            }
            drawPath(path, Brush.horizontalGradient(gradient, 0f, end.coerceAtLeast(1f)), style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // A small upright pill, like the player's seek bar.
        if (p > 0f) {
            val tw = 3.dp.toPx()
            val th = size.height
            drawRoundRect(thumb, Offset(x - tw / 2, y - th / 2), Size(tw, th), CornerRadius(tw / 2))
        }
    }
}

private fun smooth01(v: Float): Float {
    val t = v.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
