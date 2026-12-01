package com.sonora.player.youtube

import org.json.JSONArray
import org.json.JSONObject

/**
 * A song's official music video, shown silently in place of its cover. [synced] is true when the video is the same
 * cut as the song (same length), so it can follow the song's position; otherwise it just loops as moving artwork.
 */
data class VideoArt(val videoId: String, val durationSec: Int, val synced: Boolean)

/** Picks a song's official video out of a YouTube Music video search. */
internal object VideoArtMatcher {
    data class Candidate(val videoId: String, val type: String?, val title: String, val byline: String, val durationSec: Int)

    // Versions that aren't the music video (unless the song itself is one of them, e.g. a live recording).
    private val notTheVideo = listOf(
        "lyric", "lyrics", "audio", "visualizer", "visualiser", "live", "cover", "remix", "sped up", "slowed",
        "reverb", "karaoke", "8d", "nightcore", "instrumental", "teaser", "trailer", "reaction", "shorts", "dance",
        "lyrical",
    )

    // Where a video title splits into parts ("Artist - Song | Film", "Artist 'Song' M/V"). An apostrophe only counts
    // when it isn't inside a word (so "Don't" stays whole).
    private val titleParts = Regex("\\s[-\u2013\u2014~]\\s|[|\u2022:/\uFF5C\u300C\u300D\u300E\u300F\"\u201C\u201D]|(?<![\\p{L}\\p{N}])['\u2018\u2019]|['\u2018\u2019](?![\\p{L}\\p{N}])")

    // Words a video's title may carry beside the song and its artists.
    private val titleFiller = setOf(
        "official", "oficial", "officiel", "music", "video", "videoclip", "clip", "mv", "m", "v", "hd", "hq", "4k", "uhd",
        "full", "song", "explicit", "clean", "remastered", "remaster", "vevo", "x", "and", "with", "by",
    )

    /**
     * Whether the video is this song and not another one whose title merely contains it ("Love" vs "Love Story"):
     * some part of its title is the song, with nothing left over but artist names and words like "official video".
     */
    private fun titleIsSong(rawTitle: String, song: String, artistWords: Set<String>): Boolean {
        val bare = rawTitle.lowercase().replace(Regex("\\(.*?\\)|\\[.*?]"), " ")
        return (bare.split(titleParts) + bare).any { part ->
            val p = " ${norm(part)} "
            p.contains(" $song ") &&
                p.replaceFirst(" $song ", " ").split(' ').all { it.isBlank() || it in artistWords || it in titleFiller }
        }
    }

    fun norm(s: String): String = s.lowercase()
        .replace(Regex("\\(.*?\\)|\\[.*?]"), " ")
        .replace(Regex("\\b(feat|ft)\\b\\.?.*$"), " ")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

    fun candidates(root: JSONObject): List<Candidate> {
        val out = mutableListOf<Candidate>()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    val r = node.optJSONObject("musicResponsiveListItemRenderer")
                    if (r != null) candidate(r)?.let(out::add) else node.keys().forEach { walk(node.opt(it)) }
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
            }
        }
        walk(root)
        return out
    }

    private fun candidate(r: JSONObject): Candidate? {
        val id = r.optJSONObject("playlistItemData")?.optString("videoId")?.ifBlank { null }
            ?: findString(r, "videoId") ?: return null
        val cols = r.optJSONArray("flexColumns") ?: return null
        fun col(i: Int): List<String> {
            val runs = cols.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.optJSONArray("runs") ?: return emptyList()
            return (0 until runs.length()).map { runs.optJSONObject(it)?.optString("text").orEmpty() }
        }
        val byline = col(1)
        val duration = byline.lastOrNull { it.trim().matches(Regex("\\d+(:\\d{2}){1,2}")) }?.let { InnerTubeTime.seconds(it.trim()) } ?: 0
        return Candidate(id, findString(r, "musicVideoType"), col(0).joinToString(""), byline.joinToString(""), duration)
    }

    /** The first official video whose title has the song's title and whose artist matches, or null. */
    fun pick(cands: List<Candidate>, title: String, artist: String, durationSec: Int): VideoArt? {
        val song = norm(title).ifBlank { return null }
        val artists = artist.split(",", "&", " x ", " X ", " and ", "·", "/").map(::norm).filter { it.length >= 2 }
        // Without an artist to check, a common title ("Hello") would match whoever's video comes first.
        if (artists.isEmpty()) return null
        val artistWords = artists.flatMap { it.split(' ') }.toSet()
        val songRaw = " " + title.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ") + " "
        val artistRaw = " " + artist.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ") + " "
        return cands.take(8).firstNotNullOfOrNull { c ->
            if (c.type != "MUSIC_VIDEO_TYPE_OMV") return@firstNotNullOfOrNull null
            val t = norm(c.title)
            if (!titleIsSong(c.title, song, artistWords)) return@firstNotNullOfOrNull null
            // Whole words only: "Ava" isn't "Lava".
            val by = " ${norm(c.byline)} "
            if (artists.none { by.contains(" $it ") || " $t ".contains(" $it ") }) return@firstNotNullOfOrNull null
            // Words like "lyrics" or "live" only count against it when the song's own title (or the artist's name,
            // e.g. "Dance Gavin Dance") doesn't have them.
            val raw = " " + c.title.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ") + " "
            if (notTheVideo.any { raw.contains(" $it ") && !songRaw.contains(" $it ") && !artistRaw.contains(" $it ") }) {
                return@firstNotNullOfOrNull null
            }
            // Videos run a little longer than the song (intros, outros), never shorter.
            if (durationSec > 0 && c.durationSec > 0 && c.durationSec !in (durationSec - 10)..(durationSec + 150)) {
                return@firstNotNullOfOrNull null
            }
            val synced = durationSec > 0 && c.durationSec > 0 && kotlin.math.abs(c.durationSec - durationSec) <= 3
            VideoArt(c.videoId, c.durationSec, synced)
        }
    }

    private fun findString(node: Any?, key: String): String? = when (node) {
        is JSONObject -> node.optString(key).ifBlank { null }
            ?: node.keys().asSequence().firstNotNullOfOrNull { findString(node.opt(it), key) }
        is JSONArray -> (0 until node.length()).firstNotNullOfOrNull { findString(node.opt(it), key) }
        else -> null
    }
}

internal object InnerTubeTime {
    fun seconds(s: String): Int = s.split(":").fold(0) { acc, p -> acc * 60 + (p.toIntOrNull() ?: 0) }
}
