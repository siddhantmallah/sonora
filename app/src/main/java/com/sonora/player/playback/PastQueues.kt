package com.sonora.player.playback

import android.content.Context
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A queue that something else replaced: its songs in the order they'd have played, and where it was. */
@Immutable
data class PastQueue(
    val ids: List<String>,
    /** Parallel to [ids], to spot a phone song whose id now belongs to a different one. */
    val titles: List<String>,
    val index: Int,
    val positionMs: Long,
    /** The song that was playing, for the card. */
    val title: String,
    val art: String?,
    val savedAt: Long,
    /** You added or moved songs in it, so it can't be had back by playing the same album again. */
    val byHand: Boolean,
    /** By media id: what a station, episode or online song is ([QueueDetails]). */
    val details: Map<String, String> = emptyMap(),
)

/** A queue that just went, by "Clear up next" ([cleared]) or because something else was played. */
class LostQueue(val queue: PastQueue, val cleared: Boolean)

/** The last few queues you replaced or cleared, so one lost by accident can be brought back. */
class PastQueues(context: Context, private val scope: CoroutineScope) {
    private val file = File(context.noBackupFilesDir, "past_queues.json")
    private val lock = Mutex()
    private val _list = MutableStateFlow<List<PastQueue>>(emptyList())
    /** Newest first. */
    val list: StateFlow<List<PastQueue>> = _list.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            val saved = runCatching { parse(file.readText()) }.getOrDefault(emptyList())
            if (saved.isNotEmpty()) _list.update { now -> saved.asReversed().fold(emptyList<PastQueue>()) { l, q -> add(l, q) }.let { old -> now.asReversed().fold(old) { l, q -> add(l, q) } } }
        }
    }

    fun remember(q: PastQueue) { _list.update { add(it, q) }; save() }
    fun forget(q: PastQueue) { _list.update { l -> l.filterNot { it.ids == q.ids } }; save() }

    private fun save() {
        scope.launch(Dispatchers.IO) {
            // Written one at a time, each with whatever is newest by then.
            lock.withLock {
                runCatching {
                    val tmp = File(file.parentFile, "past_queues.json.tmp")
                    tmp.writeText(format(_list.value))
                    tmp.renameTo(file)
                }
            }
        }
    }

    companion object {
        const val KEEP = 5

        /** [q] in front, without an older copy of the same songs, and no more than [KEEP]. */
        fun add(list: List<PastQueue>, q: PastQueue): List<PastQueue> = (listOf(q) + list.filterNot { it.ids == q.ids }).take(KEEP)

        /**
         * Whether replacing the queue [old] with [new] loses anything worth keeping. Not when it is one song, or when
         * it's the same list played again from another song ([base]: what was asked for before autoplay added to it).
         */
        fun worthKeeping(old: List<String>, base: List<String>, new: List<String>, byHand: Boolean): Boolean = when {
            old.size < 2 -> false
            old == new -> false
            byHand -> true
            else -> new != base && new.toSet() != old.toSet()
        }

        /** [q]'s songs that can still be played, and where to start: at the next one, from its top, if the song is gone. */
        fun <T : Any> playable(q: PastQueue, resolve: (id: String, title: String) -> T?): Triple<List<T>, Int, Long>? {
            val out = ArrayList<T>(q.ids.size)
            var index = 0
            var position = 0L
            q.ids.forEachIndexed { i, id ->
                val item = resolve(id, q.titles.getOrElse(i) { "" })
                if (i == q.index) { index = out.size; if (item != null) position = q.positionMs }
                if (item != null) out += item
            }
            return if (out.isEmpty()) null else Triple(out, index.coerceIn(out.indices), position)
        }

        fun format(list: List<PastQueue>): String = JSONArray().apply {
            list.forEach { q ->
                put(
                    JSONObject().put("ids", JSONArray(q.ids)).put("titles", JSONArray(q.titles)).put("index", q.index)
                        .put("position", q.positionMs).put("title", q.title).putOpt("art", q.art).put("at", q.savedAt).put("byHand", q.byHand)
                        .put("details", QueueDetails.toJson(q.details)),
                )
            }
        }.toString()

        fun parse(json: String): List<PastQueue> {
            val a = JSONArray(json)
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                fun strings(key: String) = o.optJSONArray(key)?.let { s -> (0 until s.length()).map { s.optString(it) } }.orEmpty()
                val ids = strings("ids")
                if (ids.isEmpty()) null else PastQueue(
                    ids, strings("titles"), o.optInt("index"), o.optLong("position"), o.optString("title"),
                    o.optString("art").ifEmpty { null }, o.optLong("at"), o.optBoolean("byHand"),
                    QueueDetails.fromJson(o.optJSONObject("details")),
                )
            }
        }
    }
}
