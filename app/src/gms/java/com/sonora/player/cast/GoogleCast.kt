package com.sonora.player.cast

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter

/**
 * Google Cast (Chromecast / Google TV), for the GitHub and Play builds. It runs on Google Play services, so the
 * F-Droid build has its own empty version of this file (src/fdroid) and casts over DLNA only.
 */
@OptIn(UnstableApi::class)
object GoogleCast {
    const val AVAILABLE = true

    /**
     * Radioly's own Cast receiver: the TV page at radioly.in/tv (the cover, the wave, the visualizer, music videos).
     * Its app ID comes from the Google Cast SDK Developer Console, where that page is registered. Empty: Media3's
     * default receiver, which shows the cover and the title only ([RadiolyCastOptions] then changes nothing).
     */
    const val RECEIVER_APP_ID = ""
    const val TV_PAGE = RECEIVER_APP_ID != ""
    /** The TV page's message channel: the phone's settings for the TV. */
    private const val NAMESPACE = "urn:x-cast:in.radioly.tv"

    /** Tells the TV page whether to show music videos. Main thread. */
    fun sendTvSettings(context: Context, video: Boolean) {
        if (!TV_PAGE) return
        runCatching {
            @Suppress("DEPRECATION")
            com.google.android.gms.cast.framework.CastContext.getSharedInstance(context).sessionManager.currentCastSession
                ?.sendMessage(NAMESPACE, org.json.JSONObject().put("video", video).toString())
        }.onFailure { android.util.Log.d("SonoraCast", "couldn't reach the TV page: ${it.message}") }
    }

    /** Media3's CastPlayer around [local]: it hands playback to a Cast device and back by itself. Null without Cast. */
    fun wrap(context: Context, local: Player, hub: CastHub): Player? = runCatching {
        // What the TV is sent for each song, whenever the queue changes while casting (not just at the hand-over):
        // the song pointed at the phone's server. A song the TV can't reach still goes as itself, so one bad song
        // can't stop the rest of the queue from loading (the TV just skips it).
        val converter = object : androidx.media3.cast.MediaItemConverter {
            private val base = androidx.media3.cast.DefaultMediaItemConverter()
            override fun toMediaQueueItem(item: MediaItem): com.google.android.gms.cast.MediaQueueItem {
                val remote = runCatching { hub.toRemoteItem(item) }.getOrNull()
                    ?: item.buildUpon().setMimeType(item.localConfiguration?.mimeType ?: "audio/mp4").build()
                return base.toMediaQueueItem(remote)
            }
            override fun toMediaItem(mediaQueueItem: com.google.android.gms.cast.MediaQueueItem): MediaItem =
                base.toMediaItem(mediaQueueItem)
        }
        androidx.media3.cast.CastPlayer.Builder(context)
            .setLocalPlayer(local)
            // Songs added or played while casting also need an address the TV can reach.
            .setRemotePlayer(androidx.media3.cast.RemoteCastPlayer.Builder(context).setMediaItemConverter(converter).build())
            .setTransferCallback { from, to -> hub.transfer(from, to) }
            .build()
    }.onFailure { android.util.Log.d("SonoraCast", "Cast unavailable: ${it.message}") }.getOrNull()

    /** Ends the Cast session (playback comes back to the phone through [CastHub.transfer]). */
    fun endSession(context: Context) {
        runCatching { androidx.media3.cast.Cast.getSingletonInstance(context).endCurrentSession(true) }
    }

    /** The TV's name while casting. */
    fun deviceName(context: Context): String? = runCatching {
        androidx.media3.cast.Cast.getSingletonInstance(context).currentCastSession?.castDevice?.friendlyName
    }.getOrNull()

    /** Cast devices on the network, live, for the "Cast to" list. */
    @Composable
    fun rememberRoutes(): CastRoutes {
        val context = LocalContext.current
        val router = remember { runCatching { MediaRouter.getInstance(context) }.getOrNull() }
        val selector = remember {
            MediaRouteSelector.Builder()
                .addControlCategory(
                    com.google.android.gms.cast.CastMediaControlIntent.categoryForCast(
                        if (TV_PAGE) RECEIVER_APP_ID else com.google.android.gms.cast.CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID,
                    ),
                ).build()
        }
        var routes by remember { mutableStateOf<List<MediaRouter.RouteInfo>>(emptyList()) }
        DisposableEffect(router) {
            val r = router
            if (r == null) {
                onDispose { }
            } else {
                fun refresh() { routes = r.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(selector) } }
                val cb = object : MediaRouter.Callback() {
                    override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
                    override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
                    override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
                }
                r.addCallback(selector, cb, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
                refresh()
                onDispose { r.removeCallback(cb) }
            }
        }
        return CastRoutes(
            routes = routes.map { route -> CastRoute(route.name) { router?.selectRoute(route) } },
            stop = { router?.unselect(MediaRouter.UNSELECT_REASON_STOPPED) },
        )
    }
}
