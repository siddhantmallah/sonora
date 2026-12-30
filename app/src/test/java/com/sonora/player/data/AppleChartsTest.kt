package com.sonora.player.data

import com.sonora.player.youtube.YtRef
import com.sonora.player.youtube.YtSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppleChartsTest {
    private fun song(id: String, title: String, artist: String, video: Boolean = false) =
        YtSong(id, title, listOf(YtRef(artist, null)), null, 200, null, video)

    @Test
    fun `reads names, artists and bigger artwork from the feed`() {
        val body = """{"feed":{"results":[
            {"name":"Ashke","artistName":"Karan Aujla & MXRCI","artworkUrl100":"https://x.test/a/100x100bb.jpg"},
            {"name":"Area 51 - EP","artistName":"Cheema Y","artworkUrl100":""},
            {"name":"","artistName":"Nobody"}]}}"""
        assertEquals(
            listOf(ChartEntry("Ashke", "Karan Aujla & MXRCI", "https://x.test/a/300x300bb.jpg"), ChartEntry("Area 51", "Cheema Y", null)),
            AppleCharts.parse(body),
        )
    }

    @Test
    fun `takes the result with the same title by one of the artists`() {
        val entry = ChartEntry("Ashke", "Karan Aujla & MXRCI", null)
        val results = listOf(song("1", "Ashke (Cover)", "Someone Else"), song("2", "Ashke", "Karan Aujla"), song("3", "Ashke", "MXRCI"))
        assertEquals("2", AppleCharts.match(entry, results)?.videoId)
    }

    @Test
    fun `leaves out a song it can't find for certain`() {
        val entry = ChartEntry("Ashke", "Karan Aujla", null)
        assertNull(AppleCharts.match(entry, listOf(song("1", "Another Song", "Karan Aujla"), song("2", "Ashke", "Tribute Band"))))
        assertNull(AppleCharts.match(entry, listOf(song("1", "Ashke", "Karan Aujla", video = true))))
    }
}
