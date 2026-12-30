package com.sonora.player.data

import com.sonora.player.lyrics.LyricsRepository
import com.sonora.player.youtube.YtSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** One song as another app's playlist names it. */
data class ImportedTrack(
    val title: String,
    val artist: String,
    val durationMs: Long = 0,
    /** Where an M3U file says the song is, for songs on the phone. */
    val path: String? = null,
)

/** A playlist read from a link or a file, before its songs are found in Radioly. */
data class ImportedList(
    /** "Spotify", "Apple Music" or "File". */
    val source: String,
    /** Stable for the same playlist, so importing it again replaces the earlier copy. */
    val id: String,
    val title: String,
    val by: String,
    val art: String?,
    val tracks: List<ImportedTrack>,
    /** The service's public page stops at this many songs and the playlist may be longer. */
    val capped: Boolean = false,
)

/** A playlist link, recognised. */
sealed interface PlaylistLink {
    /** [kind] is "playlist" or "album". */
    data class Spotify(val kind: String, val id: String) : PlaylistLink
    data class Apple(val url: String) : PlaylistLink
    /** A YouTube or YouTube Music playlist: Radioly opens these itself, nothing to match. */
    data class YouTube(val listId: String) : PlaylistLink
    /** A short share link (spotify.link): where it leads is only known once it's opened. */
    data class Short(val url: String) : PlaylistLink
}

/**
 * Reads playlists from other music apps so they can be rebuilt in Radioly: the public page of a Spotify or Apple
 * Music playlist (no key, no sign-in; the request carries only the playlist's address), or an M3U file. Private
 * playlists can't be read this way.
 */
class PlaylistImport(private val http: OkHttpClient) {

    /** The playlist behind [link]; throws when the page can't be fetched, null when it holds no songs. */
    suspend fun fetch(link: PlaylistLink): ImportedList? = withContext(Dispatchers.IO) {
        when (link) {
            is PlaylistLink.Spotify -> spotify(get("https://open.spotify.com/embed/${link.kind}/${link.id}").first, link)
            is PlaylistLink.Apple -> apple(get(link.url).first, link.url)
            is PlaylistLink.Short -> {
                val (body, landed) = get(link.url)
                when (val real = link(landed)) {
                    null, is PlaylistLink.Short -> null
                    is PlaylistLink.Apple -> apple(body, landed)
                    else -> fetch(real)
                }
            }
            is PlaylistLink.YouTube -> null
        }
    }

    /** The page's text and the address it ended up at, after redirects. */
    private fun get(url: String): Pair<String, String> =
        http.newCall(Request.Builder().url(url).header("User-Agent", BROWSER).header("Accept-Language", "en").build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            (r.body?.string().orEmpty()) to r.request.url.toString()
        }

    companion object {
        /** Spotify's public page lists this many songs at most. */
        const val SPOTIFY_CAP = 100
        private const val BROWSER = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
        private val URL = Regex("""https?://[^\s<>"']+""")
        private val SPOTIFY = Regex("""open\.spotify\.com/(?:intl-[a-z-]+/)?(?:embed/)?(playlist|album)/([A-Za-z0-9]{10,40})""")
        private val SPOTIFY_URI = Regex("""spotify:(playlist|album):([A-Za-z0-9]{10,40})""")
        private val APPLE = Regex("""https?://(?:embed\.)?music\.apple\.com/[a-z]{2}/(?:playlist|album)/[^\s?#]+""")
        private val YT_LIST = Regex("""[?&]list=([A-Za-z0-9_-]{10,80})""")
        private val YT_BROWSE = Regex("""music\.youtube\.com/browse/(VL[A-Za-z0-9_-]{10,80}|MPREb_[A-Za-z0-9_-]{6,40})""")

        /**
         * The playlist link in [text], which may be a bare address or what a share sheet sends ("Check out this
         * playlist: https://…"). Null when there's none Radioly can read.
         */
        fun link(text: String): PlaylistLink? {
            SPOTIFY_URI.find(text)?.let { return PlaylistLink.Spotify(it.groupValues[1], it.groupValues[2]) }
            for (m in URL.findAll(text)) {
                val url = m.value.trimEnd('.', ',', ')', ']')
                SPOTIFY.find(url)?.let { return PlaylistLink.Spotify(it.groupValues[1], it.groupValues[2]) }
                APPLE.find(url)?.let { return PlaylistLink.Apple(it.value.replace("//embed.music", "//music")) }
                if ("youtube.com/" in url || "youtu.be/" in url) {
                    YT_BROWSE.find(url)?.let { return PlaylistLink.YouTube(it.groupValues[1].removePrefix("VL")) }
                    // "RD…" lists are endless radios made on the spot, not playlists.
                    YT_LIST.find(url)?.groupValues?.get(1)?.takeIf { !it.startsWith("RD") }?.let { return PlaylistLink.YouTube(it) }
                }
                if ("spotify.link/" in url || "spotify.app.link/" in url) return PlaylistLink.Short(url)
            }
            return null
        }

        /** The page data Spotify's embedded player ships with: the playlist's name, cover and up to 100 songs. */
        fun spotify(html: String, link: PlaylistLink.Spotify): ImportedList? {
            val json = script(html, "__NEXT_DATA__") ?: return null
            val entity = runCatching {
                JSONObject(json).getJSONObject("props").getJSONObject("pageProps").getJSONObject("state").getJSONObject("data").getJSONObject("entity")
            }.getOrNull() ?: return null
            val list = entity.optJSONArray("trackList") ?: return null
            val tracks = (0 until list.length()).mapNotNull { i ->
                val t = list.optJSONObject(i) ?: return@mapNotNull null
                val title = t.optString("title").trim()
                // Artists come joined with commas and no-break spaces.
                val artist = t.optString("subtitle").replace('\u00a0', ' ').split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
                if (title.isEmpty()) null else ImportedTrack(SpotifyCharts.fix(title), SpotifyCharts.fix(artist), t.optLong("duration"))
            }
            if (tracks.isEmpty()) return null
            val art = entity.optJSONObject("coverArt")?.optJSONArray("sources")?.optJSONObject(0)?.optString("url")?.takeIf { it.startsWith("https://") }
            return ImportedList(
                "Spotify", "spotify:${link.id}",
                SpotifyCharts.fix(entity.optString("name").ifBlank { entity.optString("title") }).ifBlank { "Spotify playlist" },
                SpotifyCharts.fix(entity.optString("subtitle")), art, tracks,
                capped = link.kind == "playlist" && tracks.size >= SPOTIFY_CAP,
            )
        }

        /** The page data an Apple Music playlist or album page ships with. */
        fun apple(html: String, url: String): ImportedList? {
            val json = script(html, "serialized-server-data") ?: return null
            val root: Any = runCatching { JSONObject(json) }.getOrNull() ?: runCatching { JSONArray(json) }.getOrNull() ?: return null
            val tracks = ArrayList<ImportedTrack>()
            var title = ""
            var by = ""
            var art: String? = null
            fun walk(node: Any?) {
                when (node) {
                    is JSONObject -> {
                        val id = node.optString("id")
                        when {
                            id.startsWith("track-lockup") -> {
                                val name = node.optString("title").trim()
                                if (name.isNotEmpty()) tracks += ImportedTrack(name, node.optString("artistName").trim(), node.optLong("duration"))
                                return
                            }
                            id.contains("detail-header") && title.isEmpty() && node.has("title") -> {
                                title = node.optString("title").trim()
                                by = node.optJSONArray("subtitleLinks")?.optJSONObject(0)?.optString("title").orEmpty().trim()
                                art = node.optJSONObject("artwork")?.optJSONObject("dictionary")?.optString("url")
                                    ?.takeIf { it.startsWith("https://") }
                                    ?.replace("{w}", "600")?.replace("{h}", "600")?.replace("{f}", "jpg")?.replace("{c}", "bb")
                            }
                        }
                        node.keys().forEach { walk(node.opt(it)) }
                    }
                    is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
                }
            }
            walk(root)
            if (tracks.isEmpty()) return null
            // An album's rows don't repeat its artist: they all take the album's.
            val filled = if (by.isNotEmpty()) tracks.map { if (it.artist.isEmpty()) it.copy(artist = by) else it } else tracks
            val key = url.substringBefore('?').trimEnd('/').substringAfterLast('/')
            return ImportedList("Apple Music", "apple:$key", title.ifBlank { "Apple Music playlist" }, by, art, filled)
        }

        private fun script(html: String, id: String): String? {
            val at = html.indexOf("id=\"$id\"").takeIf { it >= 0 } ?: html.indexOf("id=$id").takeIf { it >= 0 } ?: return null
            val from = html.indexOf('>', at).takeIf { it >= 0 } ?: return null
            val to = html.indexOf("</script>", from).takeIf { it >= 0 } ?: return null
            return html.substring(from + 1, to).trim()
        }

        /**
         * An M3U or M3U8 playlist: one song per line (a path or address), each optionally under an
         * "#EXTINF:seconds,Artist - Title" line. [name] is the file's name, which becomes the playlist's.
         */
        fun m3u(text: String, name: String): ImportedList {
            val tracks = ArrayList<ImportedTrack>()
            var info: Pair<Long, String>? = null
            var listName: String? = null
            text.removePrefix("\uFEFF").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
                when {
                    line.startsWith("#EXTINF:", ignoreCase = true) -> {
                        val rest = line.substring(8)
                        val secs = rest.substringBefore(',').trim().substringBefore(' ').toDoubleOrNull() ?: 0.0
                        info = (secs.coerceAtLeast(0.0) * 1000).toLong() to rest.substringAfter(',', "").trim()
                    }
                    line.startsWith("#PLAYLIST:", ignoreCase = true) -> listName = line.substring(10).trim().ifBlank { null }
                    line.startsWith("#") -> Unit
                    else -> {
                        val path = runCatching { java.net.URLDecoder.decode(line.replace("+", "%2B"), "UTF-8") }.getOrDefault(line)
                            .removePrefix("file://").replace('\\', '/')
                        val label = info?.second?.takeIf { it.isNotEmpty() } ?: path.substringAfterLast('/').substringBeforeLast('.')
                        // "Artist - Title" by convention; a name with no dash is all title.
                        val dash = label.indexOf(" - ")
                        val artist = if (dash > 0) label.substring(0, dash).trim() else ""
                        val title = if (dash > 0) label.substring(dash + 3).trim() else label.trim()
                        if (title.isNotEmpty()) tracks += ImportedTrack(title, artist, info?.first ?: 0, path)
                        info = null
                    }
                }
            }
            val title = listName ?: name.substringAfterLast('/').substringBeforeLast('.').ifBlank { "Imported playlist" }
            return ImportedList("File", "m3u:" + title.lowercase(), title, "", null, tracks)
        }

        /** [songs] as an M3U8 file, for other players. */
        fun toM3u(name: String, songs: List<Song>): String = buildString {
            append("#EXTM3U\n#PLAYLIST:").append(name.replace('\n', ' ')).append('\n')
            songs.forEach { s ->
                append("#EXTINF:").append(s.durationMs / 1000).append(',')
                if (s.artist.isNotBlank()) append(s.artist.replace('\n', ' ')).append(" - ")
                append(s.title.replace('\n', ' ')).append('\n').append(s.path).append('\n')
            }
        }

        private fun title(s: String) = LyricsRepository.norm(MusicFactsRepository.clean(s))
        private fun artists(s: String) = LyricsRepository.artistVariants(s).map(LyricsRepository.Companion::norm).filter { it.length > 1 }

        /**
         * The search result that is [track]: same title and one of its artists; failing that, the same title at
         * the same length (a few seconds either way), which catches songs credited differently on each service.
         */
        fun match(track: ImportedTrack, results: List<YtSong>): YtSong? {
            AppleCharts.match(ChartEntry(track.title, track.artist, null), results)?.let { return it }
            val want = title(track.title)
            if (want.isEmpty() || track.durationMs <= 0) return null
            return results.take(6).firstOrNull { s ->
                !s.isVideo && s.durationSec > 0 && abs(s.durationSec - track.durationMs / 1000) <= 3 && LyricsRepository.similar(title(s.title), want)
            }
        }

        /**
         * Finds [tracks] among the songs on the phone, in order: by the file's path, then its name, then by title
         * and artist. A song that isn't there is left out.
         */
        fun matchLocal(tracks: List<ImportedTrack>, songs: List<Song>): List<Pair<ImportedTrack, Song?>> {
            val byPath = songs.associateBy { it.path.lowercase() }
            val byFile = songs.groupBy { it.path.substringAfterLast('/').lowercase() }
            val byTitle = songs.groupBy { title(it.title) }
            return tracks.map { t ->
                val p = t.path?.lowercase()
                val found = p?.let { byPath[it] }
                    ?: p?.let { path -> byPath.entries.firstOrNull { path.length > 8 && (it.key.endsWith(path) || path.endsWith(it.key)) }?.value }
                    ?: p?.substringAfterLast('/')?.let { byFile[it]?.singleOrNull() }
                    ?: run {
                        val same = byTitle[title(t.title)].orEmpty()
                        val who = artists(t.artist)
                        same.firstOrNull { s -> who.any { LyricsRepository.norm(s.artist).contains(it) } }
                            ?: same.firstOrNull { t.durationMs > 0 && abs(it.durationMs - t.durationMs) <= 3000 }
                            ?: same.singleOrNull()?.takeIf { who.isEmpty() }
                    }
                t to found
            }
        }
    }
}
