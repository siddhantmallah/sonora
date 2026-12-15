package com.sonora.player.playback

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * How Radioly listens to two songs before it mixes them. Plain Kotlin, no Android, so it's unit-tested on the PC.
 *
 * The last 80 seconds of the playing song and the first 60 of the next one are decoded ahead of time (MixDecoder) and
 * read the way a DJ would read them:
 *   - loudness over time: where the sound really starts and stops, whether it fades;
 *   - the beat: tempo, where each beat falls, which beat starts a bar;
 *   - the bars: how loud each one is in the bass, the mids (where the voice is) and the highs, and where the music
 *     changes (a new phrase: the drop, the outro, the verse after an intro);
 *   - the key, from the notes that sound most (a chromagram against the Krumhansl key profiles).
 * MixPlanner then tries every way the two could meet and keeps the one that scores best:
 *   BEATMATCH  both have a steady beat at tempos that fit: the new one is nudged to the old one's tempo and dropped in
 *              on a bar line, at a phrase where the old one winds down, for as many beats as the new one's intro lasts
 *              (so its main part arrives as the old one leaves). The bass is handed over on the middle bar line; the
 *              old song leaves through a rising high-pass. Keys that clash keep their mids apart and mix for shorter.
 *   BLEND      one fades out, eases in, or neither has a beat to clash: a long equal-power blend across the fade, the
 *              bass swapped in the middle.
 *   ECHO       both are full-on and their beats don't fit: on the old song's last downbeat it hits an echo, its dry
 *              sound drops out and the echoes trail away up a filter, and the new song comes in on that downbeat.
 * Anything that can't be read (or Smart mix off) gets a plain equal-power crossfade.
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

/**
 * Band loudness and pitch classes in ~93 ms frames (a 4096-point FFT every 1024 samples).
 * Bass 30-150 Hz (kick, bass line), mids 300-3000 Hz (voice, lead), highs 3-5.5 kHz (hats, air).
 */
class Spectrum(
    val startMs: Long,
    val hopMs: Double,
    val low: FloatArray,
    val mid: FloatArray,
    val high: FloatArray,
    /** Per frame, 12 pitch-class strengths (C, C#, … B). */
    val chroma: Array<FloatArray>,
) {
    val size: Int get() = low.size
    /** Where frame [i]'s window is centred, song time. */
    fun msAt(i: Int, windowMs: Double): Double = startMs + i * hopMs + windowMs / 2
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
    fun beatAtOrBefore(ms: Double): Double = phaseMs + floor(index(ms) + 1e-6) * periodMs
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

/** One bar (four beats) as heard: loudness overall and per band, dB, and how much the music changes where it starts. */
class Bar(val startMs: Double, val db: Float, val lowDb: Float, val midDb: Float, val highDb: Float) {
    /** How different the bars after this one sound from the ones before, dB-ish (0: nothing changes). */
    var novelty = 0f
    /** Starts a phrase (the 4- or 8-bar pattern the music changes on). */
    var phrase = false
}

/** A key: [tonic] 0 = C … 11 = B. [strength]: how well the notes fit it (a correlation, about 0.5-0.9 for music). */
data class MusicKey(val tonic: Int, val minor: Boolean, val strength: Float) {
    /** The Camelot wheel number, 1-12: neighbours on the wheel mix in key. */
    val camelot: Int get() = ((if (minor) (tonic + 3) % 12 else tonic) * 7 + 7) % 12 + 1
    val name: String get() = "$camelot${if (minor) "A" else "B"}"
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
    /** Where the song stops being worth hearing: a fade that's dropped 15 dB, or the end of the sound. */
    val usefulEndMs: Long = endMs,
    /** One beat after the last beat that really hits (a held last chord after it is no use to a beat-matched mix). */
    val beatEndMs: Long = usefulEndMs,
    val bars: List<Bar> = emptyList(),
    /** Typical loudness of the mids (the voice), dB. */
    val midBodyDb: Float = bodyDb,
    val key: MusicKey? = null,
)

/** The start of the next song. */
class HeadShape(
    /** Where the sound really starts (silence at the very start skipped). */
    val startMs: Long,
    val bodyDb: Float,
    /** The end of a quiet intro, if there is one. */
    val introEndMs: Long?,
    val grid: BeatGrid?,
    val bars: List<Bar> = emptyList(),
    /** Where the music lifts after the intro (the drop, the verse): the moment the old song should be gone by. */
    val riseMs: Long? = null,
    val key: MusicKey? = null,
)

enum class MixStyle { BEATMATCH, BLEND, ECHO, PLAIN }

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
    /** The new song starts this long after the transition does (an echo-out brings it in as the old one drops). */
    val inDelayMs: Long = 0,
    val inGainDb: Float = 0f,
    val outGainDb: Float = 0f,
    /** Made from listening ahead (true), or a guess at the last moment (false: loudness is matched live). */
    val analysed: Boolean = true,
    val note: String = "",
    /** Beats the transition lasts (beat-matched), or 0. */
    val beats: Int = 0,
    /** 0: keys fit (or unknown), 1: a little tension, 2: they clash. */
    val clash: Int = 0,
    /** Echo-out: the delay between echoes, ms. */
    val echoMs: Float = 0f,
    /** How you mix by hand on the DJ decks, if you have: the fader and the bass swap follow it. */
    val learned: LearnedMix? = null,
) {
    val lengthMs: Long get() = outEndMs - outStartMs
}

/** What the mixer sets at one moment of a transition. */
class MixFrame(
    val inGain: Float,
    val outGain: Float,
    val inBassDb: Float,
    val outBassDb: Float,
    val outHighPassHz: Float,
    val inMidDb: Float = 0f,
    val outMidDb: Float = 0f,
    /** The old song's own sound, 0..1 (an echo-out drops it while its echoes play on). */
    val outDry: Float = 1f,
    /** How much of the old song feeds the echo, 0..1. */
    val outEcho: Float = 0f,
)

object MixAnalysis {
    /** Below this, the beat isn't steady enough to match. */
    const val MIN_CONFIDENCE = 0.2
    /** The furthest the new song is sped up or slowed down for a full mix (pitch is kept). */
    const val MAX_STRETCH = 0.06
    /** A short mix (up to 16 beats) may stretch this far. */
    const val MAX_SHORT_STRETCH = 0.09
    /** [Envelope.punch] below this has no beat to find. */
    const val MIN_PUNCH = 0.6f
    /** A key read with less than this correlation is a guess, and ignored. */
    const val MIN_KEY_STRENGTH = 0.55f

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

    private const val FFT_N = 4096
    private const val FFT_HOP = 1024

    /** Band loudness and a chromagram of [p]. */
    fun spectrum(p: Pcm): Spectrum {
        val n = FFT_N
        val frames = if (p.data.size < n) 0 else (p.data.size - n) / FFT_HOP + 1
        val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }
        val binHz = p.rate.toDouble() / n
        fun bin(hz: Double) = (hz / binHz).roundToInt().coerceIn(1, n / 2 - 1)
        val lowA = bin(30.0); val lowB = bin(150.0)
        val midA = bin(300.0); val midB = bin(3000.0)
        val highA = bin(3000.0) + 1; val highB = bin(min(5500.0, p.rate / 2.0 - 50))
        // Notes from 100 Hz to 2 kHz, each bin given to its nearest pitch class.
        val chromaA = bin(100.0); val chromaB = bin(2000.0)
        val pcOf = IntArray(n / 2) { k ->
            val f = k * binHz
            if (f < 20) -1 else Math.floorMod((12 * log2(f / 440.0) + 69).roundToInt(), 12)
        }
        val low = FloatArray(frames); val mid = FloatArray(frames); val high = FloatArray(frames)
        val chroma = Array(frames) { FloatArray(12) }
        val re = DoubleArray(n); val im = DoubleArray(n)
        val fft = Fft(n)
        for (f in 0 until frames) {
            val off = f * FFT_HOP
            for (i in 0 until n) { re[i] = (p.data[off + i] * window[i]).toDouble(); im[i] = 0.0 }
            fft.run(re, im)
            var el = 0.0; var em = 0.0; var eh = 0.0
            val c = chroma[f]
            for (k in 1 until n / 2) {
                val pw = re[k] * re[k] + im[k] * im[k]
                if (k in lowA..lowB) el += pw
                if (k in midA..midB) em += pw
                if (k in highA..highB) eh += pw
                if (k in chromaA..chromaB) c[pcOf[k]] += sqrt(pw).toFloat()
            }
            // Scaled so a full-scale sine reads near 0 dB.
            val norm = 4.0 / (n * n * 0.375 * 0.375 * 4)
            low[f] = (10 * log10(el * norm + 1e-10)).toFloat()
            mid[f] = (10 * log10(em * norm + 1e-10)).toFloat()
            high[f] = (10 * log10(eh * norm + 1e-10)).toFloat()
        }
        return Spectrum(p.startMs, FFT_HOP * 1000.0 / p.rate, low, mid, high, chroma)
    }

    /** In-place radix-2 FFT of a fixed size. */
    private class Fft(private val n: Int) {
        private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
        private val sinT = DoubleArray(n / 2) { -sin(2 * PI * it / n) }
        private val rev = IntArray(n).also { r ->
            val bits = Integer.numberOfTrailingZeros(n)
            for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
        }
        fun run(re: DoubleArray, im: DoubleArray) {
            for (i in 0 until n) {
                val j = rev[i]
                if (j > i) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var size = 2
            while (size <= n) {
                val half = size / 2
                val step = n / size
                var start = 0
                while (start < n) {
                    var k = 0
                    for (j in start until start + half) {
                        val wr = cosT[k]; val wi = sinT[k]
                        val l = j + half
                        val xr = re[l] * wr - im[l] * wi
                        val xi = re[l] * wi + im[l] * wr
                        re[l] = re[j] - xr; im[l] = im[j] - xi
                        re[j] += xr; im[j] += xi
                        k += step
                    }
                    start += size
                }
                size *= 2
            }
        }
    }

    // Krumhansl-Kessler key profiles.
    private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

    /** The key of [spec] between [fromMs] and [toMs], or null if the notes don't settle on one. */
    fun findKey(spec: Spectrum, fromMs: Double, toMs: Double): MusicKey? {
        val sum = DoubleArray(12)
        val win = FFT_N * spec.hopMs / FFT_HOP
        var used = 0
        for (f in 0 until spec.size) {
            val t = spec.msAt(f, win)
            if (t < fromMs || t > toMs) continue
            val c = spec.chroma[f]
            val total = c.sum()
            if (total <= 1e-6f) continue
            // Each frame counts by its share, so loud moments don't outvote the rest; drums (flat) add little.
            for (k in 0 until 12) sum[k] += c[k] / total
            used++
        }
        if (used < 20) return null
        var best = -2.0; var bestKey = 0; var bestMinor = false
        for (minor in listOf(false, true)) for (tonic in 0 until 12) {
            val prof = if (minor) MINOR else MAJOR
            val r = correlation(sum) { prof[Math.floorMod(it - tonic, 12)] }
            if (r > best) { best = r; bestKey = tonic; bestMinor = minor }
        }
        return MusicKey(bestKey, bestMinor, best.toFloat()).takeIf { it.strength >= MIN_KEY_STRENGTH }
    }

    private fun correlation(x: DoubleArray, y: (Int) -> Double): Double {
        val mx = x.average()
        var my = 0.0
        for (i in 0 until 12) my += y(i)
        my /= 12
        var sxy = 0.0; var sxx = 0.0; var syy = 0.0
        for (i in 0 until 12) {
            val a = x[i] - mx; val b = y(i) - my
            sxy += a * b; sxx += a * a; syy += b * b
        }
        return if (sxx <= 0 || syy <= 0) 0.0 else sxy / sqrt(sxx * syy)
    }

    /**
     * How two keys sit together: 0 the same key, its relative, or a neighbour on the Camelot wheel (they mix in key);
     * 1 a diagonal neighbour (some tension); 2 a clash. Unknown keys count as 0: nothing to go on.
     */
    fun keyClash(a: MusicKey?, b: MusicKey?): Int {
        if (a == null || b == null) return 0
        val d = Math.floorMod(a.camelot - b.camelot, 12).let { min(it, 12 - it) }
        return when {
            d == 0 -> 0
            d == 1 && a.minor == b.minor -> 0
            d == 1 -> 1
            d == 2 && a.minor == b.minor -> 1
            else -> 2
        }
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
    fun findBeats(env: Envelope, fromMs: Long, toMs: Long, minPunch: Float = MIN_PUNCH): BeatGrid? {
        val a = env.indexAt(fromMs).coerceIn(0, env.size)
        val b = env.indexAt(toMs).coerceIn(a, env.size)
        if (b - a < 800) return null // under 8 seconds
        if (env.punch < minPunch) return null // nothing hits: a pad, a voice, strings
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
        // The bar starts on the beat with the most kick drum. A kick's rise can fall across two steps, so add up the
        // rise around each beat rather than taking its peak.
        val lowSeg = env.lowOnset.copyOfRange(a, b)
        val bars = DoubleArray(4)
        var k = 0
        var x = bestPhi
        while (x < n - 1) {
            val c0 = x.roundToInt()
            for (q in c0 - 2..c0 + 2) if (q in lowSeg.indices) bars[k % 4] += lowSeg[q]
            k++; x += bestP
        }
        val down = bars.indices.maxByOrNull { bars[it] } ?: 0
        return BeatGrid(bestP * env.hopMs, phaseMs, confidence, down)
    }

    /**
     * Checks which beat starts the bar against the harmony too: chords tend to change on the first beat. Where the
     * chords clearly favour one beat of four, that and the kick drum vote together.
     */
    fun refineDownbeat(grid: BeatGrid, env: Envelope, spec: Spectrum?, fromMs: Double, toMs: Double): BeatGrid {
        if (spec == null || spec.size < 8) return grid
        val win = FFT_N * spec.hopMs / FFT_HOP
        fun chromaOver(a: Double, b: Double): FloatArray? {
            val c = FloatArray(12); var used = 0
            for (f in 0 until spec.size) {
                val t = spec.msAt(f, win)
                if (t < a || t >= b) continue
                val fr = spec.chroma[f]; val tot = fr.sum()
                if (tot <= 1e-6f) continue
                for (q in 0 until 12) c[q] += fr[q] / tot
                used++
            }
            return if (used == 0) null else c
        }
        fun cosine(x: FloatArray, y: FloatArray): Double {
            var xy = 0.0; var xx = 0.0; var yy = 0.0
            for (q in 0 until 12) { xy += x[q] * y[q]; xx += x[q] * x[q]; yy += y[q] * y[q] }
            return if (xx <= 0 || yy <= 0) 1.0 else xy / sqrt(xx * yy)
        }
        val p = grid.periodMs
        val harm = DoubleArray(4); val kick = DoubleArray(4)
        var bt = grid.beatAtOrAfter(fromMs + p)
        val k0 = ((bt - grid.phaseMs) / p).roundToLong()
        var k = k0
        while (bt + p <= toMs) {
            val slot = Math.floorMod(k - grid.downbeat, 4L).toInt()
            val before = chromaOver(bt - 2 * p, bt); val after = chromaOver(bt, bt + 2 * p)
            if (before != null && after != null) harm[slot] += 1 - cosine(before, after)
            val i = env.indexAt(bt.toLong())
            for (q in i - 2..i + 2) if (q in 0 until env.size) kick[slot] += env.lowOnset[q]
            bt += p; k++
        }
        val hs = harm.sum(); val ks = kick.sum()
        val beats = (k - k0).coerceAtLeast(1)
        // Only a clear favourite counts: chords that change all the time (or never: a held pad) say nothing about
        // the bar. A real chord change moves the pitch classes by a few percent at least.
        if (harm.max() / (beats / 4.0) < 0.01) return grid
        val contrast = harm.max() / (hs / 4)
        if (contrast < 1.3) return grid
        val score = DoubleArray(4) { (if (ks > 0) kick[it] / ks else 0.0) + harm[it] / hs }
        val best = score.indices.maxByOrNull { score[it] } ?: 0
        if (best == 0) return grid
        return BeatGrid(grid.periodMs, grid.phaseMs, grid.confidence, Math.floorMod(grid.downbeat + best, 4))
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

    private fun powDb(sumPow: Double, n: Int) = if (n == 0) Float.NaN else (10 * log10(sumPow / n + 1e-10)).toFloat()
    private fun dbPow(db: Float) = 10.0.pow(db / 10.0)

    /**
     * The bars of [grid] that fit between [fromMs] and [toMs], each with its loudness per band, and which of them start
     * a phrase (where the music changes, on a 4- or 8-bar pattern).
     */
    fun bars(env: Envelope, spec: Spectrum?, grid: BeatGrid, fromMs: Double, toMs: Double): List<Bar> {
        val barMs = grid.periodMs * 4
        val out = ArrayList<Bar>()
        var s = grid.downbeatAtOrAfter(fromMs)
        val win = FFT_N * (spec?.hopMs ?: 0.0) / FFT_HOP
        while (s + barMs <= toMs + 1) {
            val e = s + barMs
            var pw = 0.0; var c = 0
            for (i in env.indexAt(s.toLong()).coerceAtLeast(0) until env.indexAt(e.toLong()).coerceAtMost(env.size)) { pw += dbPow(env.db[i]); c++ }
            var lo = 0.0; var mi = 0.0; var hi = 0.0; var sc = 0
            if (spec != null) for (f in 0 until spec.size) {
                val t = spec.msAt(f, win)
                if (t < s || t >= e) continue
                lo += dbPow(spec.low[f]); mi += dbPow(spec.mid[f]); hi += dbPow(spec.high[f]); sc++
            }
            val db = powDb(pw, c)
            out += Bar(s, db, if (sc > 0) powDb(lo, sc) else db, if (sc > 0) powDb(mi, sc) else db, if (sc > 0) powDb(hi, sc) else db)
            s = e
        }
        // Novelty: the four bars after a bar line against the four before it.
        for (i in out.indices) {
            val before = out.subList(max(0, i - 4), i)
            val after = out.subList(i, min(out.size, i + 4))
            if (before.isEmpty() || after.isEmpty()) continue
            fun mean(l: List<Bar>, f: (Bar) -> Float) = l.map(f).average().toFloat()
            out[i].novelty = abs(mean(after) { it.db } - mean(before) { it.db }) +
                0.6f * abs(mean(after) { it.lowDb } - mean(before) { it.lowDb }) +
                0.5f * abs(mean(after) { it.midDb } - mean(before) { it.midDb }) +
                0.3f * abs(mean(after) { it.highDb } - mean(before) { it.highDb })
        }
        // Phrases: the bar lines, every 8 (or else 4) bars, where the music changes the most.
        if (out.size >= 8) {
            val avg = out.map { it.novelty }.average().toFloat()
            for (len in listOf(8, 4)) {
                val scores = (0 until len).map { ph -> out.indices.filter { it % len == ph }.map { out[it].novelty }.average().toFloat() }
                val ph = scores.indices.maxByOrNull { scores[it] } ?: continue
                if (avg > 0.3f && scores[ph] > avg * (if (len == 8) 1.5f else 1.3f)) {
                    for (i in out.indices) if (i % len == ph) out[i].phrase = true
                    break
                }
            }
        }
        return out
    }

    /** The last [Pcm] of a song (ideally its final 80 seconds). [durationMs]: the whole song. */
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
        // Past where a fade has dropped 15 dB there's nothing left worth mixing over.
        var useful = endMs
        if (outro != null) {
            var j = env.indexAt(outro).coerceIn(0, env.size - 1)
            while (j < last && env.smooth[j] > body - 15f) j++
            useful = min(endMs, env.msAt(j) + 200).coerceAtLeast(outro + 2_000)
        }
        // The beat where the mix will happen: the last minute before the sound ends.
        // A long beatless fade can hide a steady beat just before it: then read the minute before the fade instead
        // (the grid carries on through the fade, and the new song's drums still land in step).
        var gFrom = max(env.startMs, useful - 60_000); var gTo = useful
        var rawGrid = findBeats(env, gFrom, gTo)?.takeIf { it.confidence >= MIN_CONFIDENCE }
        if (rawGrid == null && outro != null && outro - env.startMs > 20_000) {
            gFrom = max(env.startMs, outro - 50_000); gTo = outro
            rawGrid = findBeats(env, gFrom, gTo)?.takeIf { it.confidence >= MIN_CONFIDENCE }
        }
        val spec = runCatching { spectrum(p) }.getOrNull()
        val grid = rawGrid?.let { refineDownbeat(it, env, spec, gFrom.toDouble(), gTo.toDouble()) }
        var beatEnd = useful
        var bars = emptyList<Bar>()
        if (grid != null) {
            // The last beat that still hits at least a third as hard as the song's typical beat.
            val strengths = ArrayList<Pair<Double, Float>>()
            var b = grid.beatAtOrAfter(max(env.startMs.toDouble(), useful - 60_000.0))
            while (b < useful) {
                val k = env.indexAt(b.toLong())
                var m = 0f
                for (q in k - 3..k + 3) if (q in 0 until env.size) m = max(m, env.onset[q])
                strengths += b to m
                b += grid.periodMs
            }
            if (strengths.size > 8) {
                val typical = percentile(strengths.map { it.second }.toFloatArray(), 0.5f)
                val lastHit = strengths.lastOrNull { it.second >= typical * 0.35f }?.first
                if (lastHit != null) beatEnd = min(useful, (lastHit + grid.periodMs).toLong())
            }
            bars = bars(env, spec, grid, env.startMs.toDouble(), useful.toDouble())
        }
        val midBody = spec?.let { percentile(it.mid, 0.7f, 0, (it.size * 0.6).toInt()) }?.takeUnless { it.isNaN() } ?: body
        val key = spec?.let { findKey(it, useful - 60_000.0, useful.toDouble()) }
        return TailShape(endMs, body, outro, grid, useful, beatEnd, bars, midBody, key)
    }

    /** The first [Pcm] of a song (ideally 60 seconds). */
    /**
     * A deck's beat on the DJ decks, where you're listening too: a softer beat is allowed than the automatic mixer
     * trusts, read over each half of the window and the steadier kept.
     */
    fun deckGrid(p: Pcm): BeatGrid? {
        val env = envelope(p)
        if (env.size < 900) return null
        val spec = runCatching { spectrum(p) }.getOrNull()
        val mid = (p.startMs + p.endMs) / 2
        val best = listOf(p.startMs to p.endMs, p.startMs to mid + 5_000, mid - 5_000 to p.endMs)
            .mapNotNull { (a, b) -> findBeats(env, a, b, minPunch = 0.25f)?.let { it to (a to b) } }
            .maxByOrNull { it.first.confidence }
            ?.takeIf { it.first.confidence >= 0.1 } ?: return null
        return refineDownbeat(best.first, env, spec, best.second.first.toDouble(), best.second.second.toDouble())
    }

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
        val spec = runCatching { spectrum(p) }.getOrNull()
        // A soft, beatless intro (common: a voice or a pad before the drums) hides the beat from a read that starts at
        // the first note, so read again from where the song fills out. The grid reaches back over the intro, so its
        // drums still come in on the old song's beat.
        var gFrom = startMs
        var raw = findBeats(env, gFrom, gFrom + 40_000)?.takeIf { it.confidence >= MIN_CONFIDENCE }
        if (raw == null && intro != null && p.endMs - intro >= 10_000) {
            gFrom = intro
            raw = findBeats(env, gFrom, gFrom + 40_000)?.takeIf { it.confidence >= MIN_CONFIDENCE }
        }
        val grid = raw?.let { refineDownbeat(it, env, spec, gFrom.toDouble(), min(p.endMs, gFrom + 40_000).toDouble()) }
        var bars = emptyList<Bar>()
        var riseMs: Long? = null
        if (grid != null) {
            val from = grid.downbeatAtOrAfter(startMs - 20.0)
            bars = bars(env, spec, grid, from, p.endMs.toDouble())
            // The first bar line, two bars in or more, where the next two bars are clearly fuller than the ones before
            // (louder, or the bass arrives). On a phrase if one fits.
            fun lifts(k: Int): Boolean {
                if (k < 2 || k + 2 > bars.size) return false
                val before = bars.subList(max(0, k - 4), k); val after = bars.subList(k, k + 2)
                val dDb = after.map { it.db }.average() - before.map { it.db }.average()
                val dLow = after.map { it.lowDb }.average() - before.map { it.lowDb }.average()
                return dDb >= 2.5 || dLow >= 5.0
            }
            val k = (2 until bars.size).firstOrNull { it % 4 == 0 && lifts(it) } ?: (2 until bars.size).firstOrNull(::lifts)
            if (k != null && k <= 16) riseMs = bars[k].startMs.toLong()
        }
        val key = spec?.let { findKey(it, startMs.toDouble(), p.endMs.toDouble()) }
        return HeadShape(startMs, body, intro, grid, bars, riseMs, key)
    }
}

object MixPlanner {
    /**
     * The transition from a song ending as [tail] into one starting as [head]. [settingMs]: the mix length set in
     * Settings (how long a blend may be, and roughly how long a beat-matched mix aims for). [earliestMs]: the first
     * moment of the old song the mixer can still use.
     */
    fun plan(tail: TailShape, head: HeadShape, settingMs: Long, earliestMs: Long): MixPlan {
        // Level them: the louder one comes down to meet the other (never boosted, so nothing clips).
        val inGain = (tail.bodyDb - head.bodyDb).coerceIn(-6f, 0f)
        val outGain = (head.bodyDb - tail.bodyDb).coerceIn(-6f, 0f) * 0.5f
        val usable = earliestMs + 1_500
        val clash = MixAnalysis.keyClash(tail.key, head.key)
        val keyNote = if (tail.key != null && head.key != null) {
            ", key ${tail.key.name}→${head.key.name}" + when (clash) { 0 -> " (in key)"; 1 -> " (near)"; else -> " (clash)" }
        } else ""

        // A beat-matched mix starts the new song early and silent to lock it to the beat first.
        beatmatch(tail, head, settingMs, usable + 4_500, clash)?.let {
            return it.copy(inGainDb = inGain, outGainDb = outGain, clash = clash, note = it.note + keyNote)
        }

        val outro = tail.outroStartMs
        val intro = head.introEndMs
        val beatless = tail.grid == null && head.grid == null
        // A short mix length still lets two full-on songs that can't be matched swap on an echo; a longer one asks for
        // a real blend, so they get one.
        if (outro != null || intro != null || beatless || settingMs > 6_000) {
            // As long as Settings says (clashing keys overlap for a little less), ending where the old song has
            // really gone quiet.
            val length = (settingMs * if (clash == 2) 0.75 else 1.0).toLong().coerceAtLeast(3_000)
            val end = tail.usefulEndMs
            val start = (end - length).coerceAtLeast(usable).coerceAtMost(end - 2_000)
            return MixPlan(
                MixStyle.BLEND, start, end, head.startMs, 1.0, inGainDb = inGain, outGainDb = outGain, clash = clash,
                note = when {
                    outro != null -> "blend over the fade-out"
                    intro != null -> "blend under the quiet intro"
                    beatless -> "blend (no beat to clash)"
                    else -> "EQ blend"
                } + keyNote,
            )
        }
        // Two full-on songs that don't beat-match: echo out on the old one's last downbeat, the new one drops in on it.
        val tg = tail.grid
        val beat = tg?.periodMs ?: 500.0
        val echo = (if (beat < 400) beat else beat * 0.75).toFloat().coerceIn(220f, 560f)
        val dropAt = (tg?.downbeatAtOrBefore(tail.beatEndMs - beat) ?: (tail.usefulEndMs - 1_000.0)).toLong()
            .coerceAtLeast(usable + beat.toLong())
        val start = dropAt - beat.toLong()
        val end = dropAt + (echo * 5).toLong()
        val inStart = head.grid?.downbeatAtOrAfter(head.startMs - 20.0)?.toLong()?.coerceAtLeast(0) ?: head.startMs
        return MixPlan(
            MixStyle.ECHO, start, end, inStart, 1.0, inDelayMs = dropAt - start, inGainDb = inGain, outGainDb = outGain,
            clash = clash, echoMs = echo, note = "echo out on the last downbeat" + keyNote,
        )
    }

    /** The best beat-matched transition, or null if the two can't be matched. */
    private fun beatmatch(tail: TailShape, head: HeadShape, settingMs: Long, usable: Long, clash: Int): MixPlan? {
        val tg = tail.grid ?: return null
        val hg = head.grid ?: return null
        // The new song may count its beats at half or double the old one's (a 70 BPM ballad beat is a 140 BPM
        // hi-hat): any of those bar lines can line up.
        val (mult, rate) = listOf(1.0, 0.5, 2.0)
            .map { m -> m to hg.periodMs * m / tg.periodMs }
            .minByOrNull { abs(ln(it.second)) }!!
        val stretch = abs(rate - 1)
        if (stretch > MixAnalysis.MAX_SHORT_STRETCH) return null
        val p = tg.periodMs
        val end = tail.beatEndMs.toDouble()
        val inStart = hg.downbeatAtOrAfter(head.startMs - 20.0).coerceAtLeast(0.0)
        // How many of its own beats the new song's intro lasts before it lifts.
        val riseBeats = head.riseMs?.let { ((it - inStart) / (hg.periodMs * mult)).roundToInt() }?.takeIf { it >= 8 }
        // About the mix length set in Settings (a little longer: in step, a longer overlap still sounds tidy).
        val target = (settingMs * 1.25).coerceIn(6_000.0, 32_000.0)
        val novelTop = MixAnalysis.percentile(tail.bars.map { it.novelty }.toFloatArray(), 0.9f).takeUnless { it.isNaN() || it < 0.5f } ?: 3f

        fun barsIn(bars: List<Bar>, from: Double, to: Double) = bars.filter { it.startMs >= from - 1 && it.startMs < to - 1 }
        fun headBars(beats: Int): List<Bar> = barsIn(head.bars, inStart, inStart + beats * hg.periodMs * mult)

        var best: MixPlan? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (beats in listOf(8, 16, 32, 64)) {
            if (beats == 64 && settingMs < 9_000) continue
            if (stretch > MixAnalysis.MAX_STRETCH && beats > 16) continue
            if (beats * p < 3_000) continue
            var d = tg.downbeatAtOrBefore(end + p / 2 - beats * p)
            var tries = 0
            while (d >= usable && tries++ < 12) {
                val outEnd = d + beats * p
                var score = 0.0
                // Ending well before the song does cuts some of it off: a little is fine, the outro is meant for it.
                score -= 0.035 * max(0.0, (end - outEnd) / p)
                // Over a quieter stretch of the old song (an outro, a breakdown, no singing) the two sit better.
                val oldBars = barsIn(tail.bars, d, outEnd)
                if (oldBars.isNotEmpty()) {
                    score -= 0.06 * (oldBars.map { it.db }.average() - tail.bodyDb).coerceIn(-10.0, 6.0)
                    score -= 0.04 * (oldBars.map { it.midDb }.average() - tail.midBodyDb).coerceIn(-10.0, 6.0)
                }
                // Coming in where the old song changes (a phrase) sounds intended.
                tail.bars.firstOrNull { abs(it.startMs - d) < p / 2 }?.let { bar ->
                    score += 0.6 * min(1.0, bar.novelty / novelTop.toDouble())
                    if (bar.phrase) score += 0.4
                }
                // About as long as the setting asks for.
                score -= 0.8 * abs(beats * p - target) / target
                // The new song's intro lasting the whole mix: its main part lands as the old one leaves.
                if (riseBeats != null) {
                    score += when {
                        abs(beats - riseBeats) <= 1 -> 0.7
                        beats * 2 == riseBeats -> 0.3
                        beats > riseBeats + 2 -> -0.4 * min(1.0, (beats - riseBeats) / 16.0)
                        else -> 0.0
                    }
                }
                val newBars = headBars(beats)
                if (newBars.isNotEmpty()) score -= 0.04 * (newBars.map { it.db }.average() - head.bodyDb).coerceIn(-10.0, 6.0)
                // Keys that clash shouldn't overlap for long.
                score -= beats * when (clash) { 2 -> 0.015; 1 -> 0.005; else -> 0.0 }
                if (beats == 8) score -= 0.3
                if (score > bestScore) {
                    bestScore = score
                    best = MixPlan(
                        MixStyle.BEATMATCH, d.toLong(), outEnd.toLong(), inStart.toLong(), rate, beats = beats,
                        note = "beat-matched %.1f → %.1f BPM%s, %d beats%s%s".format(
                            hg.bpm, tg.bpm, if (mult != 1.0) " (×$mult)" else "", beats,
                            if (riseBeats != null) ", intro $riseBeats beats" else "",
                            if (tail.bars.firstOrNull { abs(it.startMs - d) < p / 2 }?.phrase == true) ", on a phrase" else "",
                        ),
                    )
                }
                d -= 4 * p
            }
        }
        return best
    }

    private fun smooth(x: Float): Float { val c = x.coerceIn(0f, 1f); return c * c * (3 - 2 * c) }
    private const val Q = (PI / 2).toFloat()

    /**
     * A DJ's faders rather than a crossfade: the new song comes up to nearly full early, both play together through
     * the middle while the EQ hands the bass (and on a key clash the mids) from one to the other, and only then does
     * the old song go, through a rising high-pass filter. The overlap sits [OVERLAP] down so two full songs, one of
     * them without its bass, stay about as loud as one.
     */
    private const val OVERLAP = 0.78f
    private fun djIn(t: Float): Float = if (t < 0.5f) OVERLAP * smooth(t / 0.3f) else OVERLAP + (1f - OVERLAP) * smooth((t - 0.5f) / 0.5f)
    private fun djOut(t: Float): Float = if (t < 0.55f) 1f - (1f - OVERLAP) * smooth(t / 0.3f) else OVERLAP * (1f - smooth((t - 0.55f) / 0.45f))

    /**
     * The mixer's knobs at [t] (0 → 1 across [plan]): see [OVERLAP]. Bass is handed over, never doubled; the old
     * song leaves through a rising high-pass filter, as on a DJ mixer.
     */
    fun frame(plan: MixPlan, t: Float): MixFrame {
        val f = styleFrame(plan, t)
        val l = plan.learned ?: return f
        if (plan.style != MixStyle.BEATMATCH && plan.style != MixStyle.BLEND) return f
        // Mix as you do: your fader through the mix (equal power, as on the DJ deck), your bass swap.
        val x = l.faderAt(t)
        val w = if (plan.style == MixStyle.BEATMATCH && plan.beats > 0) 1f / plan.beats else 0.08f
        val swap = smooth((t - (l.bassSwapAt - w)) / w)
        val bass = if (plan.style == MixStyle.BEATMATCH) -18f else -15f
        return MixFrame(
            inGain = sin(Q * x), outGain = cos(Q * x),
            inBassDb = bass * (1 - swap), outBassDb = bass * swap,
            outHighPassHz = f.outHighPassHz, inMidDb = f.inMidDb, outMidDb = f.outMidDb,
        )
    }

    private fun styleFrame(plan: MixPlan, t: Float): MixFrame = when (plan.style) {
        MixStyle.BEATMATCH -> {
            // The bass changes hands on the middle bar line, over about a beat (ending on it).
            val beat = if (plan.beats > 0) 1f / plan.beats else 0.05f
            val swap = smooth((t - (0.5f - beat)) / beat)
            // Keys that clash: only one song's mids (voice, chords) at a time, handed over with the bass.
            val mids = if (plan.clash == 2) -10f else if (plan.clash == 1) -4f else 0f
            MixFrame(
                inGain = djIn(t),
                outGain = djOut(t),
                inBassDb = -18f * (1 - swap),
                outBassDb = -18f * swap,
                outHighPassHz = if (t < 0.6f) 0f else 30f * 16f.pow(smooth((t - 0.6f) / 0.4f)),
                inMidDb = mids * (1 - swap),
                outMidDb = mids * swap,
            )
        }
        MixStyle.BLEND -> {
            val swap = smooth((t - 0.44f) / 0.12f)
            val mids = if (plan.clash == 2) -8f else 0f
            MixFrame(
                inGain = djIn(t),
                outGain = djOut(t),
                inBassDb = -15f * (1 - swap),
                outBassDb = -15f * swap,
                outHighPassHz = if (t < 0.5f) 0f else 30f * 10f.pow(smooth((t - 0.5f) / 0.5f)),
                inMidDb = mids * (1 - swap),
                outMidDb = mids * swap,
            )
        }
        MixStyle.ECHO -> {
            // One beat feeding the echo, then the dry sound drops on the downbeat and the echoes climb away.
            val drop = if (plan.lengthMs > 0) plan.inDelayMs.toFloat() / plan.lengthMs else 0.2f
            val after = ((t - drop) / (1f - drop)).coerceIn(0f, 1f)
            MixFrame(
                inGain = if (t < drop) 0f else smooth((t - drop) / 0.04f),
                outGain = 1f - smooth((t - 0.85f) / 0.15f),
                inBassDb = 0f,
                outBassDb = 0f,
                outHighPassHz = if (t < drop) 0f else 200f * 20f.pow(smooth(after)),
                outDry = 1f - smooth((t - drop + 0.02f) / 0.04f),
                outEcho = if (t < drop + 0.01f) 1f else 0f,
            )
        }
        MixStyle.PLAIN -> MixFrame(sin(Q * t.coerceIn(0f, 1f)), cos(Q * t.coerceIn(0f, 1f)), 0f, 0f, 0f)
    }
}
