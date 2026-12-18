package com.sonora.player.playback

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** The visualizer's beat comes from the tap: it has to land on the song's own kicks, in song time. */
class AudioTapTest {
    private val rate = 44_100

    /** Stereo 16-bit PCM of a kick on every beat, [bpm], first beat at [firstBeatMs] (song time), from [fromMs]. */
    private fun kicks(bpm: Double, firstBeatMs: Double, fromMs: Double, lengthMs: Double): ByteBuffer {
        val n = (lengthMs * rate / 1000).toInt()
        val b = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        val period = 60_000.0 / bpm
        for (i in 0 until n) {
            val t = fromMs + i * 1000.0 / rate
            val since = (t - firstBeatMs).mod(period)
            val beatNo = Math.floorDiv(((t - firstBeatMs) / period).toLong(), 1L)
            val accent = if (Math.floorMod(beatNo, 4L) == 0L) 1.0 else 0.55
            var v = accent * 0.7 * exp(-since / 45) * sin(2 * PI * 55 * since / 1000)
            v += 0.06 * sin(2 * PI * 220 * t / 1000)
            val s = (v.coerceIn(-1.0, 1.0) * 32000).toInt().toShort()
            b.putShort(s); b.putShort(s)
        }
        b.flip()
        return b
    }

    private fun feed(tap: AudioTap, buf: ByteBuffer) {
        // In player-sized pieces, as Media3 hands them over.
        while (buf.hasRemaining()) {
            val piece = buf.slice().order(ByteOrder.LITTLE_ENDIAN)
            val len = minOf(piece.remaining(), 4096 * 4)
            piece.limit(len)
            tap.handleBuffer(piece)
            buf.position(buf.position() + len)
        }
    }

    /** Distance from [ms] to the nearest beat of [g]. */
    private fun offBeat(g: BeatGrid, ms: Double): Double {
        val before = g.beatAtOrBefore(ms)
        return minOf(ms - before, before + g.periodMs - ms)
    }

    @Test
    fun findsTheSongsBeatInSongTime() {
        val tap = AudioTap()
        // Playback starts 63.2 s into the song (a seek), with the beat at 124 BPM falling on 1.37 s + k·period.
        tap.reset(rate, 2, C.ENCODING_PCM_16BIT, 63_200_000L)
        feed(tap, kicks(124.0, 1_370.0, 63_200.0, 15_000.0))
        val found = tap.analyseNow()
        assertNotNull("no beat found", found)
        val g = found!!.grid
        assertEquals(124.0, g.bpm, 0.6)
        // A real beat (song time) sits on the grid to within 15 ms.
        val period = 60_000.0 / 124
        val aBeat = 1_370.0 + period * 140
        assertTrue("grid is ${offBeat(g, aBeat)} ms off the kick", offBeat(g, aBeat) < 15.0)
    }

    @Test
    fun snapshotFollowsAGaplessSongChange() {
        val tap = AudioTap()
        tap.reset(rate, 2, C.ENCODING_PCM_16BIT, 200_000_000L)
        // The end of one song (silence), then the next one starts gaplessly with a loud tone.
        feed(tap, ByteBuffer.allocate(rate / 2 * 4).order(ByteOrder.LITTLE_ENDIAN))
        tap.newStream(0L)
        val n = rate / 2
        val tone = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n) { val s = (sin(2 * PI * 440 * it / rate) * 30000).toInt().toShort(); tone.putShort(s); tone.putShort(s) }
        tone.flip()
        feed(tap, tone)
        val out = FloatArray(256)
        // Still hearing the old song's tail (silence) at 200.2 s...
        tap.snapshot(out, 200_200L)
        assertTrue(out.all { abs(it) < 1e-4f })
        // ...and the new song's tone at 0.2 s of it.
        tap.snapshot(out, 200L)
        assertTrue(out.any { abs(it) > 0.5f })
    }
}
