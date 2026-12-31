package com.sonora.player.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class AlarmTest {
    private val india = ZoneId.of("Asia/Kolkata")
    // A Thursday.
    private fun at(day: Int, h: Int, m: Int, s: Int = 0, zone: ZoneId = india, month: Int = 12) = ZonedDateTime.of(2026, month, day, h, m, s, 0, zone)

    @Test
    fun ringsTodayOrTheNextChosenDay() {
        val weekdays = Alarm(on = true, hour = 7, minute = 30)
        assertEquals(at(31, 7, 30), weekdays.next(at(31, 6, 0)))
        // Already past, and exactly now, both mean tomorrow; Friday evening means Monday.
        assertEquals(at(31, 7, 30).plusDays(1), weekdays.next(at(31, 7, 30)))
        assertEquals(at(31, 7, 30).plusDays(4), weekdays.next(at(31, 9, 0).plusDays(1)))
        assertNull(weekdays.copy(on = false).next(at(31, 6, 0)))
    }

    @Test
    fun oneDayAWeekComesBackNextWeek() {
        val thursdays = Alarm(on = true, hour = 7, days = setOf(4))
        assertEquals(at(24, 7, 0), thursdays.next(at(17, 8, 0)))
    }

    @Test
    fun withoutDaysItRingsAtTheNextSuchTime() {
        val once = Alarm(on = true, hour = 7, days = emptySet())
        assertEquals(at(30, 7, 0), once.next(at(30, 6, 59, 59)))
        assertEquals(at(31, 7, 0), once.next(at(30, 7, 0, 1)))
    }

    @Test
    fun clockChangesKeepTheTimeOnTheClock() {
        val berlin = ZoneId.of("Europe/Berlin")
        val daily = Alarm(on = true, hour = 7, days = emptySet())
        // The night of 28-29 March 2026 is an hour short there.
        val next = daily.next(at(28, 23, 0, zone = berlin, month = 3))!!
        assertEquals(7, next.hour)
        assertEquals(7 * 3600L, java.time.Duration.between(at(28, 23, 0, zone = berlin, month = 3), next).seconds)
        // 02:30 doesn't exist that night: it rings right after the jump, not a day later.
        val skipped = daily.copy(hour = 2, minute = 30).next(at(28, 23, 0, zone = berlin, month = 3))!!
        assertEquals(29, skipped.dayOfMonth)
        assertEquals(3, skipped.hour)
    }

    @Test
    fun daysAndTimeLeftRead() {
        assertEquals("Once", Alarm.daysLine(emptySet()))
        assertEquals("Weekdays", Alarm.daysLine(setOf(5, 4, 3, 2, 1)))
        assertEquals("Weekends", Alarm.daysLine(setOf(7, 6)))
        assertEquals("Every day", Alarm.daysLine((1..7).toSet()))
        assertEquals("Mon, Sun", Alarm.daysLine(setOf(7, 1)))
        assertEquals("7 h 20 min", Alarm.span((7 * 60 + 20) * 60_000L))
        assertEquals("1 day 2 h", Alarm.span((26 * 60 + 5) * 60_000L))
        assertEquals("less than a minute", Alarm.span(59_000))
    }

    @Test
    fun fadeOnlyRisesAndEndsFull() {
        val steps = (0..100).map { Alarm.gain(it / 100f) }
        assertTrue(steps.first() in 0.001f..0.05f)
        assertTrue(steps.zipWithNext().all { (a, b) -> b > a })
        assertEquals(1f, steps.last(), 0.0001f)
        assertEquals(1f, Alarm.gain(3f), 0.0001f)
    }

    @Test
    fun survivesBeingSaved() {
        for (s in listOf(null, AlarmSound.Liked, AlarmSound.Playlist(4, "Morning"))) {
            val a = Alarm(true, 6, 45, setOf(2, 7), s, 10, 70)
            assertEquals(a, Alarm.fromJson(a.toJson()))
        }
        assertEquals(Alarm(), Alarm.fromJson(null))
        assertEquals(Alarm(), Alarm.fromJson("{broken"))
    }
}
