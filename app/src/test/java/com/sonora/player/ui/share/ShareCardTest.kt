package com.sonora.player.ui.share

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareCardTest {
    @Test
    fun cardKeepsTheCoversColourAndWhiteTypeReadsOnIt() {
        for (h in 0..350 step 10) for (s in listOf(0.28f, 0.6f)) {
            val c = cardColour(Color.hsv(h.toFloat(), s, 1f))
            val contrast = 1.05f / (c.luminance() + 0.05f)
            assertTrue("hue $h: $contrast", contrast >= 5f)
            assertTrue("hue $h is a colour", maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue) > 0.15f)
        }
        assertEquals("no colour in the cover", Color(0xFF2C2C2E), cardColour(Color.White))
    }

    @Test
    fun linesStayTogetherAndNeverMoreThanFit() {
        assertEquals(2 to 4, pick(4, 2, 3))
        assertEquals(1 to 3, pick(1, 2, 3))
        assertEquals(2 to 2, pick(3, 2, 3))
        assertEquals(3 to 3, pick(2, 2, 3))
        assertEquals(2 to 2, pick(2, 2, 2))
        assertEquals("starts again past five", 5 to 5, pick(5, 0, 4))
        assertEquals("starts again elsewhere", 9 to 9, pick(9, 2, 3))
    }
}
