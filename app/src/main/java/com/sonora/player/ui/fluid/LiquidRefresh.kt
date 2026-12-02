package com.sonora.player.ui.fluid

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Pull to refresh as liquid: pulling down draws a drop out of the top edge on a neck that thins as you pull; past
 * the point of no return it snaps free (with a tick) and spins while Radioly refreshes, then pours back up.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoxScope.LiquidRefresh(state: PullToRefreshState, refreshing: Boolean, color: Color) {
    val view = LocalView.current
    LaunchedEffect(state) {
        var armed = false
        snapshotFlow { state.distanceFraction >= 1f }.collect { past ->
            if (past && !armed) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            armed = past
        }
    }
    // Only spins (and only asks for frames) while refreshing.
    val spin = if (refreshing) rememberInfiniteTransition(label = "refresh").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin",
    ).value else 0f
    val ink = remember(color) { if (color.luminance() > 0.5f) Color.Black else Color.White }
    Canvas(Modifier.align(Alignment.TopCenter).statusBarsPadding().fillMaxWidth().height(120.dp)) {
        val f = if (refreshing) 1f else state.distanceFraction
        if (f <= 0.005f) return@Canvas
        val pull = min(f, 1.25f)
        val r = 15.dp.toPx() * (0.55f + 0.45f * min(f, 1f))
        val cx = size.width / 2
        val cy = 10.dp.toPx() + 50.dp.toPx() * pull
        // The neck: wide where it leaves the top edge, pinched at the waist, thinning until it lets go at the snap.
        val connected = !refreshing && f < 1f
        if (connected) {
            val foot = r * (1.5f - 0.6f * f)
            val waist = r * (0.55f - 0.45f * f)
            val th = Math.toRadians(55.0)
            val ex = (r * cos(th)).toFloat(); val ey = (r * sin(th)).toFloat()
            val midY = (cy - ey) / 2f
            val neck = Path().apply {
                moveTo(cx - foot, 0f)
                quadraticTo(cx - waist, midY, cx - ex, cy - ey)
                lineTo(cx + ex, cy - ey)
                quadraticTo(cx + waist, midY, cx + foot, 0f)
                close()
            }
            drawPath(neck, color)
        }
        // The drop, a touch taller than wide while it hangs.
        val stretch = if (connected) 1f + 0.12f * f else 1f
        drawOval(color, Offset(cx - r, cy - r * stretch), Size(2 * r, 2 * r * stretch))
        // Inside: how far you've pulled, then a spinning arc while it refreshes.
        val inner = r * 0.55f
        val stroke = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round)
        if (refreshing) drawArc(ink, spin, 260f, false, Offset(cx - inner, cy - inner), Size(2 * inner, 2 * inner), style = stroke)
        else drawArc(ink, -90f, 360f * min(f, 1f), false, Offset(cx - inner, cy - inner), Size(2 * inner, 2 * inner), style = stroke)
    }
}
