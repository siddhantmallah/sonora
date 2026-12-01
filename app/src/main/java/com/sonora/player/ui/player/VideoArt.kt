package com.sonora.player.ui.player

import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.sonora.player.playback.PlayerState
import com.sonora.player.ui.MainViewModel
import com.sonora.player.youtube.InnerTube
import com.sonora.player.youtube.VideoArt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * The song's official music video, silent, cropped to fill the cover and faded in over it once its first frame is
 * ready. A video that's the same cut as the song follows the song's position; any other loops on its own.
 *
 * Nothing shows (the still cover stays) while paused, when the setting is off, on mobile data unless allowed, offline, or when no
 * official video is found. [active] pauses it: another page, a sheet open, or the app in the background.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoArtLayer(vm: MainViewModel, state: PlayerState, active: Boolean, modifier: Modifier = Modifier) {
    val c = vm.c
    val settings by c.settings.state.collectAsStateWithLifecycle()
    val online by c.network.online.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val metered = remember(online, state.mediaId) {
        runCatching { context.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(true)
    }
    // Not while the player is built ahead but hidden: no video search, stream lookup or buffering for every song
    // that plays while it's closed (opening it looks the video up again, from the caches).
    val awake = LocalPlayerAwake.current
    val allowed = awake && settings.videoArt && online && (!metered || settings.videoArtMobile)

    val ytSong = state.youtubeId?.let { vm.yt.song(it) }
    val durationSec = ytSong?.durationSec?.takeIf { it > 0 } ?: (state.durationMs / 1000).toInt()
    // Find the video once the song's length is known (it decides whether the video can follow the song).
    val art by produceState<VideoArt?>(null, state.mediaId, allowed, durationSec > 0) {
        value = null
        if (!allowed || state.title.isBlank()) return@produceState
        val found = when {
            // Playing a video already: it's its own video, frame for frame.
            ytSong?.isVideo == true -> VideoArt(ytSong.videoId, durationSec, synced = true)
            durationSec <= 0 -> null
            else -> runCatching { vm.yt.videoArt(state.title, state.artist, durationSec) }.getOrNull()
        }
        // runCatching also swallows the cancellation when the song changed meanwhile; the state is shared with the
        // new song's lookup, so a cancelled one must not write its (null) result over it.
        if (isActive) value = found
    }
    val maxHeight = if (metered) 360 else 480
    val url by produceState<String?>(null, art?.videoId, maxHeight) {
        value = null
        val id = art?.videoId ?: return@produceState
        value = withContext(Dispatchers.IO) { runCatching { vm.yt.resolver.resolveVideo(id, maxHeight) }.getOrNull() }
    }

    val player = remember {
        val upstream = OkHttpDataSource.Factory(c.http).setUserAgent(InnerTube.USER_AGENT)
        val source = CacheDataSource.Factory()
            .setCache(c.videoArtCache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source))
            .build().apply {
                volume = 0f
                // Never touches the music: no audio, no audio focus, no media session.
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            }
    }
    val streamKey by rememberUpdatedState(art?.videoId?.let { "video$maxHeight:$it" })
    var shown by remember { mutableStateOf(false) }
    var videoSize by remember { mutableStateOf(VideoSize.UNKNOWN) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { shown = true }
            override fun onVideoSizeChanged(size: VideoSize) { videoSize = size }
            override fun onPlayerError(error: PlaybackException) {
                shown = false
                streamKey?.let(vm.yt.resolver::invalidate)
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }

    val synced = art?.synced == true
    LaunchedEffect(url) {
        shown = false
        val u = url
        if (u == null) { player.stop(); player.clearMediaItems(); return@LaunchedEffect }
        // Keyed by format too: Wi-Fi (480p) and mobile data (360p) are different files, and sharing one key would
        // splice cached bytes of one into the other.
        val format = android.net.Uri.parse(u).getQueryParameter("itag") ?: "h$maxHeight"
        player.setMediaItem(MediaItem.Builder().setUri(u).setCustomCacheKey("va:${art?.videoId}:$format").build())
        player.repeatMode = if (synced) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
        if (synced) player.seekTo(vm.c.playerConnection.positionMs)
        player.prepare()
    }

    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val running = active && state.isPlaying && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(running, url) { player.playWhenReady = running && url != null }
    LaunchedEffect(state.speed) { player.setPlaybackSpeed(state.speed.coerceIn(0.25f, 4f)) }
    // Keep a same-cut video on the song: catch up after seeks, skips back, or buffering on either side.
    LaunchedEffect(running, url, synced) {
        if (!synced || url == null) return@LaunchedEffect
        if (!running) { player.seekTo(vm.c.playerConnection.positionMs); return@LaunchedEffect }
        while (isActive) {
            val song = vm.c.playerConnection.positionMs
            // (Ended counts too: after a seek to the very end and back, the video must start again.)
            val settled = player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED
            val inside = player.duration == C.TIME_UNSET || song + 120 < player.duration
            if (settled && inside && abs(player.currentPosition - song) > 350) {
                // Seeking a video takes a moment; aim a little ahead so it lands in step.
                player.seekTo(song + 120)
            }
            delay(1000)
        }
    }

    // Paused, the still cover comes back; the video fades in again when the music plays.
    val alpha by animateFloatAsState(if (shown && url != null && state.isPlaying) 1f else 0f, tween(700), label = "videoArt")
    if (url == null && alpha == 0f) return
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds().graphicsLayer { this.alpha = alpha }) {
        // Centre-crop: scale the video to cover the whole box, keeping its shape.
        val density = LocalDensity.current
        val vw = videoSize.width * videoSize.pixelWidthHeightRatio
        val vh = videoSize.height.toFloat()
        // Clamped: a bogus reported size must not ask for a view too big to measure (that throws).
        val aspect = (if (vw > 0f && vh > 0f) vw / vh else 16f / 9f).coerceIn(0.25f, 4f)
        val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val (w, h) = if (aspect > boxW / boxH) boxH * aspect to boxH else boxW to boxW / aspect
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
            AndroidView(
                factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                onRelease = { player.clearVideoTextureView(it) },
                modifier = with(density) { Modifier.requiredSize(w.toDp(), h.toDp()) },
            )
        }
    }
}
