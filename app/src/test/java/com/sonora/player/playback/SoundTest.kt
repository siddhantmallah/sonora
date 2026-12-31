package com.sonora.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SoundTest {
    private val flat = SoundProfile()
    private val loud = SoundProfile(eq = true, bands = listOf(300, 0, -200), bass = 500)

    @Test
    fun eachOutputKeepsItsOwnSound() {
        val s = ProfileSwitch(emptyMap())
        assertNull(s.update("Phone speaker", flat))
        assertNull(s.update("Buds", flat))
        assertNull(s.update("Buds", loud))
        assertEquals(flat, s.update("Phone speaker", loud))
        // The buds' sound is still in the settings for a moment: it mustn't be saved for the speaker.
        assertNull(s.update("Phone speaker", loud))
        assertEquals(flat, s.profiles["Phone speaker"])
        assertNull(s.update("Phone speaker", flat))
        assertEquals(loud, s.update("Buds", flat))
    }

    @Test
    fun profileComesBackFromJson() = assertEquals(loud, SoundProfile.fromJson(loud.toJson()))

    @Test
    fun aWeekAtTheSafeLevelIsOneWeeksDose() {
        assertEquals(1f, SafeListening.dose(80f, 40 * 3600f), 0.001f)
        assertEquals(1f, SafeListening.dose(83f, 20 * 3600f), 0.001f)
        assertEquals(0f, SafeListening.dose(45f, 3600f), 0f)
    }

    @Test
    fun fullLoudnessBelowTheTopIsNotBelieved() {
        // Bluetooth headphones with their own volume: Android says 0 dB at every step.
        assertEquals(-23.3f, SafeListening.attenuation(8, 15, 0f), 0.1f)
        assertEquals(-23.3f, SafeListening.attenuation(8, 15, null), 0.1f)
        assertEquals(-18f, SafeListening.attenuation(8, 15, -18f), 0f)
        assertEquals(0f, SafeListening.attenuation(15, 15, 0f), 0f)
        // An hour at about half volume is a small part of the week, not most of it.
        val hour = SafeListening.dose(SafeListening.level(SafeListening.attenuation(8, 15, 0f)), 3600f)
        assertTrue(hour < 0.03f)
    }

    @Test
    fun weekHasSevenDaysEndingToday() {
        val today = LocalDate.of(2026, 12, 31)
        val w = SafeListening.week(mapOf(today to HearingDay(10f, 0.1f), today.minusDays(9) to HearingDay(99f, 1f)), today)
        assertEquals(7, w.size)
        assertEquals(10f, w.last().second.minutes, 0f)
        assertEquals(10.0, w.sumOf { it.second.minutes.toDouble() }, 0.001)
    }
}
