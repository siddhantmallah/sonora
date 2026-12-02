package com.sonora.player.ui.fluid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.runtime.withFrameNanos
import com.sonora.player.playback.AudioTap
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The music's pulse, for glass that breathes with it: [level] is how loud the music is right now (0..1, adapted to
 * the song so quiet songs still move) and [beat] flicks to 1 on a kick and decays. Both are State read only while
 * drawing, so the screens they move are redrawn, never recomposed.
 *
 * It listens to Radioly's own audio tap. When it can't (battery saver's audio offload, casting), it breathes slowly
 * on its own instead, so the glass still feels alive while music plays. Paused, it settles to 0.
 */
@Stable
class MusicPulse {
    val level = mutableFloatStateOf(0f)
    val beat = mutableFloatStateOf(0f)
    /** Off: everything stays still (Settings, or the phone's "remove animations"). */
    var enabled = true
}

val LocalPulse = staticCompositionLocalOf { MusicPulse() }

@Composable
fun rememberMusicPulse(tap: AudioTap, position: () -> Long, playing: Boolean, enabled: Boolean): MusicPulse {
    val pulse = remember { MusicPulse() }
    pulse.enabled = enabled
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visible = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(playing && visible && enabled) {
        val run = playing && visible && enabled
        val buf = FloatArray(1024)
        var peak = 0.05f
        var avg = 0f
        var level = pulse.level.floatValue
        var beat = pulse.beat.floatValue
        var last = 0L
        var t0 = 0L
        while (isActive) {
            val now = withFrameNanos { it }
            if (t0 == 0L) t0 = now
            // ~30 updates a second is plenty for breathing, and half the work.
            if (now - last < 30_000_000L) continue
            last = now
            val target: Float
            if (!run) {
                target = 0f
            } else if (tap.isActive && tap.snapshot(buf, position())) {
                var sum = 0f
                for (x in buf) sum += x * x
                val rms = sqrt(sum / buf.size)
                // Adapts to the song: loud masters and quiet ones both use the whole range.
                peak = max(rms, peak * 0.996f).coerceAtLeast(0.02f)
                val l = (rms / peak).coerceIn(0f, 1f)
                avg = avg * 0.92f + l * 0.08f
                if (l > avg * 1.35f && l > 0.55f && beat < 0.4f) beat = 1f
                target = l
            } else {
                // No audio to listen to: a slow breath, about one every four seconds.
                val s = (now - t0) / 1e9
                target = (0.35f + 0.25f * sin(2 * PI * s / 4.0)).toFloat()
            }
            // Rises fast, falls slowly: like liquid pushed and settling.
            level += (target - level) * (if (target > level) 0.45f else 0.09f)
            beat *= 0.86f
            pulse.level.floatValue = level
            pulse.beat.floatValue = beat
            if (!run && level < 0.004f) { pulse.level.floatValue = 0f; pulse.beat.floatValue = 0f; break }
        }
    }
    return pulse
}

/** Scales with the music's pulse: [amount] at full level, plus [kick] on a beat. Still when the pulse is off. */
fun Modifier.breathe(pulse: MusicPulse, amount: Float = 0.04f, kick: Float = 0.03f): Modifier = graphicsLayer {
    if (!pulse.enabled) return@graphicsLayer
    val s = 1f + amount * pulse.level.floatValue + kick * pulse.beat.floatValue
    scaleX = s
    scaleY = s
}
