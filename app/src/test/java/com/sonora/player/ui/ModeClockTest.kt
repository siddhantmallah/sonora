package com.sonora.player.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeClockTest {
    private val tabata = GymPlan("Tabata", 20, 10, 8)

    @Test
    fun workoutRunsThroughReadyWorkRestAndDone() {
        fun at(sec: Double) = tabata.at((sec * 1000).toLong())
        assertEquals(GymMoment(GymPhase.READY, 5_000, 5_000, 1), at(0.0))
        assertEquals(GymMoment(GymPhase.WORK, 20_000, 20_000, 1), at(5.0))
        assertEquals(1, at(24.5).seconds)
        assertEquals(GymMoment(GymPhase.REST, 10_000, 10_000, 1), at(25.0))
        assertEquals(GymMoment(GymPhase.WORK, 20_000, 20_000, 2), at(35.0))
        // Eight sets of work and seven rests: the last set isn't followed by one.
        val end = 5.0 + 8 * 20 + 7 * 10
        assertEquals(GymPhase.WORK, at(end - 0.1).phase)
        assertEquals(GymPhase.DONE, at(end).phase)
        assertEquals(GymPhase.DONE, at(end + 500).phase)
    }

    @Test
    fun endlessPlanKeepsCounting() {
        val m = GymPlan("40/20", 40, 20, 0).at(5_000L + 100 * 60_000L)
        assertEquals(GymPhase.WORK, m.phase)
        assertEquals(101, m.round)
        assertEquals(1f, m.fraction, 0.0001f)
    }

    @Test
    fun focusBlocksAlternate() {
        val min = 60_000L
        assertEquals(0, FocusBlock.at(0).index)
        assertEquals(0, FocusBlock.at(25 * min - 1).index)
        assertEquals(1, FocusBlock.at(25 * min).index)
        assertEquals(2, FocusBlock.at(30 * min).index)
        assertEquals(55 * min, FocusBlock(3).offsetMs)
        assertEquals(60 * min, FocusBlock(4).offsetMs)
        assertTrue(!FocusBlock(3).focus)
    }

    @Test
    fun clockPausesSkipsAndStartsOverWhenStale() {
        val c = ModeClock()
        c.open(1_000, 60_000)
        assertEquals(4_000, c.elapsed(5_000))
        c.toggle(5_000)
        assertEquals(4_000, c.elapsed(50_000))
        c.open(50_000, 60_000)
        assertEquals("coming back leaves it as it was", 4_000, c.elapsed(50_000))
        c.toggle(50_000)
        c.skip(10_000)
        assertEquals(15_000, c.elapsed(51_000))
        c.open(500_000, 60_000)
        assertEquals(0, c.elapsed(500_000))
    }

    @Test
    fun sleepLineDragsInFives() {
        assertEquals(0, SleepLine.drag(0f, 0.2f))
        assertEquals(90, SleepLine.drag(0f, -0.9f))
        val span = SleepLine.yOf(0f) - SleepLine.yOf(90f)
        assertEquals(45, SleepLine.drag(0f, -span / 2))
        assertEquals(30, SleepLine.drag(33f, span * 3f / 90f))
        assertEquals(1, minutesLeft(1))
        assertEquals(18, minutesLeft(18 * 60_000L))
    }

    @Test
    fun videoStillsHaveALargeVersion() {
        assertEquals("https://i.ytimg.com/vi/abc-DEF_123/maxresdefault.jpg", largeStill("https://i.ytimg.com/vi/abc-DEF_123/hqdefault.jpg?sqp=x&rs=y"))
        assertEquals(null, largeStill("https://lh3.googleusercontent.com/abc=w1200-h1200-l90-rj"))
    }

    @Test
    fun onlySmallVideoStillsHaveBars() {
        fun bars(u: String) = com.sonora.player.ui.components.hasBars(u)
        assertTrue(bars("https://i.ytimg.com/vi/abc-DEF_123/hqdefault.jpg?sqp=x"))
        assertTrue(!bars("https://i.ytimg.com/vi/abc-DEF_123/maxresdefault.jpg"))
        assertTrue(!bars("https://i.ytimg.com/vi/abc-DEF_123/mqdefault.jpg"))
        assertTrue(!bars("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj"))
    }
}
