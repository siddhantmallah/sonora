package com.sonora.player.data

import com.sonora.player.youtube.YtRef
import com.sonora.player.youtube.YtSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistImportTest {
    private fun yt(id: String, title: String, artist: String, secs: Int = 200, video: Boolean = false) =
        YtSong(id, title, listOf(YtRef(artist, null)), null, secs, null, video)

    private fun local(id: Long, title: String, artist: String, path: String, ms: Long = 200_000) =
        Song(id, title, artist, "Album", 1, 1, null, ms, 1, 2020, 0, path, "audio/mpeg", 1, 320, null)

    @Test
    fun `recognises playlist links, bare or inside a shared message`() {
        assertEquals(
            PlaylistLink.Spotify("playlist", "37i9dQZF1DXcBWIGoYBM5M"),
            PlaylistImport.link("Check out this playlist: https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123"),
        )
        assertEquals(PlaylistLink.Spotify("album", "4aawyAB9vmqN3uQ7FjRGTy"), PlaylistImport.link("https://open.spotify.com/intl-de/album/4aawyAB9vmqN3uQ7FjRGTy"))
        assertEquals(PlaylistLink.Spotify("playlist", "37i9dQZF1DXcBWIGoYBM5M"), PlaylistImport.link("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals(
            PlaylistLink.Apple("https://music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb"),
            PlaylistImport.link("https://music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb?l=en"),
        )
        assertEquals(PlaylistLink.YouTube("PLabcdefghij1234567890"), PlaylistImport.link("https://music.youtube.com/playlist?list=PLabcdefghij1234567890&si=x"))
        assertEquals(PlaylistLink.YouTube("PLabcdefghij1234567890"), PlaylistImport.link("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLabcdefghij1234567890"))
        assertEquals(PlaylistLink.Short("https://spotify.link/AbCdEf"), PlaylistImport.link("https://spotify.link/AbCdEf"))
    }

    @Test
    fun `leaves alone what is not a playlist`() {
        assertNull(PlaylistImport.link("https://open.spotify.com/track/3h5T5JypYU7huFiVYhv1dr"))
        assertNull(PlaylistImport.link("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        // A radio made on the spot from one song.
        assertNull(PlaylistImport.link("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMdQw4w9WgXcQ"))
        assertNull(PlaylistImport.link("just some words"))
    }

    @Test
    fun `reads a Spotify playlist page`() {
        val html = """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{
            "type":"playlist","name":"Road Trip","subtitle":"Asha","coverArt":{"sources":[{"url":"https://i.scdn.co/image/abc"}]},
            "trackList":[
              {"title":"BbY WOW","subtitle":"KAROL G,\u00a0Judeline,\u00a0rusowsky","duration":225834},
              {"title":"","subtitle":"Nobody","duration":1},
              {"title":"Houdini","subtitle":"Dua Lipa","duration":185000}]}}}}}}</script></html>"""
        val list = PlaylistImport.spotify(html, PlaylistLink.Spotify("playlist", "abc1234567890"))!!
        assertEquals("Spotify", list.source)
        assertEquals("spotify:abc1234567890", list.id)
        assertEquals("Road Trip", list.title)
        assertEquals("Asha", list.by)
        assertEquals("https://i.scdn.co/image/abc", list.art)
        assertEquals(listOf(ImportedTrack("BbY WOW", "KAROL G, Judeline, rusowsky", 225834), ImportedTrack("Houdini", "Dua Lipa", 185000)), list.tracks)
        assertEquals(false, list.capped)
        assertNull(PlaylistImport.spotify("<html>Page not found</html>", PlaylistLink.Spotify("playlist", "abc1234567890")))
    }

    @Test
    fun `reads an Apple Music playlist page`() {
        val html = """<script type="application/json" id="serialized-server-data">{"data":[{"data":{"sections":[
            {"id":"playlist-detail-header-section - pl.x","items":[{"id":"playlist-detail-header - pl.x","title":"Today's Hits",
              "subtitleLinks":[{"title":"Apple Music Hits"}],"artwork":{"dictionary":{"url":"https://is1-ssl.mzstatic.com/image/a/{w}x{h}{c}.{f}"}}}]},
            {"id":"track-list - pl.x","items":[
              {"id":"track-lockup - pl.x - 1","title":"Housewife","artistName":"Tate McRae","duration":208810},
              {"id":"track-lockup - pl.x - 2","title":"White Keys","artistName":"Dominic Fike","duration":144101}]}]}}]}</script>"""
        val list = PlaylistImport.apple(html, "https://music.apple.com/us/playlist/todays-hits/pl.x?l=en")!!
        assertEquals("apple:pl.x", list.id)
        assertEquals("Today's Hits", list.title)
        assertEquals("Apple Music Hits", list.by)
        assertEquals("https://is1-ssl.mzstatic.com/image/a/600x600bb.jpg", list.art)
        assertEquals(listOf(ImportedTrack("Housewife", "Tate McRae", 208810), ImportedTrack("White Keys", "Dominic Fike", 144101)), list.tracks)
    }

    @Test
    fun `reads an M3U file with and without song details`() {
        val text = "\uFEFF#EXTM3U\r\n#PLAYLIST:Gym\r\n#EXTINF:215,Dua Lipa - Houdini\r\n/storage/emulated/0/Music/Houdini.mp3\r\n" +
            "# a comment\r\n\r\nC:\\Music\\Daft Punk - One More Time.flac\r\nfile:///storage/emulated/0/Music/My%20Song.mp3\r\n"
        val list = PlaylistImport.m3u(text, "old name.m3u8")
        assertEquals("Gym", list.title)
        assertEquals(
            listOf(
                ImportedTrack("Houdini", "Dua Lipa", 215_000, "/storage/emulated/0/Music/Houdini.mp3"),
                ImportedTrack("One More Time", "Daft Punk", 0, "C:/Music/Daft Punk - One More Time.flac"),
                ImportedTrack("My Song", "", 0, "/storage/emulated/0/Music/My Song.mp3"),
            ),
            list.tracks,
        )
        assertEquals("road trip", PlaylistImport.m3u("a.mp3", "/sdcard/road trip.m3u").title)
    }

    @Test
    fun `writes an M3U file it can read back`() {
        val songs = listOf(local(1, "Houdini", "Dua Lipa", "/storage/emulated/0/Music/Houdini.mp3", 215_000))
        val text = PlaylistImport.toM3u("Gym", songs)
        assertTrue(text.startsWith("#EXTM3U\n"))
        val back = PlaylistImport.m3u(text, "x.m3u")
        assertEquals("Gym", back.title)
        assertEquals(listOf(ImportedTrack("Houdini", "Dua Lipa", 215_000, "/storage/emulated/0/Music/Houdini.mp3")), back.tracks)
    }

    @Test
    fun `finds the same song online, by artist or by length`() {
        val track = ImportedTrack("Houdini", "Dua Lipa", 185_000)
        assertEquals("2", PlaylistImport.match(track, listOf(yt("1", "Houdini", "Eminem", 227), yt("2", "Houdini", "Dua Lipa", 186)))?.videoId)
        // Credited differently, but the same title at the same length.
        assertEquals("3", PlaylistImport.match(track, listOf(yt("3", "Houdini (Extended)", "Various Artists", 184)))?.videoId)
        assertNull(PlaylistImport.match(track, listOf(yt("4", "Houdini", "Eminem", 227), yt("5", "Houdini", "Dua Lipa", 186, video = true))))
        assertNull(PlaylistImport.match(ImportedTrack("Houdini", "Dua Lipa"), listOf(yt("4", "Houdini", "Eminem", 185))))
    }

    @Test
    fun `finds songs on the phone by path, file name, then title and artist`() {
        val songs = listOf(
            local(1, "Houdini", "Dua Lipa", "/storage/emulated/0/Music/Houdini.mp3"),
            local(2, "One More Time", "Daft Punk", "/storage/emulated/0/Music/Daft Punk - One More Time.flac"),
            local(3, "Levitating", "Dua Lipa", "/storage/emulated/0/Music/03 track.mp3"),
        )
        val found = PlaylistImport.matchLocal(
            listOf(
                ImportedTrack("anything", "", 0, "/storage/emulated/0/Music/Houdini.mp3"),
                ImportedTrack("One More Time", "Daft Punk", 0, "C:/Music/Daft Punk - One More Time.flac"),
                ImportedTrack("Levitating", "Dua Lipa feat. DaBaby"),
                ImportedTrack("Not Here", "Nobody"),
            ),
            songs,
        ).map { it.second?.id }
        assertEquals(listOf(1L, 2L, 3L, null), found)
    }
}
