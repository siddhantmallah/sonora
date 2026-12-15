package com.sonora.player.ui.fluid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import kotlinx.coroutines.launch

/**
 * Pull to refresh as liquid: pulling down draws a drop out of the very top edge of the screen on a neck that pinches
 * thinner as you pull (an hourglass, never a hard edge). At the point of no return the waist closes to nothing, the
 * drop snaps free with a tick and wobbles like jelly, and what was left of the neck drips back up into the edge.
 * While Radioly refreshes the drop spins and breathes; then it pours back up the way it came.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoxScope.LiquidRefresh(state: PullToRefreshState, refreshing: Boolean, color: Color) {
    val view = LocalView.current
    // Jelly after the snap (springs past zero, so the drop squashes then stretches), and the neck's leftover tip.
    val wobble = remember { Animatable(0f) }
    val residue = remember { Animatable(0f) }
    // Only a pull by your finger snaps: a refresh Radioly starts by itself just shows the spinning drop.
    val refreshingNow by rememberUpdatedState(refreshing)
    LaunchedEffect(state) {
        var armed = false
        snapshotFlow { (state.distanceFraction >= 1f) to refreshingNow }.collect { (past, busy) ->
            if (past && !armed && !busy) {
                view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                launch { wobble.snapTo(1f); wobble.animateTo(0f, spring(dampingRatio = 0.28f, stiffness = 260f)) }
                launch { residue.snapTo(1f); residue.animateTo(0f, tween(320)) }
            }
            armed = past
        }
    }
    // Only spins (and only asks for frames) while refreshing.
    val spin = if (refreshing) rememberInfiniteTransition(label = "refresh").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin",
    ).value else 0f
    val ink = remember(color) { if (color.luminance() > 0.5f) Color.Black else Color.White }
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Canvas(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(topInset + 120.dp)) {
        val f = if (refreshing) 1f else state.distanceFraction
        if (f <= 0.005f) return@Canvas
        val pull = min(f, 1.25f)
        val r = 15.dp.toPx() * (0.55f + 0.45f * min(f, 1f))
        val cx = size.width / 2
        // From the screen's top edge (behind the status bar), so it reads as liquid coming out of the edge.
        val edge = 0f
        val cy = topInset.toPx() + 6.dp.toPx() + 50.dp.toPx() * pull
        val connected = !refreshing && f < 1f
        // How pinched the neck is: open early in the pull, closing to nothing right at the snap.
        val pinch = smooth(0.35f, 1f, f)
        val th = Math.toRadians((38.0 + 34.0 * pinch))
        val ax = (r * sin(th)).toFloat(); val ay = cy - (r * cos(th)).toFloat()
        val foot = r * (1.7f - 0.6f * pinch)
        if (connected) {
            val waist = r * 0.8f * (1f - pinch)
            val midY = edge + (ay - edge) * 0.55f
            drawPath(neck(cx, edge, foot, waist, midY, ax, ay), color)
        } else if (residue.value > 0.01f) {
            // The tip left behind at the edge after the snap, drawing back up.
            val tipY = edge + (ay - edge) * 0.5f * residue.value
            val p = Path().apply {
                moveTo(cx - foot, edge)
                cubicTo(cx - foot * 0.4f, edge, cx - r * 0.12f, tipY - (tipY - edge) * 0.3f, cx, tipY)
                cubicTo(cx + r * 0.12f, tipY - (tipY - edge) * 0.3f, cx + foot * 0.4f, edge, cx + foot, edge)
                close()
            }
            drawPath(p, color)
        }
        // The drop: a touch taller than wide while it hangs, jelly after the snap, breathing while it spins.
        val w = wobble.value + if (refreshing) 0.06f * sin(Math.toRadians(spin * 2.0)).toFloat() else 0f
        val hang = if (connected) 0.14f * pinch else 0f
        val sx = 1f + 0.22f * w - 0.06f * hang
        val sy = 1f - 0.18f * w + hang
        drawOval(color, Offset(cx - r * sx, cy - r * sy), Size(2 * r * sx, 2 * r * sy))
        // Inside: how far you've pulled, then a spinning arc while it refreshes.
        val inner = r * 0.55f
        val stroke = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round)
        if (refreshing) drawArc(ink, spin, 260f, false, Offset(cx - inner, cy - inner), Size(2 * inner, 2 * inner), style = stroke)
        else drawArc(ink, -90f, 360f * min(f, 1f), false, Offset(cx - inner, cy - inner), Size(2 * inner, 2 * inner), style = stroke)
    }
}

/** An hourglass neck from the edge (feet [foot] wide) through a waist [waist] wide at [midY], into the drop at (±ax, ay). */
private fun neck(cx: Float, edge: Float, foot: Float, waist: Float, midY: Float, ax: Float, ay: Float) = Path().apply {
    val up = (midY - edge) * 0.55f
    val down = (ay - midY) * 0.55f
    moveTo(cx - foot, edge)
    cubicTo(cx - foot * 0.45f, edge, cx - waist, midY - up, cx - waist, midY)
    cubicTo(cx - waist, midY + down, cx - ax * 0.8f, ay - down * 0.4f, cx - ax, ay)
    lineTo(cx + ax, ay)
    cubicTo(cx + ax * 0.8f, ay - down * 0.4f, cx + waist, midY + down, cx + waist, midY)
    cubicTo(cx + waist, midY - up, cx + foot * 0.45f, edge, cx + foot, edge)
    close()
}

private fun smooth(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}
