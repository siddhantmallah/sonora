package com.sonora.player.data

import com.sonora.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What went wrong, in words for the listener. [gone]: it isn't there any more (a closed room, a deleted list). */
class CloudException(message: String, val gone: Boolean = false) : IOException(message)

/** A song as it's shared: by name, so any phone can find it, with an online id when it has one. */
data class SharedSong(
    val title: String, val artist: String, val id: String = "", val art: String = "", val durationMs: Long = 0,
    /** In a shared playlist: its key there, and who added it. */
    val key: String = "", val by: String = "",
) {
    fun json(): JSONObject = JSONObject().put("t", title).put("a", artist).put("id", id).put("art", art).put("dur", durationMs)

    companion object {
        fun from(o: JSONObject): SharedSong? = o.optString("t").takeIf { it.isNotBlank() }?.let {
            SharedSong(it, o.optString("a"), o.optString("id"), o.optString("art"), o.optLong("dur"), o.optString("k"), o.optString("by"))
        }

        fun of(mediaId: String?, title: String, artist: String, art: android.net.Uri?, durationMs: Long) = SharedSong(
            title, artist.takeUnless { it.equals("Unknown artist", true) || it == "<unknown>" }.orEmpty(), mediaId?.takeIf { it.startsWith("yt:") }.orEmpty(), art?.toString()?.takeIf { it.startsWith("https://") }.orEmpty(), durationMs,
        )

        fun of(t: Track) = of(t.key, t.title, t.artist, t.art, t.durationMs)
    }
}

/** What a room's host is playing, [ageMs] ago. */
data class RoomNow(val host: String, val song: SharedSong, val positionMs: Long, val playing: Boolean, val ageMs: Long) {
    /** Where the host is by now. */
    val here: Long get() = if (playing) positionMs + ageMs else positionMs
}

data class SharedList(val code: String, val name: String, val songs: List<SharedSong>)

data class IdentifiedSong(val title: String, val artist: String, val album: String)

/** Radioly's own small services at radioly.in: naming a song, listening together, shared playlists and profiles. */
class Cloud(http: OkHttpClient) {
    private val client = http.newBuilder().callTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val json = "application/json".toMediaType()

    suspend fun identify(clip: File): IdentifiedSong? =
        call("identify", clip.asRequestBody("audio/mp4".toMediaType())).optJSONObject("song")?.let { IdentifiedSong(it.optString("title"), it.optString("artist"), it.optString("album")) }

    /** Opens a room; returns its code and the key only the host has. */
    suspend fun openRoom(host: String, song: SharedSong, positionMs: Long, playing: Boolean): Pair<String, String> =
        post("room", JSONObject().put("op", "open").put("host", host).put("now", now(song, positionMs, playing))).let { it.getString("code") to it.getString("key") }

    suspend fun setRoom(code: String, key: String, song: SharedSong, positionMs: Long, playing: Boolean) {
        post("room", JSONObject().put("op", "set").put("code", code).put("key", key).put("now", now(song, positionMs, playing)))
    }

    suspend fun closeRoom(code: String, key: String) { post("room", JSONObject().put("op", "close").put("code", code).put("key", key)) }

    suspend fun room(code: String): RoomNow {
        val sent = android.os.SystemClock.elapsedRealtime()
        val o = call("room?code=$code", null)
        val n = o.getJSONObject("now")
        // The answer took about half the trip to get here.
        val trip = (android.os.SystemClock.elapsedRealtime() - sent) / 2
        return RoomNow(o.optString("host"), SharedSong.from(n) ?: throw CloudException("That room has closed", true), n.optLong("pos"), n.optBoolean("playing"), o.optLong("age") + trip)
    }

    private fun now(s: SharedSong, positionMs: Long, playing: Boolean) = s.json().put("pos", positionMs).put("playing", playing)

    suspend fun makeList(name: String, by: String, songs: List<SharedSong>): String {
        val code = post("list", JSONObject().put("op", "make").put("name", name).put("by", by).put("songs", songs(songs.take(100)))).getString("code")
        // A long one goes up in parts, so no request is too big.
        songs.drop(100).chunked(100).forEach { addToList(code, by, it) }
        return code
    }

    suspend fun list(code: String): SharedList = parseList(call("list?code=$code", null))
    suspend fun addToList(code: String, by: String, songs: List<SharedSong>): SharedList = parseList(post("list", JSONObject().put("op", "add").put("code", code).put("by", by).put("songs", songs(songs))))
    suspend fun removeFromList(code: String, key: String): SharedList = parseList(post("list", JSONObject().put("op", "remove").put("code", code).put("k", key)))
    suspend fun renameList(code: String, name: String): SharedList = parseList(post("list", JSONObject().put("op", "rename").put("code", code).put("name", name)))

    /** Puts up or changes a profile; returns the key that can change it later. */
    suspend fun publish(handle: String, key: String?, name: String, songs: List<SharedSong>, artists: List<Pair<String, String>>): String =
        post("profile", JSONObject().put("op", "publish").put("handle", handle).put("key", key).put("name", name).put("songs", songs(songs))
            .put("artists", JSONArray().apply { artists.forEach { put(JSONObject().put("n", it.first).put("art", it.second)) } })).getString("key")

    suspend fun unpublish(handle: String, key: String) { post("profile", JSONObject().put("op", "remove").put("handle", handle).put("key", key)) }

    private fun songs(l: List<SharedSong>) = JSONArray().apply { l.forEach { put(it.json()) } }
    private suspend fun post(path: String, body: JSONObject) = call(path, body.toString().toRequestBody(json))

    private suspend fun call(path: String, body: RequestBody?): JSONObject = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("${BuildConfig.API_BASE}/$path".toHttpUrl()).header("User-Agent", "Radioly/${BuildConfig.VERSION_NAME} (https://radioly.in)")
            .apply { if (body != null) post(body) }.build()
        val res = try { client.newCall(req).execute() } catch (_: IOException) { throw CloudException("Couldn't connect. Check your connection.") }
        res.use {
            val o = runCatching { JSONObject(it.body.string()) }.getOrNull()
            if (!it.isSuccessful || o == null) throw CloudException(o?.optString("error")?.takeIf(String::isNotBlank) ?: "This isn't available right now", it.code == 404)
            o
        }
    }

    companion object {
        /** The services this build uses (secrets.properties: radioly.services). One that's left out isn't shown anywhere. */
        private val on = BuildConfig.SERVICES.split(',').map { it.trim() }.toSet()
        val identify = "identify" in on
        val together = "social" in on
        val translate = "translate" in on

        const val SITE = "https://radioly.in"

        internal fun parseList(o: JSONObject): SharedList {
            val a = o.optJSONArray("songs") ?: JSONArray()
            return SharedList(o.optString("code"), o.optString("name"), (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(SharedSong::from) })
        }
    }
}
