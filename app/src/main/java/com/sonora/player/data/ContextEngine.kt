package com.sonora.player.data

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.sonora.player.data.db.PlayEventEntity
import com.sonora.player.playback.OutputInfo
import com.sonora.player.playback.OutputType
import com.sonora.player.playback.PlayerState
import java.util.Calendar
import kotlin.math.abs

/** What Radioly can see about this moment, for [ContextEngine]. */
data class NowInput(
    val now: Long,
    val player: PlayerState,
    val output: OutputInfo,
    /** When the current output (speaker / headphones…) started. */
    val outputSince: Long,
    val online: Boolean,
    val weather: Weather?,
    /** Your listening over the last ~6 weeks, newest first. */
    val history: List<PlayEventEntity>,
    /** Songs that arrived on the phone in the last few days. */
    val newSongs: List<Song>,
    /** Everything on the phone (for offline suggestions). */
    val library: List<Song> = emptyList(),
    /** Keys ([Track.key]) of your liked songs and of your downloads. */
    val liked: Set<String> = emptySet(),
    val downloaded: Set<String> = emptySet(),
)

/** One thing Radioly noticed about this moment, shown as a small chip ("Tuesday evening", "Galaxy Buds", "Offline"). */
@Immutable
data class Signal(val id: String, val icon: Int, val label: String)

/** A search worth making right now: what the chip says, and what it searches for. */
@Immutable
data class SearchIdea(val label: String, val query: String, val icon: Int, val why: String)

/** The parts of Radioly that adapt to the moment, each with a card of its own. */
enum class Section { LIBRARY, LIKED, DOWNLOADS }

/** One card on Home's "Right now", generated for this moment. */
@Immutable
data class NowCard(
    val id: String,
    val score: Float,
    /** Why it's here, small, above the title ("Your evenings", "Z3 connected"). */
    val kicker: String,
    val title: String,
    val line: String,
    val icon: Int,
    val art: List<Uri?>,
    val action: NowAction,
    val cta: String = "Play",
)

sealed interface NowAction {
    data object Resume : NowAction
    data class Events(val events: List<PlayEventEntity>) : NowAction
    data class Songs(val songs: List<Song>) : NowAction
    data class Sky(val label: String, val query: String, val sleepMinutes: Int? = null) : NowAction
    /** Opens the yearly Recap (December only). Never plays anything by itself. */
    data object YearRecap : NowAction
}

/**
 * Radioly's sense of the moment: reads the time, the weather, where the sound is going, the connection and your own
 * listening habits, and writes the few cards worth showing right now, most fitting first. Nothing leaves the phone;
 * it's all worked out from what Radioly already knows.
 */
object ContextEngine {
    private const val DAY = 86_400_000L

    fun generate(i: NowInput): List<NowCard> {
        val cal = Calendar.getInstance().apply { timeInMillis = i.now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val part = partOfDay(hour)
        // The same moment always reads the same; the wording changes from day to day.
        val seed = cal.get(Calendar.DAY_OF_YEAR) * 31 + hour
        fun <T> pick(vararg options: T): T = options[abs(seed) % options.size]
        val listens = i.history.filter { !it.skipped && it.listenedMs >= 30_000 }
        val cards = ArrayList<NowCard>()

        // ---- December: the year's Recap is ready. It leads all month, and opens only when you tap it. The line is
        // made from the last few weeks' listening (already here), so Home does no year-long work to write it.
        if (RecapEngine.inSeason(i.now)) {
            val year = cal.get(Calendar.YEAR)
            val thisYear = listens.filter { it.playedAt >= RecapEngine.yearStart(year) }
            val decemberStart = Calendar.getInstance().apply { clear(); set(year, Calendar.DECEMBER, 1) }.timeInMillis
            val december = thisYear.count { it.playedAt >= decemberStart }
            val lately = thisYear.groupingBy { primaryArtist(it.artist) }.eachCount().filterKeys { knownArtist(it) }.maxByOrNull { it.value }?.key
            cards += NowCard(
                id = "recap", score = 0.99f,
                kicker = "December",
                title = "Your $year Recap is ready",
                line = when {
                    lately != null -> "Your top songs, artists and hours of $year. $lately is in there, and so is the rest of your year"
                    december >= 2 -> "$december songs since December began, and the whole year before them"
                    else -> "Your songs, artists and listening hours from the whole year"
                },
                icon = com.composables.icons.lucide.R.drawable.lucide_ic_sparkles,
                art = thisYear.mapNotNull { it.artUri?.let(Uri::parse) }.distinct().take(3),
                action = NowAction.YearRecap, cta = "Show your Yearly Recap",
            )
        }

        // ---- Carry on: something's paused (more so the moment headphones go in).
        val p = i.player
        if (p.hasMedia && !p.isPlaying && p.title.isNotBlank()) {
            val personal = i.output.type == OutputType.BLUETOOTH || i.output.type == OutputType.WIRED
            val fresh = personal && i.now - i.outputSince < 10 * 60_000
            val device = i.output.deviceName?.takeIf { it.isNotBlank() } ?: "Headphones"
            cards += NowCard(
                id = "resume", score = if (fresh) 0.98f else 0.6f,
                kicker = if (fresh) "$device connected" else pick("Where you left off", "Still waiting for you", "Paused"),
                title = p.title,
                line = if (fresh) listOf("Ready when you are", p.artist).filter { it.isNotBlank() }.joinToString(" · ") else listOf(p.artist, "pick it up from where it stopped").filter { it.isNotBlank() }.joinToString(" · "),
                icon = com.composables.icons.lucide.R.drawable.lucide_ic_play,
                art = listOf(p.artUri), action = NowAction.Resume, cta = "Resume",
            )
        }

        // ---- Your habit at this hour: the artist you keep coming back to around now.
        run {
            val recent = listens.filter { i.now - it.playedAt < 28 * DAY }
            val ec = Calendar.getInstance()
            val near = recent.filter { e ->
                ec.timeInMillis = e.playedAt
                val h = ec.get(Calendar.HOUR_OF_DAY)
                val d = abs(h - hour)
                minOf(d, 24 - d) <= 1
            }
            val byArtist = near.groupBy { primaryArtist(it.artist) }.filterKeys { knownArtist(it) }
            // Days as the phone's calendar counts them (UTC days would split one evening in two in the Americas).
            val tz = cal.timeZone
            val best = byArtist.mapValues { (_, es) -> es.map { (it.playedAt + tz.getOffset(it.playedAt)) / DAY }.toSet().size }
                .filter { it.value >= 3 }.maxByOrNull { it.value } ?: return@run
            val (artist, days) = best
            val theirs = recent.filter { primaryArtist(it.artist) == artist }.distinctBy { it.mediaId }
            if (theirs.size < 2) return@run
            cards += NowCard(
                id = "habit:$artist", score = 0.7f + (days.coerceAtMost(10) / 40f),
                kicker = "Your ${part.noun}s",
                title = pick("$artist, around now", "$artist o'clock", "Your $artist hour"),
                line = "You've played $artist around this time on $days of the last few weeks",
                icon = com.composables.icons.lucide.R.drawable.lucide_ic_clock,
                art = theirs.mapNotNull { it.artUri?.let(Uri::parse) }.distinct().take(4),
                action = NowAction.Events(theirs),
            )
        }

        // ---- Rediscover: an artist you played a lot a few weeks ago, and not since.
        run {
            val before = listens.filter { i.now - it.playedAt in 14 * DAY..45 * DAY }
            val lately = listens.filter { i.now - it.playedAt < 10 * DAY }.map { primaryArtist(it.artist) }.toSet()
            val (artist, plays) = before.groupingBy { primaryArtist(it.artist) }.eachCount()
                .filter { it.value >= 6 && it.key !in lately && knownArtist(it.key) }.maxByOrNull { it.value }?.toPair() ?: return@run
            val theirs = before.filter { primaryArtist(it.artist) == artist }.distinctBy { it.mediaId }
            cards += NowCard(
                id = "again:$artist", score = 0.5f + plays.coerceAtMost(30) / 100f,
                kicker = "Been a while",
                title = pick("Back to $artist?", "Missing $artist?", "$artist, again"),
                line = "You played them $plays times last month, and not once since",
                icon = com.composables.icons.lucide.R.drawable.lucide_ic_history,
                art = theirs.mapNotNull { it.artUri?.let(Uri::parse) }.distinct().take(4),
                action = NowAction.Events(theirs),
            )
        }

        // ---- New on the phone.
        if (i.newSongs.size >= 2) cards += NowCard(
            id = "new:${i.newSongs.size}", score = 0.55f,
            kicker = "Just arrived",
            title = "${i.newSongs.size} new songs on your phone",
            line = i.newSongs.map { it.artist }.filter { it.isNotBlank() && it != "<unknown>" }.distinct().take(3).joinToString(", ").ifBlank { "Fresh in your library" },
            icon = com.composables.icons.lucide.R.drawable.lucide_ic_sparkles,
            art = i.newSongs.map { it.artUri }.distinct().take(4),
            action = NowAction.Songs(i.newSongs),
        )

        // ---- The weather, when it's worth a mix of its own.
        val sky = i.weather?.kind
        if (i.online && (sky == Sky.RAIN || sky == Sky.STORM || sky == Sky.DRIZZLE)) {
            val place = i.weather?.place?.substringBefore(',')?.takeIf { it.isNotBlank() }
            cards += NowCard(
                id = "rain", score = 0.66f,
                kicker = if (sky == Sky.STORM) "Storm outside" else "It's raining" + (place?.let { " in $it" } ?: ""),
                title = pick("Songs for the rain", "Rain on the window", "Monsoon mood"),
                line = pick("Slow, warm songs while it pours", "Something to listen to the rain with"),
                icon = com.composables.icons.lucide.R.drawable.lucide_ic_cloud_rain,
                art = emptyList(), action = NowAction.Sky("Rain", "monsoon rain songs"),
            )
        }

        // ---- Late night: wind down, with the sleep timer already set.
        if ((hour >= 23 || hour < 4) && !p.isPlaying) cards += NowCard(
            id = "night", score = 0.62f,
            kicker = "It's late",
            title = pick("Wind down", "Something soft", "Before you sleep"),
            line = "A calm mix, and the music stops by itself in 45 minutes",
            icon = com.composables.icons.lucide.R.drawable.lucide_ic_moon,
            art = emptyList(), action = NowAction.Sky("Wind down", "calm night acoustic", sleepMinutes = 45),
        )

        // ---- Early: an easy start.
        if (hour in 5..9 && !p.isPlaying && i.online) cards += NowCard(
            id = "morning", score = 0.45f,
            kicker = "Good morning",
            title = pick("An easy start", "Slow morning", "Ease into the day"),
            line = when (sky) {
                Sky.CLEAR -> "Bright outside: light, upbeat songs to wake up to"
                Sky.CLOUDY, Sky.PARTLY, Sky.FOG -> "A grey start: warm, gentle songs"
                else -> "Gentle songs to wake up to"
            },
            icon = com.composables.icons.lucide.R.drawable.lucide_ic_sunrise,
            art = emptyList(), action = NowAction.Sky("Morning", "morning chill songs"),
        )

        return cards.sortedByDescending { it.score }.distinctBy { it.id }.take(3)
    }

    // ------------------------------------------------------------------ the rest of the app

    /** What Radioly noticed about this moment, for the chips over Home's "Right now". */
    fun signals(i: NowInput): List<Signal> {
        val cal = Calendar.getInstance().apply { timeInMillis = i.now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val part = partOfDay(hour)
        val day = cal.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, java.util.Locale.getDefault()) ?: ""
        val weekend = cal.get(Calendar.DAY_OF_WEEK).let { it == Calendar.SATURDAY || it == Calendar.SUNDAY }
        val out = ArrayList<Signal>()
        out += Signal(
            "time", when (part) {
                Part.MORNING -> com.composables.icons.lucide.R.drawable.lucide_ic_sunrise
                Part.AFTERNOON -> com.composables.icons.lucide.R.drawable.lucide_ic_sun
                Part.EVENING -> com.composables.icons.lucide.R.drawable.lucide_ic_sunset
                Part.NIGHT -> com.composables.icons.lucide.R.drawable.lucide_ic_moon
            },
            (if (weekend) "Weekend " else "$day ") + part.noun,
        )
        i.weather?.let { w ->
            out += Signal(
                "weather", when (w.kind) {
                    Sky.RAIN, Sky.DRIZZLE -> com.composables.icons.lucide.R.drawable.lucide_ic_cloud_rain
                    Sky.STORM -> com.composables.icons.lucide.R.drawable.lucide_ic_cloud_lightning
                    Sky.SNOW -> com.composables.icons.lucide.R.drawable.lucide_ic_snowflake
                    Sky.CLOUDY, Sky.PARTLY, Sky.FOG -> com.composables.icons.lucide.R.drawable.lucide_ic_cloud
                    else -> com.composables.icons.lucide.R.drawable.lucide_ic_sun
                },
                "${w.kind.label} · ${w.tempC.toInt()}°",
            )
        }
        when (i.output.type) {
            OutputType.BLUETOOTH -> out += Signal("out", com.composables.icons.lucide.R.drawable.lucide_ic_bluetooth, i.output.deviceName?.takeIf { it.isNotBlank() } ?: "Bluetooth")
            OutputType.WIRED -> out += Signal("out", com.composables.icons.lucide.R.drawable.lucide_ic_headphones, "Headphones in")
            OutputType.USB -> out += Signal("out", com.composables.icons.lucide.R.drawable.lucide_ic_usb, i.output.deviceName ?: "USB DAC")
            else -> out += Signal("out", com.composables.icons.lucide.R.drawable.lucide_ic_volume_2, "Phone speaker")
        }
        if (!i.online) out += Signal("net", com.composables.icons.lucide.R.drawable.lucide_ic_wifi_off, "Offline")
        habitArtist(i, hour)?.let { (artist, _) -> out += Signal("habit", com.composables.icons.lucide.R.drawable.lucide_ic_clock, "Your $artist hour") }
        return out
    }

    /** Searches that fit this moment, for the top of Search. */
    fun searchIdeas(i: NowInput): List<SearchIdea> {
        val cal = Calendar.getInstance().apply { timeInMillis = i.now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val weekend = dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
        val party = (dow == Calendar.FRIDAY || dow == Calendar.SATURDAY) && hour in 19..23
        val personal = i.output.type == OutputType.BLUETOOTH || i.output.type == OutputType.WIRED
        val car = i.output.type == OutputType.BLUETOOTH && i.output.deviceName.orEmpty().lowercase().let { n ->
            listOf("car", "auto", "sync", "drive", "uconnect", "mbux", "bmw", "audi", "toyota", "honda", "hyundai", "kia", "maruti", "tata", "mahindra").any { it in n }
        }
        val ideas = ArrayList<SearchIdea>()
        when (i.weather?.kind) {
            Sky.RAIN, Sky.DRIZZLE, Sky.STORM -> ideas += SearchIdea("Rain songs", "monsoon rain songs", com.composables.icons.lucide.R.drawable.lucide_ic_cloud_rain, "It's raining")
            Sky.SNOW -> ideas += SearchIdea("Snow day", "cozy winter songs", com.composables.icons.lucide.R.drawable.lucide_ic_snowflake, "It's snowing")
            else -> i.weather?.let { w ->
                if (w.tempC >= 32) ideas += SearchIdea("Summer heat", "summer hits", com.composables.icons.lucide.R.drawable.lucide_ic_sun, "${w.tempC.toInt()}° outside")
                else if (w.tempC <= 12) ideas += SearchIdea("Cozy", "cozy acoustic songs", com.composables.icons.lucide.R.drawable.lucide_ic_coffee, "${w.tempC.toInt()}° outside")
            }
        }
        if (car) ideas += SearchIdea("Road trip", "road trip songs", com.composables.icons.lucide.R.drawable.lucide_ic_car, "In the car")
        if (party) ideas += SearchIdea("Party", "party hits", com.composables.icons.lucide.R.drawable.lucide_ic_party_popper, "Friday night")
        when {
            hour in 5..9 -> {
                ideas += SearchIdea("Morning coffee", "morning coffee songs", com.composables.icons.lucide.R.drawable.lucide_ic_coffee, "Early")
                if (personal) ideas += SearchIdea("Workout", "workout motivation songs", com.composables.icons.lucide.R.drawable.lucide_ic_dumbbell, "Headphones in")
            }
            hour in 10..16 && !weekend -> ideas += SearchIdea("Focus", "focus instrumental", com.composables.icons.lucide.R.drawable.lucide_ic_brain, "Working hours")
            hour in 10..16 -> ideas += SearchIdea("Lazy weekend", "lazy sunday songs", com.composables.icons.lucide.R.drawable.lucide_ic_sofa, "Weekend")
            hour in 17..21 -> {
                ideas += SearchIdea("Unwind", "evening chill songs", com.composables.icons.lucide.R.drawable.lucide_ic_sunset, "Evening")
                if (personal && hour <= 19) ideas += SearchIdea("Evening run", "running songs", com.composables.icons.lucide.R.drawable.lucide_ic_footprints, "Headphones in")
            }
            else -> ideas += SearchIdea("Late night", "late night lofi", com.composables.icons.lucide.R.drawable.lucide_ic_moon, "It's late")
        }
        habitArtist(i, hour)?.let { (artist, _) -> ideas += SearchIdea(artist, "$artist songs", com.composables.icons.lucide.R.drawable.lucide_ic_clock, "Your usual now") }
        if (RecapEngine.inSeason(i.now)) {
            val y = cal.get(Calendar.YEAR)
            ideas += SearchIdea("Best of $y", "best songs of $y", com.composables.icons.lucide.R.drawable.lucide_ic_sparkles, "December")
        }
        return ideas.distinctBy { it.query }.take(6)
    }

    /** The card a part of the app shows for this moment, or null when nothing's worth saying. */
    fun hint(section: Section, i: NowInput): NowCard? {
        val cal = Calendar.getInstance().apply { timeInMillis = i.now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val part = partOfDay(hour)
        val listens = i.history.filter { !it.skipped && it.listenedMs >= 30_000 }
        val near = nearHour(listens.filter { i.now - it.playedAt < 45 * DAY }, hour)
        val hourName = java.text.SimpleDateFormat("h a", java.util.Locale.getDefault()).format(cal.time).lowercase().replace(" ", "\u00a0")
        fun top(es: List<PlayEventEntity>) = es.groupBy { it.mediaId }.entries.sortedByDescending { it.value.size }.map { it.value.first() }
        return when (section) {
            Section.LIBRARY -> {
                if (!i.online && i.library.isNotEmpty()) NowCard(
                    id = "lib:offline", score = 1f, kicker = "You're offline",
                    title = "Everything on your phone still plays",
                    line = "${i.library.size} songs on the phone" + if (i.downloaded.isNotEmpty()) ", ${i.downloaded.size} downloads" else "",
                    icon = com.composables.icons.lucide.R.drawable.lucide_ic_wifi_off,
                    art = i.library.mapNotNull { it.artUri }.distinct().shuffled().take(3),
                    action = NowAction.Songs(i.library.shuffled().take(150)), cta = "Shuffle",
                ) else {
                    val songs = top(near)
                    if (songs.size < 4) null else NowCard(
                        id = "lib:hour:$hour", score = 1f, kicker = "Around $hourName",
                        title = "Your ${part.noun} songs",
                        line = "${songs.size} songs you keep playing at this time of day",
                        icon = com.composables.icons.lucide.R.drawable.lucide_ic_clock,
                        art = songs.mapNotNull { it.artUri?.let(Uri::parse) }.distinct().take(3),
                        action = NowAction.Events(songs.take(40)),
                    )
                }
            }
            Section.LIKED -> {
                if (i.liked.isEmpty()) return null
                if (!i.online) {
                    val here = i.library.filter { it.id.toString() in i.liked }
                    return if (here.isEmpty()) null else NowCard(
                        id = "liked:offline", score = 1f, kicker = "You're offline",
                        title = "${here.size} liked songs play without signal",
                        line = "The ones on your phone and in Downloads",
                        icon = com.composables.icons.lucide.R.drawable.lucide_ic_wifi_off,
                        art = here.mapNotNull { it.artUri }.distinct().take(3), action = NowAction.Songs(here.shuffled()), cta = "Shuffle",
                    )
                }
                val nowLiked = top(near.filter { it.mediaId in i.liked })
                if (nowLiked.size >= 3) return NowCard(
                    id = "liked:hour:$hour", score = 1f, kicker = "Around $hourName",
                    title = "Liked, for this ${part.noun}",
                    line = "${nowLiked.size} of your liked songs you play at this time of day",
                    icon = com.composables.icons.lucide.R.drawable.lucide_ic_clock,
                    art = nowLiked.mapNotNull { it.artUri?.let(Uri::parse) }.distinct().take(3),
                    action = NowAction.Events(nowLiked),
                )
                // Liked, loved a few weeks ago, and quiet since.
                val recent = listens.filter { i.now - it.playedAt < 14 * DAY }.map { it.mediaId }.toSet()
                val forgotten = top(listens.filter { it.mediaId in i.liked && it.mediaId !in recent && i.now - it.playedAt >= 14 * DAY })
                if (forgotten.size >= 3) NowCard(
                    id = "liked:forgotten", score = 1f, kicker = "Not played in two weeks",
                    title = "Forgotten favourites",
                    line = "${forgotten.size} liked songs you used to play a lot",
                    icon = com.composables.icons.lucide.R.drawable.lucide_ic_history,
                    art = forgotten.mapNotNull { it.artUri?.let(Uri::parse) }.distinct().take(3),
                    action = NowAction.Events(forgotten),
                ) else null
            }
            Section.DOWNLOADS -> {
                if (i.downloaded.isEmpty()) return null
                val dl = top(listens.filter { it.mediaId in i.downloaded })
                when {
                    !i.online -> NowCard(
                        id = "dl:offline", score = 1f, kicker = "You're offline",
                        title = "This is your music for now",
                        line = "${i.downloaded.size} downloads, no signal needed",
                        icon = com.composables.icons.lucide.R.drawable.lucide_ic_wifi_off,
                        art = dl.mapNotNull { it.artUri?.let(Uri::parse) }.distinct().take(3),
                        action = if (dl.isNotEmpty()) NowAction.Events(dl) else NowAction.Resume, cta = if (dl.isNotEmpty()) "Play" else "Resume",
                    )
                    i.output.type == OutputType.BLUETOOTH && dl.size >= 3 -> NowCard(
                        id = "dl:bt", score = 1f, kicker = "${i.output.deviceName?.takeIf { it.isNotBlank() } ?: "Bluetooth"} connected",
                        title = "Your downloads, at full quality",
                        line = "Saved songs play straight from the phone, no buffering",
                        icon = com.composables.icons.lucide.R.drawable.lucide_ic_bluetooth,
                        art = dl.mapNotNull { it.artUri?.let(Uri::parse) }.distinct().take(3), action = NowAction.Events(dl),
                    )
                    else -> null
                }
            }
        }
    }

    /** Listens within an hour either side of [hour] on the clock. */
    private fun nearHour(es: List<PlayEventEntity>, hour: Int): List<PlayEventEntity> {
        val ec = Calendar.getInstance()
        return es.filter { e ->
            ec.timeInMillis = e.playedAt
            val d = abs(ec.get(Calendar.HOUR_OF_DAY) - hour)
            minOf(d, 24 - d) <= 1
        }
    }

    /** The artist you've played around this hour on the most different days lately (3 or more), and on how many. */
    private fun habitArtist(i: NowInput, hour: Int): Pair<String, Int>? {
        val recent = i.history.filter { !it.skipped && it.listenedMs >= 30_000 && i.now - it.playedAt < 28 * DAY }
        val tz = java.util.TimeZone.getDefault()
        return nearHour(recent, hour).groupBy { primaryArtist(it.artist) }.filterKeys { knownArtist(it) }
            .mapValues { (_, es) -> es.map { (it.playedAt + tz.getOffset(it.playedAt)) / DAY }.toSet().size }
            .filter { it.value >= 3 }.maxByOrNull { it.value }?.toPair()
    }

    private enum class Part(val noun: String) { MORNING("morning"), AFTERNOON("afternoon"), EVENING("evening"), NIGHT("night") }

    private fun partOfDay(h: Int) = when (h) {
        in 5..11 -> Part.MORNING
        in 12..16 -> Part.AFTERNOON
        in 17..21 -> Part.EVENING
        else -> Part.NIGHT
    }

    /** "Pritam, Arijit Singh" → "Pritam": habits are about the lead artist. */
    private fun primaryArtist(a: String) = a.split(",", "&", " feat", " ft.", " x ", " X ").first().trim()

    /** A real name to build a card around: not blank, and not MediaStore's "<unknown>" for untagged files. */
    private fun knownArtist(a: String) = a.isNotBlank() && !a.equals("<unknown>", ignoreCase = true) && !a.equals("Unknown artist", ignoreCase = true)
}
