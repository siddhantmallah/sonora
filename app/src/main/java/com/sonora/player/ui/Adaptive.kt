package com.sonora.player.ui

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker

/**
 * The shape of the window Radioly is drawn in: how wide and tall (in dp) and, on foldables, where the fold is and how
 * the phone is held. Phones get the dock and the swipe-up player; open foldables and tablets get a navigation rail
 * and a player that puts the cover beside the lyrics, the queue or the visualizer; half-folded on a table, the player
 * splits at the fold (the stage on the upright half, the controls on the flat half).
 */
@Immutable
data class WindowLayout(
    val widthDp: Float,
    val heightDp: Float,
    /** Half open with the fold across the screen (laptop-style, on a table). */
    val tabletop: Boolean = false,
    /** Half open with the fold down the middle (held like a book). */
    val book: Boolean = false,
    /** Where the fold is, in window pixels, while it splits the screen (null when flat or no fold). */
    val foldStartPx: Int? = null,
    val foldEndPx: Int? = null,
) {
    /** At least a small tablet's width: more columns, roomier pages. */
    val isWide: Boolean get() = widthDp >= 600f

    /** A navigation rail and a floating mini player instead of the bottom dock (tablets, open foldables). */
    val useRail: Boolean get() = widthDp >= 600f && heightDp >= 480f

    /** The player puts the cover beside its stage (phones sideways, open foldables, tablets in landscape). */
    val sideBySide: Boolean get() = tabletop || (widthDp >= 600f && widthDp >= heightDp * 0.72f)
}

val LocalWindowLayout = staticCompositionLocalOf { WindowLayout(400f, 800f) }

/** The current [WindowLayout] for [activity], following resizes, rotation and the fold as it opens and closes. */
@Composable
fun rememberWindowLayout(activity: Activity?): WindowLayout {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    val fold by produceState<FoldingFeature?>(null, activity) {
        val a = activity ?: return@produceState
        runCatching {
            WindowInfoTracker.getOrCreate(a).windowLayoutInfo(a).collect { info ->
                value = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
            }
        }
    }
    // Debug builds only: `--es radioly.posture tabletop|book` on the launch intent pretends the phone is half folded
    // across the middle (emulators don't always report the hinge's angle to apps).
    val fakePosture = remember(activity) {
        if (com.sonora.player.BuildConfig.DEBUG) activity?.intent?.getStringExtra("radioly.posture") else null
    }
    return remember(size, density, fold, fakePosture) {
        val f = fold
        if (fakePosture == "tabletop" || fakePosture == "book") {
            val tabletop = fakePosture == "tabletop"
            val mid = if (tabletop) size.height / 2 else size.width / 2
            return@remember WindowLayout(size.width / density, size.height / density, tabletop = tabletop, book = !tabletop, foldStartPx = mid, foldEndPx = mid + 1)
        }
        val halfOpen = f?.state == FoldingFeature.State.HALF_OPENED
        val horizontal = f?.orientation == FoldingFeature.Orientation.HORIZONTAL
        WindowLayout(
            widthDp = size.width / density,
            heightDp = size.height / density,
            tabletop = halfOpen && horizontal,
            book = halfOpen && !horizontal,
            foldStartPx = f?.takeIf { it.isSeparating || halfOpen }?.let { if (horizontal) it.bounds.top else it.bounds.left },
            foldEndPx = f?.takeIf { it.isSeparating || halfOpen }?.let { if (horizontal) it.bounds.bottom else it.bounds.right },
        )
    }
}
