package com.sonora.player.ui.player

import android.net.Uri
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
 * The player's Record page: the song's cover as the label of a still, grainy record. Nothing spins (the cover
 * stays put); a lit wedge shows how far into the song you are and a thin line in the cover's brightest colour marks
 * the playhead. Drag round the groove to seek (a light tick every 15 seconds), tap the label to play or pause.
 * Position is read while drawing, so the wedge creeping on never recomposes the page.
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
    val grain = remember { grainBitmap() }
    val haptics = LocalHapticFeedback.current
    // Where your finger has the playhead while dragging, and where it was let go until the player catches up there
    // (the position is polled, so without this the wedge would flick back for a moment after a seek).
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    var held by remember { mutableStateOf<Pair<Float, Long>?>(null) }
    val duration by rememberUpdatedState(durationMs)
    val canSeek = seekable && durationMs > 0
    val currentOnSeek by rememberUpdatedState(onSeek)

    fun frac(): Float {
        dragFrac?.let { return it }
        val d = duration
        val now = if (d > 0) (position.value.toFloat() / d).coerceIn(0f, 1f) else 0f
        held?.let { (f, at) ->
            if (android.os.SystemClock.uptimeMillis() - at < 1500 && abs(now - f) > 0.004f) return f
        }
        return now
    }

    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val disc = minOf(maxWidth, maxHeight - 40.dp).coerceAtLeast(120.dp)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(disc)
                    .shadow(28.dp, CircleShape, clip = false)
                    .semantics { contentDescription = "Record. Drag round the edge to seek" }
                    .pointerInput(canSeek) {
                        if (!canSeek) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val c = Offset(size.width / 2f, size.height / 2f)
                            val r = (down.position - c).getDistance() / (size.width / 2f)
                            // Only the groove seeks; the label is a play/pause button.
                            if (r < LABEL + 0.03f || r > 1.05f) return@awaitEachGesture
                            down.consume()
                            var f = angleFrac(down.position, c)
                            dragFrac = f
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            var step = (f * duration / 15_000).toInt()
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                ch.consume()
                                if (!ch.pressed) break
                                var nf = angleFrac(ch.position, c)
                                // No wrapping past the top: the end stays the end, the start stays the start.
                                if (nf - f > 0.5f) nf = 0f else if (f - nf > 0.5f) nf = 1f
                                f = nf
                                dragFrac = f
                                val s = (f * duration / 15_000).toInt()
                                if (s != step) { step = s; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                            }
                            held = f to android.os.SystemClock.uptimeMillis()
                            dragFrac = null
                            currentOnSeek((f * duration).toLong())
                        }
                    }
                    .drawWithCache {
                        val outer = size.minDimension / 2f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val grainBrush = ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated))
                        val sheen = Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.07f), Color.Transparent),
                            center = Offset(size.width * 0.3f, size.height * 0.25f), radius = outer * 1.1f,
                        )
                        val groove = Stroke(width = 1f)
                        val grooveStep = 3.dp.toPx()
                        val labelR = outer * LABEL
                        val needleW = 2.dp.toPx()
                        val glowW = 7.dp.toPx()
                        onDrawBehind {
                            drawCircle(Color(0xFF121110), outer, center)
                            drawCircle(grainBrush, outer, center, alpha = 0.3f)
                            var gr = labelR + grooveStep * 2
                            while (gr < outer - grooveStep) {
                                drawCircle(Color.White.copy(alpha = 0.035f), gr, center, style = groove)
                                gr += grooveStep
                            }
                            drawCircle(sheen, outer, center)
                            val f = frac()
                            if (f > 0f) drawArc(Color.White.copy(alpha = 0.14f), -90f, f * 360f, useCenter = true)
                            val a = f * 2f * PI.toFloat() - PI.toFloat() / 2f
                            val dir = Offset(cos(a), sin(a))
                            val from = center + dir * (labelR + 6f)
                            val to = center + dir * (outer - 2f)
                            drawLine(accent.copy(alpha = 0.3f), from, to, glowW, StrokeCap.Round)
                            drawLine(accent, from, to, needleW, StrokeCap.Round)
                            drawCircle(Color.White.copy(alpha = 0.06f), outer - 0.5f, center, style = groove)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                // The label: the cover itself, still.
                val labelSize = disc * LABEL * 2f
                Box(
                    Modifier.size(labelSize).clip(CircleShape)
                        .border(5.dp, Color(0xFF1A1917), CircleShape)
                        .background(Brush.linearGradient(colors.ifEmpty { listOf(Color.DarkGray, Color.Black) }))
                        .clickable(onClickLabel = if (isPlaying) "Pause" else "Play", onClick = onToggle),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artUri != null) coil3.compose.AsyncImage(
                        model = artUri, contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (!isPlaying) Box(
                        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
                        contentAlignment = Alignment.Center,
                    ) { LIcon(L.drawable.lucide_ic_play, null, tint = Color.White, size = 36.dp) }
                    else Box(Modifier.size(9.dp).clip(CircleShape).background(Color(0xFF1A1917)))
                }
            }
            Spacer(Modifier.height(12.dp))
            // While dragging: where you'd land. Otherwise empty (the seek bar below already shows the time).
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

/** The label's radius as a share of the record's. */
private const val LABEL = 0.23f

/** 0 at the top, going clockwise to 1. */
private fun angleFrac(p: Offset, c: Offset): Float {
    var a = atan2(p.x - c.x, -(p.y - c.y))
    if (a < 0) a += (2 * PI).toFloat()
    return (a / (2 * PI)).toFloat()
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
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
