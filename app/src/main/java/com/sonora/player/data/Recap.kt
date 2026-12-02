package com.sonora.player.data

import androidx.compose.runtime.Immutable
import com.sonora.player.data.db.ExternalPlayEntity
import com.sonora.player.data.db.PlayEventEntity
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

/** One song in the yearly Recap. Listens from different apps that are clearly the same song count as one. */
@Immutable
data class RecapSong(
    val key: String,
    val title: String,
    val artist: String,
    val album: String?,
    val art: String?,
    val plays: Int,
    val minutes: Int,
    /** When you first played it this year. */
    val firstAt: Long,
    /** Its latest Radioly listen (phone song or YouTube Music), to play it again; null for songs only heard in other apps. */
    val event: PlayEventEntity?,
)

@Immutable
data class RecapArtist(
    val name: String,
    /** The cover of their song you played most. */
    val art: String?,
    val plays: Int,
    val minutes: Int,
    /** Their part of all the artist listening time this year (0..1). */
    val share: Float,
)

@Immutable
data class RecapAlbum(val title: String, val artist: String, val art: String?, val plays: Int, val minutes: Int)

/** When in the day you listen most, as a short name and a line about it. */
enum class DayPart(val title: String, val line: String) {
    MORNING("Early bird", "Most of your listening happened before noon. Plenty of days started with you pressing play."),
    AFTERNOON("Afternoon drifter", "Your music kept you company through the long middle of the day."),
    EVENING("Evening regular", "Once the day wound down, the music came on. Evenings were yours."),
    NIGHT("Night owl", "When most people were asleep, you were still listening."),
    ALL_DAY("All-day listener", "No favourite time. Morning, afternoon or late at night, something was playing."),
}

/** The listener-personality headline: a name and one line on why. */
@Immutable
data class Personality(val title: String, val line: String)

/**
 * How closely a listen from the YouTube Music account history is dated. The history only groups songs under
 * shelves like "Today", "Last week" or "October", so a listen is known to the day, to the week, to the month, or
 * only roughly (a shelf title Radioly can't read).
 */
enum class Dated { DAY, WEEK, MONTH, ROUGH }

/** One listen from the YouTube Music account history; [from] is when its shelf's window starts. */
data class AccountListen(val event: PlayEventEntity, val dated: Dated, val from: Long)

/** The most plays of one song in a single day. */
@Immutable
data class RepeatDay(val song: RecapSong, val plays: Int, val day: Long)

/** The day with the most listening, and the song you played most that day. */
@Immutable
data class BigDay(val day: Long, val minutes: Int, val song: RecapSong?)

/** The song you played most in one quarter of the year (0 = January to March). */
@Immutable
data class SeasonSong(val quarter: Int, val song: RecapSong, val plays: Int)

/**
 * Your year in music, worked out from everything Radioly knows: its own listening history, listens imported from
 * other apps (Spotify, Last.fm, Takeout…) and your YouTube Music account history. Everything here is plain data,
 * built once off the main thread when the Recap opens; nothing about it leaves the phone.
 */
@Immutable
data class Recap(
    val year: Int,
    /** 1 January, 00:00 (phone time), and the moment it was made. */
    val from: Long,
    val until: Long,
    val minutes: Long,
    /** Listens that counted (not skipped). */
    val plays: Int,
    val songs: Int,
    val artists: Int,
    val topSongs: List<RecapSong>,
    val topArtists: List<RecapArtist>,
    val topAlbum: RecapAlbum?,
    /** Minutes listened in each hour of the day, 0..23. */
    val byHour: List<Float>,
    val peakHour: Int?,
    val dayPart: DayPart?,
    /** Minutes listened in each month, January first. */
    val byMonth: List<Float>,
    /** 0 = January; null with no listening at all. */
    val busiestMonth: Int?,
    val longestStreak: Int,
    val streakFrom: Long?,
    val streakTo: Long?,
    /** Days of the year with at least one listen. */
    val activeDays: Int,
    val firstSong: RecapSong?,
    val firstSongAt: Long?,
    /** Artists played for the very first time this year, and the ones you played most of them. */
    val newArtists: Int,
    val discoveries: List<RecapArtist>,
    /** False when Radioly's records start this year, so "new" means "new to Radioly". */
    val historyBefore: Boolean,
    val personality: Personality,
    /** Where the listening came from (source → minutes), biggest first. */
    val sources: List<Pair<String, Long>>,
    /** Fewer than [RecapEngine.FEW] listens: the Recap still works, and says it's a short one. */
    val sparse: Boolean,
    val empty: Boolean,
    // ---- More of the year
    /** The most plays of one song in a single day, when it's 3 or more. */
    val onRepeat: RepeatDay?,
    /** Minutes by day of the week, Sunday first (index = Calendar.DAY_OF_WEEK - 1). */
    val byWeekday: List<Float>,
    /** Average minutes on a weekday and on a weekend day, over every day of the year so far. */
    val weekdayAvg: Float,
    val weekendAvg: Float,
    val biggestDay: BigDay?,
    /** The most played song of each quarter so far (null for a quarter with nothing in it), January–March first. */
    val seasons: List<SeasonSong?>,
    /** Songs heard for the very first time this year (anywhere Radioly knows of), and the one you played most. */
    val newSongs: Int,
    val bestFind: RecapSong?,
    /** Songs started in Radioly this year, and how many of them you skipped. */
    val started: Int,
    val skipped: Int,
    /** In how many of the year's months so far you played your top artist, and how many months that is. */
    val topArtistMonths: Int,
    val monthsSoFar: Int,
    /** YouTube Music account-history listens that counted this year (played outside Radioly). */
    val accountListens: Int,
    // ---- A song for each story to play while it's on screen
    val artistSong: RecapSong?,
    val albumSong: RecapSong?,
    val monthSong: RecapSong?,
    val dayPartSong: RecapSong?,
    val discoverySong: RecapSong?,
) {
    val songOfTheYear: RecapSong? get() = topSongs.firstOrNull()
}

object RecapEngine {
    private const val DAY = 86_400_000L
    /** Below this many listens the year is "a quiet one". */
    const val FEW = 10

    /** The Recap is offered through December (phone time). */
    fun inSeason(now: Long = System.currentTimeMillis()): Boolean =
        Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.MONTH) == Calendar.DECEMBER

    fun yearOf(now: Long = System.currentTimeMillis()): Int = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)

    /** 1 January of [year], midnight on the phone's clock. */
    fun yearStart(year: Int): Long = Calendar.getInstance().apply { clear(); set(year, Calendar.JANUARY, 1) }.timeInMillis

    /**
     * Dates the YouTube Music account history as closely as its shelves allow. [shelves] are the history page's
     * shelves in order (newest first), each a title ("Today", "Yesterday", "This week", "Last week", "Last month",
     * a month like "October" or "October 2025", or a year) and its songs. "Today" and "Yesterday" are known to the
     * day; weeks to the week; months to the month. A title Radioly can't read keeps the old rough guess (a few weeks
     * ago), which still counts toward totals but not toward any date.
     */
    fun datedHistory(shelves: List<Pair<String, List<PlayEventEntity>>>, now: Long = System.currentTimeMillis()): List<AccountListen> {
        val today = InsightsEngine.startOfDay(now)
        val cal = Calendar.getInstance()
        fun monthStart(year: Int, month: Int) = Calendar.getInstance().apply { clear(); set(year, month, 1) }.timeInMillis
        cal.timeInMillis = now
        val thisYear = cal.get(Calendar.YEAR)
        val thisMonth = cal.get(Calendar.MONTH)
        val weekStart = Calendar.getInstance().apply {
            timeInMillis = today
            while (get(Calendar.DAY_OF_WEEK) != firstDayOfWeek) add(Calendar.DAY_OF_YEAR, -1)
        }.timeInMillis
        val names = monthNames()
        val out = ArrayList<AccountListen>()
        var lastFrom = now
        for ((rawTitle, events) in shelves) {
            val title = rawTitle.trim().lowercase()
            // (window start, window end, how precise)
            val w: Triple<Long, Long, Dated> = when (title) {
                "today" -> Triple(today, now, Dated.DAY)
                "yesterday" -> Triple(today - DAY, today, Dated.DAY)
                "this week" -> Triple(minOf(weekStart, today - DAY), today - DAY, Dated.WEEK)
                "last week" -> Triple(weekStart - 7 * DAY, weekStart, Dated.WEEK)
                "this month" -> Triple(monthStart(thisYear, thisMonth), minOf(weekStart, now), Dated.MONTH)
                "last month" -> {
                    val y = if (thisMonth == 0) thisYear - 1 else thisYear
                    val m = (thisMonth + 11) % 12
                    Triple(monthStart(y, m), monthStart(thisYear, thisMonth), Dated.MONTH)
                }
                else -> parseMonth(title, names, thisYear, thisMonth)?.let { (y, m) ->
                    val s = monthStart(y, m)
                    val e = if (m == 11) monthStart(y + 1, 0) else monthStart(y, m + 1)
                    Triple(s, minOf(e, now), Dated.MONTH)
                } ?: title.toIntOrNull()?.takeIf { it in 2005 until thisYear }?.let { y ->
                    // A whole earlier year: only good for "was it new this year?".
                    Triple(yearStart(y), yearStart(y + 1), Dated.ROUGH)
                } ?: run {
                    val at = minOf(now - 20 * DAY, lastFrom)
                    Triple(at - 15 * DAY, at, Dated.ROUGH)
                }
            }
            val from = w.first
            // (Early in a month "This month" can start after the week does: the window is then just its first moment.)
            val to = maxOf(w.second, from + 1)
            val dated = w.third
            // Spread a shelf's songs back from the end of its window (keeping their order), never out of it.
            val anchor = if (dated == Dated.DAY) minOf(to - 1, maxOf(from, now - 60_000)) else from + (to - from) / 2
            events.forEachIndexed { i, e ->
                val at = (anchor - i * 60_000L).coerceIn(from, maxOf(from, to - 1))
                out += AccountListen(e.copy(playedAt = at), dated, from)
            }
            lastFrom = minOf(lastFrom, from)
        }
        return out
    }

    /** Month names in English and the phone's language, long and short, lower case → 0..11. */
    private fun monthNames(): Map<String, Int> {
        val m = HashMap<String, Int>()
        for (loc in listOf(Locale.ENGLISH, Locale.getDefault())) {
            val s = DateFormatSymbols.getInstance(loc)
            s.months.forEachIndexed { i, n -> if (i < 12 && n.isNotBlank()) m[n.lowercase(loc)] = i }
            s.shortMonths.forEachIndexed { i, n -> if (i < 12 && n.isNotBlank()) m[n.lowercase(loc).trimEnd('.')] = i }
        }
        return m
    }

    /** "october" → (this year or last, 9); "october 2025" → (2025, 9); anything else → null. */
    private fun parseMonth(title: String, names: Map<String, Int>, thisYear: Int, thisMonth: Int): Pair<Int, Int>? {
        val parts = title.split(' ', ',').filter { it.isNotBlank() }
        if (parts.isEmpty() || parts.size > 2) return null
        val month = names[parts[0].trimEnd('.')] ?: parts.getOrNull(1)?.let { names[it.trimEnd('.')] } ?: return null
        val yearPart = parts.firstNotNullOfOrNull { it.toIntOrNull() }
        if (parts.size == 2 && yearPart == null) return null
        val year = yearPart ?: if (month <= thisMonth) thisYear else thisYear - 1
        if (year > thisYear || (year == thisYear && month > thisMonth)) return null
        return year to month
    }

    /**
     * Builds the Recap for the year [now] falls in.
     *
     * [own] and [external] are all of Radioly's history and all imported listens (all time: "new artists" needs to
     * know what came before this year). [ytAccount] is the YouTube Music account history, dated by [datedHistory]:
     * its listens count toward totals, songs and artists; the ones known to the day also toward active days, the
     * streak, the week and your biggest day; the ones known to the week or month toward months, seasons and loyalty.
     * They never count toward hours or the first song of the year, and a listen Radioly already has isn't counted twice.
     */
    fun compute(
        own: List<PlayEventEntity>,
        external: List<ExternalPlayEntity>,
        ytAccount: List<AccountListen>,
        now: Long = System.currentTimeMillis(),
    ): Recap {
        val year = yearOf(now)
        val start = yearStart(year)
        // Radioly's own listens and the imported ones, merged the same way Insights merges them.
        val all = InsightsEngine.listens(own, external)
        val timed = all.filter { it.at in start..now }

        // The account history, minus what Radioly already has: a song Radioly played since the shelf's window began is
        // that same listen (Radioly's YouTube plays show up there too) or the account shows a later one anyway.
        val ownLatest = HashMap<String, Long>()
        for (e in own) { val p = ownLatest[e.mediaId]; if (p == null || e.playedAt > p) ownLatest[e.mediaId] = e.playedAt }
        val account = ytAccount
            .filter { a -> (ownLatest[a.event.mediaId] ?: Long.MIN_VALUE) < a.from - DAY }
            .distinctBy { it.event.mediaId to it.from }
            .map { a ->
                val e = a.event
                a.dated to Listen(e.mediaId, e.title, e.artist, e.artUri, e.playedAt, e.listenedMs, false, "YouTube Music", e.album)
            }
        val accountYear = account.filter { it.second.at in start..now }
        val elsewhere = accountYear.map { it.second }
        val dayDated = accountYear.filter { it.first == Dated.DAY }.map { it.second }
        val monthDated = accountYear.filter { it.first != Dated.ROUGH }.map { it.second }
        val counted = timed + elsewhere

        // A listen counts when it wasn't skipped. Imported listens carry no skip flag: a few seconds' play is one.
        fun counts(l: Listen) = !l.skipped && !(l.key.startsWith("ext:") && l.ms in 1..29_999)
        val heard = counted.filter(::counts)
        val heardTimed = timed.filter(::counts)
        // Listens known to the day (for days and weeks), and to the month (for months and seasons).
        val heardDay = heardTimed + dayDated
        val heardDated = heardTimed + monthDated

        // Radioly's latest listen of each song (to play it again), and covers to lend to imported listens.
        val eventById = HashMap<String, PlayEventEntity>()
        for (e in own.asSequence() + ytAccount.asSequence().map { it.event }) {
            val prev = eventById[e.mediaId]
            if (prev == null || e.playedAt > prev.playedAt) eventById[e.mediaId] = e
        }
        val artBySong = HashMap<String, String>()
        for (e in own) if (e.artUri != null) artBySong.putIfAbsent(songKey(e.title, e.artist, e.mediaId), e.artUri)

        // ---- Songs
        val keyOf = HashMap<Listen, String>()
        fun key(l: Listen) = keyOf.getOrPut(l) { songKey(l.title, l.artist, l.key) }
        val bySong = heard.groupBy(::key)
        val songEntries = bySong.mapValues { (k, ls) ->
            val latest = ls.maxBy { it.at }
            val mine = ls.filter { !it.key.startsWith("ext:") }.maxByOrNull { it.at }
            RecapSong(
                key = k, title = latest.title, artist = latest.artist,
                album = ls.firstNotNullOfOrNull { it.album?.takeIf(::knownName) },
                art = ls.firstNotNullOfOrNull { it.art } ?: artBySong[k],
                plays = ls.size, minutes = (ls.sumOf { it.ms } / 60_000).toInt(), firstAt = ls.minOf { it.at },
                event = mine?.let { eventById[it.key] },
            )
        }
        val songOrder = compareByDescending<RecapSong> { it.plays }.thenByDescending { it.minutes }
        val topSongs = songEntries.values.sortedWith(songOrder).take(10)

        /** The song played most among [ls] (ties: the one played longest), and how many times. */
        fun topOf(ls: List<Listen>): Pair<RecapSong, Int>? {
            if (ls.isEmpty()) return null
            val e = ls.groupBy(::key).maxWithOrNull(
                compareBy<Map.Entry<String, List<Listen>>> { it.value.size }.thenBy { g -> g.value.sumOf { it.ms } },
            ) ?: return null
            return songEntries[e.key]?.let { it to e.value.size }
        }

        // ---- Artists (blank and "<unknown>" left out), each with the cover of the song of theirs you played most
        val artistMs = HashMap<String, Long>()
        val artistPlays = HashMap<String, Int>()
        val artistSongs = HashMap<String, HashMap<String, Int>>()
        for (l in heard) {
            val sk = key(l)
            for (a in splitArtists(l.artist)) {
                if (!knownName(a)) continue
                artistMs[a] = (artistMs[a] ?: 0L) + l.ms
                artistPlays[a] = (artistPlays[a] ?: 0) + 1
                artistSongs.getOrPut(a) { HashMap() }.let { m -> m[sk] = (m[sk] ?: 0) + 1 }
            }
        }
        val totalArtistMs = artistMs.values.sum().coerceAtLeast(1L)
        fun artist(name: String) = RecapArtist(
            name = name,
            art = artistSongs[name].orEmpty().entries.sortedByDescending { it.value }.firstNotNullOfOrNull { songEntries[it.key]?.art },
            plays = artistPlays[name] ?: 0,
            minutes = ((artistMs[name] ?: 0L) / 60_000).toInt(),
            share = (artistMs[name] ?: 0L).toFloat() / totalArtistMs,
        )
        /** The artist's song you played most. */
        fun songOf(name: String): RecapSong? = artistSongs[name].orEmpty().entries
            .mapNotNull { e -> songEntries[e.key]?.let { it to e.value } }
            .maxWithOrNull(compareBy<Pair<RecapSong, Int>> { it.second }.thenBy { it.first.minutes })?.first
        val artistOrder = artistMs.keys.sortedWith(compareByDescending<String> { artistMs[it] ?: 0L }.thenByDescending { artistPlays[it] ?: 0 })
        val topArtists = artistOrder.take(5).map(::artist)

        // ---- Album: the one you played most (singles named after their only song are left out)
        val albumListens = heard.filter { l -> l.album?.let { knownName(it) && !it.equals(l.title, ignoreCase = true) } == true }
            .groupBy { it.album!!.trim().lowercase() }
            .maxByOrNull { it.value.size }?.value
            ?.takeIf { it.size >= 2 }
        val topAlbum = albumListens?.let { ls ->
            RecapAlbum(
                title = ls.first().album!!.trim(),
                artist = ls.map { splitArtists(it.artist).first() }.filter(::knownName).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty(),
                art = ls.firstNotNullOfOrNull { it.art } ?: ls.firstNotNullOfOrNull { artBySong[key(it)] },
                plays = ls.size, minutes = (ls.sumOf { it.ms } / 60_000).toInt(),
            )
        }

        // ---- Hours and months (on the phone's clock)
        val cal = Calendar.getInstance()
        val byHour = FloatArray(24)
        val byMonth = FloatArray(12)
        for (l in timed) {
            cal.timeInMillis = l.at
            byHour[cal.get(Calendar.HOUR_OF_DAY)] += l.ms / 60_000f
            byMonth[cal.get(Calendar.MONTH)] += l.ms / 60_000f
        }
        // The account history's listens land in the month their shelf says (or roughly, a few weeks back).
        for (l in elsewhere) { cal.timeInMillis = l.at; byMonth[cal.get(Calendar.MONTH)] += l.ms / 60_000f }
        val hourTotal = byHour.sum()
        val peakHour = if (hourTotal > 0f) byHour.indices.maxBy { byHour[it] } else null
        fun partHours(p: DayPart): Set<Int> = when (p) {
            DayPart.MORNING -> (5..11).toSet()
            DayPart.AFTERNOON -> (12..16).toSet()
            DayPart.EVENING -> (17..21).toSet()
            DayPart.NIGHT -> ((22..23) + (0..4)).toSet()
            DayPart.ALL_DAY -> peakHour?.let { h -> setOf((h + 23) % 24, h, (h + 1) % 24) }.orEmpty()
        }
        val dayPart = if (hourTotal <= 0f) null else {
            fun part(p: DayPart) = partHours(p).sumOf { byHour[it].toDouble() }.toFloat() / hourTotal
            val shares = listOf(DayPart.MORNING, DayPart.AFTERNOON, DayPart.EVENING, DayPart.NIGHT).associateWith(::part)
            val best = shares.maxBy { it.value }
            // Spread evenly (no part of the day stands out): an all-day listener.
            if (best.value < 0.34f) DayPart.ALL_DAY else best.key
        }
        val busiestMonth = if (byMonth.sum() > 0f) byMonth.indices.maxBy { byMonth[it] } else null

        // ---- Days: active days, the streak, the week and your biggest day (listens known to the day)
        val dayMinutes = HashMap<Int, Float>()
        val byWeekday = FloatArray(7)
        for (l in timed + dayDated) {
            cal.timeInMillis = l.at
            val doy = cal.get(Calendar.DAY_OF_YEAR)
            dayMinutes[doy] = (dayMinutes[doy] ?: 0f) + l.ms / 60_000f
            byWeekday[cal.get(Calendar.DAY_OF_WEEK) - 1] += l.ms / 60_000f
        }
        val heardByDay = heardDay.groupBy { cal.timeInMillis = it.at; cal.get(Calendar.DAY_OF_YEAR) }
        val days = heardByDay.keys

        // ---- Longest run of days in a row with at least one listen
        var streak = 0
        var streakEnd = -1
        var run = 0
        var prev = -10
        for (d in days.sorted()) {
            run = if (d == prev + 1) run + 1 else 1
            prev = d
            if (run > streak) { streak = run; streakEnd = d }
        }
        fun dayMillis(doy: Int) = Calendar.getInstance().apply { clear(); set(Calendar.YEAR, year); set(Calendar.DAY_OF_YEAR, doy) }.timeInMillis
        val streakTo = if (streak > 0) dayMillis(streakEnd) else null
        val streakFrom = if (streak > 0) dayMillis(streakEnd - streak + 1) else null

        // Weekdays against weekends, as an average day of each (counting the days with no music too).
        var weekdays = 0
        var weekendDays = 0
        val walk = Calendar.getInstance().apply { timeInMillis = start }
        while (walk.timeInMillis <= now) {
            val dow = walk.get(Calendar.DAY_OF_WEEK)
            if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) weekendDays++ else weekdays++
            walk.add(Calendar.DAY_OF_YEAR, 1)
        }
        val weekendMin = byWeekday[Calendar.SATURDAY - 1] + byWeekday[Calendar.SUNDAY - 1]
        val weekdayMin = byWeekday.sum() - weekendMin
        val weekdayAvg = if (weekdays > 0) weekdayMin / weekdays else 0f
        val weekendAvg = if (weekendDays > 0) weekendMin / weekendDays else 0f

        val biggestDay = dayMinutes.maxByOrNull { it.value }?.takeIf { it.value >= 1f }?.let { (doy, min) ->
            BigDay(dayMillis(doy), min.toInt(), heardByDay[doy]?.let { topOf(it)?.first })
        }

        // ---- On repeat: the most plays of one song in a single day (Radioly's and imported listens, known to the minute)
        val onRepeat = heardTimed.groupBy { cal.timeInMillis = it.at; cal.get(Calendar.DAY_OF_YEAR) to key(it) }
            .maxWithOrNull(compareBy<Map.Entry<Pair<Int, String>, List<Listen>>> { it.value.size }.thenBy { g -> g.value.sumOf { it.ms } })
            ?.takeIf { it.value.size >= 3 }
            ?.let { e -> songEntries[e.key.second]?.let { RepeatDay(it, e.value.size, dayMillis(e.key.first)) } }

        // ---- The first song of the year
        val first = heardTimed.minByOrNull { it.at }
        val firstSong = first?.let { songEntries[key(it)] }

        // ---- Discoveries: artists and songs whose very first listen (anywhere Radioly knows of) is this year. The
        // account history reaches back past this year too, so it helps tell what's really new.
        val firstEver = HashMap<String, Long>()
        val firstEverSong = HashMap<String, Long>()
        for (l in all.asSequence() + account.asSequence().map { it.second }) {
            val sk = key(l)
            val ts = firstEverSong[sk]
            if (ts == null || l.at < ts) firstEverSong[sk] = l.at
            for (a in splitArtists(l.artist)) {
                if (!knownName(a)) continue
                val t = firstEver[a]
                if (t == null || l.at < t) firstEver[a] = l.at
            }
        }
        val newOnes = artistOrder.filter { (firstEver[it] ?: 0L) >= start }
        val historyBefore = all.any { it.at < start } || account.any { it.second.at < start }
        val newSongKeys = songEntries.keys.filter { (firstEverSong[it] ?: 0L) >= start }
        val bestFind = newSongKeys.mapNotNull { songEntries[it] }.sortedWith(songOrder).firstOrNull()

        // ---- Seasons: the song you played most in each quarter so far
        cal.timeInMillis = now
        val quartersSoFar = cal.get(Calendar.MONTH) / 3 + 1
        val monthsSoFar = cal.get(Calendar.MONTH) + 1
        val byQuarter = heardDated.groupBy { cal.timeInMillis = it.at; cal.get(Calendar.MONTH) / 3 }
        val seasons = (0 until quartersSoFar).map { q -> byQuarter[q]?.let(::topOf)?.let { (s, n) -> SeasonSong(q, s, n) } }

        // ---- Loyalty: in how many months you came back to your top artist
        val topName = topArtists.firstOrNull()?.name
        val topArtistMonths = if (topName == null) 0 else heardDated.asSequence()
            .filter { l -> splitArtists(l.artist).any { it == topName } }
            .map { cal.timeInMillis = it.at; cal.get(Calendar.MONTH) }.toSet().size

        // ---- Skips: only Radioly knows what you skipped
        val ownYear = own.filter { it.playedAt in start..now }

        // ---- A song for each story
        val monthSong = busiestMonth?.let { m -> topOf(heard.filter { cal.timeInMillis = it.at; cal.get(Calendar.MONTH) == m })?.first }
        val dayPartSong = dayPart?.let { p ->
            val hours = partHours(p)
            topOf(heardTimed.filter { cal.timeInMillis = it.at; cal.get(Calendar.HOUR_OF_DAY) in hours })?.first
        }

        val plays = heard.size
        val distinctArtists = artistMs.size
        val recapSongs = bySong.size
        val minutes = counted.sumOf { it.ms } / 60_000
        val personality = personality(plays, distinctArtists, topSongs.firstOrNull(), topArtists.firstOrNull(), newOnes.size, historyBefore, bySong.values.filter { it.size >= 3 }.sumOf { it.size }, year)

        return Recap(
            year = year, from = start, until = now,
            minutes = minutes, plays = plays, songs = recapSongs, artists = distinctArtists,
            topSongs = topSongs, topArtists = topArtists, topAlbum = topAlbum,
            byHour = byHour.toList(), peakHour = peakHour, dayPart = dayPart,
            byMonth = byMonth.toList(), busiestMonth = busiestMonth,
            longestStreak = streak, streakFrom = streakFrom, streakTo = streakTo, activeDays = days.size,
            firstSong = firstSong, firstSongAt = first?.at,
            newArtists = newOnes.size, discoveries = newOnes.take(3).map(::artist), historyBefore = historyBefore,
            personality = personality,
            sources = counted.groupBy { it.source }.map { (k, v) -> k to v.sumOf { it.ms } / 60_000 }.filter { it.second > 0 }.sortedByDescending { it.second },
            sparse = plays < FEW,
            empty = counted.isEmpty(),
            onRepeat = onRepeat,
            byWeekday = byWeekday.toList(), weekdayAvg = weekdayAvg, weekendAvg = weekendAvg,
            biggestDay = biggestDay,
            seasons = seasons,
            newSongs = newSongKeys.size, bestFind = bestFind,
            started = ownYear.size, skipped = ownYear.count { it.skipped },
            topArtistMonths = topArtistMonths, monthsSoFar = monthsSoFar,
            accountListens = elsewhere.size,
            artistSong = topName?.let(::songOf),
            albumSong = albumListens?.let { topOf(it)?.first },
            monthSong = monthSong,
            dayPartSong = dayPartSong,
            discoverySong = newOnes.firstOrNull()?.let(::songOf),
        )
    }

    /**
     * The headline: which kind of listener the year shows. Checked from the most telling sign down: one artist
     * running the show, one song on repeat, lots of new names, the same favourites again and again; otherwise a bit
     * of everything. A short year gets a kind word instead of a label it hasn't earned.
     */
    private fun personality(
        plays: Int, artists: Int, topSong: RecapSong?, topArtist: RecapArtist?, newArtists: Int, historyBefore: Boolean,
        repeatPlays: Int, year: Int,
    ): Personality {
        if (plays == 0) return Personality(
            "Just getting started",
            "Radioly hasn't heard much from you in $year yet. Play a few songs and this fills in as you go.",
        )
        if (plays < FEW) return Personality(
            "Just getting started",
            "Only $plays ${if (plays == 1) "listen" else "listens"} so far this year, so this is a first sketch. Next year's Recap will know you much better.",
        )
        val songShare = (topSong?.plays ?: 0).toFloat() / plays
        val pct = ((topArtist?.share ?: 0f) * 100).toInt()
        return when {
            topArtist != null && topArtist.share >= 0.30f -> Personality(
                "The Loyalist",
                "${topArtist.name} took $pct% of your listening. When you find someone you like, you stay.",
            )
            topSong != null && plays >= 25 && (songShare >= 0.08f || topSong.plays >= 50) -> Personality(
                "The Repeat Player",
                "You played “${topSong.title}” ${topSong.plays} times. Some songs don't wear out.",
            )
            historyBefore && artists >= 15 && newArtists * 2 >= artists -> Personality(
                "The Explorer",
                "More than half of the $artists artists you played this year were new to you. You went looking.",
            )
            artists >= 20 && artists.toFloat() / plays >= 0.35f -> Personality(
                "The Explorer",
                "$artists different artists in $plays plays. You rarely stayed in one place for long.",
            )
            repeatPlays.toFloat() / plays >= 0.6f -> Personality(
                "The Comfort Listener",
                "Most of your plays were songs you'd already heard at least three times. You know what you like.",
            )
            else -> Personality(
                "The All-Rounder",
                "A bit of everything: favourites on repeat, some new names, and no one artist running the show.",
            )
        }
    }

    /**
     * Groups listens of the same song from different places: "Song (Official Video)" by "A, B" on YouTube and
     * "Song" by "A" from Spotify are one song. Falls back to the listen's own id when the title has no letters.
     */
    private fun songKey(title: String, artist: String, fallback: String): String {
        val t = norm(com.sonora.player.lyrics.LyricsRepository.cleanTitle(title))
        if (t.isEmpty()) return fallback
        return t + "|" + norm(splitArtists(artist).first())
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** A real name: not blank, and not MediaStore's "<unknown>" for untagged files. */
    private fun knownName(a: String) = a.isNotBlank() && !a.equals("<unknown>", ignoreCase = true) &&
        !a.equals("Unknown artist", ignoreCase = true) && !a.equals("Unknown album", ignoreCase = true)
}
