package com.sonora.player.playback

import android.content.Context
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
)

/** Remembers the queue between launches so playback resumes exactly where it stopped. */
class QueueStore(context: Context) {
    private val file = File(context.filesDir, "queue.json")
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
        runCatching {
            val tmp = File(file.parentFile, "queue.json.tmp")
            tmp.writeText(json.toString())
            tmp.renameTo(file)
        }
    }

    suspend fun load(): SavedQueue? = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.exists()) return@runCatching null
            val o = JSONObject(file.readText())
            val ids = o.getJSONArray("ids").let { a -> (0 until a.length()).map { a.getString(it) } }
            if (ids.isEmpty()) null
            else SavedQueue(ids, o.optInt("index"), o.optLong("position"), o.optBoolean("shuffle"), o.optInt("repeat"))
        }.getOrNull()
    }
}
