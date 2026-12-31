package com.sonora.player.data

import com.sonora.player.youtube.YtIds
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OnlineExtrasTest {
    @Test
    fun newReleasesPickTheRightArtist() {
        val body = """{"results":[{"artistName":"Raja Kumar","artistId":1},{"artistName":"RAJA KUMARI","artistId":2}]}"""
        assertEquals(2L, NewReleases.pickArtist(body, "Raja Kumari"))
        assertEquals(0L, NewReleases.pickArtist(body, "Raja"))
    }

    @Test
    fun newReleasesKeepOnlyTheirOwnAndOnce() {
        fun c(id: Int, artist: Int, name: String, date: String) =
            """{"wrapperType":"collection","collectionId":$id,"artistId":$artist,"artistName":"A","collectionName":"$name","releaseDate":"${date}T08:00:00Z","trackCount":3,"artworkUrl100":"https://x/100x100bb.jpg"}"""
        val body = """{"results":[{"wrapperType":"artist","artistId":7},${c(1, 7, "Sun - Single", "2026-12-01")},${c(2, 7, "Sun", "2026-12-01")},${c(3, 9, "Guest", "2026-12-02")},${c(4, 7, "Moon - EP", "2026-12-20")}]}"""
        val l = NewReleases.tidy(NewReleases.parse(body, setOf(7)))
        assertEquals(listOf("Moon", "Sun"), l.map { it.title })
        assertEquals(LocalDate.of(2026, 12, 20), l[0].date)
        assertEquals("https://x/600x600bb.jpg", l[0].art)
    }

    @Test
    fun concertsNearYouOnly() {
        fun e(id: Int, la: Double, lo: Double) = """{"id":"$id","datetime":"2027-01-10T20:00:00","url":"https://b/$id","venue":{"name":"Hall","city":"C","latitude":"$la","longitude":"$lo"}}"""
        val near = Concerts.parse("[${e(1, 19.2, 72.9)},${e(2, 28.6, 77.2)},{\"id\":\"3\"}]", "A", null, 19.07, 72.87)
        assertEquals(listOf("1"), near.map { it.id })
        assertEquals(1150.0, Concerts.distance(19.07, 72.87, 28.61, 77.21), 30.0)
        assertTrue(Concerts.parse("{\"error\":1}", "A", null, 0.0, 0.0).isEmpty())
    }

    @Test
    fun soundCloudIds() {
        val id = YtIds.soundCloud("https://soundcloud.com/bloomedm/cookie-beats_2?utm=1")!!
        assertEquals("sc~bloomedm~cookie-beats_2", id)
        assertEquals("https://soundcloud.com/bloomedm/cookie-beats_2", YtIds.link(id))
        assertTrue(YtIds.isSoundCloud(YtIds.videoId(YtIds.mediaId(id))))
        assertNull(YtIds.soundCloud("https://soundcloud.com/bloomedm/sets/an-album"))
        assertFalse(YtIds.isSoundCloud("dQw4w9WgXcQ"))
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", YtIds.link("dQw4w9WgXcQ"))
    }

    @Test
    fun hostTellsGuestsOnlyWhatChanged() {
        val s = Together.Sent("a", true, 10_000, 0)
        assertFalse(s.stale("a", true, 15_100, 5_000))
        assertTrue("a jump", s.stale("a", true, 40_000, 5_000))
        assertTrue("a pause", s.stale("a", false, 15_000, 5_000))
        assertTrue("another song", s.stale("b", true, 0, 5_000))
        assertTrue("half a minute", s.stale("a", true, 41_000, 31_000))
        assertFalse("paused stays put", Together.Sent("a", false, 10_000, 0).stale("a", false, 10_000, 20_000))
    }

    @Test
    fun guestsFollowTheHost() {
        val room = RoomNow("Sid", SharedSong("t", "a"), 10_000, true, 2_000)
        assertEquals(12_000L, room.here)
        assertFalse(Together.drifted(12_900, room, true))
        assertTrue(Together.drifted(15_000, room, true))
        assertFalse(Together.drifted(15_000, room, false))
        assertEquals(10_000L, room.copy(playing = false).here)
    }

    @Test
    fun codesFromLinksAndTyping() {
        assertEquals("ABC234", Together.code(" abc 234 ", 6))
        assertEquals("ABC234", Together.code("https://radioly.in/r/ABC234", 6))
        assertEquals("ABCDEFGH2345", Together.code("https://radioly.in/l/ABCDEFGH2345", 12))
        assertNull(Together.code("abc", 6))
        assertNull(Together.code("https://radioly.in/", 12))
    }

    @Test
    fun sharedListsReadBack() {
        val l = Cloud.parseList(JSONObject("""{"code":"C","name":"N","songs":[{"k":"1","t":"A","a":"B","id":"yt:x","dur":5,"by":"P"},{"k":"2"}]}"""))
        assertEquals(listOf(SharedSong("A", "B", "yt:x", "", 5, "1", "P")), l.songs)
    }
}
