package com.sonora.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PastQueuesTest {
    private fun queue(vararg ids: String, index: Int = 0, at: Long = 0, byHand: Boolean = false) =
        PastQueue(ids.toList(), ids.map { "Song $it" }, index, 42_000, "Song ${ids[index]}", null, at, byHand)

    @Test
    fun keepsAQueueOnlyWhenSomethingIsLost() {
        val album = listOf("1", "2", "3")
        fun keep(old: List<String>, base: List<String>, new: List<String>, byHand: Boolean = false) = PastQueues.worthKeeping(old, base, new, byHand)
        assertTrue(keep(album, album, listOf("8", "9")))
        // Another song of the same album, also after autoplay added to it, or shuffled.
        assertFalse(keep(album, album, album))
        assertFalse(keep(album + listOf("yt1", "yt2"), album, album))
        assertFalse(keep(listOf("3", "1", "2"), emptyList(), album))
        // The same album, but you'd added a song to it.
        assertTrue(keep(album + "7", album, album, byHand = true))
        assertFalse(keep(listOf("1"), listOf("1"), listOf("2")))
        assertFalse(keep(emptyList(), emptyList(), album))
    }

    @Test
    fun listHoldsTheNewestFiveWithoutRepeats() {
        var l = emptyList<PastQueue>()
        for (i in 1..7) l = PastQueues.add(l, queue("a$i", "b$i", at = i.toLong()))
        assertEquals(listOf(7L, 6L, 5L, 4L, 3L), l.map { it.savedAt })
        l = PastQueues.add(l, queue("a5", "b5", at = 9))
        assertEquals(listOf(9L, 7L, 6L, 4L, 3L), l.map { it.savedAt })
    }

    @Test
    fun comesBackWhereItWas() {
        val q = queue("1", "2", "3", index = 1)
        assertEquals(Triple(listOf("1", "2", "3"), 1, 42_000L), PastQueues.playable(q) { id, _ -> id })
        // A song before it was deleted: still the same song, same place.
        assertEquals(Triple(listOf("2", "3"), 0, 42_000L), PastQueues.playable(q) { id, _ -> id.takeIf { it != "1" } })
        // The song itself was deleted: the next one, from its start.
        assertEquals(Triple(listOf("1", "3"), 1, 0L), PastQueues.playable(q) { id, _ -> id.takeIf { it != "2" } })
        assertEquals(Triple(listOf("1", "2"), 1, 0L), PastQueues.playable(queue("1", "2", "3", index = 2)) { id, _ -> id.takeIf { it != "3" } })
        assertNull(PastQueues.playable(q) { _, _ -> null as String? })
    }

    @Test
    fun survivesBeingSaved() {
        val station = """{"uuid":"u-1","name":"Radio \"Eins\"","url":"http://x/1"}"""
        val list = listOf(
            queue("1", "ytm:x", index = 1, at = 5, byHand = true).copy(art = "content://a/1"),
            queue("radio:u-1", "pod:e", at = 4).copy(details = mapOf("radio:u-1" to station, "pod:e" to "{}")),
        )
        assertEquals(list, PastQueues.parse(PastQueues.format(list)))
    }

    @Test
    fun onlySongsWithANameCarryIt() {
        val o = org.json.JSONObject(QueueDetails.song("yt:abc", "Shots", "LMFAO", null)!!)
        assertEquals("Shots", o.getString("t"))
        assertEquals("LMFAO", o.getString("a"))
        assertFalse(o.has("art"))
        assertNull(QueueDetails.song("yt:abc", "", "LMFAO", null))
        assertNull(QueueDetails.song("12", "On the phone", null, null))
    }

    @Test
    fun readsQueuesSavedBeforeStationsHadDetails() {
        val old = """[{"ids":["radio:u-1","2"],"titles":["A","B"],"index":0,"position":0,"title":"A","at":1,"byHand":false}]"""
        assertEquals(emptyMap<String, String>(), PastQueues.parse(old).single().details)
    }
}
