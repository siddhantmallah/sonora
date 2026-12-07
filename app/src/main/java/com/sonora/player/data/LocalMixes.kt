package com.sonora.player.data

import com.sonora.player.data.db.PlayEventEntity
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * Mixes and autoplay from the songs on the phone alone: for Play builds (no YouTube Music), offline, and as a fallback
 * when online radio fails. Which artists go together is learnt from how you listen, not from a catalogue:
 *  - Played together: artists you play in the same sitting (songs less than half an hour apart) belong together.
 *  - Genre and era: the same genre tag, and records from the same few years.
 *  - Taste: artists you play often and fully rank up; songs you skip straight away, and artists you keep skipping,
 *    are left out.
 * With no listening history yet, the library itself is the taste: the artists you keep the most songs of.
 */
object LocalMixes {
    private const val SESSION_GAP_MS = 30L * 60_000

    private fun key(name: String) = name.lowercase(Locale.ROOT).trim()

    /** How strongly each pair of artists goes together (by [key]), from listening sessions. Symmetric. */
    fun coListened(events: List<PlayEventEntity>): Map<String, Map<String, Double>> {
        val out = HashMap<String, HashMap<String, Double>>()
        val sorted = events.filter { !it.skipped }.sortedBy { it.playedAt }
        var session = ArrayList<PlayEventEntity>()
        fun flush() {
            val artists = session.flatMap { splitArtists(it.artist) }.map(::key).filter { it.isNotBlank() }.distinct()
            if (artists.size in 2..40) for (a in artists) for (b in artists) if (a != b) {
                // Shared by many artists, a sitting says less about any one pair.
                val m = out.getOrPut(a) { HashMap() }
                m[b] = (m[b] ?: 0.0) + 1.0 / (artists.size - 1)
            }
            session = ArrayList()
        }
        for (e in sorted) {
            if (session.isNotEmpty() && e.playedAt - session.last().playedAt > SESSION_GAP_MS) flush()
            session += e
        }
        flush()
        return out
    }

    /**
     * The library's own taste when there's no history: artists by how many of their songs are on the phone, with
     * up to five of their songs each, as if they had been played a month ago.
     */
    fun libraryEvents(library: List<Song>, now: Long, artists: Int = 8): List<PlayEventEntity> =
        library.filter { it.artist.isNotBlank() && !it.artist.equals("<unknown>", true) }
            .groupBy { splitArtists(it.displayArtist).first() }
            .entries.sortedByDescending { it.value.size }.take(artists)
            .flatMap { (_, songs) -> songs.sortedByDescending { it.dateAddedSec }.take(5) }
            .map { s ->
                PlayEventEntity(
                    mediaId = s.id.toString(), title = s.title, artist = s.artist, album = s.album, artUri = null,
                    durationMs = s.durationMs, playedAt = now - 30L * 86_400_000, listenedMs = s.durationMs, skipped = false,
                )
            }

    /** Artists related to [seed] (by [key]), best first, with how related they are. */
    fun related(
        seed: String,
        byArtist: Map<String, List<Song>>,
        together: Map<String, Map<String, Double>>,
        p: TasteProfile,
    ): List<Pair<String, Double>> {
        val s = key(seed)
        val mine = byArtist[s].orEmpty()
        val genres = mine.mapNotNull { it.genre?.lowercase(Locale.ROOT)?.trim()?.takeIf { g -> g.isNotBlank() && g != "unknown" } }.toSet()
        val years = mine.map { it.year }.filter { it > 1900 }
        val midYear = if (years.isEmpty()) 0 else years.sorted()[years.size / 2]
        val topWeight = p.topArtists.firstOrNull()?.weight?.takeIf { it > 0 } ?: 1.0
        val affinity = p.topArtists.associate { key(it.name) to it.weight / topWeight }
        val disliked = p.dislikedArtists.map(::key).toSet()
        val co = together[s].orEmpty()
        val coMax = co.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        return byArtist.keys.asSequence().filter { it != s && it !in disliked }.map { a ->
            val songs = byArtist.getValue(a)
            var score = 1.4 * ((co[a] ?: 0.0) / coMax)
            if (genres.isNotEmpty() && songs.any { it.genre?.lowercase(Locale.ROOT)?.trim() in genres }) score += 0.7
            if (midYear > 0) {
                val theirs = songs.map { it.year }.filter { it > 1900 }
                if (theirs.isNotEmpty() && abs(theirs.sorted()[theirs.size / 2] - midYear) <= 4) score += 0.3
            }
            // Loving both counts, but never on its own: they still need to be played together, or share a genre or era.
            score += 0.3 * (affinity[a] ?: 0.0)
            a to score
        }.filter { it.second >= 0.5 }.sortedByDescending { it.second }.toList()
    }

    /**
     * Up to [count] Daily Mixes from the phone: one per top artist who has songs here, their songs woven with songs
     * by the artists that go with them. A song is in one mix at most. [seed] varies the picks from day to day.
     */
    fun dailyMixes(
        library: List<Song>,
        p: TasteProfile,
        events: List<PlayEventEntity>,
        seed: Int,
        count: Int = 4,
        now: Long = System.currentTimeMillis(),
        fromLibraryOnly: Boolean = false,
    ): List<SmartMix> {
        val byArtist = library.groupBy { key(splitArtists(it.displayArtist).first()) }
        val together = coListened(events)
        val heardRecently = p.recent.filter { now - it.playedAt < 2L * 86_400_000 }.map { it.mediaId }.toSet()
        val favourite = p.topTracks.map { it.mediaId }.toSet()
        val used = HashSet<Long>()
        val out = ArrayList<SmartMix>()
        val seeds = p.topArtists.map { it.name }.filter { key(it) in byArtist }.ifEmpty {
            byArtist.entries.sortedByDescending { it.value.size }.map { it.value.first().displayArtist }
        }
        for ((i, artist) in seeds.withIndex()) {
            if (out.size >= count) break
            val rnd = Random(seed * 31 + i)
            fun pick(songs: List<Song>, n: Int) = songs
                .filter { it.id !in used && it.id.toString() !in p.skippedIds }
                // Songs you love first, then a daily shuffle; ones heard in the last two days go to the back.
                .sortedWith(compareBy<Song>({ it.id.toString() in heardRecently }, { it.id.toString() !in favourite }).thenBy { rnd.nextInt() })
                .take(n)
            val core = pick(byArtist[key(artist)].orEmpty(), 8)
            val others = related(artist, byArtist, together, p).take(6)
            val guests = others.flatMap { (a, _) -> pick(byArtist.getValue(a), 3) }
            val tracks = spread(interleave(core, guests, every = 2))
            if (tracks.size < 6) continue
            tracks.forEach { used += it.id }
            val names = (listOf(artist) + others.mapNotNull { (a, _) -> byArtist[a]?.first()?.displayArtist }).distinct().take(3)
            out += SmartMix(
                "local$i", "Daily Mix ${out.size + 1}", names.joinToString(", "), tracks.map { Track.Local(it) },
                if (fromLibraryOnly) "From your library" else "Because you love $artist",
            )
        }
        return out
    }

    /**
     * What to play after [seeds] (the songs just played, most recent first) when the queue runs out: songs by the
     * same and related artists that aren't queued, never the same artist twice in a row. [avoidArtists]: skipped
     * this session.
     */
    fun next(
        seeds: List<Song>,
        library: List<Song>,
        p: TasteProfile,
        events: List<PlayEventEntity>,
        exclude: Set<Long>,
        limit: Int = 15,
        avoidArtists: Set<String> = emptySet(),
        now: Long = System.currentTimeMillis(),
    ): List<Song> {
        if (seeds.isEmpty()) return emptyList()
        val byArtist = library.groupBy { key(splitArtists(it.displayArtist).first()) }
        val together = coListened(events)
        val avoid = avoidArtists.map(::key).toSet() + p.dislikedArtists.map(::key)
        val heardRecently = p.recent.filter { now - it.playedAt < 6 * 3_600_000L }.map { it.mediaId }.toSet()
        val score = HashMap<String, Double>()
        seeds.take(3).forEachIndexed { i, s ->
            val w = 1.0 / (i + 1)
            val a = key(splitArtists(s.displayArtist).first())
            score[a] = (score[a] ?: 0.0) + 0.8 * w
            related(s.displayArtist, byArtist, together, p).take(8).forEach { (b, r) -> score[b] = (score[b] ?: 0.0) + r * w }
        }
        val rnd = Random(now / 3_600_000)
        val pool = score.entries.filter { it.key !in avoid }.sortedByDescending { it.value }.take(10).flatMap { (a, _) ->
            byArtist[a].orEmpty().filter { it.id !in exclude && it.id.toString() !in p.skippedIds && it.id.toString() !in heardRecently }
                .shuffled(rnd).take(4)
        }
        return spread(pool).take(limit)
    }

    private fun interleave(a: List<Song>, b: List<Song>, every: Int): List<Song> {
        if (b.isEmpty()) return a
        val out = ArrayList<Song>(a.size + b.size)
        var bi = 0
        a.forEachIndexed { i, t ->
            out += t
            if ((i + 1) % every == 0 && bi < b.size) out += b[bi++]
        }
        while (bi < b.size) out += b[bi++]
        return out
    }

    /** Never the same artist twice in a row, when there's anyone else to put between. */
    private fun spread(list: List<Song>): List<Song> {
        val left = list.toMutableList()
        val out = ArrayList<Song>(list.size)
        var last: String? = null
        while (left.isNotEmpty()) {
            val i = left.indexOfFirst { key(it.displayArtist) != last }.takeIf { it >= 0 } ?: 0
            val s = left.removeAt(i)
            out += s
            last = key(s.displayArtist)
        }
        return out
    }
}
