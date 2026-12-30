package com.sonora.player.lyrics

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/**
 * Lyrics from beyond LRCLIB, for the songs it doesn't have (or has only without timings): NetEase Cloud Music and
 * KuGou, which both carry line-timed lyrics for a very large catalogue including Hindi and other Asian music, and
 * lyrics.ovh for plain text. None needs a key or an account; each is sent the song's title and artist, nothing else.
 *
 * Every call blocks, and throws [IOException] when the request fails; "nothing there" is an empty list or null.
 */
internal class LyricSources(private val client: OkHttpClient) {

    /** Songs on NetEase matching [query], each with its lyrics; at most [limit], best matches first. */
    fun netease(query: String, limit: Int): List<LyricsCandidate> {
        val found = JSONObject(get("https://music.163.com/api/search/get?s=${enc(query)}&type=1&limit=${limit * 2}", NETEASE_REFERER) ?: return emptyList())
            .optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        val out = ArrayList<LyricsCandidate>()
        for (i in 0 until found.length()) {
            if (out.size >= limit) break
            val s = found.optJSONObject(i) ?: continue
            val id = s.optLong("id")
            if (id <= 0) continue
            val artists = s.optJSONArray("artists")
            val artist = (0 until (artists?.length() ?: 0)).mapNotNull { artists!!.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }.joinToString(", ")
            val body = runCatching { get("https://music.163.com/api/song/lyric?id=$id&lv=1&kv=1&tv=-1", NETEASE_REFERER) }.getOrNull() ?: continue
            val text = JSONObject(body).optJSONObject("lrc")?.optString("lyric").orEmpty()
            out += candidate(-id, s.optString("name"), artist, s.optJSONObject("album")?.optString("name").orEmpty(), s.optLong("duration") / 1000.0, text, "NetEase") ?: continue
        }
        return out
    }

    /** Songs on KuGou matching [query], each with its lyrics; at most [limit]. */
    fun kugou(query: String, limit: Int): List<LyricsCandidate> {
        val found = JSONObject(get("https://mobileservice.kugou.com/api/v3/search/song?keyword=${enc(query)}&page=1&pagesize=${limit * 2}") ?: return emptyList())
            .optJSONObject("data")?.optJSONArray("info") ?: return emptyList()
        val out = ArrayList<LyricsCandidate>()
        for (i in 0 until found.length()) {
            if (out.size >= limit) break
            val s = found.optJSONObject(i) ?: continue
            val hash = s.optString("hash").takeIf { it.length >= 16 && it.all(Char::isLetterOrDigit) } ?: continue
            val text = runCatching {
                // KuGou files lyrics apart from songs: the song's hash finds them, then an id and key download them.
                val pick = JSONObject(get("https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&hash=$hash").orEmpty())
                    .optJSONArray("candidates")?.optJSONObject(0) ?: return@runCatching null
                val lid = pick.optString("id").takeIf { it.isNotBlank() && it.all(Char::isDigit) } ?: return@runCatching null
                val key = pick.optString("accesskey").takeIf { it.isNotBlank() && it.all(Char::isLetterOrDigit) } ?: return@runCatching null
                val packed = JSONObject(get("https://lyrics.kugou.com/download?ver=1&client=pc&id=$lid&accesskey=$key&fmt=lrc&charset=utf8").orEmpty()).optString("content")
                if (packed.isBlank()) null else String(android.util.Base64.decode(packed, android.util.Base64.DEFAULT), Charsets.UTF_8)
            }.getOrNull() ?: continue
            // The hash is hex; its first 15 digits make a stable id for the search list.
            val id = -(hash.take(15).toLongOrNull(16) ?: (i + 1L)) - 1
            out += candidate(id, s.optString("songname"), s.optString("singername"), s.optString("album_name"), s.optDouble("duration", 0.0), text, "KuGou") ?: continue
        }
        return out
    }

    /** Plain lyrics from lyrics.ovh for exactly this artist and title, or null. */
    fun ovh(title: String, artist: String): String? {
        if (title.isBlank() || artist.isBlank()) return null
        val body = get("https://api.lyrics.ovh/v1/${path(artist)}/${path(title)}") ?: return null
        val text = JSONObject(body).optString("lyrics").replace("\r\n", "\n").replace('\r', '\n')
        // It prefixes some songs with a line of its own ("Paroles de la chanson … par …").
        return text.lines().dropWhile { it.isBlank() || it.startsWith("Paroles de la chanson", ignoreCase = true) }
            .joinToString("\n").trim().takeIf { it.lines().count(String::isNotBlank) >= 4 }
    }

    private fun candidate(id: Long, track: String, artist: String, album: String, durationSec: Double, raw: String, source: String): LyricsCandidate? {
        val text = tidy(raw, track, artist)
        if (text.lines().count { it.replace(TAG, "").isNotBlank() } < 4) return null
        val synced = LrcParser.isSynced(text)
        return LyricsCandidate(
            id, track.replace('\u00A0', ' '), artist.replace('\u00A0', ' '), album, durationSec,
            synced = text.takeIf { synced }, plain = if (synced) LrcParser.stripTimes(text) else text, source = source,
        )
    }

    private fun get(url: String, referer: String? = null): String? {
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
            .apply { if (referer != null) header("Referer", referer) }.build()
        client.newCall(request).execute().use { r ->
            if (r.code == 404) return null
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body.string()
        }
    }

    companion object {
        private const val NETEASE_REFERER = "https://music.163.com/"
        private val TAG = Regex("""\[[^]]*]""")
        // "作词 : …", "作曲：…", "Written by …", "Produced by: …": who made the song, not what it says.
        private val CREDIT = Regex(
            """^\s*((作词|作曲|编曲|制作人|制作|混音|母带|录音|监制|出品|和声|吉他|贝斯|鼓|词|曲|OP|SP)\s*[:：]|(written|lyrics|composed|produced|arranged|mixed|mastered)\s+by\b|(composer|lyricist|producer|arranger)\s*[:：])""",
            RegexOption.IGNORE_CASE,
        )

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun path(s: String) = enc(s.replace('/', ' ')).replace("+", "%20")

        /**
         * These services open a song's lyrics with lines of their own: the title and artist again, then who wrote,
         * composed and produced it. Drops those, the byte-order mark and the non-breaking spaces they use.
         */
        fun tidy(raw: String, track: String, artist: String): String {
            val title = LyricsRepository.norm(track)
            val who = LyricsRepository.norm(artist)
            return raw.removePrefix("\uFEFF").replace('\u00A0', ' ').replace("\r\n", "\n").lines().filterNot { line ->
                val body = line.replace(TAG, "").trim()
                if (body.isEmpty()) return@filterNot false
                val n = LyricsRepository.norm(body)
                CREDIT.containsMatchIn(body) || (title.isNotEmpty() && who.isNotEmpty() && (n == who + title || n == title + who))
            }.joinToString("\n").trim()
        }
    }
}
