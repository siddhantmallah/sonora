package com.sonora.player.youtube

import android.net.Uri
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Turns a YouTube video id into a direct, playable audio URL. NewPipe Extractor does the hard part
 * (signature / throttling deobfuscation) and is updated quickly when YouTube changes things.
 */
class StreamResolver(http: OkHttpClient) {
    private val cache = ConcurrentHashMap<String, ResolvedStream>()

    init {
        NewPipe.init(NewPipeDownloader(http))
    }

    /** Forgets a song's resolved streams; also takes an exact cache key (e.g. a video artwork stream's). */
    fun invalidate(videoId: String) {
        cache.remove(videoId)
        for (saver in listOf(false, true)) for (cast in listOf(false, true)) cache.remove(audioKey(videoId, saver, cast))
    }

    /** Forgets one address (YouTube refused it), so the next [resolve] gets a new one. */
    fun forget(url: String) { cache.values.removeAll { it.url == url } }

    /** Data saver and full quality pick different streams, so they are cached apart. */
    private fun audioKey(videoId: String, dataSaver: Boolean, forCast: Boolean) = "$videoId|$dataSaver|$forCast"

    /**
     * Blocking; call from a background / loader thread. [forCast] picks AAC (M4A) when there is one: TVs and DLNA
     * renderers play AAC far more widely than Opus/WebM.
     */
    fun resolve(videoId: String, dataSaver: Boolean, forCast: Boolean = false): ResolvedStream {
        val key = audioKey(videoId, dataSaver, forCast)
        cache[key]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it }
        if (YtIds.isSoundCloud(videoId)) {
            // TVs are handed one plain file, which SoundCloud doesn't have.
            if (forCast) throw IOException("SoundCloud songs can't be cast")
            return soundCloud(videoId, dataSaver).also { cache[key] = it }
        }
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
        extractor.fetchPage()
        val streams = extractor.audioStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
            .ifEmpty { extractor.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP } }
        if (streams.isEmpty()) throw IOException("No playable audio stream for $videoId")
        val candidates = if (forCast) streams.filter { it.format == org.schabi.newpipe.extractor.MediaFormat.M4A }.ifEmpty { streams } else streams
        // NewPipe gives averageBitrate in kbps but bitrate in bps; compare (and report) both in bps.
        fun bps(st: org.schabi.newpipe.extractor.stream.AudioStream): Int =
            st.averageBitrate.takeIf { it > 0 }?.let { if (it < 10_000) it * 1000 else it } ?: st.bitrate.coerceAtLeast(0)
        // YouTube also serves "DRC" copies of some songs, squashed in dynamics for quiet listening at the same bitrate.
        // The plain one sounds as mastered: take it when there is one.
        fun drc(st: org.schabi.newpipe.extractor.stream.AudioStream): Boolean {
            val u = Uri.parse(st.content)
            return u.getQueryParameter("xtags")?.contains("drc=1") == true || u.getQueryParameter("drc") == "1"
        }
        val plain = candidates.filterNot(::drc).ifEmpty { candidates }
        // There's no lossless audio on YouTube: the best is Opus (or AAC) at about 128-160 kbps.
        val pick = if (dataSaver) plain.minBy { bps(it) } else plain.maxBy { bps(it) }
        val url = pick.content
        val expire = Uri.parse(url).getQueryParameter("expire")?.toLongOrNull()?.times(1000)
            ?: (System.currentTimeMillis() + 5 * 3600_000L)
        val resolved = ResolvedStream(
            url = url,
            mimeType = pick.format?.mimeType,
            bitrate = bps(pick),
            codec = pick.codec,
            expiresAt = expire - 10 * 60_000L,
        )
        Log.d("SonoraYT", "Resolved $videoId → ${resolved.codec} ${resolved.bitrate / 1000} kbps")
        pruneExpired()
        cache[key] = resolved
        return resolved
    }

    /** SoundCloud's stream: an HLS list, good for a while. */
    private fun soundCloud(id: String, dataSaver: Boolean): ResolvedStream {
        val extractor = ServiceList.SoundCloud.getStreamExtractor(YtIds.link(id))
        extractor.fetchPage()
        val streams = extractor.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.HLS }.ifEmpty { throw IOException("No playable audio stream for $id") }
        val pick = if (dataSaver) streams.minBy { it.averageBitrate } else streams.maxBy { it.averageBitrate }
        val expire = Uri.parse(pick.content).getQueryParameter("expires")?.toLongOrNull()?.times(1000)
        return ResolvedStream(
            pick.content, pick.format?.mimeType, pick.averageBitrate.coerceAtLeast(0) * 1000, pick.codec,
            expiresAt = minOf(expire ?: Long.MAX_VALUE, System.currentTimeMillis() + 3600_000L) - 5 * 60_000L,
        )
    }

    /** Blocking. Songs on SoundCloud for [query]. */
    fun searchSoundCloud(query: String): List<YtSong> {
        val search = ServiceList.SoundCloud.getSearchExtractor(query, listOf("tracks"), "")
        search.fetchPage()
        return search.initialPage.items.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>().mapNotNull { s ->
            YtSong(
                videoId = YtIds.soundCloud(s.url) ?: return@mapNotNull null, title = s.name.trim(), artists = listOf(YtRef(s.uploaderName.orEmpty(), null)), album = null,
                durationSec = s.duration.toInt().coerceAtLeast(0), thumbnail = s.thumbnails.firstOrNull()?.url?.replace(Regex("-(mini|t\\d+x\\d+|small|badge|large)\\."), "-t500x500."),
            )
        }.distinctBy { it.videoId }
    }

    /**
     * Blocking. A video-only stream for video artwork: MP4 (H.264, decoded in hardware everywhere) up to [maxHeight].
     */
    fun resolveVideo(videoId: String, maxHeight: Int): String {
        val key = "video$maxHeight:$videoId"
        cache[key]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it.url }
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
        extractor.fetchPage()
        fun fits(st: org.schabi.newpipe.extractor.stream.VideoStream) =
            st.isUrl && st.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && st.height in 1..maxHeight
        // Some videos only have muxed streams; the video player switches their audio off.
        val streams = extractor.videoOnlyStreams.filter(::fits).ifEmpty { extractor.videoStreams.filter(::fits) }
        val pick = streams.maxWithOrNull(
            compareBy<org.schabi.newpipe.extractor.stream.VideoStream>({ it.format == org.schabi.newpipe.extractor.MediaFormat.MPEG_4 }, { it.height }),
        ) ?: throw IOException("No video stream for $videoId")
        val url = pick.content
        val expire = Uri.parse(url).getQueryParameter("expire")?.toLongOrNull()?.times(1000)
            ?: (System.currentTimeMillis() + 5 * 3600_000L)
        pruneExpired()
        cache[key] = ResolvedStream(url, pick.format?.mimeType, pick.bitrate, pick.codec, expire - 10 * 60_000L)
        return url
    }

    /** Drops streams whose URLs have expired: they are never served again, and hours of radio would pile them up. */
    private fun pruneExpired() {
        val now = System.currentTimeMillis()
        cache.values.removeAll { it.expiresAt <= now }
    }
}

private class NewPipeDownloader(private val client: OkHttpClient) : Downloader() {
    override fun execute(request: Request): Response {
        val body = request.dataToSend()
        val builder = okhttp3.Request.Builder()
            .url(request.url())
            .method(request.httpMethod(), body?.toRequestBody() ?: if (request.httpMethod() == "POST") ByteArray(0).toRequestBody() else null)
            .header("User-Agent", InnerTube.USER_AGENT)
        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }
        client.newCall(builder.build()).execute().use { res ->
            if (res.code == 429) throw ReCaptchaException("reCaptcha challenge requested", request.url())
            return Response(res.code, res.message, res.headers.toMultimap(), res.body.string(), res.request.url.toString())
        }
    }
}
