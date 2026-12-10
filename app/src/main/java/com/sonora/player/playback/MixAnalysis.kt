package com.sonora.player.playback

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/*
 * How Radioly listens to two songs before it mixes them. Plain Kotlin, no Android, so it's unit-tested on the PC.
 *
 * The end of the playing song and the start of the next one are decoded ahead of time (MixDecoder), and each is read
 * for its loudness over time, where the sound really starts and stops, whether it fades, and its beat: tempo, where the
 * beats fall, and which beat starts a bar. MixPlanner then picks the transition a DJ would:
 *   BEATMATCH  both songs have a steady beat at tempos that fit: the new one is nudged to the old one's tempo and
 *              started on a bar line, so the kick drums land together; the bass swaps halfway, the old one filters away.
 *   BLEND      one of them fades or eases in: a long equal-power blend across the fade, bass swapped in the middle.
 *   CUT        both are full-on to the last beat and the beats don't fit: the old one sweeps away through a filter in
 *              under two seconds and the new one comes in as it goes, so two rhythms never fight.
 */

/** Mono audio for analysis (about 11-12 kHz). [startMs]: where it sits in the song. */
class Pcm(val rate: Int, val startMs: Long, val data: FloatArray) {
    val endMs: Long get() = startMs + data.size * 1000L / rate
}

/** Loudness and onsets in 10 ms steps. */
class Envelope(
    val startMs: Long,
    /** Length of one step, ms (about 10: a whole number of samples, so not exactly). */
    val hopMs: Double,
    /** Loudness of each step, dBFS. */
    val db: FloatArray,
    /** The same, smoothed over about a second and a half. */
    val smooth: FloatArray,
    /** How much new sound starts in each step (all frequencies and the bass), for finding the beat. */
    val onset: FloatArray,
    /** Onsets in the bass only (kick drums), for finding the first beat of a bar. */
    val lowOnset: FloatArray,
    /** How hard the strongest onsets hit, before [onset] was scaled: near 0 for a pad, well up for drums. */
    val punch: Float,
) {
    val size: Int get() = db.size
    fun msAt(i: Int): Long = startMs + (i * hopMs).toLong()
    fun indexAt(ms: Long): Int = floor((ms - startMs) / hopMs).toInt()

    companion object { const val HOP_MS = 10L }
}

/** Where the beats are: [phaseMs] is one beat (song time), [periodMs] the time between beats. */
class BeatGrid(
    val periodMs: Double,
    val phaseMs: Double,
    /** How clearly the music beats: the onsets' autocorrelation at the beat, 0 (none) to 1 (a metronome). */
    val confidence: Double,
    /** Which beat (counting from [phaseMs], modulo 4) starts a bar. */
    val downbeat: Int,
) {
    val bpm: Double get() = 60_000.0 / periodMs
    private fun index(ms: Double) = (ms - phaseMs) / periodMs
    private fun isDown(k: Long) = Math.floorMod(k - downbeat, 4L) == 0L
    fun beatAtOrAfter(ms: Double): Double = phaseMs + ceil(index(ms) - 1e-6) * periodMs
    fun downbeatAtOrAfter(ms: Double): Double {
        var k = ceil(index(ms) - 1e-6).toLong()
        while (!isDown(k)) k++
        return phaseMs + k * periodMs
    }
    fun downbeatAtOrBefore(ms: Double): Double {
        var k = floor(index(ms) + 1e-6).toLong()
        while (!isDown(k)) k--
        return phaseMs + k * periodMs
    }
}

/** The end of the playing song, as the mixer needs it. */
class TailShape(
    /** Where the sound really ends (silence at the very end trimmed off). */
    val endMs: Long,
    /** Typical loudness of the song, dBFS. */
    val bodyDb: Float,
    /** Where a fade or quiet outro begins, if there is one. */
    val outroStartMs: Long?,
    val grid: BeatGrid?,
)

/** The start of the next song. */
class HeadShape(
    /** Where the sound really starts (silence at the very start skipped). */
    val startMs: Long,
    val bodyDb: Float,
    /** The end of a quiet intro, if there is one. */
    val introEndMs: Long?,
    val grid: BeatGrid?,
)

enum class MixStyle { BEATMATCH, BLEND, CUT, PLAIN }

/**
 * One transition. The old song plays [outStartMs] → [outEndMs] (its own time) while the new one comes in from
 * [inStartMs] (its time) at [rate] × its normal speed. Gains level the two before they meet.
 */
data class MixPlan(
    val style: MixStyle,
    val outStartMs: Long,
    val outEndMs: Long,
    val inStartMs: Long,
    val rate: Double = 1.0,
    /** The new song starts this long after the transition does (a cut brings it in as the old one leaves). */
    val inDelayMs: Long = 0,
    val inGainDb: Float = 0f,
    val outGainDb: Float = 0f,
    /** Made from listening ahead (true), or a guess at the last moment (false: loudness is matched live). */
    val analysed: Boolean = true,
    val note: String = "",
) {
    val lengthMs: Long get() = outEndMs - outStartMs
}

/** What the mixer sets at one moment of a transition. */
class MixFrame(val inGain: Float, val outGain: Float, val inBassDb: Float, val outBassDb: Float, val outHighPassHz: Float)

object MixAnalysis {
    /** Below this, the beat isn't steady enough to match. */
    const val MIN_CONFIDENCE = 0.2
    /** The furthest the new song is sped up or slowed down to match (pitch is kept). */
    const val MAX_STRETCH = 0.06
    /** [Envelope.punch] below this has no beat to find. */
    const val MIN_PUNCH = 0.6f

    fun envelope(p: Pcm): Envelope {
        val hop = (p.rate * Envelope.HOP_MS / 1000).toInt().coerceAtLeast(1)
        val n = p.data.size / hop
        val db = FloatArray(n)
        val full = FloatArray(n)
        val low = FloatArray(n)
        // Two one-pole low-passes in a row (~150 Hz): the kick and the bass line.
        val a = exp(-2 * PI * 150.0 / p.rate).toFloat()
        var l1 = 0f
        var l2 = 0f
        for (i in 0 until n) {
            var e = 0.0
            var el = 0.0
            for (j in i * hop until (i + 1) * hop) {
                val x = p.data[j]
                l1 = (1 - a) * x + a * l1
                l2 = (1 - a) * l1 + a * l2
                e += x * x
                el += l2 * l2
            }
            e /= hop; el /= hop
            db[i] = (10 * log10(e + 1e-10)).toFloat()
            full[i] = ln(1 + 1000 * e).toFloat()
            low[i] = ln(1 + 4000 * el).toFloat()
        }
        val onFull = rise(full)
        val onLow = rise(low)
        val nf = percentile(onFull, 0.95f).coerceAtLeast(1e-6f)
        val nl = percentile(onLow, 0.95f).coerceAtLeast(1e-6f)
        val onset = FloatArray(n) { 0.4f * onFull[it] / nf + 0.6f * onLow[it] / nl }
        // The hits themselves are rare (a beat is one step in fifty), so look at the top 1%.
        val punch = max(percentile(onFull, 0.99f), percentile(onLow, 0.99f))
        return Envelope(p.startMs, hop * 1000.0 / p.rate, db, movingAverage(db, 75), onset, onLow, punch)
    }

    /** Positive change from one step to the next, minus the local average: where something starts. */
    private fun rise(c: FloatArray): FloatArray {
        val n = c.size
        val d = FloatArray(n) { if (it == 0) 0f else max(0f, c[it] - c[it - 1]) }
        val avg = movingAverage(d, 25)
        return FloatArray(n) { max(0f, d[it] - avg[it]) }
    }

    private fun movingAverage(x: FloatArray, half: Int): FloatArray {
        val n = x.size
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + x[i]
        return FloatArray(n) { i ->
            val a = max(0, i - half); val b = min(n, i + half + 1)
            ((pre[b] - pre[a]) / (b - a)).toFloat()
        }
    }

    fun percentile(x: FloatArray, q: Float, from: Int = 0, to: Int = x.size): Float {
        val a = from.coerceIn(0, x.size); val b = to.coerceIn(a, x.size)
        if (b <= a) return Float.NaN
        val s = x.copyOfRange(a, b).also { it.sort() }
        return s[((s.size - 1) * q).toInt()]
    }

    /** The beat between [fromMs] and [toMs], or null if there isn't a steady one (or too little to tell). */
    fun findBeats(env: Envelope, fromMs: Long, toMs: Long): BeatGrid? {
        val a = env.indexAt(fromMs).coerceIn(0, env.size)
        val b = env.indexAt(toMs).coerceIn(a, env.size)
        if (b - a < 800) return null // under 8 seconds
        if (env.punch < MIN_PUNCH) return null // nothing hits: a pad, a voice, strings
        val o = env.onset.copyOfRange(a, b)
        val n = o.size
        val mean = o.average().toFloat()
        val c = FloatArray(n) { o[it] - mean }
        // Autocorrelation over 70-180 BPM, leaning gently towards the tempos most music has.
        val minLag = (60_000.0 / 180 / env.hopMs).toInt()
        val maxLag = ceil(60_000.0 / 70 / env.hopMs).toInt()
        var energy = 0.0
        for (v in c) energy += v * v
        energy /= n
        if (energy < 1e-12) return null
        var bestLag = -1
        var bestVal = 0.0
        var bestAcf = 0.0
        for (lag in minLag..maxLag) {
            var s = 0.0
            for (i in 0 until n - lag) s += c[i] * c[i + lag]
            s /= (n - lag)
            val bpm = 60_000.0 / (lag * env.hopMs)
            val prior = exp(-0.5 * (ln(bpm / 120.0) / ln(2.0) / 0.9).pow(2))
            val v = s * prior
            if (v > bestVal) { bestVal = v; bestLag = lag; bestAcf = s / energy }
        }
        if (bestLag < 0) return null
        // Refine: try periods around that lag to a fiftieth of a step and every phase, and keep the comb that lands
        // on the most onsets. This is what makes the tempo exact enough to stay in step for 30 seconds.
        var bestP = bestLag.toDouble()
        var bestPhi = 0.0
        var bestScore = -1.0
        var p = bestLag - 1.5
        while (p <= bestLag + 1.5) {
            var phi = 0.0
            var top = -1.0
            var topPhi = 0.0
            while (phi < p) {
                val s = comb(o, p, phi)
                if (s > top) { top = s; topPhi = phi }
                phi += 0.5
            }
            if (top > bestScore) { bestScore = top; bestP = p; bestPhi = topPhi }
            p += 0.02
        }
        // How much the onsets repeat at the beat: near 0 for a pad or noise, well up for a steady drum.
        val confidence = bestAcf
        // An onset in step i is a rise between i-1 and i: the beat itself is half a step earlier.
        val phaseMs = env.msAt(a) + bestPhi * env.hopMs - env.hopMs / 2
        // The bar starts on the beat with the most kick drum.
        val lowSeg = env.lowOnset.copyOfRange(a, b)
        val bars = DoubleArray(4)
        var k = 0
        var x = bestPhi
        while (x < n - 1) { bars[k % 4] += interp(lowSeg, x); k++; x += bestP }
        val down = bars.indices.maxByOrNull { bars[it] } ?: 0
        return BeatGrid(bestP * env.hopMs, phaseMs, confidence, down)
    }

    private fun comb(o: FloatArray, period: Double, phase: Double): Double {
        var s = 0.0
        var c = 0
        var x = phase
        while (x < o.size - 1) { s += interp(o, x); c++; x += period }
        return if (c == 0) 0.0 else s / c
    }

    private fun interp(o: FloatArray, x: Double): Double {
        val i = x.toInt()
        val f = x - i
        // A beat a few milliseconds off still counts: take the strongest of the neighbours.
        val a = o[i].toDouble()
        val b = o[min(i + 1, o.size - 1)].toDouble()
        return max(a * (1 - f) + b * f, max(a, b) * 0.85)
    }

    /** The last [Pcm] of a song (ideally its final 45 seconds). [durationMs]: the whole song. */
    fun analyzeTail(p: Pcm, durationMs: Long): TailShape? {
        val env = envelope(p)
        if (env.size < 500) return null
        val body = percentile(env.db, 0.7f, 0, (env.size * 0.6).toInt())
        if (body.isNaN() || body < -50f) return null
        val floor = max(body - 30f, -60f)
        var last = env.size - 1
        while (last > 0 && env.db[last] < floor) last--
        val endMs = min(durationMs, env.msAt(last) + 120)
        // A quiet ending: from where the smoothed level drops 3 dB under the body and never comes back.
        var i = last
        while (i > 0 && env.smooth[i - 1] <= body - 3f) i--
        var outro: Long? = null
        if (last - i >= 250) {
            var sum = 0.0
            for (j in i..last) sum += env.db[j]
            if (sum / (last - i + 1) <= body - 6f) outro = env.msAt(i)
        }
        // The beat where the mix will happen: the last half minute before the sound ends.
        val grid = findBeats(env, max(env.startMs, endMs - 30_000), endMs)
            ?.takeIf { it.confidence >= MIN_CONFIDENCE }
        return TailShape(endMs, body, outro, grid)
    }

    /** The first [Pcm] of a song (ideally 40 seconds). */
    fun analyzeHead(p: Pcm): HeadShape? {
        val env = envelope(p)
        if (env.size < 500) return null
        val body = percentile(env.db, 0.7f, min(500, env.size / 4), env.size)
        if (body.isNaN() || body < -50f) return null
        val floor = max(body - 30f, -60f)
        var first = 0
        while (first < env.size - 1 && env.db[first] < floor) first++
        val startMs = max(0L, env.msAt(first) - 30)
        var i = first
        while (i < env.size - 1 && env.smooth[i] <= body - 6f) i++
        val intro = if (i - first >= 250) env.msAt(i) else null
        val grid = findBeats(env, startMs, startMs + 32_000)?.takeIf { it.confidence >= MIN_CONFIDENCE }
        return HeadShape(startMs, body, intro, grid)
    }
}

object MixPlanner {
    /**
     * The transition from a song ending as [tail] into one starting as [head]. [settingMs]: the crossfade length set in
     * Settings (how long a blend may be). [earliestMs]: the first moment of the old song the mixer can still use.
     */
    fun plan(tail: TailShape, head: HeadShape, settingMs: Long, earliestMs: Long): MixPlan {
        // Level them: the louder one comes down to meet the other (never boosted, so nothing clips).
        val inGain = (tail.bodyDb - head.bodyDb).coerceIn(-6f, 0f)
        val outGain = (head.bodyDb - tail.bodyDb).coerceIn(-6f, 0f) * 0.5f
        val usable = earliestMs + 1_500

        val tg = tail.grid
        val hg = head.grid
        if (tg != null && hg != null) {
            // The new song may count its beats at half or double the old one's (a 70 BPM ballad beat is a 140 BPM
            // hi-hat): any of those bar lines can line up.
            val (mult, rate) = listOf(1.0, 0.5, 2.0)
                .map { m -> m to hg.periodMs * m / tg.periodMs }
                .minByOrNull { abs(ln(it.second)) }!!
            if (abs(rate - 1) <= MixAnalysis.MAX_STRETCH) {
                var beats = if (settingMs >= 9_000) 32 else 16
                while (beats > 8 && tail.endMs - beats * tg.periodMs < usable) beats /= 2
                val outStart = tg.downbeatAtOrBefore(tail.endMs - beats * tg.periodMs)
                if (outStart >= usable) {
                    val inStart = hg.downbeatAtOrAfter(head.startMs - 20.0).coerceAtLeast(0.0)
                    return MixPlan(
                        MixStyle.BEATMATCH, outStart.toLong(), tail.endMs, inStart.toLong(), rate,
                        inGainDb = inGain, outGainDb = outGain,
                        note = "beat-matched %.1f → %.1f BPM%s, %d beats".format(
                            hg.bpm, tg.bpm, if (mult != 1.0) " (×$mult)" else "", beats,
                        ),
                    )
                }
            }
        }
        val outro = tail.outroStartMs
        val intro = head.introEndMs
        if (outro != null || intro != null) {
            val longest = (settingMs + 4_000).coerceIn(3_000, 14_000)
            val start = if (outro != null) {
                max(outro, tail.endMs - longest)
            } else {
                tail.endMs - min(settingMs, intro!! - head.startMs).coerceIn(3_000, 8_000)
            }.coerceAtLeast(usable).coerceAtMost(tail.endMs - 2_000)
            return MixPlan(
                MixStyle.BLEND, start, tail.endMs, head.startMs, 1.0, inGainDb = inGain, outGainDb = outGain,
                note = if (outro != null) "blend over the fade-out" else "blend under the quiet intro",
            )
        }
        val start = (tail.endMs - 1_800L).coerceAtLeast(usable)
        return MixPlan(
            MixStyle.CUT, start, tail.endMs, head.startMs, 1.0, inDelayMs = ((tail.endMs - start) * 0.8).toLong(),
            note = "filter cut on the end",
        )
    }

    private fun smooth(x: Float): Float { val c = x.coerceIn(0f, 1f); return c * c * (3 - 2 * c) }
    private const val Q = (PI / 2).toFloat()

    /**
     * The mixer's knobs at [t] (0 → 1 across the transition). Volumes are equal-power, so the sum never dips or
     * swells; bass is swapped, never doubled; the old song leaves through a rising high-pass filter, as on a DJ mixer.
     */
    fun frame(style: MixStyle, t: Float): MixFrame = when (style) {
        MixStyle.BEATMATCH -> {
            // In step, the two can meet sooner: the new one is a little ahead of an even blend all the way.
            val x = smooth(t).pow(0.85f)
            val swap = smooth((t - 0.45f) / 0.1f)
            MixFrame(
                inGain = sin(Q * x),
                outGain = cos(Q * x),
                inBassDb = -15f * (1 - swap),
                outBassDb = -15f * swap,
                outHighPassHz = if (t < 0.6f) 0f else 30f * 16f.pow(smooth((t - 0.6f) / 0.4f)),
            )
        }
        MixStyle.BLEND -> {
            val x = smooth(t)
            val swap = smooth((t - 0.44f) / 0.12f)
            MixFrame(
                inGain = sin(Q * x),
                outGain = cos(Q * x),
                inBassDb = -12f * (1 - swap),
                outBassDb = -12f * swap,
                outHighPassHz = if (t < 0.5f) 0f else 30f * 10f.pow(smooth((t - 0.5f) / 0.5f)),
            )
        }
        MixStyle.CUT -> MixFrame(
            inGain = if (t < 0.8f) 0f else sin(Q * smooth((t - 0.8f) / 0.15f)),
            outGain = cos(Q * smooth(t)),
            inBassDb = 0f,
            outBassDb = 0f,
            outHighPassHz = 30f * 40f.pow(smooth(t)),
        )
        MixStyle.PLAIN -> MixFrame(sin(Q * t.coerceIn(0f, 1f)), cos(Q * t.coerceIn(0f, 1f)), 0f, 0f, 0f)
    }
}
