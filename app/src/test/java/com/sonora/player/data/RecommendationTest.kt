package com.sonora.player.data

import com.sonora.player.data.db.PlayEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationTest {
    private val now = 1_765_000_000_000L
    private val min = 60_000L

    private fun song(id: Long, artist: String, genre: String? = null, year: Int = 0) = Song(
        id = id, title = "Song $id", artist = artist, album = "$artist album", albumId = id, artistId = 0, albumArtist = null,
        durationMs = 200_000, trackNumber = 1, year = year, dateAddedSec = id, path = "/m/$id.mp3", mimeType = "audio/mpeg",
        sizeBytes = 1, bitrate = 320, genre = genre,
    )

    private fun event(id: String, artist: String, at: Long, listened: Long = 200_000, skipped: Boolean = false) = PlayEventEntity(
        mediaId = id, title = "t$id", artist = artist, album = null, artUri = null, durationMs = 200_000, playedAt = at,
        listenedMs = listened, skipped = skipped,
    )

    @Test fun listenWeightTellsEarlyFromLateSkips() {
        assertEquals(-1.0, TasteAnalyzer.listenWeight(event("1", "A", now, listened = 10_000, skipped = true)), 1e-9)
        assertEquals(-0.4, TasteAnalyzer.listenWeight(event("1", "A", now, listened = 60_000, skipped = true)), 1e-9)
        assertEquals(0.3, TasteAnalyzer.listenWeight(event("1", "A", now, listened = 180_000, skipped = true)), 1e-9)
        assertEquals(2.0, TasteAnalyzer.listenWeight(event("1", "A", now)), 1e-9)
    }

    @Test fun earlySkipsSinkAnArtist() {
        val events = (0 until 6).map { event("a$it", "Liked", now - it * 10 * min) } +
            (0 until 6).map { event("b$it", "Skipped", now - it * 10 * min - 5 * min, listened = 5_000, skipped = true) }
        val p = TasteAnalyzer.analyze(events, now)
        assertEquals("Liked", p.topArtists.first().name)
        assertTrue(p.topArtists.none { it.name == "Skipped" })
    }

    @Test fun repeatsRankUp() {
        // Same plays per artist, but one song of B's played through again and again.
        val events = (0 until 4).map { event("a$it", "A", now - it * 3_600_000L) } +
            (0 until 4).map { event("b", "B", now - it * 3_600_000L - 60_000) }
        val p = TasteAnalyzer.analyze(events, now)
        assertEquals("b", p.topTracks.first().mediaId)
    }

    @Test fun coListenedPairsArtistsFromTheSameSitting() {
        val events = listOf(
            event("1", "A", now), event("2", "B", now + 4 * min),
            // A new sitting, hours later.
            event("3", "C", now + 5 * 60 * min), event("4", "D", now + 5 * 60 * min + 3 * min),
        )
        val co = LocalMixes.coListened(events)
        assertTrue((co["a"]?.get("b") ?: 0.0) > 0)
        assertTrue((co["c"]?.get("d") ?: 0.0) > 0)
        assertFalse(co["a"].orEmpty().containsKey("c"))
    }

    private val library = (1L..12L).map { song(it, "Alpha", "Rock", 1999) } +
        (13L..24L).map { song(it, "Beta", "Rock", 2001) } +
        (25L..36L).map { song(it, "Gamma", "Jazz", 1960) } +
        (37L..48L).map { song(it, "Delta", "Jazz", 1962) }

    @Test fun coldStartMixesComeFromTheLibraryWithoutRepeats() {
        val p = TasteAnalyzer.analyze(LocalMixes.libraryEvents(library, now), now).copy(coldStart = true)
        assertFalse(p.isEmpty)
        val mixes = LocalMixes.dailyMixes(library, p, emptyList(), seed = 3, now = now, fromLibraryOnly = true)
        assertTrue(mixes.size >= 2)
        val ids = mixes.flatMap { m -> m.tracks.map { it.key } }
        assertEquals("a song is in one mix at most", ids.size, ids.toSet().size)
        assertTrue(mixes.all { it.reason == "From your library" })
        // Rock goes with rock: Alpha's mix brings in Beta, not the jazz.
        val alpha = mixes.first { it.subtitle.startsWith("Alpha") }
        val artists = alpha.tracks.map { (it as Track.Local).song.artist }.toSet()
        assertTrue("Beta" in artists)
        assertFalse("Gamma" in artists)
    }

    @Test fun localAutoplayFollowsTheSeedAndSkipsQueuedAndAvoided() {
        val p = TasteAnalyzer.analyze(LocalMixes.libraryEvents(library, now), now)
        val seed = library.first { it.artist == "Gamma" }
        val next = LocalMixes.next(listOf(seed), library, p, emptyList(), exclude = setOf(seed.id), now = now)
        assertTrue(next.isNotEmpty())
        assertTrue(next.none { it.id == seed.id })
        assertTrue(next.all { it.genre == "Jazz" })
        // Never the same artist twice in a row while there's another to put between.
        assertTrue(next.zipWithNext().count { (a, b) -> a.artist == b.artist } <= 1)
        val avoided = LocalMixes.next(listOf(seed), library, p, emptyList(), exclude = emptySet(), avoidArtists = setOf("Delta"), now = now)
        assertTrue(avoided.none { it.artist == "Delta" })
    }
}
