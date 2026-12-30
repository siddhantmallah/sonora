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
import androidx.compose.ui.graphics.Color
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
 * the next ones faint beside it, and the strip slides with the pager under your finger. The current name is colourful
 * and moves (see LiveHeading). Tap a faint name to go to that tab.
 *
 * Sized so the longest name fits the width (capped at 64 sp), in the app's chosen font at its heaviest. Only the
 * strip's placement and the names' fade read the pager, so swiping never recomposes it.
 */
@Composable
fun BigTabTitle(titles: List<String>, pager: PagerState, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    // Measured in the cut the moving names are drawn in, which is heavier than the app's text goes.
    val base = MaterialTheme.typography.displayLarge.copy(fontFamily = com.sonora.player.ui.theme.LocalHeadingFontFamily.current)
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
                    com.sonora.player.ui.components.LiveHeading(
                        t, style.copy(color = ink), weight = 900f, rest = 5f, active = { i == pager.currentPage },
                        modifier = Modifier
                            .graphicsLayer {
                                val d = abs(pager.currentPage + pager.currentPageOffsetFraction - i).coerceAtMost(1f)
                                alpha = 1f - 0.86f * d
                            }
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
 * One title in big display type, for pages that aren't tabbed, like Search, Up next and an artist's page. [size] is the font size in sp.
 */
@Composable
fun BigTitle(text: String, modifier: Modifier = Modifier, size: Float = 56f, color: Color = MaterialTheme.colorScheme.onBackground, maxLines: Int = 1) {
    // Over a picture the page picks the colour, and it stays plain.
    if (color == MaterialTheme.colorScheme.onBackground) com.sonora.player.ui.components.LiveHeading(
        text, MaterialTheme.typography.displayLarge.copy(fontSize = size.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.035f * size).sp, lineHeight = (1.1f * size).sp),
        modifier, maxLines = maxLines, weight = 900f, rest = 5f,
    ) else Text(
        text, color = color, maxLines = maxLines, softWrap = maxLines > 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        style = MaterialTheme.typography.displayLarge.copy(
            fontSize = size.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.035f * size).sp, lineHeight = (0.98f * size).sp,
        ),
        modifier = modifier.semantics { heading() },
    )
}
