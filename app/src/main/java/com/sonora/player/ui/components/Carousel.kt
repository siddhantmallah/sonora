package com.sonora.player.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.abs

/**
 * How far [key]'s card sits from the middle of a horizontal list: 0 in the middle, -1 / 1 about a card's width to
 * either side. Read while drawing (from a graphicsLayer), so scrolling only redraws.
 */
fun LazyListState.offsetFromCentre(key: Any): Float {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return 0f
    val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    val centre = item.offset + item.size / 2f
    return ((centre - mid) / item.size.coerceAtLeast(1)).coerceIn(-3f, 3f)
}

/**
 * A card in a horizontal shelf that follows the scroll: it turns a little away from the middle and settles back
 * flat as it reaches it, so the row feels like it bends under your finger.
 */
fun Modifier.carouselCard(state: LazyListState, key: Any, tilt: Float = 10f, shrink: Float = 0.05f): Modifier = graphicsLayer {
    val f = state.offsetFromCentre(key)
    val k = (abs(f) / 2f).coerceAtMost(1f)
    rotationY = -f.coerceIn(-2f, 2f) / 2f * tilt
    val s = 1f - shrink * k
    scaleX = s; scaleY = s
    cameraDistance = 14f * density
}

/** The picture inside a carousel card drifts against the scroll, a touch of depth. */
fun Modifier.carouselParallax(state: LazyListState, key: Any, px: Float): Modifier = graphicsLayer {
    translationX = -state.offsetFromCentre(key).coerceIn(-2f, 2f) * px
}

/** The first few cards of a shelf rise in one after another the first time it shows. */
@Composable
fun Modifier.riseIn(index: Int): Modifier {
    val a = remember { Animatable(if (index < 6) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (a.value < 1f) {
            kotlinx.coroutines.delay(index * 55L)
            a.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessLow))
        }
    }
    return graphicsLayer {
        alpha = a.value.coerceIn(0f, 1f)
        translationY = (1f - a.value) * 48.dp(density)
        val s = 0.92f + 0.08f * a.value
        scaleX = s; scaleY = s
    }
}

private fun Int.dp(density: Float) = this * density
