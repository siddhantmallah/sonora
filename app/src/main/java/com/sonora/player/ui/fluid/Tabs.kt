package com.sonora.player.ui.fluid

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/** Home, Search and Library live side by side; this is where the strip is, so the tab bar can follow a swipe. */
val LocalTabPager = staticCompositionLocalOf<PagerState?> { null }

/** False on a tab that's only peeking in during a swipe (its back handlers and such stand down). */
val LocalTabActive = compositionLocalOf { true }
