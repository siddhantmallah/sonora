@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.sonora.player.ui.fluid

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/** The app's shared-element stage (set around the page navigation). */
val LocalSharedScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** The page's own enter/exit animation, for shared elements on it. */
val LocalNavScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * A cover that travels between pages: the same [key] on a card and on the page it opens makes the cover fly from
 * the card into the page's header (and back into the card when you go back), on a soft spring.
 */
@Composable
fun Modifier.sharedCover(key: String?): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val nav = LocalNavScope.current ?: return this
    if (key == null) return this
    return with(shared) {
        this@sharedCover.sharedElement(
            rememberSharedContentState(key),
            animatedVisibilityScope = nav,
            boundsTransform = { _, _ -> spring(dampingRatio = 0.82f, stiffness = 260f) },
        )
    }
}
