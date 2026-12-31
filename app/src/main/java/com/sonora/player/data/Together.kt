package com.sonora.player.data

import android.content.Context
import com.sonora.player.playback.PlayerConnection
import com.sonora.player.playback.PlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

sealed interface TogetherState {
    data object Off : TogetherState
    data object Joining : TogetherState
    data class Hosting(val code: String) : TogetherState
    /** [note]: why the host's song isn't playing here, if it isn't. */
    data class Guest(val code: String, val host: String, val song: SharedSong, val note: String? = null) : TogetherState
}

/**
 * Listening together: one phone hosts and the others play the same song at the same place in it. Only which song and
 * where in it goes through radioly.in; every phone plays its own copy.
 */
class Together(private val cloud: Cloud, private val conn: PlayerConnection, private val scope: CoroutineScope, private val find: suspend (SharedSong) -> Track?) {
    private val _state = MutableStateFlow<TogetherState>(TogetherState.Off)
    val state: StateFlow<TogetherState> = _state.asStateFlow()
    private var job: Job? = null

    private fun PlayerState.shared() = SharedSong.of(mediaId, title, artist, artUri, durationMs)

    /** Opens a room with what's playing now. */
    suspend fun host(name: String) {
        leave()
        val p = conn.state.value
        if (!p.hasMedia || p.title.isBlank()) throw CloudException("Play a song first")
        val (code, key) = cloud.openRoom(name, p.shared(), conn.positionMs, p.isPlaying)
        _state.value = TogetherState.Hosting(code)
        job = scope.launch(Dispatchers.Main) {
            conn.attach(this@Together)
            try {
                var sent = Sent(p.mediaId, p.isPlaying, conn.positionMs, now())
                while (true) {
                    delay(700)
                    val s = conn.state.value
                    if (!s.connected || !s.hasMedia || s.isBuffering) continue
                    val at = conn.positionMs
                    if (!sent.stale(s.mediaId, s.isPlaying, at, now())) continue
                    try {
                        cloud.setRoom(code, key, s.shared(), at, s.isPlaying)
                        sent = Sent(s.mediaId, s.isPlaying, at, now())
                    } catch (e: CloudException) {
                        if (e.gone) break
                        delay(3_000)
                    }
                }
                _state.value = TogetherState.Off
            } finally {
                conn.detach(this@Together)
                withContext(NonCancellable) { runCatching { cloud.closeRoom(code, key) } }
            }
        }
    }

    /** Plays along with the room [code]. */
    suspend fun join(code: String) {
        leave()
        _state.value = TogetherState.Joining
        val first = try { cloud.room(code) } catch (e: Exception) { _state.value = TogetherState.Off; throw e }
        _state.value = TogetherState.Guest(code, first.host, first.song)
        job = scope.launch(Dispatchers.Main) {
            conn.attach(this@Together)
            following = true
            try {
                var room = first
                var playing: String? = null // the host's song that's playing here
                var mine: String? = null // its id on this phone
                var wasPlaying: Boolean? = null
                var misses = 0
                while (true) {
                    val key = room.song.let { it.id.ifEmpty { it.title + "|" + it.artist } }
                    if (key != playing) {
                        val asked = now()
                        val track = find(room.song)
                        // Not found may only be a weak signal: look twice more.
                        misses = if (track == null) misses + 1 else 0
                        playing = if (misses in 1..2) null else key
                        mine = track?.key
                        wasPlaying = null
                        _state.value = TogetherState.Guest(code, room.host, room.song, if (track == null) "Couldn't find this song here" else null)
                        if (track == null) conn.pause() else conn.playItems(listOf(track.mediaItem()))
                        if (track != null) {
                            // Wait until it's loaded before moving to the host's place.
                            var tries = 0
                            while (tries++ < 60 && !conn.failed && (conn.state.value.mediaId != mine || conn.state.value.isBuffering || conn.state.value.durationMs <= 0)) delay(150)
                            conn.seekTo((room.here + if (room.playing) now() - asked else 0).coerceAtLeast(0))
                            if (!room.playing) conn.pause()
                            wasPlaying = room.playing
                        }
                    } else if (mine != null) {
                        val s = conn.state.value
                        // You put on something else: you've left.
                        if (s.connected && s.mediaId != null && s.mediaId != mine && !s.isBuffering) break
                        if (wasPlaying != room.playing) {
                            if (s.isPlaying != room.playing) conn.togglePlay()
                            if (!room.playing) conn.seekTo(room.here)
                            wasPlaying = room.playing
                        }
                        if (drifted(conn.positionMs, room, s.isPlaying)) conn.seekTo(room.here)
                    }
                    if (mine != null) _state.value = TogetherState.Guest(code, room.host, room.song, if (conn.failed) "This song won't play on your phone" else null)
                    delay(4_000)
                    val before = room.song
                    try { room = cloud.room(code) } catch (e: CloudException) { if (e.gone) break else continue }
                    if (room.song != before) misses = 0
                }
                _state.value = TogetherState.Off
            } finally { following = false; conn.detach(this@Together) }
        }
    }

    fun leave() {
        job?.cancel()
        job = null
        _state.value = TogetherState.Off
    }

    private fun now() = android.os.SystemClock.elapsedRealtime()

    /** What guests were last told, at [time]. */
    internal class Sent(val id: String?, val playing: Boolean, val at: Long, val time: Long) {
        /** Whether they need telling again: another song, a pause, a jump, or half a minute gone. */
        fun stale(id: String?, playing: Boolean, at: Long, now: Long): Boolean {
            val expected = if (this.playing) this.at + (now - time) else this.at
            return id != this.id || playing != this.playing || abs(at - expected) > 1_500 || now - time > 30_000
        }
    }

    companion object {
        /** Playing along with a host: this phone then neither adds songs of its own nor skips one that fails. */
        @Volatile var following = false
            private set

        internal fun drifted(here: Long, room: RoomNow, playing: Boolean) = playing && room.playing && abs(here - room.here) > 1_800

        /** A code from what was typed or a link that was pasted. */
        fun code(text: String, length: Int): String? = Regex("[A-Z2-9]{$length}(?![A-Z0-9])").findAll(text.trim().uppercase().replace(" ", "")).lastOrNull()?.value
    }
}

/** The shared playlists this phone knows (made here, or joined), kept so they open at once and without a connection. */
class SharedLists(context: Context, private val cloud: Cloud) {
    private val prefs = context.getSharedPreferences("shared_lists", Context.MODE_PRIVATE)
    private val _lists = MutableStateFlow(load())
    val lists: StateFlow<List<SharedList>> = _lists.asStateFlow()

    /** The name others see beside what you add. */
    var me: String
        get() = prefs.getString("me", "").orEmpty()
        set(v) = prefs.edit().putString("me", v.trim().take(30)).apply()

    private fun load(): List<SharedList> = runCatching {
        val a = org.json.JSONArray(prefs.getString("lists", "[]"))
        (0 until a.length()).map { Cloud.parseList(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun keep(l: SharedList): SharedList {
        _lists.value = if (_lists.value.any { it.code == l.code }) _lists.value.map { if (it.code == l.code) l else it } else listOf(l) + _lists.value
        save()
        return l
    }

    private fun save() {
        val a = org.json.JSONArray()
        _lists.value.forEach { l ->
            a.put(org.json.JSONObject().put("code", l.code).put("name", l.name)
                .put("songs", org.json.JSONArray().apply { l.songs.forEach { put(it.json().put("k", it.key).put("by", it.by)) } }))
        }
        prefs.edit().putString("lists", a.toString()).apply()
    }

    suspend fun make(name: String, songs: List<SharedSong>): SharedList = open(cloud.makeList(name, me, songs))
    suspend fun open(code: String): SharedList = keep(cloud.list(code))
    suspend fun add(code: String, songs: List<SharedSong>) = keep(cloud.addToList(code, me, songs))
    suspend fun remove(code: String, key: String) = keep(cloud.removeFromList(code, key))
    suspend fun rename(code: String, name: String) = keep(cloud.renameList(code, name))

    /** Takes it off this phone; the others keep it. */
    fun forget(code: String) { _lists.value = _lists.value.filter { it.code != code }; save() }

    // The public profile: its name and the key that can change it.
    val handle: String? get() = prefs.getString("handle", null)
    val profileName: String get() = prefs.getString("profile_name", null) ?: me

    suspend fun publish(handle: String, name: String, songs: List<SharedSong>, artists: List<Pair<String, String>>) {
        val old = this.handle
        val oldKey = prefs.getString("key", null)
        val key = cloud.publish(handle, oldKey.takeIf { old == handle }, name, songs, artists)
        prefs.edit().putString("handle", handle).putString("key", key).putString("profile_name", name).apply()
        // A new name replaces the page under the old one.
        if (old != null && oldKey != null && old != handle) runCatching { cloud.unpublish(old, oldKey) }
    }

    suspend fun unpublish() {
        val h = handle ?: return
        cloud.unpublish(h, prefs.getString("key", null).orEmpty())
        prefs.edit().remove("handle").remove("key").apply()
    }
}

/** Turns a song shared by name into one this phone can play: your own file, that very online song, or a search for it. */
class TrackFinder(private val yt: com.sonora.player.youtube.YouTubeRepository, private val songs: () -> List<Song>) {
    suspend fun find(s: SharedSong): Track? {
        val t = ImportedTrack(s.title, s.artist, s.durationMs)
        withContext(Dispatchers.Default) { PlaylistImport.matchLocal(listOf(t), songs()).first().second }?.let { return Track.Local(it) }
        if (!com.sonora.player.BuildConfig.YOUTUBE) return null
        val id = s.id.removePrefix("yt:")
        val song = if (id.isNotEmpty()) com.sonora.player.youtube.YtSong(
            id, s.title, listOf(com.sonora.player.youtube.YtRef(s.artist, null)), null, (s.durationMs / 1000).toInt(), s.art.ifEmpty { null },
        ) else try {
            PlaylistImport.match(t, yt.search("${s.title} ${s.artist}".trim(), com.sonora.player.youtube.YtSearchFilter.SONGS).allSongs)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        // One already known here has its album and artist's pages too.
        return song?.let { yt.song(it.videoId) ?: it.also { new -> yt.remember(listOf(new)) } }?.let { Track.Online(it) }
    }
}
