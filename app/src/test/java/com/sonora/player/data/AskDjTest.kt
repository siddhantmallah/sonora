package com.sonora.player.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AskDjTest {
    @Test fun readsTheDjsPlaylist() {
        val m = AskDj.parse(JSONObject("""{"title":"Haldi morning","line":"Bright and silly.","energy":0.8,
            "songs":[{"t":"London Thumakda","a":"Labh Janjua"},{"t":"","a":"nobody"},{"t":"Gallan Goodiyaan","a":"Shankar Mahadevan"}],
            "searches":["haldi songs",""]}"""))
        assertEquals("Haldi morning", m.title)
        assertEquals(listOf("London Thumakda", "Gallan Goodiyaan"), m.songs.map { it.title })
        assertEquals(listOf("haldi songs"), m.searches)
        assertEquals(0.8f, m.energy, 0.001f)
    }

    @Test fun noSongsIsAnError() {
        assertThrows(DjException::class.java) { AskDj.parse(JSONObject("""{"title":"x","songs":[]}""")) }
    }
}
