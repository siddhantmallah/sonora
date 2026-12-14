package com.sonora.player.cast

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.media3.common.Player

/**
 * The F-Droid build has no Google Cast: it needs Google Play services, which aren't free software. Casting goes over
 * DLNA only (smart TVs and speakers on the Wi-Fi). The GitHub and Play builds use src/gms instead.
 */
object GoogleCast {
    const val AVAILABLE = false
    const val TV_PAGE = false

    @Suppress("UNUSED_PARAMETER")
    fun sendTvSettings(context: Context, video: Boolean) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun wrap(context: Context, local: Player, hub: CastHub): Player? = null

    @Suppress("UNUSED_PARAMETER")
    fun endSession(context: Context) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun deviceName(context: Context): String? = null

    @Composable
    fun rememberRoutes(): CastRoutes = CastRoutes(emptyList()) {}
}
