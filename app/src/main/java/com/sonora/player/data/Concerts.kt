package com.sonora.player.data

import android.content.Context
import com.sonora.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.time.LocalDateTime
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class Concert(
    val id: String, val artist: String, val at: LocalDateTime, val venue: String, val city: String, val km: Int, val url: String?, val art: String?,
)

/**
 * Concerts near you by the artists you've hearted, from Bandsintown. It needs a key of its own (secrets.properties);
 * without one nothing is asked and Home has no such shelf. Only artists' names are sent: which concerts are near is
 * worked out on the phone.
 */
class Concerts(private val http: OkHttpClient) {
    private var cached: Pair<String, List<Concert>>? = null
    private var at = 0L

    suspend fun near(artists: List<Pair<String, String?>>, lat: Double, lon: Double): List<Concert> {
        if (!available) return emptyList()
        val key = "%.1f,%.1f|".format(java.util.Locale.US, lat, lon) + artists.joinToString("|") { it.first }
        cached?.let { (k, l) -> if (k == key && System.currentTimeMillis() - at < 12 * 3_600_000L) return l }
        val gate = Semaphore(4)
        val list = coroutineScope {
            artists.take(40).map { (name, art) -> async { gate.withPermit { runCatching { parse(get(name), name, art, lat, lon) }.getOrDefault(emptyList()) } } }.flatMap { it.await() }
        }.distinctBy { it.id }.sortedBy { it.at }
        cached = key to list; at = System.currentTimeMillis()
        return list
    }

    private suspend fun get(artist: String): String = withContext(Dispatchers.IO) {
        val url = "https://rest.bandsintown.com/artists/".toHttpUrl().newBuilder().addPathSegment(artist).addPathSegment("events")
            .addQueryParameter("app_id", BuildConfig.CONCERTS_KEY).addQueryParameter("date", "upcoming").build()
        http.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body.string() else "[]" }
    }

    companion object {
        const val NEAR_KM = 150
        val available get() = BuildConfig.CONCERTS_KEY.isNotEmpty()

        fun parse(body: String, artist: String, art: String?, lat: Double, lon: Double): List<Concert> {
            val a = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val v = o.optJSONObject("venue") ?: return@mapNotNull null
                val la = v.optString("latitude").toDoubleOrNull() ?: return@mapNotNull null
                val lo = v.optString("longitude").toDoubleOrNull() ?: return@mapNotNull null
                val km = distance(lat, lon, la, lo)
                if (km > NEAR_KM) return@mapNotNull null
                val date = runCatching { LocalDateTime.parse(o.optString("datetime").take(19)) }.getOrNull() ?: return@mapNotNull null
                Concert(o.optString("id"), artist, date, v.optString("name"), v.optString("city"), km.toInt(), o.optString("url").takeIf { it.startsWith("https://") }, art)
            }
        }

        fun distance(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
            fun r(d: Double) = Math.toRadians(d)
            val h = sin(r(la2 - la1) / 2).pow(2) + cos(r(la1)) * cos(r(la2)) * sin(r(lo2 - lo1) / 2).pow(2)
            return 2 * 6371.0 * asin(sqrt(h))
        }
    }
}
