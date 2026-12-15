package com.sonora.player.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * A tabbed screen's title in big display type: every tab's name sits in one strip, the current one in full ink and
 * the next ones faint beside it, and the strip slides with the pager under your finger. Each name has a thin slanted
 * cut through it (a real gap: the header's sky shows through). Tap a faint name to go to that tab.
 *
 * Sized so the longest name fits the width (capped at 64 sp), in the app's chosen font at its heaviest. Only the
 * strip's placement and the names' fade read the pager, so swiping never recomposes it.
 */
@Composable
fun BigTabTitle(titles: List<String>, pager: PagerState, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val base = MaterialTheme.typography.displayLarge
    val ink = MaterialTheme.colorScheme.onBackground
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.clipToBounds()) {
        val avail = constraints.maxWidth
        val style = remember(base, avail, titles) {
            val probe = base.copy(fontSize = 100.sp, fontWeight = FontWeight.Black, letterSpacing = (-3).sp, lineHeight = 102.sp)
            val widest = titles.maxOf { measurer.measure(it, probe, maxLines = 1, softWrap = false).size.width }.coerceAtLeast(1)
            val size = (100f * avail * 0.97f / widest).coerceIn(34f, 64f)
            probe.copy(fontSize = size.sp, letterSpacing = (-0.03f * size).sp, lineHeight = (1.02f * size).sp)
        }
        Layout(
            content = {
                titles.forEachIndexed { i, t ->
                    Text(
                        t, style = style, color = ink, maxLines = 1, softWrap = false,
                        modifier = Modifier
                            .graphicsLayer {
                                val d = abs(pager.currentPage + pager.currentPageOffsetFraction - i).coerceAtMost(1f)
                                alpha = 1f - 0.86f * d
                                // Drawn on its own layer so the cut below can punch through to what's behind.
                                compositingStrategy = CompositingStrategy.Offscreen
                            }
                            .drawWithContent {
                                drawContent()
                                rotate(-2f) {
                                    drawRect(
                                        Color.Black, Offset(-12f, size.height * 0.46f),
                                        Size(size.width + 24f, (size.height * 0.065f).coerceAtLeast(3.dp.toPx())),
                                        blendMode = BlendMode.DstOut,
                                    )
                                }
                            }
                            .then(if (i == pager.currentPage) Modifier.semantics { heading() } else Modifier)
                            .clickable(interactionSource = null, indication = null, onClickLabel = "Open $t") { onSelect(i) },
                    )
                }
            },
        ) { measurables, constraints ->
            val gap = 18.dp.roundToPx()
            val placeables = measurables.map { it.measure(Constraints()) }
            val xs = IntArray(placeables.size)
            var x = 0
            placeables.forEachIndexed { i, p -> xs[i] = x; x += p.width + gap }
            val h = placeables.maxOfOrNull { it.height } ?: 0
            layout(constraints.maxWidth, h) {
                // Read here, while placing: swiping only moves the strip.
                val last = (placeables.size - 1).coerceAtLeast(0)
                val pos = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, last.toFloat())
                val i0 = floor(pos).toInt()
                val i1 = (i0 + 1).coerceAtMost(last)
                val shift = xs[i0] + (xs[i1] - xs[i0]) * (pos - i0)
                placeables.forEachIndexed { i, p -> p.placeRelative(xs[i] - shift.roundToInt(), 0) }
            }
        }
    }
}

/**
 * One title in big display type with the same thin slanted cut through it (a real gap, so what's behind shows):
 * for pages that aren't tabbed, like Search, Up next and an artist's page. [size] is the font size in sp.
 */
@Composable
fun BigTitle(text: String, modifier: Modifier = Modifier, size: Float = 56f, color: Color = MaterialTheme.colorScheme.onBackground, maxLines: Int = 1) {
    // Where the first line's letters sit, once laid out: the cut goes through the middle of their lower-case height.
    val baseline = remember { androidx.compose.runtime.mutableFloatStateOf(-1f) }
    Text(
        text, color = color, maxLines = maxLines, softWrap = maxLines > 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        style = MaterialTheme.typography.displayLarge.copy(
            fontSize = size.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.035f * size).sp, lineHeight = (0.98f * size).sp,
        ),
        onTextLayout = { baseline.floatValue = it.getLineBaseline(0) },
        modifier = modifier.bigCut(size) { baseline.floatValue }.semantics { heading() },
    )
}

/** The slanted cut big titles carry, through the middle of the first line's lower-case letters (from [baseline]). */
fun Modifier.bigCut(sizeSp: Float, baseline: () -> Float): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val b = baseline()
        if (b <= 0f) return@drawWithContent
        val font = sizeSp.sp.toPx()
        // Thin on small titles (a slice, not a strike-through), a little bolder on big ones.
        val thick = (font * 0.045f).coerceIn(1.5.dp.toPx(), 4.dp.toPx())
        rotate(-2f) {
            drawRect(Color.Black, Offset(-12f, b - font * 0.27f - thick / 2f), Size(size.width + 24f, thick), blendMode = BlendMode.DstOut)
        }
    }
