package com.sonora.player.youtube

import okhttp3.OkHttpClient
import java.io.IOException

/**
 * The Play build has no YouTube playback: this stands in for the GitHub build's resolver so shared code compiles.
 * Every path to it is behind BuildConfig.YOUTUBE (false here), so it is never called.
 */
@Suppress("UNUSED_PARAMETER")
class StreamResolver(http: OkHttpClient) {
    fun invalidate(videoId: String) {}
    fun forget(url: String) {}
    fun resolve(videoId: String, dataSaver: Boolean, forCast: Boolean = false): ResolvedStream =
        throw IOException("YouTube isn't available in this build")
    fun searchSoundCloud(query: String): List<YtSong> = emptyList()
    fun resolveVideo(videoId: String, maxHeight: Int): String = throw IOException("YouTube isn't available in this build")
}
