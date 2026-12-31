package com.sonora.player.youtube

import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.Immutable
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

@Immutable
data class YtRef(val name: String, val browseId: String?)

@Immutable
sealed interface YtItem {
    val key: String
    val title: String
    val subtitle: String
    val thumbnail: String?
}

@Immutable
data class YtSong(
    val videoId: String,
    override val title: String,
    val artists: List<YtRef>,
    val album: YtRef?,
    val durationSec: Int,
    override val thumbnail: String?,
    val isVideo: Boolean = false,
) : YtItem {
    override val key: String get() = "s:$videoId"
    val artistNames: String get() = artists.joinToString(", ") { it.name }.ifBlank { "YouTube Music" }
    override val subtitle: String get() = listOfNotNull(artistNames, album?.name).joinToString(" • ")
    val mediaId: String get() = YtIds.mediaId(videoId)
    val isUnavailable: Boolean get() = title == UNAVAILABLE

    companion object {
        private const val UNAVAILABLE = "Unavailable song"

        /** Stands in for a song that YouTube no longer has a name for. */
        fun unavailable(videoId: String) = YtSong(videoId, UNAVAILABLE, emptyList(), null, 0, null)
    }
}

enum class YtKind { ALBUM, PLAYLIST, ARTIST, OTHER }

@Immutable
data class YtCollection(
    val browseId: String,
    override val title: String,
    override val subtitle: String,
    override val thumbnail: String?,
    val kind: YtKind,
    val playlistId: String? = null,
) : YtItem {
    override val key: String get() = "c:$browseId"
}

@Immutable
data class YtShelf(val title: String, val items: List<YtItem>, val moreBrowseId: String? = null, val strapline: String? = null) {
    val songs: List<YtSong> get() = items.filterIsInstance<YtSong>()
    val isSongList: Boolean get() = items.isNotEmpty() && songs.size * 2 >= items.size
}

@Immutable
data class YtPage(
    val title: String? = null,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    val description: String? = null,
    val shelves: List<YtShelf> = emptyList(),
    val continuation: String? = null,
    val playlistId: String? = null,
) {
    val allSongs: List<YtSong> get() = shelves.flatMap { it.songs }.distinctBy { it.videoId }

    /** An album's artist, from its header ("Artist • Album • 2018 • 12 songs"), or "". */
    val albumArtist: String get() = subtitle.orEmpty().split(" • ").map { it.trim() }
        .firstOrNull { it.isNotEmpty() && it.lowercase() !in ALBUM_KINDS && !it.first().isDigit() }.orEmpty()

    /**
     * This page as the album [browseId], with its songs complete. An album's rows give only a title and a length, and
     * a song sent to the player like that has no artist, no cover and finds no lyrics.
     */
    fun albumFilledIn(browseId: String): YtPage {
        val by = albumArtist.takeIf { it.isNotEmpty() }?.let { listOf(YtRef(it, null)) }.orEmpty()
        val record = title?.let { YtRef(it, browseId) }
        return copy(shelves = shelves.map { shelf ->
            shelf.copy(items = shelf.items.map { x ->
                if (x is YtSong) x.copy(artists = x.artists.ifEmpty { by }, album = x.album ?: record, thumbnail = x.thumbnail ?: thumbnail) else x
            })
        })
    }

    private companion object { val ALBUM_KINDS = setOf("album", "ep", "single", "playlist", "audiobook", "explicit") }
}

@Immutable
data class YtAccount(val name: String, val handle: String?, val photo: String?)

object YtIds {
    private const val PREFIX = "yt:"
    private const val SC = "sc~"

    /** A SoundCloud song's id: "sc~artist~track", from its page's address (null when it isn't a song's). */
    fun soundCloud(url: String): String? =
        Regex("soundcloud\\.com/([\\w-]+)/([\\w-]+)/?(?:\\?.*)?$").find(url)?.destructured?.let { (who, what) -> "$SC$who~$what" }
    /** SoundCloud's songs travel as online songs do, but nothing about them can be asked of YouTube. */
    fun isSoundCloud(videoId: String?) = videoId?.startsWith(SC) == true

    /** The song's page on the web, for sharing. */
    fun link(videoId: String): String =
        if (isSoundCloud(videoId)) "https://soundcloud.com/" + videoId.removePrefix(SC).replace('~', '/') else "https://music.youtube.com/watch?v=$videoId"
    fun mediaId(videoId: String) = PREFIX + videoId
    fun videoId(mediaId: String?): String? = mediaId?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)
    fun isYouTube(mediaId: String?) = mediaId?.startsWith(PREFIX) == true

    /** Stable negative id so YouTube tracks can share the stats/favorites/lyrics tables with local songs. */
    fun statsId(mediaId: String?): Long? {
        mediaId ?: return null
        mediaId.toLongOrNull()?.let { return it }
        val v = videoId(mediaId) ?: return null
        var h = 1125899906842597L
        for (ch in v) h = 31 * h + ch.code
        return -((h and Long.MAX_VALUE) % 1_000_000_000_000L) - 1
    }
}

/** Upgrade googleusercontent / ytimg thumbnail URLs to a sharp size. */
fun hiResThumb(url: String?, size: Int = 544): String? {
    url ?: return null
    return when {
        url.contains("googleusercontent.com") || url.contains("ggpht.com") ->
            url.replace(Regex("=w\\d+-h\\d+[^&]*$"), "=w$size-h$size-l90-rj").replace(Regex("=s\\d+[^&]*$"), "=s$size")
        url.contains("i.ytimg.com") -> url.replace(Regex("/(default|mqdefault|hqdefault|sddefault)\\.jpg"), "/hqdefault.jpg")
        else -> url
    }
}

/** Points the item at an online song, found when it's about to play. SoundCloud's come as HLS, which has to be said ahead. */
fun MediaItem.Builder.online(videoId: String): MediaItem.Builder = setUri(Uri.parse("ytm:$videoId"))
    .setMimeType(if (YtIds.isSoundCloud(videoId)) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else null)

fun YtSong.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(mediaId)
        .online(videoId)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artistNames)
                .setAlbumTitle(album?.name)
                .setArtworkUri(hiResThumb(thumbnail)?.let(Uri::parse))
                .setDurationMs(durationSec * 1000L)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(Bundle().apply { putString("source", "youtube") })
                .build(),
        )
        .build()
