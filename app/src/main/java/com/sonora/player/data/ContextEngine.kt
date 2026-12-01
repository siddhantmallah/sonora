package com.sonora.player.data

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.sonora.player.data.db.PlayEventEntity
import com.sonora.player.playback.OutputInfo
import com.sonora.player.playback.OutputType
import com.sonora.player.playback.PlayerState
import java.util.Calendar
import kotlin.math.abs

/** What Sonora can see about this moment, for [ContextEngine]. */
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
)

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
}

/**
 * Sonora's sense of the moment: reads the time, the weather, where the sound is going, the connection and your own
 * listening habits, and writes the few cards worth showing right now, most fitting first. Nothing leaves the phone;
 * it's all worked out from what Sonora already knows.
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
