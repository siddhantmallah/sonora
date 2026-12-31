package com.sonora.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueListHeightTest {
    private val gaps = listOf(0, 0, 14, 20, 20, 20)
    private fun height(rows: Int, past: Int = 0, earlier: Int = 0, viewport: Int = 640) =
        queueListHeight(rows * 70, 440, viewport, listOf(67, 96, 52, past, earlier), gaps, bottom = 20, air = 6)

    /** How far the sheet scrolls with that list. */
    private fun scroll(list: Int, past: Int = 0, earlier: Int = 0) = 67 + 96 + 52 + past + earlier + 20 + list + 20 - 640

    @Test
    fun shortQueueFitsWhole() = assertEquals(210, height(3))

    @Test
    fun longQueueScrollsTheHeadingRightOut() = assertEquals(67 - 6, scroll(height(99)))

    @Test
    fun withEarlierItStopsAtAPart() {
        // Past the buttons: "Earlier" is at the top.
        assertEquals(67 + 96 + 52 + 20 - 6, scroll(height(99, earlier = 150), earlier = 150))
    }

    @Test
    fun tooFewRowsToGrowStaysPut() = assertEquals(0, scroll(height(6)))

    @Test
    fun sidewaysKeepsItsUsualHeight() = assertEquals(440, height(99, viewport = 200))
}
