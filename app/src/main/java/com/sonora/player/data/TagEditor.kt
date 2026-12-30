package com.sonora.player.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.kyant.taglib.Picture
import com.kyant.taglib.TagLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.resume

/** What a song's file says about it; blank where it says nothing. */
data class SongTags(
    val title: String = "", val artist: String = "", val album: String = "", val albumArtist: String = "", val year: String = "",
)

/** Changes to write: null leaves that tag as it is, blank removes it. [cover] is a JPEG, null to leave the cover. */
class TagEdit(
    val title: String? = null, val artist: String? = null, val album: String? = null, val albumArtist: String? = null,
    val year: String? = null, val cover: ByteArray? = null,
) {
    val hasText get() = title != null || artist != null || album != null || albumArtist != null || year != null
    val isEmpty get() = !hasText && cover == null
}

/**
 * The rules for reading and changing a file's tags, apart from any file. TagLib gives every format's tags the same
 * upper-case names, each with a list of values (a song can have two artists).
 */
object Tags {
    private const val TITLE = "TITLE"
    private const val ARTIST = "ARTIST"
    private const val ALBUM = "ALBUM"
    private const val ALBUM_ARTIST = "ALBUMARTIST"
    private const val DATE = "DATE"
    private const val YEAR = "YEAR"

    fun read(map: Map<String, Array<String>>): SongTags {
        fun all(key: String) = map[key].orEmpty().map(String::trim).filter(String::isNotEmpty).joinToString("; ")
        return SongTags(all(TITLE), all(ARTIST), all(ALBUM), all(ALBUM_ARTIST), year(all(DATE).ifEmpty { all(YEAR) }))
    }

    /** "2004-11-29" and "29/11/2004" are both 2004. */
    fun year(date: String): String = Regex("(?<!\\d)\\d{4}(?!\\d)").find(date)?.value.orEmpty()

    /** A copy of [map] with [edit] made; every other tag stays. */
    fun apply(map: Map<String, Array<String>>, edit: TagEdit): HashMap<String, Array<String>> {
        val out = HashMap(map)
        fun set(key: String, value: String?) {
            val v = value?.trim() ?: return
            if (v.isEmpty()) out.remove(key) else out[key] = arrayOf(v)
        }
        set(TITLE, edit.title)
        set(ARTIST, edit.artist)
        // Some taggers also list the artists one by one; left alone, that list would still name the old ones.
        if (edit.artist != null) out.remove("ARTISTS")
        set(ALBUM, edit.album)
        set(ALBUM_ARTIST, edit.albumArtist)
        // An unchanged year keeps the full date it may have come with.
        if (edit.year != null && edit.year.trim() != read(map).year) {
            set(DATE, edit.year)
            if (YEAR in out) set(YEAR, edit.year)
        }
        return out
    }

    /** What differs between what was there and what's typed now. */
    fun changes(before: SongTags, after: SongTags, cover: ByteArray?): TagEdit {
        fun diff(a: String, b: String) = b.trim().takeIf { it != a }
        return TagEdit(
            diff(before.title, after.title), diff(before.artist, after.artist), diff(before.album, after.album),
            diff(before.albumArtist, after.albumArtist), diff(before.year, after.year), cover,
        )
    }

    /** What an album's songs agree on; blank where they don't (those fields show as mixed). */
    fun common(all: List<SongTags>): SongTags {
        fun same(pick: (SongTags) -> String) = all.map(pick).distinct().singleOrNull().orEmpty()
        return SongTags("", same { it.artist }, same { it.album }, same { it.albumArtist }, same { it.year })
    }

    /**
     * Whether two files' first bytes say the same kind of file. Only an MP3 (or bare AAC), which has no signature of
     * its own, may gain or lose the "ID3" in front.
     */
    fun sameFormat(before: ByteArray, after: ByteArray): Boolean {
        fun kind(b: ByteArray): String {
            val s = String(b, Charsets.ISO_8859_1)
            return when {
                s.startsWith("ID3") || (b.size > 1 && b[0] == 0xFF.toByte() && (b[1].toInt() and 0xE0) == 0xE0) -> "mpeg"
                s.startsWith("ftyp", 4) -> "mp4"
                else -> s.take(4)
            }
        }
        return kind(before) == kind(after)
    }

    fun yearOk(text: String) = text.isBlank() || Regex("\\d{4}").matches(text.trim())
}

/**
 * MP3 tags come in two styles that name the year differently: TagLib writes the newer one (ID3v2.4, "TDRC"), and
 * Android's media library only looks for the older name ("TYER"). This writes the year under both.
 */
object Id3Year {
    /** The whole tag at the start of a file, rewritten with a matching TYER; null when there's nothing to do. */
    fun fix(tag: ByteArray): ByteArray? {
        val end = size(tag) ?: return null
        if (end > tag.size || tag[3].toInt() != 4) return null
        // Unsynchronised tags, extended headers and footers: rare, never written by TagLib, and left alone.
        if (tag[5].toInt() != 0) return null
        val keep = ByteArrayOutputStream()
        var year: String? = null
        var had: String? = null
        var p = 10
        while (p + 10 <= end && tag[p].toInt() != 0) {
            val id = String(tag, p, 4, Charsets.ISO_8859_1)
            val n = synchsafe(tag, p + 4)
            if (n < 0 || p + 10 + n > end) return null
            val text by lazy { text(tag, p + 10, n) }
            if (id == "TDRC") year = Tags.year(text).ifEmpty { null }
            if (id == "TYER") had = text else keep.write(tag, p, 10 + n)
            p += 10 + n
        }
        if (year == had) return null
        year?.let { y ->
            keep.write("TYER".toByteArray()); keep.write(synchsafe(y.length + 1)); keep.write(byteArrayOf(0, 0, 0)); keep.write(y.toByteArray())
        }
        // The empty room after the frames takes up the difference, so the music rarely has to move.
        val body = keep.toByteArray()
        val room = maxOf(end - 10, body.size)
        return tag.copyOf(6) + synchsafe(room) + body + ByteArray(room - body.size)
    }

    /** How long the tag at the start of a file is, from its first ten bytes; null when there is none. */
    fun size(head: ByteArray): Int? =
        if (head.size < 10 || head[0] != 'I'.code.toByte() || head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()) null
        else synchsafe(head, 6).takeIf { it >= 0 }?.plus(10)

    /** Does [fix] on [file]. */
    fun fix(file: File) {
        val tag = file.inputStream().use { i ->
            val head = ByteArray(10)
            if (i.read(head) < 10) return
            val n = size(head) ?: return
            if (n > file.length()) return
            head + ByteArray(n - 10).also { java.io.DataInputStream(i).readFully(it) }
        }
        val new = fix(tag) ?: return
        if (new.size == tag.size) java.io.RandomAccessFile(file, "rw").use { it.write(new) }
        else {
            val moved = File(file.path + ".moved")
            try {
                moved.outputStream().use { o ->
                    o.write(new)
                    file.inputStream().use { i -> i.channel.position(tag.size.toLong()); i.copyTo(o) }
                }
                moved.copyTo(file, overwrite = true)
            } finally {
                moved.delete()
            }
        }
    }

    private fun text(b: ByteArray, at: Int, n: Int): String = if (n < 1) "" else String(
        b, at + 1, n - 1,
        when (b[at].toInt()) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 },
    ).trimEnd('\u0000')

    private fun synchsafe(b: ByteArray, at: Int): Int {
        var v = 0
        for (i in at until at + 4) { if (b[i] < 0) return -1; v = (v shl 7) or b[i].toInt() }
        return v
    }

    private fun synchsafe(n: Int) = byteArrayOf((n shr 21 and 127).toByte(), (n shr 14 and 127).toByte(), (n shr 7 and 127).toByte(), (n and 127).toByte())
}

/**
 * Reads and writes the tags inside the phone's music files.
 *
 * A song is never changed in place: a copy is edited and checked first, and only then written over the original,
 * which is put back if that fails half way.
 */
class TagEditor(private val context: Context) {
    /** The file's own tags, or null when it can't be read or its format has none Radioly can write. */
    suspend fun read(uri: Uri): SongTags? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { fd -> TagLib.getMetadata(fd.dup().detachFd(), false) }
                ?.let { Tags.read(it.propertyMap) }
        }.getOrNull()
    }

    /** Android 10 asks file by file: the question for the first of [uris] not allowed yet, or null when all are. */
    suspend fun approval(uris: List<Uri>): android.content.IntentSender? = withContext(Dispatchers.IO) {
        if (android.os.Build.VERSION.SDK_INT != 29) return@withContext null
        for (uri in uris) {
            try {
                context.contentResolver.openFileDescriptor(uri, "rw")?.close()
            } catch (e: android.app.RecoverableSecurityException) {
                return@withContext e.userAction.actionIntent.intentSender
            } catch (_: Exception) {
                // Can't be opened at all: writing will say so.
            }
        }
        null
    }

    /** Writes [edit] into [song]'s file (the app must already be allowed to change it). True when it's done. */
    suspend fun write(song: Song, edit: TagEdit): Boolean = withContext(Dispatchers.IO) {
        val uri = song.uri
        if (edit.isEmpty) return@withContext true
        val dir = File(context.cacheDir, "tags").apply { mkdirs() }
        // TagLib goes by the file's name to tell its format: a FLAC called .tmp would get an MP3's tags.
        val ending = "." + song.extension.lowercase()
        val original = File.createTempFile("original", ending, dir)
        val copy = File.createTempFile("copy", ending, dir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return@withContext false
            input.use { i -> original.outputStream().use { i.copyTo(it) } }
            original.copyTo(copy, overwrite = true)
            if (!editCopy(original, copy, edit)) return@withContext false
            try {
                overwrite(uri, copy)
            } catch (e: Exception) {
                overwrite(uri, original)
                throw e
            }
            true
        } catch (e: Exception) {
            android.util.Log.w("TagEditor", "couldn't write tags", e)
            false
        } finally {
            original.delete()
            copy.delete()
        }
    }

    /** Edits [copy] and reads it back: it must hold the new tags and still be the same length of music. */
    private fun editCopy(original: File, copy: File, edit: TagEdit): Boolean {
        fun <T> open(file: File, mode: Int, block: (Int) -> T): T = ParcelFileDescriptor.open(file, mode).use { block(it.detachFd()) }
        val ro = ParcelFileDescriptor.MODE_READ_ONLY
        val rw = ParcelFileDescriptor.MODE_READ_WRITE
        val before = open(copy, ro) { TagLib.getMetadata(it, false) } ?: return false
        val wanted = Tags.apply(before.propertyMap, edit)
        if (edit.hasText && !open(copy, rw) { TagLib.savePropertyMap(it, wanted) }) return false
        if (edit.cover != null) {
            // The front cover changes; a back cover or artist photo stays.
            val others = open(copy, ro) { TagLib.getPictures(it) }.let { all ->
                if (all.size == 1) emptyList() else all.filter { it.pictureType != "Front Cover" }
            }
            val pictures = listOf(Picture(edit.cover, "", "Front Cover", "image/jpeg")) + others
            if (!open(copy, rw) { TagLib.savePictures(it, pictures.toTypedArray()) }) return false
        }
        Id3Year.fix(copy)
        val after = open(copy, ro) { TagLib.getMetadata(it, edit.cover != null) } ?: return false
        if (Tags.read(after.propertyMap) != Tags.read(wanted)) return false
        if (edit.cover != null && after.pictures.none { it.data.contentEquals(edit.cover) }) return false
        if (!Tags.sameFormat(head(original), head(copy))) return false
        val was = open(original, ro) { TagLib.getAudioProperties(it) }
        val now = open(copy, ro) { TagLib.getAudioProperties(it) }
        return was != null && now != null && was.length == now.length && was.sampleRate == now.sampleRate && was.channels == now.channels
    }

    private fun head(file: File) = ByteArray(12).also { b -> file.inputStream().use { it.read(b) } }

    private fun overwrite(uri: Uri, from: File) {
        val fd = context.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("can't open for writing")
        fd.use {
            FileOutputStream(it.fileDescriptor).use { out ->
                from.inputStream().use { i -> i.copyTo(out) }
                out.channel.truncate(from.length())
                out.flush()
                it.fileDescriptor.sync()
            }
        }
    }

    /** Has the phone's media library read these files again, so every app sees the new tags. */
    suspend fun rescan(paths: List<String>) {
        if (paths.isEmpty()) return
        withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine { done ->
                var left = paths.size
                MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ ->
                    synchronized(this@TagEditor) { if (--left == 0 && done.isActive) done.resume(Unit) }
                }
            }
        }
    }

    /** The picture at [uri] as a cover to store in a file: square from its middle, at most 1200 px. */
    suspend fun cover(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                    d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val over = minOf(info.size.width, info.size.height) / 1200f
                    if (over > 1f) d.setTargetSize((info.size.width / over).toInt(), (info.size.height / over).toInt())
                }
            } else com.sonora.player.playback.Artwork.load(context, uri, 1200) ?: return@runCatching null
            val side = minOf(bmp.width, bmp.height)
            val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
            // JPEG has no see-through parts: put them on white.
            val flat = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(flat).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(square, 0f, 0f, null) }
            ByteArrayOutputStream().also { flat.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        }.getOrNull()
    }
}
