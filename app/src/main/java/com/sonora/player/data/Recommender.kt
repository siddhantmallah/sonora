package com.sonora.player.data

import com.sonora.player.youtube.YtSong
import java.util.Locale

/**
 * Turns raw "song radio" candidates into a list that fits *you*. YouTube's radio for one song is generic; Radioly pools
 * radio from several of your songs and re-ranks every candidate against your taste profile:
 *
 *  - Agreement: a song that comes up in the radio of two or three of your seeds is a much safer bet than one that
 *    turned up once.
 *  - Artists you love (weighted by how recently and how fully you listen) rank up; artists you keep skipping are
 *    dropped, and songs you've skipped three times never come back.
 *  - Language: a song in a script you never listen to (e.g. Tamil or Korean for a Hindi/English listener) ranks down.
 *  - Versions: "slowed + reverb", "8D", "lofi", remixes and live cuts only rank up if you actually play them; endless
 *    "jukebox / nonstop / mashup" uploads and hour-long compilations are dropped.
 *  - Freshness: songs you heard in the last couple of days are held back in familiar mixes; Discover only keeps songs
 *    you've never played.
 *  - Time of day: artists you play at this hour (mornings, late nights…) rank up a little in familiar mixes.
 *  - Right now: artists you've listened through in this session rank up, so autoplay follows today's mood.
 *  - Flow: no artist more than a few times, never the same artist twice in a row, and one version of each song.
 */
object Recommender {
    enum class Mode {
        /** Daily mixes and autoplay: familiar artists welcome, recent repeats held back. */
        FAMILIAR,
        /** "Because you listened to…" and song radio: close to the seed. */
        SIMILAR,
        /** Discover: only songs you've never played, from artists outside your top ones. */
        FRESH,
    }

    private val junk = listOf("jukebox", "nonstop", "non stop", "non-stop", "mashup", "full album", "all songs", "back to back",
        "top 10", "top 20", "top 50", "1 hour", "2 hour", "3 hour", "compilation", "status video", "whatsapp status", "ringtone")
    private val slowed = listOf("slowed", "reverb", "8d", "lofi", "lo-fi", "lo fi", "sped up", "speed up", "nightcore", "bass boosted")
    private val remix = listOf("remix", "dj ", "bootleg", "edit)", "flip")
    private val live = listOf("(live", "live at", "live from", "live performance", "concert", "unplugged")
    private val versionWords = Regex(
        """\s*[(\[](?:[^)\]]*?(?:slowed|reverb|8d|lofi|lo-fi|sped up|remix|live|acoustic|unplugged|official|video|audio|lyric|lyrics|full song|visualizer|from)[^)\]]*)[)\]]""",
        RegexOption.IGNORE_CASE,
    )

    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    /** One key per song whatever the upload: "Tum Hi Ho (Lyrical) | Aashiqui 2" and "Tum Hi Ho" are the same song. */
    fun songKey(title: String, artist: String): String {
        val t = title.replace(versionWords, " ").substringBefore(" | ").substringBefore(" - ").substringBefore(" ft")
            .substringBefore(" feat").lowercase(Locale.ROOT).replace(nonWord, " ").trim()
        return t + "|" + splitArtists(artist).firstOrNull().orEmpty().lowercase(Locale.ROOT)
    }

    /**
     * Ranks [pools] (one candidate list per seed, in radio order) for profile [p] and returns at most [limit] songs.
     * [exclude]: media ids already in the queue or the seeds themselves.
     */
    fun rank(
        pools: List<List<YtSong>>,
        p: TasteProfile,
        mode: Mode,
        limit: Int,
        exclude: Set<String> = emptySet(),
        avoidArtists: Set<String> = emptySet(),
        now: Long = System.currentTimeMillis(),
        /** [songKey]s already queued or used as seeds, so another upload of the same song isn't added. */
        excludeKeys: Set<String> = emptySet(),
        /** Artists you listened through in this session: what you're in the mood for right now. */
        sessionArtists: Set<String> = emptySet(),
    ): List<YtSong> {
        if (pools.isEmpty()) return emptyList()
        // How many seeds agree on each song, and its best position in any radio (radio order is itself a signal).
        val agree = HashMap<String, Int>()
        val bestPos = HashMap<String, Int>()
        val byId = LinkedHashMap<String, YtSong>()
        for (pool in pools) {
            val seen = HashSet<String>()
            pool.forEachIndexed { i, s ->
                if (!seen.add(s.videoId)) return@forEachIndexed
                agree[s.videoId] = (agree[s.videoId] ?: 0) + 1
                bestPos[s.videoId] = minOf(bestPos[s.videoId] ?: Int.MAX_VALUE, i)
                byId.putIfAbsent(s.videoId, s)
            }
        }
        val topWeight = p.topArtists.firstOrNull()?.weight?.takeIf { it > 0 } ?: 1.0
        val affinity = p.topArtists.associate { it.name.lowercase(Locale.ROOT) to (it.weight / topWeight) }
        val top5 = p.topArtists.take(5).map { it.name.lowercase(Locale.ROOT) }.toSet()
        val disliked = p.dislikedArtists.map { it.lowercase(Locale.ROOT) }.toSet() + avoidArtists.map { it.lowercase(Locale.ROOT) }
        val liked = p.likedArtists
        val langTotal = p.languages.sumOf { it.weight }.takeIf { it > 0 } ?: 1.0
        // Yours from what you play, plus the ones picked in Settings (never marked down for being "not yours").
        val myLangs = p.languages.filter { it.weight / langTotal >= 0.08 }.map { it.name }.toSet() + Languages.chosen
        val topLang = p.languages.firstOrNull()?.name
        val vibes = p.vibes.map { it.name }.toSet()
        val nowMood = sessionArtists.map { it.lowercase(Locale.ROOT) }.toSet()
        val heardRecently = p.recent.filter { now - it.playedAt < 2L * 86_400_000 }.map { it.mediaId }.toSet()

        fun score(s: YtSong): Double? {
            if (s.mediaId in exclude || s.mediaId in p.skippedIds) return null
            val artists = s.artists.map { it.name.lowercase(Locale.ROOT) }
            if (artists.any { it in disliked }) return null
            val hay = " ${s.title.lowercase(Locale.ROOT)} ${s.album?.name.orEmpty().lowercase(Locale.ROOT)} "
            if (junk.any { it in hay } || s.durationSec > 15 * 60 || (s.durationSec in 1..59)) return null
            if (mode == Mode.FRESH && (s.mediaId in p.heardMediaIds || artists.any { it in top5 })) return null

            var sc = 0.0
            sc += 0.9 * ((agree[s.videoId] ?: 1) - 1)
            sc += 0.6 * (1.0 - ((bestPos[s.videoId] ?: 25).coerceAtMost(25) / 25.0))
            val aff = artists.maxOfOrNull { affinity[it] ?: 0.0 } ?: 0.0
            sc += when (mode) { Mode.FAMILIAR -> 1.2 * aff; Mode.SIMILAR -> 0.5 * aff; Mode.FRESH -> 0.0 }
            if (mode != Mode.FRESH) sc += 0.5 * (artists.maxOfOrNull { p.daypartArtists[it] ?: 0.0 } ?: 0.0)
            // An artist you like: up the list, whatever the plays say.
            if (mode != Mode.FRESH && artists.any { it in liked }) sc += 0.6
            // An artist you've listened through this session: the mood you're in right now.
            if (mode != Mode.FRESH && artists.any { it in nowMood }) sc += 0.7
            TasteAnalyzer.languageOf("${s.title} ${s.artistNames}")?.let { lang ->
                if (myLangs.isNotEmpty() && lang !in myLangs) sc -= 1.4 else if (lang == topLang) sc += 0.3
            }
            if (slowed.any { it in hay } && "Slowed + reverb" !in vibes && "Lo-fi" !in vibes) sc -= 1.0
            if (remix.any { it in hay } && "Remixes" !in vibes) sc -= 0.5
            if (live.any { it in hay } && "Live" !in vibes && "Acoustic" !in vibes) sc -= 0.4
            vibes.take(3).forEach { v -> if (TasteAnalyzer.vibeMatches(v, hay)) sc += 0.25 }
            if (s.isVideo) sc -= 0.3
            if (s.durationSec > 8 * 60) sc -= 0.5
            if (mode != Mode.FRESH && s.mediaId in heardRecently) sc -= 0.8
            return sc
        }

        val ranked = byId.values.mapNotNull { s -> score(s)?.let { s to it } }.sortedByDescending { it.second }.map { it.first }
        // Flow: cap per artist, one version per song, and no artist twice in a row.
        val cap = if (mode == Mode.FAMILIAR) 4 else 2
        val perArtist = HashMap<String, Int>()
        val keys = HashSet<String>(excludeKeys)
        val picked = ArrayList<YtSong>()
        for (s in ranked) {
            val a = s.artists.firstOrNull()?.name?.lowercase(Locale.ROOT).orEmpty()
            if ((perArtist[a] ?: 0) >= cap) continue
            if (!keys.add(songKey(s.title, s.artistNames))) continue
            perArtist[a] = (perArtist[a] ?: 0) + 1
            picked += s
            if (picked.size >= limit * 2) break
        }
        return spread(picked).take(limit)
    }

    /** Reorders so the same artist never plays twice in a row (when there's anyone else to put between). */
    private fun spread(list: List<YtSong>): List<YtSong> {
        val left = list.toMutableList()
        val out = ArrayList<YtSong>(list.size)
        var lastArtist: String? = null
        while (left.isNotEmpty()) {
            val i = left.indexOfFirst { it.artists.firstOrNull()?.name != lastArtist }.takeIf { it >= 0 } ?: 0
            val s = left.removeAt(i)
            out += s
            lastArtist = s.artists.firstOrNull()?.name
        }
        return out
    }
}
