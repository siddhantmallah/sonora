package com.sonora.player.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricSourcesTest {

    @Test
    fun `drops the title line and credits KuGou puts first`() {
        val raw = "\uFEFF[id:\$00000000]\n[ar:Linkin Park]\n[offset:0]\n" +
            "[00:00.00]Linkin\u00A0Park - Numb\n[00:11.09]Written by\u00A0Linkin Park\n" +
            "[00:22.19]First real line\n[00:25.87]Second real line"
        val out = LyricSources.tidy(raw, "Numb", "Linkin Park")
        assertTrue(out.startsWith("[id:"))
        assertEquals(listOf("[00:22.19]First real line", "[00:25.87]Second real line"), out.lines().filter { it.startsWith("[00") })
    }

    @Test
    fun `drops NetEase's writer and composer lines`() {
        val raw = "[00:00.000] 作词 : Somebody\n[00:01.000] 作曲 : Somebody Else\n[00:12.00]A line that stays\n[00:15.00]Produced by nobody stays out"
        assertEquals("[00:12.00]A line that stays", LyricSources.tidy(raw, "Song", "Artist"))
    }

    @Test
    fun `keeps an ordinary line that has a colon in it`() {
        val raw = "[00:12.00]She said: stay\n[00:15.00]Written in the stars"
        assertEquals(raw, LyricSources.tidy(raw, "Song", "Artist"))
    }
}
