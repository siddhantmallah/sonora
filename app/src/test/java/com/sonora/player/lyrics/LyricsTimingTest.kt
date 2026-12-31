package com.sonora.player.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTimingTest {
    private fun l(vararg ms: Long?) = ms.mapIndexed { i, m -> TimedLine("line $i", m) }

    @Test
    fun markingClearsTimesThatCannotBe() {
        val out = LyricsTiming.mark(l(1000, 9000, null, 4000, 12000), 2, 5000)
        assertEquals(listOf(1000L, null, 5000L, null, 12000L), out.map { it.ms })
    }

    @Test
    fun nudgeStaysBetweenItsNeighbours() {
        assertEquals(3000L, LyricsTiming.nudge(l(1000, 2900, 3000), 1, 500)[1].ms)
        assertEquals(0L, LyricsTiming.nudge(l(50, 2900), 0, -100)[0].ms)
        assertNull(LyricsTiming.nudge(l(null, 2900), 0, 100)[0].ms)
    }

    @Test
    fun savedTextReadsBackInOrder() {
        val lrc = LyricsTiming.toLrc(l(1000, null, null, 7000, null), 10_000)
        val back = LrcParser.parse(lrc, "x")
        assertTrue(back.synced)
        assertEquals(listOf(1000L, 3000L, 5000L, 7000L, 8500L), back.lines.map { it.timeMs })
        assertEquals("line 4", back.lines.last().text)
    }

    @Test
    fun beginsAtTheNextLineToBeSung() {
        val s = l(1000, 5000, 9000)
        assertEquals(0, LyricsTiming.next(s, 0)); assertEquals(2, LyricsTiming.next(s, 5001)); assertEquals(2, LyricsTiming.next(s, 60_000))
        assertEquals("nothing timed yet", 0, LyricsTiming.next(l(null, null), 4000))
    }

    @Test
    fun startsFromRealTimesOnly() {
        val synced = LrcParser.parse("[00:10.00]a\n[00:12.00]\n[00:14.00]b", "x", 500)
        assertEquals(listOf(9500L, 13500L), LyricsTiming.start(synced).map { it.ms })
        assertEquals(listOf(null, null), LyricsTiming.start(LrcParser.parse("a\nb", "x")).map { it.ms })
    }
}
