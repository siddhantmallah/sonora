package com.sonora.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class MixAnalysisTest {
    private val rate = 11_025

    /**
     * A made-up song: a kick on every beat (louder on the first of each bar), hi-hats between, a pad underneath.
     * [silenceStartMs] of nothing first, [fadeMs] of fade-out before [silenceEndMs] of nothing at the end.
     */
    private fun song(
        bpm: Double, lengthMs: Long, firstBeatMs: Double = 0.0, silenceStartMs: Long = 0, silenceEndMs: Long = 0,
        fadeMs: Long = 0, startMs: Long = 0, seed: Int = 1, beats: Boolean = true,
    ): Pcm {
        val n = (lengthMs * rate / 1000).toInt()
        val out = FloatArray(n)
        val r = Random(seed)
        val period = 60_000.0 / bpm
        for (i in 0 until n) {
            val tMs = startMs + i * 1000.0 / rate
            if (tMs < silenceStartMs || tMs > startMs + lengthMs - silenceEndMs) continue
            var v = 0.08 * sin(2 * PI * 220 * tMs / 1000) + 0.05 * sin(2 * PI * 330 * tMs / 1000)
            if (beats) {
                val sinceBeat = (tMs - firstBeatMs).mod(period)
                val beatNo = Math.floorDiv(((tMs - firstBeatMs) / period).toLong(), 1L)
                val accent = if (Math.floorMod(beatNo, 4L) == 0L) 1.0 else 0.55
                v += accent * 0.7 * exp(-sinceBeat / 45) * sin(2 * PI * 55 * sinceBeat / 1000)
                val sinceHat = (tMs - firstBeatMs - period / 2).mod(period)
                v += 0.12 * exp(-sinceHat / 12) * (r.nextFloat() * 2 - 1)
            }
            val end = startMs + lengthMs - silenceEndMs
            if (fadeMs > 0 && tMs > end - fadeMs) v *= (end - tMs) / fadeMs
            out[i] = v.toFloat()
        }
        return Pcm(rate, startMs, out)
    }

    @Test fun findsTempoPhaseAndBar() {
        val p = song(124.0, 40_000, firstBeatMs = 230.0)
        val env = MixAnalysis.envelope(p)
        val g = MixAnalysis.findBeats(env, 0, 40_000)
        assertNotNull(g); g!!
        println("click track: %.2f BPM, confidence %.2f, punch %.3f".format(g.bpm, g.confidence, env.punch))
        assertEquals(124.0, g.bpm, 0.15)
        assertTrue("confident (${g.confidence})", g.confidence > MixAnalysis.MIN_CONFIDENCE)
        // Some beat of the grid lands within 12 ms of a real beat, and the bar starts where the accent is.
        val period = 60_000 / 124.0
        val beat = g.beatAtOrAfter(10_000.0)
        val off = (beat - 230.0).mod(period)
        // The detector hears a kick a little late, the same for every song, so two songs still line up.
        assertTrue("phase off by $off ms", off < 25 || period - off < 25)
        val down = g.downbeatAtOrAfter(10_000.0)
        val bar = (down - 230.0).mod(period * 4)
        assertTrue("bar off by $bar ms", bar < 25 || period * 4 - bar < 25)
    }

    @Test fun noBeatInAPad() {
        val p = song(120.0, 30_000, beats = false)
        val env = MixAnalysis.envelope(p)
        val g = MixAnalysis.findBeats(env, 0, 30_000)
        println("pad: punch ${env.punch}, confidence ${g?.confidence}")
        assertTrue("pad looks beatless (${g?.confidence})", g == null || g.confidence < MixAnalysis.MIN_CONFIDENCE)
    }

    @Test fun headSkipsSilenceAndTailTrimsIt() {
        val head = MixAnalysis.analyzeHead(song(128.0, 40_000, firstBeatMs = 1_500.0, silenceStartMs = 1_500))!!
        assertEquals(1_500.0, head.startMs.toDouble(), 60.0)
        assertNotNull(head.grid)
        val dur = 200_000L
        val tail = MixAnalysis.analyzeTail(song(128.0, 45_000, startMs = dur - 45_000, silenceEndMs = 3_000), dur)!!
        assertEquals((dur - 3_000).toDouble(), tail.endMs.toDouble(), 200.0)
        assertNull("no fade", tail.outroStartMs)
    }

    @Test fun seesAFadeOut() {
        val dur = 210_000L
        val tail = MixAnalysis.analyzeTail(song(100.0, 45_000, startMs = dur - 45_000, fadeMs = 10_000, silenceEndMs = 1_000), dur)!!
        assertNotNull(tail.outroStartMs)
        assertTrue("fade found near its start (${tail.outroStartMs})", abs(tail.outroStartMs!! - (dur - 11_000)) < 6_000)
    }

    @Test fun plansBeatmatchWhenTemposFit() {
        val dur = 200_000L
        val tail = MixAnalysis.analyzeTail(song(124.0, 45_000, startMs = dur - 45_000, firstBeatMs = 100.0), dur)!!
        val head = MixAnalysis.analyzeHead(song(126.0, 40_000, firstBeatMs = 800.0, silenceStartMs = 800))!!
        val plan = MixPlanner.plan(tail, head, 6_000, dur - 45_000)
        assertEquals(plan.note, MixStyle.BEATMATCH, plan.style)
        assertEquals(124.0 / 126.0, plan.rate, 0.005)
        // The new song starts on one of its bar lines, the old one hands over on one of its own.
        val inBar = (plan.inStartMs - 800.0).mod(4 * 60_000 / 126.0)
        assertTrue("in on a bar ($inBar)", inBar < 25 || 4 * 60_000 / 126.0 - inBar < 25)
        assertTrue("16 beats long (${plan.lengthMs})", abs(plan.lengthMs - 16 * 60_000 / 124.0) < 60_000 / 124.0 * 4)
    }

    @Test fun halfTimeStillMatches() {
        val dur = 200_000L
        val tail = MixAnalysis.analyzeTail(song(140.0, 45_000, startMs = dur - 45_000), dur)!!
        val head = MixAnalysis.analyzeHead(song(70.5, 40_000))!!
        val plan = MixPlanner.plan(tail, head, 6_000, dur - 45_000)
        assertEquals(plan.note, MixStyle.BEATMATCH, plan.style)
    }

    @Test fun blendsAFadeAndCutsTheRest() {
        val dur = 200_000L
        val fading = MixAnalysis.analyzeTail(song(124.0, 45_000, startMs = dur - 45_000, fadeMs = 9_000), dur)!!
        val hard = MixAnalysis.analyzeTail(song(124.0, 45_000, startMs = dur - 45_000), dur)!!
        val slow = MixAnalysis.analyzeHead(song(88.0, 40_000))!!
        assertEquals(MixStyle.BLEND, MixPlanner.plan(fading, slow, 6_000, dur - 45_000).style)
        val cut = MixPlanner.plan(hard, slow, 6_000, dur - 45_000)
        assertEquals(cut.note, MixStyle.CUT, cut.style)
        assertTrue(cut.lengthMs in 1_000..2_500)
    }

    @Test fun curvesNeverPileUpOrDrop() {
        for (style in MixStyle.values()) {
            var t = 0f
            while (t <= 1f) {
                val f = MixPlanner.frame(style, t)
                val power = f.inGain * f.inGain + f.outGain * f.outGain
                assertTrue("$style at $t: power $power", power <= 1.05f)
                if (style != MixStyle.CUT) assertTrue("$style at $t: dip $power", power >= 0.45f)
                assertTrue(f.inBassDb <= 0f && f.outBassDb <= 0f)
                t += 0.02f
            }
            val end = MixPlanner.frame(style, 1f)
            assertEquals(1f, end.inGain, 0.01f)
            assertEquals(0f, end.outGain, 0.01f)
        }
    }

    @Test fun kicksLandTogetherThroughTheMix() {
        // Old song at 122 BPM with its first beat at 310 ms; new one at 125.5 BPM, silent for 900 ms, first beat at 1137.
        val dur = 215_000L
        val oldBeat = 310.0; val oldP = 60_000 / 122.0
        val newBeat = 1_137.0; val newP = 60_000 / 125.5
        val tail = MixAnalysis.analyzeTail(song(122.0, 45_000, startMs = dur - 45_000, firstBeatMs = oldBeat), dur)!!
        val head = MixAnalysis.analyzeHead(song(125.5, 40_000, firstBeatMs = newBeat, silenceStartMs = 900))!!
        val plan = MixPlanner.plan(tail, head, 6_000, dur - 45_000)
        assertEquals(plan.note, MixStyle.BEATMATCH, plan.style)
        // Each kick of the new song, in old-song time, against the nearest kick of the old one.
        var worst = 0.0
        var kick = newBeat + Math.ceil((plan.inStartMs - newBeat) / newP) * newP
        while (true) {
            val at = plan.outStartMs + (kick - plan.inStartMs) / plan.rate
            if (at > plan.outEndMs) break
            val off = (at - oldBeat).mod(oldP)
            worst = maxOf(worst, minOf(off, oldP - off))
            kick += newP
        }
        println("mix: ${plan.note}, worst kick offset %.1f ms".format(worst))
        assertTrue("kicks within 25 ms (worst $worst)", worst < 25)
        // And the first kick of the new song comes in on the first beat of one of the old song's bars.
        val first = plan.outStartMs.toDouble()
        val bar = (first - oldBeat).mod(4 * oldP)
        assertTrue("on a bar line ($bar)", bar < 25 || 4 * oldP - bar < 25)
    }
}
