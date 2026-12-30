package com.sonora.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource

/**
 * Network requests, made the way YouTube's file servers like them; anything else passes through untouched.
 *
 * Asked for a file with no byte range, they send it at about the speed it plays (30 KB/s), so a download took as long
 * as the song. With a range, even one covering the whole file, it comes at full speed. Media3 only sends one when the
 * length is known, so it is filled in from the address, which carries the file's size ("clen").
 *
 * Now and then a fresh address is refused outright (403). [onRefused] gets it, to forget it, so the retry that
 * follows asks for a new one instead of failing on the same one again.
 */
@OptIn(UnstableApi::class)
class YouTubeDataSource(private val http: HttpDataSource, private val onRefused: (String) -> Unit) : DataSource by http {
    override fun open(dataSpec: DataSpec): Long {
        val size = if (dataSpec.uri.host?.endsWith("googlevideo.com") == true) dataSpec.uri.getQueryParameter("clen")?.toLongOrNull() else null
        val spec = if (dataSpec.length == C.LENGTH_UNSET.toLong() && size != null && dataSpec.position < size)
            dataSpec.buildUpon().setLength(size - dataSpec.position).build() else dataSpec
        try {
            return http.open(spec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (e.responseCode == 403) onRefused(dataSpec.uri.toString())
            throw e
        }
    }

    // Not carried over by delegation: it has a default of its own.
    override fun getResponseHeaders(): Map<String, List<String>> = http.responseHeaders

    class Factory(private val http: HttpDataSource.Factory, private val onRefused: (String) -> Unit) : DataSource.Factory {
        override fun createDataSource(): DataSource = YouTubeDataSource(http.createDataSource(), onRefused)
    }
}
