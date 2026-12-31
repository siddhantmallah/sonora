package com.sonora.player.lyrics

/** One line while its timing is being set; [ms] is null until it has one. */
data class TimedLine(val text: String, val ms: Long?)

/** The timing editor's rules, apart from the screen. */
object LyricsTiming {
    /** What to start from: real times stay (with the offset worked in), guessed ones don't. */
    fun start(l: Lyrics): List<TimedLine> =
        l.lines.filter { it.text.isNotBlank() }.map { TimedLine(it.text, if (l.synced && !l.estimated) (it.timeMs - l.offsetMs).coerceAtLeast(0) else null) }

    /** Which line to begin at with the song at [ms]: the next one to be sung, so a tap doesn't move an earlier line here. */
    fun next(lines: List<TimedLine>, ms: Long): Int =
        lines.indexOfFirst { it.ms != null && it.ms >= ms }.takeIf { it >= 0 } ?: if (lines.any { it.ms != null }) lines.lastIndex else 0

    /** Line [i] is sung at [ms]. Lines before it can't come later, nor lines after it sooner: those lose their times. */
    fun mark(lines: List<TimedLine>, i: Int, ms: Long): List<TimedLine> = lines.mapIndexed { k, l ->
        when {
            k == i -> l.copy(ms = ms.coerceAtLeast(0))
            l.ms == null -> l
            k < i && l.ms > ms || k > i && l.ms < ms -> l.copy(ms = null)
            else -> l
        }
    }

    /** Moves line [i] by [delta], held between its neighbours. */
    fun nudge(lines: List<TimedLine>, i: Int, delta: Long): List<TimedLine> {
        val at = lines[i].ms ?: return lines
        val low = lines.take(i).mapNotNull { it.ms }.maxOrNull() ?: 0L
        val high = lines.drop(i + 1).mapNotNull { it.ms }.minOrNull() ?: Long.MAX_VALUE
        return lines.toMutableList().also { it[i] = it[i].copy(ms = (at + delta).coerceIn(low, high)) }
    }

    /** As an .lrc file. A line without a time shares the space between the ones around it. */
    fun toLrc(lines: List<TimedLine>, durationMs: Long): String {
        val t = LongArray(lines.size)
        var k = 0
        while (k < lines.size) {
            val own = lines[k].ms
            if (own != null) { t[k] = own; k++; continue }
            var e = k
            while (e < lines.size && lines[e].ms == null) e++
            val from = if (k == 0) 0L else t[k - 1]
            val to = lines.getOrNull(e)?.ms ?: maxOf(from + (e - k + 1) * 3_000L, 0L).let { if (durationMs > from) minOf(it, durationMs) else it }
            for (j in k until e) t[j] = from + (to - from) * (j - k + 1) / (e - k + 1)
            k = e
        }
        return lines.indices.joinToString("\n") { stamp(t[it]) + lines[it].text }
    }

    fun stamp(ms: Long) = "[%02d:%02d.%02d]".format(java.util.Locale.US, ms / 60_000, ms / 1000 % 60, ms % 1000 / 10)
}
