package com.sonora.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Where the music is right now, read straight from the player (not the controller's estimate). Main thread only. */
interface PlayClock {
    val positionMs: Long
    val mediaId: String?
}

/** The beat of the song being decoded, in song time, found in the stream [segment]. [seq] grows with every result. */
class TapBeats(val grid: BeatGrid, val segment: Int, val seq: Int)

/**
 * Keeps the decoded PCM that ExoPlayer is about to play, stamped with its position in the song, so the visualizer
 * can show exactly what you're hearing *now*: it asks for the samples at the player's current position, which
 * already accounts for the AudioTrack buffer and Bluetooth delay. No RECORD_AUDIO permission is needed because we
 * never touch the system mixer.
 *
 * It also finds the song's beat. The visualizer used to guess the tempo from what it drew and start its beat clock at
 * a random point, so the big moves could sit half a beat off for a whole song. Now a slower copy of the last
 * twenty seconds goes through the same beat finder the mixer uses ([MixAnalysis.findBeats]), and the grid it returns
 * is in song time: the visualizer reads the beat off it at the player's position, so it lands on the kick.
 */
class AudioTap {

    @Volatile private var sampleRate = 44_100
    @Volatile private var channels = 2
    @Volatile private var encoding = C.ENCODING_PCM_16BIT
    @Volatile private var lastWriteNanos = 0L

    /** Fallback delay before the first position stamp arrives (AudioTrack buffer + device latency). */
    @Volatile var latencyMs = 250

    /** Set by the playback service while it runs. */
    @Volatile var clock: PlayClock? = null

    private val ring = FloatArray(RING)
    /** Frames ever written (never reset, so the stream segments below can point into it). */
    private var written = 0L
    /** Measured gap between what was decoded and what is heard, in frames (used when stamps don't apply). */
    private var lagFrames = -1L
    private val lock = Any()

    // Stream segments: each flush (seek, new song) or gapless song change starts one at frame [segStart] that plays
    // from song position [segPosUs]. The last few are kept so the tail of one song still maps while the next decodes.
    private val segStart = LongArray(SEGS)
    private val segPosUs = LongArray(SEGS) { -1L }
    private val segRate = IntArray(SEGS) { 44_100 }
    private val segDec = LongArray(SEGS)
    private val segDecRate = IntArray(SEGS) { 11_025 }
    private val segId = IntArray(SEGS) { -1 }
    private var segCount = 0
    private var nextSegId = 0
    /** The segment the last snapshot came from: the one you're hearing. */
    @Volatile var heardSegment = -1
        private set

    // A ~11-12 kHz mono copy for the beat finder.
    private val dec = FloatArray(DEC_RING)
    private var decWritten = 0L
    private var decStep = 4
    private var decSum = 0f
    private var decN = 0

    /** A new stream starts (seek, new song, format change) at [positionUs] in the song. */
    fun reset(sampleRateHz: Int, channelCount: Int, encoding: Int, positionUs: Long) {
        synchronized(lock) {
            sampleRate = sampleRateHz.coerceAtLeast(1)
            channels = channelCount.coerceAtLeast(1)
            this.encoding = encoding
            decStep = decimation(sampleRate)
            decSum = 0f; decN = 0
            startSegment(positionUs)
        }
    }

    /** The next song follows gaplessly (no flush): its audio, from here on, starts at [positionUs] in that song. */
    fun newStream(positionUs: Long) {
        synchronized(lock) { startSegment(positionUs) }
    }

    private fun startSegment(positionUs: Long) {
        val s = segCount % SEGS
        segStart[s] = written
        segPosUs[s] = positionUs
        segRate[s] = sampleRate
        segDec[s] = decWritten
        segDecRate[s] = sampleRate / decStep
        segId[s] = nextSegId++
        segCount++
    }

    fun handleBuffer(buffer: ByteBuffer) {
        val b = buffer.order(ByteOrder.LITTLE_ENDIAN)
        val ch = channels
        synchronized(lock) {
            when (encoding) {
                C.ENCODING_PCM_16BIT -> while (b.remaining() >= 2 * ch) {
                    var sum = 0f
                    repeat(ch) { sum += b.short / 32768f }
                    put(sum / ch)
                }
                C.ENCODING_PCM_FLOAT -> while (b.remaining() >= 4 * ch) {
                    var sum = 0f
                    repeat(ch) { sum += b.float }
                    put(sum / ch)
                }
                else -> return
            }
        }
        lastWriteNanos = System.nanoTime()
    }

    private fun put(v: Float) {
        ring[(written % RING).toInt()] = v
        written++
        decSum += v
        if (++decN >= decStep) {
            dec[(decWritten % DEC_RING).toInt()] = decSum / decN
            decWritten++
            decSum = 0f; decN = 0
        }
    }

    /** True while audio is flowing (false when paused, stopped or the tap is bypassed). */
    val isActive: Boolean get() = System.nanoTime() - lastWriteNanos < 400_000_000L

    /**
     * Copies the [out].size samples centred on what you are hearing at [positionMs] (the player's position).
     * Returns false when there's nothing to show.
     */
    fun snapshot(out: FloatArray, positionMs: Long): Boolean {
        if (!isActive) { out.fill(0f); return false }
        synchronized(lock) {
            val sr = sampleRate.toLong()
            if (lagFrames < 0) lagFrames = latencyMs.toLong() * sr / 1000
            // Newest segment first: after a seek back, an older one may cover the same song time, but its audio is gone.
            var hear = -1L
            var nextStart = written
            for (k in 0 until min(segCount, SEGS)) {
                val s = (segCount - 1 - k) % SEGS
                if (segPosUs[s] < 0) { nextStart = segStart[s]; continue }
                val t = segStart[s] + (positionMs * 1000L - segPosUs[s]) * segRate[s] / 1_000_000L
                if (t in segStart[s]..nextStart && written - t < RING - out.size) {
                    hear = t
                    heardSegment = segId[s]
                    // Stamp applies: remember how far ahead decoding runs, for when no stamp does.
                    lagFrames = (lagFrames * 7 + (written - t)) / 8
                    break
                }
                nextStart = segStart[s]
            }
            if (hear < 0) hear = written - lagFrames
            val end = min(written, hear + out.size / 2)
            val start = end - out.size
            if (start < 0 || written - start > RING) { out.fill(0f); return false }
            for (i in out.indices) out[i] = ring[((start + i) % RING).toInt()]
        }
        return true
    }

    val rate: Int get() = sampleRate

    // ---------------------------------------------------------------- the beat

    @Volatile var beats: TapBeats? = null
        private set
    @Volatile private var wantedUntil = 0L
    private var seq = 0
    private var analysedUpTo = -1L
    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "radioly-beats").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

    init {
        worker.scheduleWithFixedDelay({ runCatching { if (System.nanoTime() < wantedUntil && isActive) analyseNow() } }, 1500, 1500, TimeUnit.MILLISECONDS)
    }

    /** Something on screen moves to the beat: keep finding it for the next few seconds. Cheap; call every frame. */
    fun wantBeats() { wantedUntil = System.nanoTime() + 3_000_000_000L }

    /** Finds the beat in the newest stream segment (at least eight seconds of it), if it has a steady one. */
    fun analyseNow(): TapBeats? {
        val pcm: Pcm
        val id: Int
        synchronized(lock) {
            if (segCount == 0) return null
            val s = (segCount - 1) % SEGS
            if (segPosUs[s] < 0 || decWritten == analysedUpTo) return null
            val have = min(decWritten - segDec[s], DEC_RING.toLong() - 1)
            val rate = segDecRate[s]
            val take = min(have, rate * WINDOW_S.toLong()).toInt()
            if (take < rate * 9) return null
            val from = decWritten - take
            val data = FloatArray(take) { dec[((from + it) % DEC_RING).toInt()] }
            val startMs = segPosUs[s] / 1000 + (from - segDec[s]) * 1000 / rate
            pcm = Pcm(rate, startMs, data)
            id = segId[s]
            analysedUpTo = decWritten
        }
        val env = MixAnalysis.envelope(pcm)
        val grid = MixAnalysis.findBeats(env, pcm.startMs, pcm.endMs) ?: return null
        if (grid.confidence < MixAnalysis.MIN_CONFIDENCE * 0.75) return null
        val prev = beats
        // Keep the beat steady from one look to the next: the same tempo within a percent keeps its phase, nudged.
        val out = if (prev != null && prev.segment == id && abs(grid.periodMs / prev.grid.periodMs - 1) < 0.01) {
            val p = grid.periodMs
            val near = prev.grid.beatAtOrBefore(grid.phaseMs + p / 2)
            var err = grid.phaseMs - near
            err -= p * floor(err / p + 0.5)
            BeatGrid(p, near + err * 0.5, grid.confidence, grid.downbeat.let { d ->
                // Downbeat is counted from phaseMs: re-count it from the kept phase.
                Math.floorMod(d + Math.round((grid.phaseMs - (near + err * 0.5)) / p).toInt(), 4)
            })
        } else grid
        return TapBeats(out, id, ++seq).also { beats = it }
    }

    companion object {
        const val RING = 1 shl 16
        private const val SEGS = 6
        /** About 22 seconds at 12 kHz. */
        private const val DEC_RING = 1 shl 18
        private const val WINDOW_S = 14

        /** A whole-number step that brings [rate] to about 11-12 kHz. */
        fun decimation(rate: Int): Int {
            var best = 1
            for (d in 1..16) if (rate % d == 0 && abs(rate / d - 11_500) < abs(rate / best - 11_500)) best = d
            return best
        }
    }
}

/** A processor that wants to know when a new song starts gaplessly, without a flush. */
interface StreamAware {
    fun onNewStream(positionUs: Long)
}

/**
 * Passes audio through untouched while handing a copy, with its song position, to [AudioTap].
 */
@OptIn(UnstableApi::class)
class TapProcessor(private val tap: AudioTap) : BaseAudioProcessor(), StreamAware {
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) inputAudioFormat
        else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputBuffer.remaining()
        if (n == 0) return
        tap.handleBuffer(inputBuffer.duplicate())
        replaceOutputBuffer(n).put(inputBuffer).flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        tap.reset(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, inputAudioFormat.encoding, streamMetadata.positionOffsetUs)
    }

    override fun onNewStream(positionUs: Long) = tap.newStream(positionUs)
}

/**
 * Per-frame analysis on the UI thread: Hann-windowed FFT → log-spaced bands with attack/decay smoothing.
 */
class SpectrumAnalyzer(private val tap: AudioTap, val bandCount: Int = 64) {
    private val n = 2048
    private val samples = FloatArray(n)
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }

    /** 0..1 per band, smoothed. */
    val bands = FloatArray(bandCount)
    /** Last waveform (mono, -1..1), 512 points. */
    val wave = FloatArray(512)
    /** Smoothed low-frequency energy 0..1, for beat-reactive effects. */
    var bass = 0f
        private set
    /** 1 on each beat, falling away: from the song's beat grid when it has one, else spikes in the bass. */
    var beat = 0f
        private set
    private var bassAvg = 0f

    // The song's beat, read off the tap's grid at the player's position.
    /** The grid in use (null: no steady beat found yet, or a different song). */
    var grid: BeatGrid? = null
        private set
    private var gridSeq = -1
    private var gridMedia: String? = null
    private var lastBeatMs = Double.NaN
    /** Counts beats off the grid, so anything drawing at its own pace can tell a new one came. */
    var gridBeats = 0
        private set
    /** True when the latest grid beat starts a bar. */
    var gridDown = false
        private set
    /** 0 right on a grid beat, rising to 1 just before the next. */
    var gridPhase = 0f
        private set

    // Which FFT bins each band covers. They only change with the sample rate, so they're worked out once per rate.
    private val binFrom = IntArray(bandCount)
    private val binTo = IntArray(bandCount)
    private var binsForRate = -1

    private fun bins(rate: Int) {
        if (rate == binsForRate) return
        binsForRate = rate
        val sr = rate.toFloat()
        val minHz = 35f
        val maxHz = min(16_000f, sr / 2)
        val ratio = ln(maxHz / minHz)
        for (b in 0 until bandCount) {
            val f0 = minHz * kotlin.math.exp(ratio * b / bandCount)
            val f1 = minHz * kotlin.math.exp(ratio * (b + 1) / bandCount)
            val i0 = (f0 / sr * n).toInt().coerceIn(1, n / 2 - 1)
            binFrom[b] = i0
            binTo[b] = max(i0 + 1, (f1 / sr * n).toInt().coerceIn(1, n / 2))
        }
    }

    /**
     * Analyses what you're hearing at [positionMs] (the player's current position). With [full] off only the low
     * bands are measured (enough for [bass] and [beat]); the rest ease down to rest until they're wanted again.
     */
    fun update(positionMs: Long, full: Boolean = true, mediaId: String? = null) {
        val clock = tap.clock
        val pos = clock?.positionMs ?: positionMs
        val media = if (clock != null) clock.mediaId else mediaId
        val active = tap.snapshot(samples, pos)
        followGrid(pos, media, active)
        if (!active) {
            for (i in bands.indices) bands[i] *= 0.88f
            for (i in wave.indices) wave[i] *= 0.8f
            bass *= 0.9f
            beat *= 0.85f
            pulse = false
            return
        }
        val step = n / wave.size
        for (i in wave.indices) wave[i] = wave[i] * 0.3f + samples[i * step].coerceIn(-1f, 1f) * 0.7f
        for (i in 0 until n) { re[i] = samples[i] * window[i]; im[i] = 0f }
        fft(re, im)

        bins(tap.rate)
        val lowCount = bandCount / 8
        val measured = if (full) bandCount else lowCount
        for (b in 0 until measured) {
            // Loudest bin in the band, compared squared so there's one square root per band, not one per bin.
            var peakSq = 0f
            for (k in binFrom[b] until binTo[b]) peakSq = max(peakSq, re[k] * re[k] + im[k] * im[k])
            val peak = sqrt(peakSq)
            // Tilt so highs aren't dwarfed by bass, then map ~70 dB of range to 0..1.
            val tilt = 1f + b.toFloat() / bandCount * 2.5f
            val db = 20f * log10(peak * tilt / (n / 4f) + 1e-9f)
            val v = ((db + 62f) / 62f).coerceIn(0f, 1f).pow(1.4f)
            bands[b] = if (v > bands[b]) bands[b] + (v - bands[b]) * 0.75f else bands[b] * 0.82f + v * 0.18f
        }
        for (b in measured until bandCount) bands[b] *= 0.82f
        var lowSum = 0f
        for (i in 0 until lowCount) lowSum += bands[i]
        val low = lowSum / lowCount
        bass = bass * 0.6f + low * 0.4f
        bassAvg = bassAvg * 0.97f + bass * 0.03f
        val spike = ((bass - bassAvg) * 4f).coerceIn(0f, 1f)
        beat = if (grid != null) {
            // On the grid: a pulse on every beat, as strong as the bass under it (none in a drumless break).
            if (pulse) max(beat * 0.85f, (0.35f + low * 1.3f).coerceIn(0f, 1f) * (if (low > 0.08f) 1f else 0.3f)) else beat * 0.85f
        } else {
            max(spike, beat * 0.85f)
        }
        pulse = false
    }

    private var pulse = false

    private fun followGrid(posMs: Long, media: String?, active: Boolean) {
        tap.wantBeats()
        val found = tap.beats
        // A new result counts only if it came from the stream you're hearing (not the next song, decoding ahead).
        if (found != null && found.seq != gridSeq && found.segment == tap.heardSegment) {
            gridSeq = found.seq
            grid = found.grid
            gridMedia = media
        }
        val g = grid ?: return
        // A seek in the same song keeps it (the grid is in song time); another song drops it.
        if (media != gridMedia) { grid = null; lastBeatMs = Double.NaN; return }
        val p = g.periodMs
        val now = posMs.toDouble()
        val last = g.beatAtOrBefore(now)
        gridPhase = ((now - last) / p).toFloat().coerceIn(0f, 1f)
        if (!active) return
        when {
            lastBeatMs.isNaN() || last < lastBeatMs - p * 0.5 || last > lastBeatMs + p * 4 -> lastBeatMs = last // start or seek: no beat until the next
            last > lastBeatMs + p * 0.5 -> {
                lastBeatMs = last
                gridBeats++
                gridDown = Math.floorMod(Math.round((last - g.phaseMs) / p) - g.downbeat, 4L) == 0L
                pulse = true
            }
        }
    }

    private fun fft(x: FloatArray, y: FloatArray) {
        val size = x.size
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val tr = x[i]; x[i] = x[j]; x[j] = tr
                val ti = y[i]; y[i] = y[j]; y[j] = ti
            }
        }
        var len = 2
        while (len <= size) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat()
            val wi = sin(ang).toFloat()
            var i = 0
            while (i < size) {
                var cr = 1f
                var ci = 0f
                for (k in 0 until len / 2) {
                    val ur = x[i + k]; val ui = y[i + k]
                    val vr = x[i + k + len / 2] * cr - y[i + k + len / 2] * ci
                    val vi = x[i + k + len / 2] * ci + y[i + k + len / 2] * cr
                    x[i + k] = ur + vr; y[i + k] = ui + vi
                    x[i + k + len / 2] = ur - vr; y[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
