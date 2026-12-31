package com.sonora.player.lyrics

import com.sonora.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Why there's no translation, in words for the listener. */
class TranslateException(message: String) : IOException(message)

/**
 * What a song's words mean, line by line, from the language model behind radioly.in. Only the lines, the title and
 * the language you read go up. A finished translation is kept on the phone, so a song is asked about once.
 */
class LyricsTranslator(private val cacheDir: File, http: OkHttpClient) {
    private val client = http.newBuilder().callTimeout(75, TimeUnit.SECONDS).readTimeout(75, TimeUnit.SECONDS).build()

    /** The meaning of each of [lines] in [language] (an English name, "Hindi"), blank where the line is already in it. */
    suspend fun translate(title: String, artist: String, lines: List<String>, language: String): List<String> = withContext(Dispatchers.IO) {
        val unique = lines.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_LINES)
        if (unique.isEmpty()) return@withContext lines.map { "" }
        val file = File(cacheDir.apply { mkdirs() }, key(unique, language) + ".json")
        val saved = runCatching { JSONArray(file.readText()) }.getOrNull()?.takeIf { it.length() == unique.size }
        val got = saved ?: ask(title, artist, unique, language).also { a ->
            runCatching { file.writeText(a.toString()) }
            cacheDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(300)?.forEach { it.delete() }
        }
        val by = unique.indices.associate { unique[it] to got.optString(it) }
        lines.map { l -> by[l.trim()].orEmpty().takeIf { !same(it, l) }.orEmpty() }
    }

    private fun ask(title: String, artist: String, lines: List<String>, language: String): JSONArray {
        val body = JSONObject().put("title", title).put("artist", artist).put("lines", JSONArray(lines)).put("to", language)
        val req = Request.Builder().url("${BuildConfig.API_BASE}/lyrics").header("User-Agent", "Radioly/${BuildConfig.VERSION_NAME} (https://radioly.in)")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val res = try { client.newCall(req).execute() } catch (_: IOException) { throw TranslateException("Couldn't reach the translator. Check your connection.") }
        res.use {
            val json = runCatching { JSONObject(it.body.string()) }.getOrNull()
            val out = json?.optJSONArray("lines")
            if (!it.isSuccessful || out == null || out.length() != lines.size)
                throw TranslateException(json?.optString("error")?.takeIf(String::isNotBlank) ?: "Translations aren't available right now")
            return out
        }
    }

    companion object {
        private const val MAX_LINES = 160

        /** A "translation" that only repeats the line isn't shown under it. */
        fun same(a: String, b: String) = LyricsRepository.norm(a) == LyricsRepository.norm(b)

        fun language(): String = Locale.getDefault().getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }

        private fun key(lines: List<String>, language: String): String =
            java.security.MessageDigest.getInstance("SHA-256").digest((language + "\n" + lines.joinToString("\n")).toByteArray())
                .take(16).joinToString("") { "%02x".format(it) }
    }
}
