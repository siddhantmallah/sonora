package com.sonora.player.playback

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Size
import com.sonora.player.container
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Cover art for Android Auto and other media browsers. Cars can't read the phone's music library or fetch web images
 * themselves: browse items need a content:// address they can open. This provider serves exactly two things:
 *  - `album/<id>`: an album's cover from the phone's library,
 *  - `web/<token>`: a web image (an online song's cover, a station's logo) that Radioly itself handed out.
 * It is not exported. The browsing app (the car) gets a read grant for each address it is shown, and nothing else.
 */
class ArtProvider : ContentProvider() {

    override fun onCreate() = true

    override fun getType(uri: Uri) = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read only")
        val ctx = context ?: throw FileNotFoundException()
        val seg = uri.pathSegments
        val file = when (seg.getOrNull(0)) {
            "album" -> albumFile(ctx, seg.getOrNull(1)?.toLongOrNull() ?: throw FileNotFoundException(uri.toString()))
            "web" -> webFile(ctx, seg.getOrNull(1)?.takeIf { TOKEN.matches(it) } ?: throw FileNotFoundException(uri.toString()))
            else -> throw FileNotFoundException(uri.toString())
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun albumFile(ctx: Context, albumId: Long): File {
        val out = File(dir(ctx), "a_$albumId.jpg")
        if (out.length() > 0 && System.currentTimeMillis() - out.lastModified() < DAY) return out
        val resolver = ctx.contentResolver
        // Android 10+: the library's own thumbnail; older phones keep album art at the legacy address.
        val bitmap: Bitmap? = if (Build.VERSION.SDK_INT >= 29) runCatching {
            resolver.loadThumbnail(ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, albumId), Size(512, 512), null)
        }.getOrNull() else null
        if (bitmap != null) {
            write(out) { s -> bitmap.compress(Bitmap.CompressFormat.JPEG, 88, s) }
            return out
        }
        val legacy = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)
        val copied = runCatching { resolver.openInputStream(legacy)?.use { input -> write(out) { input.copyTo(it) } } != null }.getOrDefault(false)
        if (!copied || out.length() == 0L) throw FileNotFoundException("No cover for album $albumId")
        return out
    }

    private fun webFile(ctx: Context, token: String): File {
        val out = File(dir(ctx), "w_$token.img")
        if (out.length() > 0) return out
        val url = webUrls[token] ?: throw FileNotFoundException("Unknown image")
        // On a thread of our own: a binder call carries the caller's strict-mode rules, and a car asking from its
        // main thread would otherwise forbid the download.
        val done = fetcher.submit {
            val request = okhttp3.Request.Builder().url(url).header("User-Agent", "Radioly").build()
            ctx.container.http.newCall(request).execute().use { r ->
                val body = r.body
                if (!r.isSuccessful || body.contentLength() > MAX_BYTES) throw FileNotFoundException("Image not available")
                write(out) { s -> body.byteStream().use { it.copyTo(s) } }
            }
            trim(dir(ctx))
        }
        runCatching { done.get(15, java.util.concurrent.TimeUnit.SECONDS) }.onFailure { done.cancel(true); throw FileNotFoundException("Image not available") }
        return out
    }

    /** Writes through a temporary file, so a half-written cover is never served. */
    private inline fun write(target: File, block: (java.io.OutputStream) -> Unit) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().use(block)
        if (!tmp.renameTo(target)) { tmp.delete(); throw FileNotFoundException() }
    }

    /** Keeps the cover cache small (oldest out first). */
    private fun trim(dir: File) {
        val files = dir.listFiles()?.takeIf { it.size > 400 } ?: return
        files.sortedBy { it.lastModified() }.take(files.size - 300).forEach { it.delete() }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private const val DAY = 86_400_000L
        private const val MAX_BYTES = 6L * 1024 * 1024
        private val TOKEN = Regex("[0-9a-f]{40}")
        private val LIBRARY_ART = Regex("""^content://media/external/audio/albumart/(\d+)$""")

        private val fetcher = java.util.concurrent.Executors.newFixedThreadPool(3)

        /** Web images handed out this session, by token. Only these can be fetched through the provider. */
        private val webUrls = ConcurrentHashMap<String, String>()

        private fun dir(ctx: Context) = File(ctx.cacheDir, "browse_art").apply { mkdirs() }

        private fun authority(ctx: Context) = ctx.packageName + ".art"

        /**
         * A content:// address [browserPackage] can open for [art] (a library cover or a web image), granting it read
         * access; null when there's no cover. Radioly's own screens keep using the original address.
         */
        fun forBrowser(ctx: Context, art: Uri?, browserPackage: String): Uri? {
            art ?: return null
            if (browserPackage == ctx.packageName) return art
            val s = art.toString()
            val album = LIBRARY_ART.find(s)?.groupValues?.get(1)
            val path = when {
                album != null -> "album/$album"
                art.scheme == "https" || art.scheme == "http" -> {
                    if (webUrls.size > 5000) webUrls.clear()
                    "web/" + token(s).also { webUrls[it] = s }
                }
                else -> return null
            }
            val uri = Uri.Builder().scheme("content").authority(authority(ctx)).path(path).build()
            runCatching { ctx.grantUriPermission(browserPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            return uri
        }

        private fun token(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
