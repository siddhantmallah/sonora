package com.sonora.player.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.sonora.player.data.PodcastIds
import com.sonora.player.data.RadioIds
import com.sonora.player.youtube.YtIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SavedQueue(
    val mediaIds: List<String>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
    /** Each song's title when it was saved (parallel to [mediaIds]; empty for older saves), to spot a reused id. */
    val titles: List<String> = emptyList(),
    /** By media id: what a station, episode or online song is ([QueueDetails]). */
    val details: Map<String, String> = emptyMap(),
)

/**
 * Songs on the phone can always be looked up again by id. Stations, podcast episodes and online songs can't: only so
 * many of them are remembered. So a saved queue carries what they are along with them.
 */
object QueueDetails {
    /** For a station or episode; cheap, as it's already written out in the item. */
    fun of(item: MediaItem): String? = key(item.mediaId)?.let { item.mediaMetadata.extras?.getString(it) }

    /** The details of a whole queue, by id. Off the main thread for a long one. */
    fun all(items: List<MediaItem>): Map<String, String> = buildMap {
        items.forEach { i ->
            val m = i.mediaMetadata
            (of(i) ?: song(i.mediaId, m.title?.toString(), m.artist?.toString(), m.artworkUri?.toString(), m.albumTitle?.toString(), m.durationMs ?: 0L))
                ?.let { put(i.mediaId, it) }
        }
    }

    /** For an online song; null for anything else, or when its name isn't known. */
    fun song(id: String, title: String?, artist: String?, art: String?, album: String? = null, durationMs: Long = 0L): String? {
        if (!YtIds.isYouTube(id) || title.isNullOrBlank()) return null
        return JSONObject().put("t", title).putOpt("a", artist).putOpt("art", art).putOpt("al", album).put("d", durationMs).toString()
    }

    /** [id] as an item the player can look up, with its [details], or at least its [title], when there are any. */
    fun item(id: String, details: String?, title: String? = null): MediaItem {
        val b = MediaItem.Builder().setMediaId(id)
        val key = key(id)
        if (key != null && details != null) {
            b.setMediaMetadata(MediaMetadata.Builder().setExtras(Bundle().apply { putString(key, details) }).build())
        } else if (YtIds.isYouTube(id)) {
            val o = details?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
            val name = o.optString("t").ifBlank { title.orEmpty() }
            if (name.isNotBlank()) b.setMediaMetadata(
                MediaMetadata.Builder().setTitle(name)
                    .setArtist(o.optString("a").ifEmpty { null })
                    .setAlbumTitle(o.optString("al").ifEmpty { null })
                    .setArtworkUri(o.optString("art").ifEmpty { null }?.let(Uri::parse))
                    .apply { o.optLong("d").takeIf { it > 0 }?.let { setDurationMs(it) } }
                    .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setExtras(Bundle().apply { putString("source", "youtube") })
                    .build(),
            )
        }
        return b.build()
    }

    /** Where the item keeps them (see Station.toMediaItem and Episode.toMediaItem). */
    private fun key(id: String): String? = when {
        RadioIds.isRadio(id) -> "station"
        PodcastIds.isPodcast(id) -> "episode"
        else -> null
    }

    fun toJson(details: Map<String, String>): JSONObject = JSONObject().apply { details.forEach { (id, d) -> put(id, d) } }
    fun fromJson(o: JSONObject?): Map<String, String> =
        o?.keys()?.asSequence()?.mapNotNull { id -> o.optString(id).takeIf { it.isNotEmpty() }?.let { id to it } }?.toMap().orEmpty()
}

/** Remembers the queue between launches so playback resumes exactly where it stopped. */
class QueueStore(context: Context) {
    // Kept out of Auto Backup: a reinstall would otherwise bring back a days-old queue, and its MediaStore song ids
    // can point at different songs on a new / reset phone.
    private val file = File(context.noBackupFilesDir, "queue.json")
    /** Where older versions kept it (backed up); read once if there's nothing newer, then removed. */
    private val legacy = File(context.filesDir, "queue.json")
    /** Saves run one at a time: two at once would both write the same temp file and could corrupt it. */
    private val lock = Mutex()

    /** Sequence number of the newest snapshot written (guarded by [lock]). */
    private var written = Long.MIN_VALUE

    /** Saves [q]; with a [seq], an older snapshot that arrives after a newer one is dropped instead of winning. */
    suspend fun save(q: SavedQueue, seq: Long? = null) {
        lock.withLock {
            if (seq != null) {
                if (seq < written) return
                written = seq
            }
            saveLocked(q)
        }
    }

    private suspend fun saveLocked(q: SavedQueue) = withContext(Dispatchers.IO) {
        val json = JSONObject()
            .put("ids", JSONArray(q.mediaIds))
            .put("index", q.index)
            .put("position", q.positionMs)
            .put("shuffle", q.shuffle)
            .put("repeat", q.repeatMode)
            .put("titles", JSONArray(q.titles))
            .put("details", QueueDetails.toJson(q.details))
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "queue.json.tmp")
            tmp.writeText(json.toString())
            if (tmp.renameTo(file)) legacy.delete()
        }
    }

    suspend fun load(): SavedQueue? = withContext(Dispatchers.IO) {
        runCatching {
            val f = file.takeIf { it.exists() } ?: legacy.takeIf { it.exists() } ?: return@runCatching null
            val o = JSONObject(f.readText())
            val ids = o.getJSONArray("ids").let { a -> (0 until a.length()).map { a.getString(it) } }
            val titles = o.optJSONArray("titles")?.let { a -> (0 until a.length()).map { a.optString(it) } }
                ?.takeIf { it.size == ids.size }.orEmpty()
            if (ids.isEmpty()) null
            else SavedQueue(ids, o.optInt("index"), o.optLong("position"), o.optBoolean("shuffle"), o.optInt("repeat"), titles, QueueDetails.fromJson(o.optJSONObject("details")))
        }.getOrNull()
    }
}
