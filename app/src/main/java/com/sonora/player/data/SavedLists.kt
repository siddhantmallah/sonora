package com.sonora.player.data

import android.content.Context
import androidx.core.util.AtomicFile
import com.sonora.player.youtube.YouTubeRepository
import com.sonora.player.youtube.YtSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * An online playlist kept in Radioly: a YouTube Music playlist or album you saved, or a mix the DJ made for you.
 * The songs are copied in, so it opens instantly and still plays if the original changes.
 */
data class SavedList(
    /** "yt:<browseId>" for a saved playlist or album, "dj:<time>" for a DJ mix. */
    val id: String,
    val title: String,
    val subtitle: String,
    val art: String?,
    val songs: List<YtSong>,
    val savedAt: Long,
) {
    val fromDj get() = id.startsWith("dj:")
}

/** The playlists you've saved from online, newest first, kept in one small file. */
class SavedLists(context: Context, private val yt: YouTubeRepository, private val scope: CoroutineScope) {
    private val file = AtomicFile(File(context.filesDir, "saved_lists.json"))
    private val _lists = MutableStateFlow<List<SavedList>>(emptyList())
    val lists: StateFlow<List<SavedList>> = _lists.asStateFlow()
    private var saveJob: Job? = null

    init {
        scope.launch(Dispatchers.IO) { _lists.value = runCatching { load() }.getOrDefault(emptyList()) }
    }

    fun get(id: String): SavedList? = _lists.value.firstOrNull { it.id == id }
    fun isSaved(id: String) = _lists.value.any { it.id == id }

    fun save(list: SavedList) {
        yt.remember(list.songs)
        _lists.update { all -> listOf(list) + all.filterNot { it.id == list.id } }
        persist()
    }

    fun remove(id: String) {
        _lists.update { all -> all.filterNot { it.id == id } }
        persist()
    }

    fun rename(id: String, title: String) {
        _lists.update { all -> all.map { if (it.id == id) it.copy(title = title) else it } }
        persist()
    }

    private fun persist() {
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) {
            delay(400)
            val arr = JSONArray()
            _lists.value.forEach { l ->
                arr.put(
                    JSONObject().put("id", l.id).put("t", l.title).put("s", l.subtitle).put("art", l.art).put("at", l.savedAt)
                        .put("songs", JSONArray().apply { l.songs.forEach { put(yt.toJson(it)) } }),
                )
            }
            runCatching {
                val out = file.startWrite()
                try { out.write(arr.toString().toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
            }
        }
    }

    private fun load(): List<SavedList> {
        if (!file.baseFile.exists()) return emptyList()
        val arr = JSONArray(String(file.readFully()))
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val s = o.optJSONArray("songs") ?: JSONArray()
            SavedList(
                id = o.optString("id").ifBlank { return@mapNotNull null },
                title = o.optString("t"),
                subtitle = o.optString("s"),
                art = o.optString("art").ifBlank { null }?.takeIf { it != "null" },
                songs = (0 until s.length()).mapNotNull { k -> s.optJSONObject(k)?.let(yt::fromJson) },
                savedAt = o.optLong("at"),
            )
        }
    }
}
