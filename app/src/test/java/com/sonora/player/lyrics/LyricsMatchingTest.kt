package com.sonora.player.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsMatchingTest {

    @Test fun titleVariantsDropStreamingNoise() {
        val v = LyricsRepository.titleVariants("Queen - Bohemian Rhapsody (Official Video Remastered)", "Queen")
        assertEquals("Bohemian Rhapsody", v.last())
    }

    @Test fun titleVariantsDropRemasterAndTrackNumber() {
        assertTrue("Bohemian Rhapsody" in LyricsRepository.titleVariants("Bohemian Rhapsody (Remastered 2011)", "Queen"))
        assertTrue("Paper Boats" in LyricsRepository.titleVariants("03 - Paper Boats", "Aarav Sen"))
    }

    @Test fun artistVariantsSplitCollaborations() {
        assertEquals(listOf("Mira Kaul", "Aarav Sen"), LyricsRepository.artistVariants("Mira Kaul feat. Aarav Sen"))
        assertEquals(listOf("Arijit Singh"), LyricsRepository.artistVariants("Arijit Singh - Topic"))
        assertEquals(emptyList<String>(), LyricsRepository.artistVariants("<unknown>"))
    }

    @Test fun similarAllowsSmallDifferences() {
        val n = LyricsRepository.Companion::norm
        assertTrue(LyricsRepository.similar(n("Dont Start Now"), n("Don't Start Now")))
        assertTrue(LyricsRepository.similar(n("Tum Hi Ho"), n("Tum Hi Ho (From Aashiqui 2)")))
        assertTrue(LyricsRepository.similar(n("Seniorita"), n("Señorita")))
        assertFalse(LyricsRepository.similar(n("Yellow"), n("Hello")))
        assertFalse(LyricsRepository.similar(n("Hero"), n("Heroes and Villains")))
    }

    @Test fun aTitleAloneIsNotEnough() {
        assertTrue(LyricsRepository.sameWithoutArtist(exactTitle = true, diff = 1.0))
        assertFalse("another song of that name", LyricsRepository.sameWithoutArtist(exactTitle = true, diff = 14.0))
        assertFalse("length unknown", LyricsRepository.sameWithoutArtist(exactTitle = true, diff = Double.NaN))
        assertFalse(LyricsRepository.sameWithoutArtist(exactTitle = false, diff = 0.0))
    }

    @Test fun lastTimeIsTheLatestStamp() {
        val lrc = "[ar:Someone]\n[00:12.50]one\n[03:05.20]two\n[01:00.00]three"
        assertEquals(185_200L, LrcParser.lastTimeMs(lrc))
        assertEquals(null, LrcParser.lastTimeMs("plain words only"))
    }

    @Test fun instrumentalMarkerParses() {
        val l = LrcParser.parse(LrcParser.INSTRUMENTAL, "LRCLIB")
        assertTrue(l.instrumental)
        assertTrue(l.lines.isEmpty())
    }

    @Test fun enhancedLrcKeepsWordTimings() {
        val l = LrcParser.parse("[00:10.00]<00:10.00>Hello <00:10.80>there", "test")
        assertEquals(listOf(10_000L, 10_800L), l.lines.single().words.map { it.startMs })
        assertEquals("Hello there", l.lines.single().text)
    }

    @Test fun offsetTagShiftsTheCurrentLine() {
        val l = LrcParser.parse("[offset:500]\n[00:10.00]a\n[00:20.00]b", "test")
        assertEquals(0, l.indexAt(9_600)) // half a second early, as the tag asks
        assertEquals(-1, l.indexAt(9_400))
    }
}
