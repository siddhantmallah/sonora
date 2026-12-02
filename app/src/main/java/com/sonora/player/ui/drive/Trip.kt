package com.sonora.player.ui.drive

import android.location.Location
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

@Immutable
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

/** A journey Radioly is drawing on its map: the whole route, how far along you are and what's left. */
@Immutable
data class TripState(
    val dest: Place,
    val bike: Boolean,
    /** Route points as (lat, lon). */
    val lats: DoubleArray,
    val lons: DoubleArray,
    /** Distance from the start to each point, meters. */
    val cum: DoubleArray,
    val totalM: Double,
    val totalS: Double,
    val hasToll: Boolean,
    val hasHighway: Boolean,
    /** Index of the route point just behind you, and how far along the route you are. */
    val idx: Int = 0,
    val alongM: Double = 0.0,
    val offRoute: Boolean = false,
    /** Toll plazas on the route, as distance from the start (meters). */
    val tolls: List<Double> = emptyList(),
    val rerouting: Boolean = false,
) {
    val remainingM: Double get() = (totalM - alongM).coerceAtLeast(0.0)
    val remainingS: Double get() = if (totalM > 0) totalS * remainingM / totalM else 0.0
}

/**
 * "Where to?": find a place (Photon geocoder), get a car or motorbike route (Valhalla on openstreetmap.de), and follow
 * your progress along it, rerouting when you leave it. All free OpenStreetMap services, no account.
 */
object Trip {
    private val _state = MutableStateFlow<TripState?>(null)
    val state: StateFlow<TripState?> = _state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var offCount = 0
    private var lastRoute = 0L

    /** What a place search found, and whether every search service failed (no internet, or they're down). */
    data class Found(val places: List<Place>, val failed: Boolean)

    /**
     * Finds places and addresses, nearest first among equally good matches. Asks two services at once and merges them:
     * Photon (OpenStreetMap: buildings, societies, roads) and TomTom (shops, offices, house addresses); Nominatim is
     * the fallback when both find nothing.
     */
    /**
     * [submitted]: you pressed Search (not just typing), so the slower fallback (Nominatim, which doesn't allow
     * search-as-you-type) may be asked too.
     */
    suspend fun search(query: String, near: Pair<Double, Double>?, tomtomKey: String?, submitted: Boolean = false): Found = coroutineScope {
        var q = query.trim()
        if (q.isEmpty()) return@coroutineScope Found(emptyList(), false)
        // A Google Maps link or plain coordinates pasted in: go straight there. A link without coordinates in it
        // (some shared links only carry the place's name) is searched by that name instead.
        if (looksLikeLink(q) || coords(q) != null) {
            val r = withContext(Dispatchers.IO) { runCatching { fromLink(q) }.onFailure { android.util.Log.w("SonoraTrip", "link failed", it) } }
            val hit = r.getOrNull()
            if (hit?.first != null) return@coroutineScope Found(listOf(hit.first!!), false)
            q = hit?.second ?: return@coroutineScope Found(emptyList(), r.isFailure)
        }
        suspend fun ask(a: String): Pair<List<Place>, Boolean> {
            val p = async(Dispatchers.IO) { runCatching { photon(a, near) } }
            val t = async(Dispatchers.IO) { if (tomtomKey.isNullOrBlank()) null else runCatching { tomtom(a, near, tomtomKey) } }
            val pr = p.await(); val tr = t.await()
            pr.exceptionOrNull()?.let { android.util.Log.w("SonoraTrip", "photon failed", it) }
            tr?.exceptionOrNull()?.let { android.util.Log.w("SonoraTrip", "tomtom failed", it) }
            return (pr.getOrNull().orEmpty() + tr?.getOrNull().orEmpty()) to (pr.isFailure && (tr == null || tr.isFailure))
        }
        var (all, failed) = ask(q)
        // Nothing named like that: also try "status2" split into "status 2", and just the name before the first
        // comma ("Status 2, Kalina, Santacruz East" -> "Status 2"), since the services store areas differently.
        val head = q.substringBefore(',').trim()
        val goodEnough = all.any { norm(it.name) == norm(head) || norm(it.name).startsWith(norm(head)) }
        if (!goodEnough) {
            val split = q.replace(letterDigit, "$1 $2").replace(digitLetter, "$1 $2")
            listOf(split, head).filter { it.length >= 2 && it != q }.distinct().map { async { ask(it) } }.awaitAll().forEach { (more, f) ->
                all = all + more; failed = failed && f
            }
        }
        if (all.isEmpty() && submitted) {
            val c = withContext(Dispatchers.IO) { runCatching { nominatim(q, near) } }
            all = c.getOrNull().orEmpty()
            failed = failed && c.isFailure
        }
        Found(rank(q, all, near), failed && all.isEmpty())
    }

    private val letterDigit = Regex("(\\p{L})(\\d)")
    private val digitLetter = Regex("(\\d)(\\p{L})")

    private val bareLink = Regex("""(?:maps\.app\.goo\.gl|goo\.gl|(?:www\.)?google\.[a-z.]+/maps)\S*""", RegexOption.IGNORE_CASE)

    private fun looksLikeLink(q: String) = q.contains("http", ignoreCase = true) || bareLink.containsMatchIn(q)

    /** "19.0773, 72.8536" typed or pasted. */
    private fun coords(q: String): Pair<Double, Double>? {
        val m = Regex("""^\s*(-?\d{1,2}\.\d+)\s*[, ]\s*(-?\d{1,3}\.\d+)\s*$""").find(q) ?: return null
        val la = m.groupValues[1].toDouble(); val lo = m.groupValues[2].toDouble()
        return if (la in -90.0..90.0 && lo in -180.0..180.0) la to lo else null
    }

    /**
     * A shared Google Maps link (maps.app.goo.gl/…, google.com/maps/place/…) or coordinates: where it points, named
     * as in the link, with the street address looked up from OpenStreetMap.
     */
    private fun fromLink(q: String): Pair<Place?, String?>? {
        coords(q)?.let { (la, lo) -> return Place("%.5f, %.5f".format(Locale.US, la, lo), reverse(la, lo), la, lo) to null }
        val url = Regex("""https?://\S+""").find(q)?.value ?: bareLink.find(q)?.value?.let { "https://$it" } ?: return null
        // Short links redirect to the full one; OkHttp follows the redirects.
        val finalUrl = DriveSession.resolve(url)
        val decoded = java.net.URLDecoder.decode(finalUrl, "UTF-8")
        val lat: Double; val lon: Double
        val pin = Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)""").find(decoded)
        val q2 = Regex("""[?&](?:q|query|destination|ll)=(-?\d+\.\d+),\s*(-?\d+\.\d+)""").find(decoded)
        val at = Regex("""@(-?\d+\.\d+),(-?\d+\.\d+)""").find(decoded)
        val name = Regex("""/place/([^/@]+)""").find(decoded)?.groupValues?.get(1)?.replace('+', ' ')?.trim()
            ?.substringBefore(",")?.ifBlank { null }
            ?: Regex("""[?&]q=([^&]+)""").find(decoded)?.groupValues?.get(1)?.replace('+', ' ')?.trim()?.ifBlank { null }
        // No coordinates in the link: search for the place by its name.
        val m = pin ?: q2 ?: at ?: return null to name
        lat = m.groupValues[1].toDouble(); lon = m.groupValues[2].toDouble()
        val address = reverse(lat, lon)
        val title = name ?: address.substringBefore(",").ifBlank { "Pinned place" }
        // The address under the name, without repeating the name.
        return Place(title, address.removePrefix(title).trimStart(',', ' '), lat, lon) to null
    }

    /** The street address at a point (Photon reverse geocoding). */
    private fun reverse(lat: Double, lon: Double): String = runCatching {
        val f = JSONObject(DriveSession.get("https://photon.komoot.io/reverse?lat=$lat&lon=$lon&lang=en")).getJSONArray("features")
        if (f.length() == 0) return@runCatching ""
        val p = f.getJSONObject(0).getJSONObject("properties")
        val street = listOf(p.optString("housenumber"), p.optString("street")).filter { it.isNotBlank() }.joinToString(" ")
        val city = listOf(p.optString("city").ifBlank { p.optString("county") }, p.optString("postcode")).filter { it.isNotBlank() }.joinToString(" ")
        listOf(p.optString("name"), street, p.optString("locality"), city, p.optString("state")).filter { it.isNotBlank() }.distinct().joinToString(", ")
    }.getOrDefault("")

    /** Best text match first; nearer first among equals; drops duplicates and far-away matches when there are close ones. */
    private fun rank(q: String, places: List<Place>, near: Pair<Double, Double>?): List<Place> {
        val d = places.associateWith { p -> near?.let { dist(it.first, it.second, p.lat, p.lon) } ?: 0.0 }
        val close = if (near == null) places else places.filter { d.getValue(it) < 800_000 }.ifEmpty { places }
        val sorted = close.sortedWith(
            compareByDescending<Place> { score(q, it) - (if (d.getValue(it) > 60_000) 2 else 0) }.thenBy { d.getValue(it) },
        )
        val out = mutableListOf<Place>()
        for (p in sorted) {
            val dup = out.indexOfFirst { o ->
                val gap = dist(o.lat, o.lon, p.lat, p.lon)
                (norm(o.name) == norm(p.name) && gap < 250) || gap < 15
            }
            if (dup < 0) out += p
            // The same place from both services: keep the fuller address.
            else if (norm(out[dup].name) == norm(p.name) && p.detail.length > out[dup].detail.length) out[dup] = out[dup].copy(detail = p.detail)
        }
        return out.take(12)
    }

    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    /** Lower case, words only, and letters split from numbers ("Status2" -> "status 2"). */
    private fun norm(s: String) = s.lowercase(Locale.ROOT).replace(letterDigit, "$1 $2").replace(digitLetter, "$1 $2")
        .replace(nonWord, " ").trim()

    /**
     * How well a place matches what you typed: your words found in its name count double, in its address once; a name
     * that is exactly (or entirely inside) what you typed scores highest, so "Status 2, Kalina" puts the building
     * "Status 2" above "2, Kalina Kurla Road".
     */
    private fun score(q: String, p: Place): Int {
        val head = norm(q.substringBefore(','))
        val words = norm(q).split(' ').filter { it.isNotEmpty() }
        val name = norm(p.name)
        val nameWords = name.split(' ').filter { it.isNotEmpty() }
        val detailWords = norm(p.detail).split(' ').filter { it.isNotEmpty() }
        fun hit(w: String, set: List<String>) = set.any { it == w || (w.length >= 3 && it.startsWith(w)) }
        var s = 0
        for (w in words) s += when { hit(w, nameWords) -> 2; hit(w, detailWords) -> 1; else -> 0 }
        if (name == head) s += 4 else if (name.startsWith(head)) s += 2
        if (nameWords.isNotEmpty() && nameWords.all { it in words }) s += 2
        return s
    }

    private fun bias(near: Pair<Double, Double>?) =
        near?.let { "&lat=${"%.4f".format(Locale.US, it.first)}&lon=${"%.4f".format(Locale.US, it.second)}" }.orEmpty()

    private fun photon(q: String, near: Pair<Double, Double>?): List<Place> {
        val url = "https://photon.komoot.io/api/?q=${URLEncoder.encode(q, "UTF-8")}&limit=15&lang=en" +
            (if (near != null) bias(near) + "&location_bias_scale=0.5&zoom=12" else "")
        val fs = JSONObject(DriveSession.get(url)).getJSONArray("features")
        return (0 until fs.length()).mapNotNull { k ->
            val f = fs.getJSONObject(k)
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val p = f.getJSONObject("properties")
            val street = listOf(p.optString("housenumber"), p.optString("street")).filter { it.isNotBlank() }.joinToString(" ")
            val name = p.optString("name").ifBlank { street }
            if (name.isBlank() || name.length > 80) return@mapNotNull null
            // Municipal wards ("H/E Ward") mean nothing to a driver.
            val area = p.optString("district").takeUnless { it.contains("Ward", ignoreCase = true) }.orEmpty()
            val city = listOf(p.optString("city").ifBlank { p.optString("county") }, p.optString("postcode")).filter { it.isNotBlank() }.joinToString(" ")
            val detail = listOf(street, p.optString("locality"), area, city, p.optString("state"))
                .filter { it.isNotBlank() && !it.equals(name, ignoreCase = true) }.distinct().joinToString(", ")
            Place(name, detail, c.getDouble(1), c.getDouble(0))
        }
    }

    private fun tomtom(q: String, near: Pair<Double, Double>?, key: String): List<Place> {
        val url = "https://api.tomtom.com/search/2/search/${URLEncoder.encode(q, "UTF-8").replace("+", "%20")}.json" +
            "?key=$key&limit=12&typeahead=true&language=en-GB" + bias(near)
        val rs = JSONObject(DriveSession.get(url)).getJSONArray("results")
        return (0 until rs.length()).mapNotNull { k ->
            val r = rs.getJSONObject(k)
            val a = r.getJSONObject("address")
            val pos = r.getJSONObject("position")
            val full = a.optString("freeformAddress")
            val poi = r.optJSONObject("poi")?.optString("name").orEmpty()
            val name = poi.ifBlank {
                when (r.optString("type")) {
                    "Point Address", "Address Range" ->
                        listOf(a.optString("streetNumber"), a.optString("streetName")).filter { it.isNotBlank() }.joinToString(" ")
                    "Street", "Cross Street" -> a.optString("streetName")
                    else -> ""
                }
            }.ifBlank { full.substringBefore(",") }
            if (name.isBlank()) return@mapNotNull null
            val state = a.optString("countrySubdivision")
            val rest = full.removePrefix(name).trimStart(',', ' ')
            val detail = if (state.isBlank() || rest.contains(state)) rest else listOf(rest, state).filter { it.isNotBlank() }.joinToString(", ")
            Place(name, detail, pos.getDouble("lat"), pos.getDouble("lon"))
        }
    }

    private fun nominatim(q: String, near: Pair<Double, Double>?): List<Place> {
        val box = near?.let { (la, lo) -> "&viewbox=${lo - 1},${la + 1},${lo + 1},${la - 1}" }.orEmpty()
        val arr = JSONArray(DriveSession.get("https://nominatim.openstreetmap.org/search?q=${URLEncoder.encode(q, "UTF-8")}&format=jsonv2&limit=10$box"))
        return (0 until arr.length()).mapNotNull { k ->
            val o = arr.getJSONObject(k)
            val full = o.optString("display_name")
            val name = o.optString("name").ifBlank { full.substringBefore(",") }
            if (name.isBlank()) return@mapNotNull null
            // Drop the country at the end; the rest is the address.
            val detail = full.removePrefix(name).trimStart(',', ' ').substringBeforeLast(",").trim()
            Place(name, detail, o.getString("lat").toDouble(), o.getString("lon").toDouble())
        }
    }

    /** Plans the route from where you are; returns an error message or null. */
    suspend fun go(dest: Place, bike: Boolean, fromLat: Double, fromLon: Double): String? {
        // A new trip: any reroute still on its way for the old one is dropped when it lands.
        val mine = ++generation
        val t = route(dest, bike, fromLat, fromLon) ?: run {
            // The trip you're still on keeps going, but a reroute of it that was on its way has just been dropped:
            // clear its "rerouting" so it can reroute again (it would otherwise stay stuck on for good).
            if (mine == generation) _state.value = _state.value?.copy(rerouting = false)
            return "Couldn't find a route there"
        }
        if (mine != generation) return null
        _state.value = t
        lastRoute = System.currentTimeMillis()
        offCount = 0
        scope.launch { findTolls() }
        return null
    }

    fun end() { generation++; _state.value = null }

    /** Bumped whenever a trip starts or ends, so slow background work for an earlier trip can tell it's stale. */
    private var generation = 0

    // Recent and saved places live on the phone only.
    private fun load(context: android.content.Context, key: String): List<Place> = runCatching {
        val arr = JSONArray(context.getSharedPreferences("drive", 0).getString(key, "[]"))
        (0 until arr.length()).map { k ->
            val o = arr.getJSONObject(k)
            Place(o.getString("name"), o.optString("detail"), o.getDouble("lat"), o.getDouble("lon"))
        }
    }.getOrDefault(emptyList())

    private fun store(context: android.content.Context, key: String, list: List<Place>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("name", it.name).put("detail", it.detail).put("lat", it.lat).put("lon", it.lon)) }
        context.getSharedPreferences("drive", 0).edit().putString(key, arr.toString()).apply()
    }

    fun same(a: Place, b: Place) = a.name == b.name && dist(a.lat, a.lon, b.lat, b.lon) < 50

    /** Places you've driven to, most recent first. */
    fun recents(context: android.content.Context): List<Place> = load(context, "recent_places")

    fun remember(context: android.content.Context, p: Place) =
        store(context, "recent_places", (listOf(p) + recents(context).filterNot { same(it, p) }).take(10))

    fun forget(context: android.content.Context, p: Place) =
        store(context, "recent_places", recents(context).filterNot { same(it, p) })

    /** Places you've starred for later. */
    fun saved(context: android.content.Context): List<Place> = load(context, "saved_places")

    /** Stars or un-stars a place; returns whether it's saved now. */
    fun toggleSaved(context: android.content.Context, p: Place): Boolean {
        val list = saved(context)
        return if (list.any { same(it, p) }) { store(context, "saved_places", list.filterNot { same(it, p) }); false }
        else { store(context, "saved_places", list + p); true }
    }

    private suspend fun route(dest: Place, bike: Boolean, fromLat: Double, fromLon: Double): TripState? = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("locations", JSONArray()
                    .put(JSONObject().put("lat", fromLat).put("lon", fromLon))
                    .put(JSONObject().put("lat", dest.lat).put("lon", dest.lon)))
                .put("costing", if (bike) "motorcycle" else "auto")
                .put("directions_type", "none")
                .put("units", "kilometers")
            val trip = JSONObject(DriveSession.postJson("https://valhalla1.openstreetmap.de/route", body.toString())).getJSONObject("trip")
            val leg = trip.getJSONArray("legs").getJSONObject(0)
            val (la, lo) = decode6(leg.getString("shape"))
            val cum = DoubleArray(la.size)
            for (i in 1 until la.size) cum[i] = cum[i - 1] + dist(la[i - 1], lo[i - 1], la[i], lo[i])
            val sum = trip.getJSONObject("summary")
            TripState(
                dest = dest, bike = bike, lats = la, lons = lo, cum = cum,
                totalM = cum.lastOrNull() ?: 0.0, totalS = sum.optDouble("time", 0.0),
                hasToll = sum.optBoolean("has_toll", false), hasHighway = sum.optBoolean("has_highway", false),
            )
        }.onFailure { android.util.Log.w("SonoraTrip", "route failed", it) }.getOrNull()
    }

    /** Follows you along the route; reroutes after you've been off it for a few seconds. */
    fun onLocation(loc: Location) {
        val t = _state.value ?: return
        val from = max(0, t.idx - 5)
        val to = min(t.lats.size - 2, t.idx + 400)
        var best = Double.MAX_VALUE
        var bestI = t.idx
        var bestAlong = t.alongM
        for (i in from..to) {
            val (d, frac) = toSegment(loc.latitude, loc.longitude, t.lats[i], t.lons[i], t.lats[i + 1], t.lons[i + 1])
            if (d < best) { best = d; bestI = i; bestAlong = t.cum[i] + frac * (t.cum[i + 1] - t.cum[i]) }
        }
        val off = best > 60
        offCount = if (off) offCount + 1 else 0
        _state.value = t.copy(idx = bestI, alongM = max(bestAlong, if (off) t.alongM else 0.0), offRoute = off)
        if (offCount >= 4 && System.currentTimeMillis() - lastRoute > 45_000 && !t.rerouting) {
            lastRoute = System.currentTimeMillis()
            _state.value = _state.value?.copy(rerouting = true)
            val gen = generation
            scope.launch {
                val again = route(t.dest, t.bike, loc.latitude, loc.longitude)
                // Ended, or a new destination picked, while this was on its way: leave that alone.
                if (gen != generation) return@launch
                _state.value = again ?: _state.value?.copy(rerouting = false)
                offCount = 0
                if (again != null) findTolls()
            }
        }
    }

    /** The next toll plaza on the route, if any. */
    fun nextToll(loc: Location): String? {
        val t = _state.value ?: return null
        val next = t.tolls.firstOrNull { it > t.alongM + 30 } ?: return if (t.hasToll && t.tolls.isEmpty()) "Toll road on this route" else null
        return "Toll plaza in ${DriveSession.km((next - t.alongM).toFloat())}"
    }

    /** Points on the route [kms] ahead of you, as (lat, lon, km). */
    fun pointsAhead(loc: Location, kms: List<Float>): List<Triple<Double, Double, Float>>? {
        val t = _state.value ?: return null
        return kms.mapNotNull { km ->
            val target = t.alongM + km * 1000
            if (target > t.totalM) return@mapNotNull null
            var i = t.idx
            while (i < t.cum.size - 1 && t.cum[i + 1] < target) i++
            Triple(t.lats[i], t.lons[i], km)
        }.ifEmpty { listOf(Triple(t.dest.lat, t.dest.lon, (t.remainingM / 1000).toFloat())) }
    }

    /** Toll booths along the next stretch of the route (OpenStreetMap, via Overpass). */
    private suspend fun findTolls() = withContext(Dispatchers.IO) {
        val t = _state.value ?: return@withContext
        runCatching {
            // Look along the next 120 km at most, so the query stays small.
            val end = t.cum.indexOfFirst { it > t.alongM + 120_000 }.let { if (it < 0) t.lats.size - 1 else it }
            val la = t.lats.slice(t.idx..end); val lo = t.lons.slice(t.idx..end)
            val bbox = "${la.min() - 0.01},${lo.min() - 0.01},${la.max() + 0.01},${lo.max() + 0.01}"
            val els = JSONObject(DriveSession.post("https://overpass-api.de/api/interpreter",
                "[out:json][timeout:15];node[barrier=toll_booth]($bbox);out 200;")).getJSONArray("elements")
            val found = mutableListOf<Double>()
            for (k in 0 until els.length()) {
                val e = els.getJSONObject(k)
                val plat = e.getDouble("lat"); val plon = e.getDouble("lon")
                var bestD = Double.MAX_VALUE; var along = 0.0
                for (i in t.idx until end) {
                    val (d, frac) = toSegment(plat, plon, t.lats[i], t.lons[i], t.lats[i + 1], t.lons[i + 1])
                    if (d < bestD) { bestD = d; along = t.cum[i] + frac * (t.cum[i + 1] - t.cum[i]) }
                }
                if (bestD < 80) found += along
            }
            // Plazas are often several booths side by side: merge those within 300 m.
            val merged = found.sorted().fold(mutableListOf<Double>()) { acc, d -> if (acc.isEmpty() || d - acc.last() > 300) acc.add(d); acc }
            // Only onto the route these were found for (not a newer route or another trip).
            withContext(Dispatchers.Main) { _state.value?.takeIf { it.lats === t.lats }?.let { _state.value = it.copy(tolls = merged) } }
        }
    }

    // ------------------------------------------------------------------ geometry

    private fun decode6(s: String): Pair<DoubleArray, DoubleArray> {
        val la = ArrayList<Double>(); val lo = ArrayList<Double>()
        var i = 0; var lat = 0L; var lon = 0L
        while (i < s.length) {
            var shift = 0; var result = 0L; var b: Int
            do { b = s[i++].code - 63; result = result or ((b and 0x1f).toLong() shl shift); shift += 5 } while (b >= 0x20)
            lat += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            shift = 0; result = 0
            do { b = s[i++].code - 63; result = result or ((b and 0x1f).toLong() shl shift); shift += 5 } while (b >= 0x20)
            lon += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            la += lat / 1e6; lo += lon / 1e6
        }
        return la.toDoubleArray() to lo.toDoubleArray()
    }

    fun dist(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = FloatArray(1)
        Location.distanceBetween(la1, lo1, la2, lo2, r)
        return r[0].toDouble()
    }

    /** Distance (m) from a point to a segment, and where along the segment (0..1) the closest point is. */
    private fun toSegment(pla: Double, plo: Double, ala: Double, alo: Double, bla: Double, blo: Double): Pair<Double, Double> {
        val k = Math.cos(Math.toRadians(pla))
        val ax = alo * k; val ay = ala; val bx = blo * k; val by = bla; val px = plo * k; val py = pla
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        val cla = ala + t * (bla - ala); val clo = alo + t * (blo - alo)
        return dist(pla, plo, cla, clo) to t
    }
}
