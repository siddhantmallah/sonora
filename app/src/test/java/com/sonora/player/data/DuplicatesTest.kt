package com.sonora.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicatesTest {
    private fun song(id: Long, title: String, artist: String = "Avicii", sec: Int = 200, ext: String = "mp3", rate: Int = 128_000, added: Long = id) = Song(
        id, title, artist, "Album", 1, 1, null, sec * 1000L, 1, 2013, added, "/Music/$id.$ext", "audio/$ext", 1_000_000, rate, null,
    )

    @Test
    fun keepsTheBestCopy() {
        val sets = Duplicates.find(listOf(song(1, "Wake Me Up"), song(2, "Wake Me Up (Official Audio)", rate = 320_000), song(3, "wake me up", ext = "flac", rate = 900_000)))
        assertEquals(1, sets.size)
        assertEquals(3L, sets[0].keep.id)
        assertEquals(listOf(2L, 1L), sets[0].extra.map { it.id })
    }

    @Test
    fun otherVersionsAreNotDuplicates() = assertTrue(
        Duplicates.find(
            listOf(song(1, "Levels"), song(2, "Levels (Live)"), song(3, "Levels", sec = 340), song(4, "Levels", artist = "Someone Else"), song(5, "Levels - Remix")),
        ).isEmpty(),
    )

    @Test
    fun accentsAndTrackNumbersDontMatter() =
        assertEquals(1, Duplicates.find(listOf(song(1, "03 - Déjà Vu", "Beyoncé"), song(2, "Deja Vu", "Beyonce"))).size)

    @Test
    fun numbersInANameStay() = assertTrue(Duplicates.find(listOf(song(1, "7 Rings"), song(2, "Rings"))).isEmpty())
}
