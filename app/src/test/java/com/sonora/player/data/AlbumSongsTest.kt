package com.sonora.player.data

import com.sonora.player.youtube.YtPage
import com.sonora.player.youtube.YtRef
import com.sonora.player.youtube.YtShelf
import com.sonora.player.youtube.YtSong
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumSongsTest {
    private fun song(artists: List<YtRef> = emptyList(), album: YtRef? = null, thumb: String? = null) =
        YtSong("v", "Brownie", artists, album, 120, thumb)

    private fun page(vararg s: YtSong, subtitle: String? = "Cheema Y & Gur Sidhu • Album • 2026 • 10 songs") =
        YtPage("Area 51", subtitle, "cover", shelves = listOf(YtShelf("", s.toList())))

    @Test fun bareRowsTakeTheAlbumsArtistNameAndCover() {
        val s = page(song()).albumFilledIn("MPRE1").allSongs.single()
        assertEquals("Cheema Y & Gur Sidhu", s.artistNames)
        assertEquals(YtRef("Area 51", "MPRE1"), s.album)
        assertEquals("cover", s.thumbnail)
    }

    @Test fun whatARowSaysItselfIsKept() {
        val own = song(listOf(YtRef("Guest", "UC1")), YtRef("Other", "MPRE2"), "own")
        assertEquals(own, page(own).albumFilledIn("MPRE1").allSongs.single())
    }

    @Test fun kindBeforeTheArtistIsSkipped() {
        assertEquals("Wham!", page(song(), subtitle = "Single • Wham! • 1984").albumFilledIn("MPRE1").allSongs.single().artistNames)
        assertEquals("YouTube Music", page(song(), subtitle = null).albumFilledIn("MPRE1").allSongs.single().artistNames)
    }
}
