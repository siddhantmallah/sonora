package com.sonora.player.data

import com.sonora.player.ui.screens.ean13Bars
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeTest {
    private fun bits(code: String) = ean13Bars(code)!!.joinToString("") { if (it) "1" else "0" }

    @Test
    fun `an EAN-13 is 95 modules between its guards`() {
        val b = bits("5901234123457")
        assertEquals(95, b.length)
        assertEquals("101", b.take(3))
        assertEquals("01010", b.substring(45, 50))
        assertEquals("101", b.takeLast(3))
        // First digit 5 sets the left half's pattern (L G G L L G); its first number, 9, is drawn from the L set.
        assertEquals("0001011", b.substring(3, 10))
        // The last digit, 7, from the right-hand set.
        assertEquals("1000100", b.substring(85, 92))
    }

    @Test
    fun `a UPC is the same code with a zero in front, and anything else has no bars`() {
        assertArrayEquals(ean13Bars("0093624846222"), ean13Bars("093624846222"))
        assertNull(ean13Bars("12345"))
        assertNull(ean13Bars("09362484622X"))
    }

    @Test
    fun `takes the official release's barcode for the same title`() {
        val body = """{"releases":[
            {"title":"Meteora Live","barcode":"111111111111","status":"Official"},
            {"title":"Meteora","barcode":"","status":"Official"},
            {"title":"Meteora","barcode":"222222222222","status":"Bootleg"},
            {"title":"Meteora","barcode":"093624846222","status":"Official"}]}"""
        assertEquals("093624846222", MusicFactsRepository.pickBarcode(body, "Meteora"))
        assertNull(MusicFactsRepository.pickBarcode("""{"releases":[]}""", "Meteora"))
    }
}
