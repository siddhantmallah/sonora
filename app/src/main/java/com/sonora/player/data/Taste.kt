package com.sonora.player.data

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.media3.common.MediaItem
import com.sonora.player.data.db.PlayEventEntity
import com.sonora.player.playback.toMediaItem
import com.sonora.player.youtube.YtSong
import com.sonora.player.youtube.hiResThumb
import com.sonora.player.youtube.toMediaItem
import kotlin.math.exp
import kotlin.math.ln

/** A playable track from either source, so mixes can blend the phone's library with YouTube Music. */
@Immutable
sealed interface Track {
    val key: String
    val title: String
    val artist: String
    val art: Uri?
    val durationMs: Long
    fun mediaItem(): MediaItem

    data class Local(val song: Song) : Track {
        override val key get() = song.id.toString()
        override val title get() = song.title
        override val artist get() = song.artist
        override val art: Uri? get() = song.artUri
        override val durationMs get() = song.durationMs
        override fun mediaItem() = song.toMediaItem()
    }

    data class Online(val song: YtSong) : Track {
        override val key get() = song.mediaId
        override val title get() = song.title
        override val artist get() = song.artistNames
        override val art: Uri? get() = hiResThumb(song.thumbnail)?.let(Uri::parse)
        override val durationMs get() = song.durationSec * 1000L
        override fun mediaItem() = song.toMediaItem()
    }
}

@Immutable
data class WeightedName(val name: String, val weight: Double)

/** What the listener is into, derived from listens, skips, favourites and play counts. */
@Immutable
data class TasteProfile(
    val topArtists: List<WeightedName> = emptyList(),
    /** Best track (mediaId → event) for each top artist, used as a radio seed. */
    val artistSeeds: Map<String, PlayEventEntity> = emptyMap(),
    val languages: List<WeightedName> = emptyList(),
    val vibes: List<WeightedName> = emptyList(),
    val recent: List<PlayEventEntity> = emptyList(),
    val topTracks: List<PlayEventEntity> = emptyList(),
    val dislikedArtists: Set<String> = emptySet(),
    val heardMediaIds: Set<String> = emptySet(),
    /** Skip memory: songs skipped 3+ times and never played through. Left out of mixes and radio. */
    val skippedIds: Set<String> = emptySet(),
    val listens: Int = 0,
    /** Artists (lower-cased) you play at this time of day, 0..1: mornings and late nights often sound different. */
    val daypartArtists: Map<String, Double> = emptyMap(),
    /** Built from the songs on the phone (or the charts), not from listening: there was no history yet. */
    val coldStart: Boolean = false,
    /** Artists you like (the heart on their page), lower-cased: never "disliked", and ranked up everywhere. */
    val likedArtists: Set<String> = emptySet(),
) {
    val isEmpty get() = listens == 0
}

/**
 * Scores artists, languages and "vibes" with recency decay (a listen from 3 weeks ago counts ~half as much
 * as one today) and penalises skips, so the feed follows what you're into *now*.
 */
object TasteAnalyzer {
    private const val HALF_LIFE_DAYS = 21.0

    /** Morning, afternoon, evening or night, for "what you play at this time of day". */
    fun daypart(hour: Int) = when (hour) { in 5..11 -> 0; in 12..16 -> 1; in 17..21 -> 2; else -> 3 }

    private fun hourOf(ms: Long): Int = java.util.Calendar.getInstance().apply { timeInMillis = ms }.get(java.util.Calendar.HOUR_OF_DAY)

    /**
     * How much one listen says about your taste, before recency: a song played through counts most; one skipped in
     * the first half minute is a clear "not this"; one skipped near its end was mostly listened to.
     */
    fun listenWeight(e: PlayEventEntity): Double {
        val ratio = if (e.durationMs > 0) (e.listenedMs.toDouble() / e.durationMs).coerceIn(0.0, 1.0)
        else (e.listenedMs / 180_000.0).coerceIn(0.0, 1.0)
        return when {
            e.skipped && e.listenedMs < 30_000 -> -1.0
            e.skipped && ratio < 0.5 -> -0.4
            e.skipped -> 0.3
            else -> 1.0 + ratio
        }
    }

    private val vibeWords = linkedMapOf(
        "Lo-fi" to listOf("lofi", "lo-fi", "lo fi", "chill"),
        "Slowed + reverb" to listOf("slowed", "reverb"),
        "Remixes" to listOf("remix", "mashup", "bootleg"),
        "Acoustic" to listOf("unplugged", "acoustic", "unplg"),
        "Live" to listOf("(live", "live at", "live session", "concert"),
        "Phonk" to listOf("phonk"),
        "Romantic" to listOf("love", "ishq", "pyaar", "pyar", "dil", "mohabbat", "romantic", "amor"),
        "Sad songs" to listOf("sad", "broken", "dard", "alone", "tanha", "judaai"),
        "Party" to listOf("party", "dance", "club", "bhangra", "dj "),
        "Devotional" to listOf("bhajan", "aarti", "mantra", "shabad", "gurbani", "qawwali"),
        "Rap" to listOf("rap", "cypher", "freestyle", "drill"),
    )

    /** Whether [hay] (lower-cased title and album, padded with spaces) has one of [vibe]'s words. */
    fun vibeMatches(vibe: String, hay: String): Boolean = vibeWords[vibe]?.any { it in hay } == true

    fun languageOf(text: String): String? {
        var dev = 0; var guru = 0; var arabic = 0; var tamil = 0; var telugu = 0; var hangul = 0; var kana = 0
        for (ch in text) when (ch.code) {
            in 0x0900..0x097F -> dev++
            in 0x0A00..0x0A7F -> guru++
            in 0x0600..0x06FF -> arabic++
            in 0x0B80..0x0BFF -> tamil++
            in 0x0C00..0x0C7F -> telugu++
            in 0xAC00..0xD7AF -> hangul++
            in 0x3040..0x30FF -> kana++
        }
        val best = listOf("Hindi" to dev, "Punjabi" to guru, "Urdu" to arabic, "Tamil" to tamil, "Telugu" to telugu, "K-pop" to hangul, "J-pop" to kana)
            .maxBy { it.second }
        if (best.second > 0) return best.first
        val lower = " ${text.lowercase()} "
        // Spanish only on words romanised Hindi and Punjabi don't use: " de ", " mi ", " te " and " la " are all over
        // titles like "Dil De Diya" or "Tu Te Main", and counted them as Latin music.
        val marks = listOf(" que ", " el ", " los ", " las ", " amor", "corazón", "ñ", " con ", " por ", " para ", " una ", " quiero")
            .count { it in lower } + (if (lower.any { it in "áéíóú¿¡" }) 1 else 0)
        if (marks >= 2) return "Latin"
        return null
    }

    fun analyze(events: List<PlayEventEntity>, now: Long = System.currentTimeMillis()): TasteProfile {
        if (events.isEmpty()) return TasteProfile()
        val artist = HashMap<String, Double>()
        val artistSkips = HashMap<String, Int>()
        val artistPlays = HashMap<String, Int>()
        val track = HashMap<String, Double>()
        val trackEvent = HashMap<String, PlayEventEntity>()
        val lang = HashMap<String, Double>()
        val vibe = HashMap<String, Double>()

        val daypartNow = daypart(hourOf(now))
        val daypartArtist = HashMap<String, Double>()
        var daypartListens = 0
        // Songs you come back to: played through more than once in the last two weeks.
        val repeats = events.filter { !it.skipped && now - it.playedAt < 14L * 86_400_000 && listenWeight(it) >= 1.5 }
            .groupingBy { it.mediaId }.eachCount()

        for (e in events) {
            val ageDays = (now - e.playedAt).coerceAtLeast(0) / 86_400_000.0
            val decay = exp(-ln(2.0) * ageDays / HALF_LIFE_DAYS)
            val w = decay * listenWeight(e)
            val names = splitArtists(e.artist.ifBlank { "Unknown artist" })
            if (!e.skipped && daypart(hourOf(e.playedAt)) == daypartNow) {
                daypartListens++
                for (a in names) daypartArtist[a.lowercase()] = (daypartArtist[a.lowercase()] ?: 0.0) + decay / names.size
            }
            for (a in names) {
                artist[a] = (artist[a] ?: 0.0) + w / names.size
                if (e.skipped) artistSkips[a] = (artistSkips[a] ?: 0) + 1 else artistPlays[a] = (artistPlays[a] ?: 0) + 1
            }
            track[e.mediaId] = (track[e.mediaId] ?: 0.0) + w
            if (!e.skipped) trackEvent.putIfAbsent(e.mediaId, e)
            if (!e.skipped) {
                languageOf("${e.title} ${e.artist}")?.let { lang[it] = (lang[it] ?: 0.0) + decay }
                val hay = " ${e.title.lowercase()} ${e.album.orEmpty().lowercase()} "
                vibeWords.forEach { (name, words) -> if (words.any { it in hay }) vibe[name] = (vibe[name] ?: 0.0) + decay }
            }
        }

        // On repeat: each extra play-through of a recent favourite counts a bit more, with diminishing returns.
        for ((id, n) in repeats) if (n >= 2) {
            val bonus = 0.6 * ln(n.toDouble())
            track[id] = (track[id] ?: 0.0) + bonus
            trackEvent[id]?.let { e -> splitArtists(e.artist).forEach { a -> artist[a] = (artist[a] ?: 0.0) + bonus / 2 } }
        }

        val topArtists = artist.filter { it.value > 0.05 && it.key != "Unknown artist" }
            .map { WeightedName(it.key, it.value) }.sortedByDescending { it.weight }.take(12)
        val bestTracks = track.filter { it.value > 0 }.entries.sortedByDescending { it.value }
            .mapNotNull { trackEvent[it.key] }
        val seeds = LinkedHashMap<String, PlayEventEntity>()
        for (a in topArtists) bestTracks.firstOrNull { a.name in splitArtists(it.artist) }?.let { seeds[a.name] = it }

        return TasteProfile(
            topArtists = topArtists,
            artistSeeds = seeds,
            languages = lang.map { WeightedName(it.key, it.value) }.sortedByDescending { it.weight },
            vibes = vibe.map { WeightedName(it.key, it.value) }.sortedByDescending { it.weight },
            recent = events.filter { !it.skipped }.distinctBy { it.mediaId }.take(30),
            topTracks = bestTracks.take(50),
            dislikedArtists = artistSkips.filter { (a, s) -> s >= 3 && s > (artistPlays[a] ?: 0) * 2 }.keys,
            heardMediaIds = events.map { it.mediaId }.toSet(),
            listens = events.count { !it.skipped },
            // Only with enough listens at this time of day to mean something.
            daypartArtists = if (daypartListens < 8) emptyMap() else {
                val max = daypartArtist.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
                daypartArtist.mapValues { it.value / max }.filterValues { it >= 0.15 }
            },
        )
    }
}
