package com.sonora.player.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RomanizeTest {
    private fun r(s: String) = Romanize.line(s)

    @Test
    fun hindiAsPeopleTypeIt() {
        assertEquals("tum hi ho", r("तुम ही हो"))
        assertEquals("dhadkan", r("धड़कन"))
        assertEquals("samajh", r("समझ"))
        assertEquals("karna", r("करना"))
        assertEquals("mera dil bhi kitna paagal hai", r("मेरा दिल भी कितना पागल है"))
        assertEquals("zindagi", r("ज़िंदगी"))
        assertEquals("pyaar", r("प्यार"))
        assertEquals("mitra", r("मित्र"))
        assertEquals("gyaan", r("ज्ञान"))
        assertEquals("main hoon", r("मैं हूँ"))
        assertEquals("na", r("न"))
    }

    @Test
    fun otherIndianScripts() {
        assertEquals("sat sree akaal", r("ਸਤ ਸ੍ਰੀ ਅਕਾਲ"))
        assertEquals("nenu", r("నేను"))
    }

    @Test
    fun mixedLinesKeepTheirEnglish() = assertEquals("I love you, meri jaan!", r("I love you, मेरी जान!"))

    @Test
    fun latinIsLeftAlone() {
        assertNull(r("Tum hi ho"))
        assertNull(r("Beyoncé, ça va?"))
        assertFalse(Romanize.needed("Tum hi ho"))
        assertTrue(Romanize.needed("तुम ही हो, baby"))
    }
}
