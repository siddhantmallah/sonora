package com.sonora.player.data

import com.sonora.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** One song the DJ picked, by name: the app finds it itself. */
data class DjPick(val title: String, val artist: String)

/** A playlist the DJ made: a name, one line about it, and the songs in order. */
data class DjMix(val title: String, val line: String, val energy: Float, val songs: List<DjPick>, val searches: List<String>)

/** Why there's no playlist, in words for the listener. */
class DjException(message: String) : Exception(message)

/** The occasions offered on Home, and what's sent for each. */
data class Occasion(val label: String, val ask: String)

val OCCASIONS = listOf(
    Occasion("Right now", ""),
    Occasion("Shaadi", "shaadi: wedding celebration, baraat and dance floor"),
    Occasion("Haldi", "haldi ceremony: bright, playful wedding songs"),
    Occasion("Sangeet", "sangeet night: big Bollywood dance numbers"),
    Occasion("Mehendi", "mehendi: soft, folksy, happy"),
    Occasion("Road trip", "road trip with friends"),
    Occasion("Birthday party", "birthday party, everyone singing along"),
    Occasion("House party", "house party"),
    Occasion("Workout", "hard workout"),
    Occasion("Rainy day", "rainy day, chai by the window"),
    Occasion("Date night", "date night"),
    Occasion("Heartbreak", "heartbreak, getting over someone"),
    Occasion("Study", "studying, no distracting lyrics"),
    Occasion("Festival", "festival celebration with family"),
)

/**
 * Asks Radioly's DJ (a language model behind radioly.in/api/dj) for a playlist. What goes up: the occasion, the
 * hour, the weather, the languages you listen in, your most played and most skipped artists and your last 30
 * songs, by name. Nothing else, and nothing is kept there.
 */
class AskDj(http: OkHttpClient) {
    private val client = http.newBuilder().callTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    suspend fun mix(ask: String, profile: TasteProfile, langs: List<String>, weather: Weather?, count: Int = 25): DjMix = withContext(Dispatchers.IO) {
        val cal = Calendar.getInstance()
        val body = JSONObject()
            .put("ask", ask)
            .put("count", count)
            .put("recent", JSONArray().apply {
                profile.recent.distinctBy { it.mediaId }.take(30).forEach { put(JSONObject().put("t", it.title).put("a", it.artist)) }
            })
            .put("loved", JSONArray(profile.topArtists.take(20).map { it.name }))
            .put("skipped", JSONArray(profile.dislikedArtists.take(15)))
            .put("langs", JSONArray(langs.take(6)))
            .put("when", JSONObject().put("hour", cal.get(Calendar.HOUR_OF_DAY))
                .put("day", cal.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, java.util.Locale.ENGLISH))
                .apply { weather?.let { put("weather", describe(it)) } })
        val req = Request.Builder().url(ENDPOINT)
            .header("User-Agent", "Radioly/${BuildConfig.VERSION_NAME} (https://radioly.in)")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val res = runCatching { client.newCall(req).execute() }.getOrElse { throw DjException("Couldn't reach the DJ. Check your connection.") }
        res.use {
            val text = it.body.string()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (!it.isSuccessful || json == null) throw DjException(json?.optString("error")?.takeIf { e -> e.isNotBlank() } ?: "The DJ is having trouble right now")
            parse(json)
        }
    }

    companion object {
        const val ENDPOINT = "https://radioly.in/api/dj"

        internal fun parse(j: JSONObject): DjMix {
            val songs = j.optJSONArray("songs") ?: JSONArray()
            val picks = (0 until songs.length()).mapNotNull { i ->
                val s = songs.optJSONObject(i) ?: return@mapNotNull null
                val t = s.optString("t").trim(); val a = s.optString("a").trim()
                if (t.isEmpty()) null else DjPick(t, a)
            }
            if (picks.isEmpty()) throw DjException("No songs came back; try again")
            val searches = j.optJSONArray("searches")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } } ?: emptyList()
            return DjMix(j.optString("title").ifBlank { "Your mix" }, j.optString("line"), j.optDouble("energy", 0.5).toFloat(), picks, searches)
        }

        /** The sky in a word or two, from the weather code. */
        fun describe(w: Weather): String {
            val sky = when (w.code) {
                0 -> if (w.isDay) "clear and sunny" else "clear night"
                1, 2, 3 -> "cloudy"
                45, 48 -> "foggy"
                in 51..67, in 80..82 -> "raining"
                in 71..77, 85, 86 -> "snowing"
                in 95..99 -> "thunderstorm"
                else -> "mild"
            }
            return "$sky, ${w.tempC.toInt()}°C"
        }
    }
}
