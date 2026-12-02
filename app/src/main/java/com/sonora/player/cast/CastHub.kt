package com.sonora.player.cast

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where Radioly is casting right now. */
data class CastTarget(val name: String, val kind: Kind) {
    enum class Kind { GOOGLE_CAST, DLNA }
}

/** App-wide casting state, so the player screen can show "Playing on Living Room TV". */
object CastState {
    private val _target = MutableStateFlow<CastTarget?>(null)
    val target: StateFlow<CastTarget?> = _target.asStateFlow()
    internal fun set(t: CastTarget?) { _target.value = t }
}

/**
 * Runs casting inside the playback service. Google Cast goes through Media3's CastPlayer (it hands playback between
 * the phone and the TV by itself; [transfer] rewrites the queue so the TV gets addresses it can reach). DLNA swaps the
 * session over to a [DlnaPlayer] and back.
 */
@OptIn(UnstableApi::class)
class CastHub(
    private val context: Context,
    private val server: CastServer,
    private val http: okhttp3.OkHttpClient,
) {
    /** The queue as it was on the phone, to restore it exactly when casting ends. */
    private var phoneQueue: List<MediaItem>? = null
    private var dlna: DlnaPlayer? = null
    /** What the session normally plays through (the CastPlayer, or the ExoPlayer when Cast isn't available). */
    var sessionPlayer: Player? = null

    /**
     * What the TV is sent for each song, whenever the queue changes while casting (not just at the hand-over): the
     * song pointed at the phone's server. A song the TV can't reach still goes as itself, so one bad song can't stop
     * the rest of the queue from loading (the TV just skips it).
     */
    val converter: androidx.media3.cast.MediaItemConverter = object : androidx.media3.cast.MediaItemConverter {
        private val base = androidx.media3.cast.DefaultMediaItemConverter()
        override fun toMediaQueueItem(item: MediaItem): com.google.android.gms.cast.MediaQueueItem {
            val remote = runCatching { toRemoteItem(item) }.getOrNull()
                ?: item.buildUpon().setMimeType(item.localConfiguration?.mimeType ?: "audio/mp4").build()
            return base.toMediaQueueItem(remote)
        }
        override fun toMediaItem(mediaQueueItem: com.google.android.gms.cast.MediaQueueItem): MediaItem = base.toMediaItem(mediaQueueItem)
    }

    /** TransferCallback for CastPlayer: phone → TV and TV → phone. */
    fun transfer(from: Player, to: Player) {
        val toRemote = to.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE
        val index = from.currentMediaItemIndex.coerceAtLeast(0)
        val position = from.currentPosition.coerceAtLeast(0)
        val play = from.playWhenReady
        if (toRemote) {
            val queue = (0 until from.mediaItemCount).map { from.getMediaItemAt(it) }
            phoneQueue = queue
            server.start()
            // Only songs the TV can actually fetch (an address on the phone's server, with a MIME type). A song it
            // can't reach (e.g. a file opened from a file manager) is left out instead of breaking the whole queue.
            val remote = ArrayList<MediaItem>(queue.size)
            var remoteIndex = 0
            var startAt = position
            queue.forEachIndexed { i, item ->
                val r = toRemoteItem(item)
                // The playing song can't go: the TV starts the next one from the top.
                if (i == index) { remoteIndex = remote.size; if (r == null) startAt = 0 }
                if (r != null) remote += r
            }
            from.pause()
            if (remote.isEmpty()) { Log.d(TAG, "nothing in the queue the TV can play"); phoneQueue = null; return }
            to.setMediaItems(remote, remoteIndex.coerceAtMost(remote.size - 1), startAt)
            to.playWhenReady = play
            to.prepare()
            CastState.set(CastTarget(castDeviceName() ?: "TV", CastTarget.Kind.GOOGLE_CAST))
        } else {
            val saved = phoneQueue
            // Back on the phone: the TV's queue (by media id) mapped onto the phone's own items, so the index the TV
            // reports lines up with the queue we restore (songs the TV never got are left out of both).
            val byId = saved.orEmpty().associateBy { it.mediaId }
            val base = server.base
            val queue = ArrayList<MediaItem>()
            var localIndex = 0
            var startAt = position
            for (i in 0 until from.mediaItemCount) {
                val m = from.getMediaItemAt(i)
                // Songs added while casting: CastPlayer hands back the phone's own item it was given (not the
                // converted one), so they come home too instead of shifting the queue onto the wrong song.
                val local = byId[m.mediaId] ?: m.takeIf { item ->
                    val uri = item.localConfiguration?.uri?.toString()
                    uri != null && (base == null || !uri.startsWith(base))
                }
                // The TV's song can't come back: start the next one from the top, not at the TV's position.
                if (i == index) { localIndex = queue.size; if (local == null) startAt = 0 }
                if (local != null) queue += local
            }
            if (queue.isEmpty()) {
                // The TV's queue is gone or unknown: put the phone's queue back as it was.
                queue += saved ?: (0 until from.mediaItemCount).map { from.getMediaItemAt(it) }
                localIndex = index
                startAt = position
            }
            if (queue.isNotEmpty()) {
                to.setMediaItems(queue, localIndex.coerceIn(0, queue.size - 1), startAt)
                to.playWhenReady = play
                to.prepare()
            }
            phoneQueue = null
            if (dlna == null) { server.stop(); CastState.set(null) }
        }
    }

    /** Moves playback from [local] to a DLNA [device]; returns the player the session should use. */
    fun startDlna(device: DlnaDevice, local: Player, session: MediaSession) {
        stopDlna(local, session)
        if (server.start() == null) { Log.d(TAG, "no Wi-Fi address; can't cast"); return }
        val queue = (0 until local.mediaItemCount).map { local.getMediaItemAt(it) }
        phoneQueue = queue
        val p = DlnaPlayer(DlnaControl(http, device)) { describe(it) }
        p.setMediaItems(queue, local.currentMediaItemIndex.coerceAtLeast(0), local.currentPosition.coerceAtLeast(0))
        p.playWhenReady = local.playWhenReady
        local.pause()
        p.prepare()
        dlna = p
        session.player = p
        CastState.set(CastTarget(device.name, CastTarget.Kind.DLNA))
    }

    /** Brings playback back to the phone from DLNA, where the TV left off. */
    fun stopDlna(local: Player, session: MediaSession) {
        val p = dlna ?: return
        val index = p.currentMediaItemIndex.coerceAtLeast(0)
        val position = p.currentPosition.coerceAtLeast(0)
        val play = p.playWhenReady
        // The queue as the TV had it: songs added, removed or moved while casting only changed the DLNA player's.
        val queue = (0 until p.mediaItemCount).map { p.getMediaItemAt(it) }
        session.player = sessionPlayer ?: local
        p.release()
        dlna = null
        phoneQueue = null
        val unchanged = queue.size == local.mediaItemCount &&
            queue.indices.all { queue[it].mediaId == local.getMediaItemAt(it).mediaId }
        if (unchanged) {
            if (index < local.mediaItemCount) local.seekTo(index, position)
        } else if (queue.isNotEmpty()) {
            // Otherwise the TV's index would land on a different song in the phone's old queue.
            local.setMediaItems(queue, index.coerceIn(0, queue.size - 1), position)
            if (local.playbackState == Player.STATE_IDLE) local.prepare()
        }
        local.playWhenReady = play
        server.stop()
        CastState.set(null)
    }

    /** Ends a Google Cast session (playback comes back to the phone through [transfer]). */
    fun stopGoogleCast() {
        runCatching { androidx.media3.cast.Cast.getSingletonInstance(context).endCurrentSession(true) }
    }

    fun release() {
        dlna?.release(); dlna = null
        server.stop()
        CastState.set(null)
    }

    private fun castDeviceName(): String? = runCatching {
        androidx.media3.cast.Cast.getSingletonInstance(context).currentCastSession?.castDevice?.friendlyName
    }.getOrNull()

    /** The same song, pointed at the phone's server, with artwork the TV can load. */
    private fun toRemoteItem(item: MediaItem): MediaItem? {
        // A radio station is already on the internet: the TV plays its stream directly.
        if (isRadio(item)) return item.buildUpon().setMimeType(item.localConfiguration?.mimeType ?: "audio/mpeg").build()
        val url = server.urlFor(item.mediaId) ?: return null
        val mime = if (item.mediaId.toLongOrNull() != null) server.mimeFor(item.mediaId) else "audio/mp4"
        val meta = item.mediaMetadata.buildUpon().setArtworkUri(server.artFor(item.mediaMetadata.artworkUri)).build()
        return MediaItem.Builder().setMediaId(item.mediaId).setUri(url).setMimeType(mime).setMediaMetadata(meta).build()
    }

    private fun isRadio(item: MediaItem) = item.mediaId.startsWith("radio:")

    private fun describe(item: MediaItem): DlnaPlayer.Remote? {
        val url = (if (isRadio(item)) item.localConfiguration?.uri?.toString() else server.urlFor(item.mediaId)) ?: return null
        val mime = when {
            isRadio(item) -> item.localConfiguration?.mimeType ?: "audio/mpeg"
            item.mediaId.toLongOrNull() != null -> server.mimeFor(item.mediaId)
            else -> "audio/mp4"
        }
        val m = item.mediaMetadata
        return DlnaPlayer.Remote(
            url, m.title?.toString() ?: "Radioly", m.artist?.toString() ?: "",
            server.artFor(m.artworkUri)?.toString(), mime,
        )
    }

    companion object { private const val TAG = "SonoraCast" }
}
