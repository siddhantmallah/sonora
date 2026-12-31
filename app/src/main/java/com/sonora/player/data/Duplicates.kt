package com.sonora.player.data

import java.text.Normalizer
import kotlin.math.abs

/** The same song stored more than once: [keep] is the best copy, [extra] the others, best first. */
data class DuplicateSet(val keep: Song, val extra: List<Song>) {
    val all get() = listOf(keep) + extra
}

/**
 * Finds the same recording stored twice: the same title and artist, and the same length to within a few seconds. A
 * live version, a remix or a remaster has its own title or length, so it isn't mistaken for the original.
 */
object Duplicates {
    private const val SAME_LENGTH_MS = 3_000L
    private val LOSSLESS = setOf("FLAC", "ALAC", "WAV", "AIFF", "AIF", "APE", "WV")

    /** Words in brackets that say nothing about the recording. */
    private val NOISE = Regex("""[(\[]\s*(official\s*(music\s*)?(video|audio)?|audio|video|lyrics?|lyric video|hd|hq|4k)\s*[)\]]""", RegexOption.IGNORE_CASE)
    /** "03 - Song" and "03. Song", from files named after their track. */
    private val TRACK_NO = Regex("""^\d{1,2}\s*[-._]\s+""")

    fun plain(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").lowercase()
        .filter { it.isLetterOrDigit() }

    private fun titleKey(s: Song) = plain(s.title.replace(NOISE, " ").replace(TRACK_NO, "")).ifEmpty { s.title.lowercase() }

    fun find(songs: List<Song>): List<DuplicateSet> = songs
        .groupBy { titleKey(it) to plain(it.primaryArtist) }.values
        .filter { it.size > 1 }
        .flatMap(::sameLength)
        .filter { it.size > 1 }
        .map { set -> set.sortedWith(BEST_FIRST).let { DuplicateSet(it.first(), it.drop(1)) } }
        .sortedBy { it.keep.title.lowercase() }

    /** Splits songs of one name into runs of the same length. */
    private fun sameLength(songs: List<Song>): List<List<Song>> {
        val out = ArrayList<ArrayList<Song>>()
        songs.sortedBy { it.durationMs }.forEach { s ->
            // Measured from the first of the run, so a chain of near misses can't join two different versions.
            val run = out.lastOrNull()?.takeIf { abs(s.durationMs - it.first().durationMs) <= SAME_LENGTH_MS }
            if (run != null) run += s else out += arrayListOf(s)
        }
        return out
    }

    fun isLossless(s: Song) = s.extension in LOSSLESS || s.mimeType.contains("flac") || s.mimeType.contains("alac") || s.mimeType.contains("wav")

    /** Lossless first, then the higher bitrate, the better tagged, and the one you've had longest. */
    private val BEST_FIRST = compareByDescending<Song> { isLossless(it) }
        .thenByDescending { rate(it) / 16_000 }
        .thenByDescending { (if (it.album.isNotBlank() && !it.album.startsWith("<")) 1 else 0) + (if (it.year > 0) 1 else 0) + (if (it.trackNumber > 0) 1 else 0) }
        .thenBy { it.dateAddedSec }
        .thenBy { it.id }

    /** Bits per second, worked out from the file's size when Android doesn't know it. */
    fun rate(s: Song): Int = when {
        s.bitrate > 0 -> s.bitrate
        s.durationMs > 0 -> (s.sizeBytes * 8_000 / s.durationMs).toInt()
        else -> 0
    }
}
