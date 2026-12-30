package com.sonora.player.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagsTest {
    private val file = mapOf(
        "TITLE" to arrayOf("Numb"), "ARTIST" to arrayOf("Linkin Park", "Jay-Z"), "ARTISTS" to arrayOf("Linkin Park", "Jay-Z"),
        "ALBUM" to arrayOf("Meteora"), "DATE" to arrayOf("2003-03-25"), "LYRICS" to arrayOf("…"), "TRACKNUMBER" to arrayOf("13/13"),
    )

    @Test fun readsWhatTheFileSays() {
        assertEquals(SongTags("Numb", "Linkin Park; Jay-Z", "Meteora", "", "2003"), Tags.read(file))
        assertEquals(SongTags(), Tags.read(emptyMap()))
        assertEquals("1999", Tags.read(mapOf("YEAR" to arrayOf("1999"))).year)
    }

    @Test fun findsTheYearInADate() {
        assertEquals("2004", Tags.year("29/11/2004"))
        assertEquals("2004", Tags.year("2004-11-29"))
        assertEquals("", Tags.year("20041129"))
        assertEquals("", Tags.year("unknown"))
    }

    @Test fun changesOnlyWhatWasEdited() {
        val out = Tags.apply(file, TagEdit(title = " Numb (Live) "))
        assertArrayEquals(arrayOf("Numb (Live)"), out["TITLE"])
        for (k in file.keys - "TITLE") assertArrayEquals(k, file[k], out[k])
        assertArrayEquals("the original is untouched", arrayOf("Numb"), file["TITLE"])
    }

    @Test fun aNewArtistReplacesTheListToo() {
        val out = Tags.apply(file, TagEdit(artist = "Linkin Park"))
        assertArrayEquals(arrayOf("Linkin Park"), out["ARTIST"])
        assertFalse("ARTISTS" in out)
    }

    @Test fun blankRemovesATag() {
        assertFalse("ALBUM" in Tags.apply(file, TagEdit(album = " ")))
    }

    @Test fun theFullDateOutlivesAnUnchangedYear() {
        assertArrayEquals(arrayOf("2003-03-25"), Tags.apply(file, TagEdit(year = "2003"))["DATE"])
        assertArrayEquals(arrayOf("2004"), Tags.apply(file, TagEdit(year = "2004"))["DATE"])
        val both = Tags.apply(file + ("YEAR" to arrayOf("2003")), TagEdit(year = "2004"))
        assertArrayEquals(arrayOf("2004"), both["YEAR"])
    }

    @Test fun onlyDifferencesAreWritten() {
        val was = Tags.read(file)
        assertTrue(Tags.changes(was, was, null).isEmpty)
        val e = Tags.changes(was, was.copy(album = "Meteora (Deluxe)", year = ""), null)
        assertNull(e.title); assertNull(e.artist)
        assertEquals("Meteora (Deluxe)", e.album)
        assertEquals("", e.year)
        assertFalse(Tags.changes(was, was, byteArrayOf(1)).isEmpty)
    }

    @Test fun anAlbumShowsWhatItsSongsShare() {
        val a = SongTags("One", "A", "Record", "A", "2001")
        assertEquals(SongTags("", "", "Record", "A", "2001"), Tags.common(listOf(a, a.copy(title = "Two", artist = "A; B"))))
    }

    private fun frame(id: String, text: String) =
        id.toByteArray() + byteArrayOf(0, 0, 0, (text.length + 1).toByte(), 0, 0, 3) + text.toByteArray()

    private fun id3(version: Int, padding: Int, vararg frames: ByteArray): ByteArray {
        val body = frames.fold(ByteArray(0)) { a, f -> a + f } + ByteArray(padding)
        return "ID3".toByteArray() + byteArrayOf(version.toByte(), 0, 0, 0, 0, (body.size shr 7).toByte(), (body.size and 127).toByte()) + body
    }

    @Test fun anMp3YearIsWrittenUnderBothNames() {
        val title = frame("TIT2", "Numb")
        val date = frame("TDRC", "2003-03-25")
        val year = "TYER".toByteArray() + byteArrayOf(0, 0, 0, 5, 0, 0, 0) + "2003".toByteArray()
        // Into the empty room when there is some, so the tag stays the same size.
        val roomy = id3(4, 100, title, date)
        assertArrayEquals(id3(4, 100 - year.size, title, date, year), Id3Year.fix(roomy))
        assertEquals(roomy.size, Id3Year.fix(roomy)!!.size)
        // Grown when there is none.
        val tight = Id3Year.fix(id3(4, 0, title, date))!!
        assertArrayEquals(id3(4, 0, title, date, year), tight)
        assertEquals(tight.size, Id3Year.size(tight))
        assertNull("nothing left to do", Id3Year.fix(tight))
    }

    @Test fun anOldMp3YearFollowsTheNewOne() {
        val stale = id3(4, 40, frame("TYER", "1999"), frame("TDRC", "2004"))
        assertTrue(String(Id3Year.fix(stale)!!, Charsets.ISO_8859_1).let { "1999" !in it && "TYER" in it })
        assertFalse("removed with the date", "TYER" in String(Id3Year.fix(id3(4, 40, frame("TYER", "1999")))!!, Charsets.ISO_8859_1))
    }

    @Test fun otherTagsAreLeftAlone() {
        assertNull(Id3Year.fix(id3(3, 10, frame("TDRC", "2004"))))
        assertNull(Id3Year.fix(id3(4, 10, frame("TIT2", "Numb"))))
        assertNull(Id3Year.fix("fLaC but not an mp3".toByteArray()))
        assertNull("cut short", Id3Year.fix(id3(4, 100, frame("TDRC", "2004")).copyOf(30)))
    }

    @Test fun aFileNeverTurnsIntoAnotherKind() {
        fun b(s: String) = s.toByteArray(Charsets.ISO_8859_1)
        assertTrue(Tags.sameFormat(b("fLaC\u0000\u0000"), b("fLaC\u0080\u0001")))
        assertFalse("an MP3's tag in front of a FLAC", Tags.sameFormat(b("fLaC\u0000\u0000"), b("ID3\u0004\u0000")))
        assertTrue("an MP3 may gain its first tag", Tags.sameFormat(b("\u00ff\u00fb\u0090\u00c4"), b("ID3\u0004\u0000")))
        assertTrue(Tags.sameFormat(b("\u0000\u0000\u0000\u0020ftypM4A "), b("\u0000\u0000\u0000\u001cftypM4A ")))
        assertFalse(Tags.sameFormat(b("OggS\u0000"), b("RIFF\u0000")))
    }

    @Test fun yearIsFourDigitsOrNothing() {
        assertTrue(Tags.yearOk("")); assertTrue(Tags.yearOk(" 1999 "))
        assertFalse(Tags.yearOk("99")); assertFalse(Tags.yearOk("19999"))
    }
}
