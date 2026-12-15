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
        /** A loud lead line (a voice, say) around 1 kHz, while this says so (song time, ms). */
        lead: (Double) -> Boolean = { false },
        /** A bass line at 82 Hz, while this says so. */
        bass: (Double) -> Boolean = { false },
        /** How hard the other three beats of a bar hit, against 1 for the first. */
        weakBeat: Double = 0.55,
        /** Chord roots, one bar each, round and round (null: no chords). */
        barChords: List<Int>? = null,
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
                val accent = if (Math.floorMod(beatNo, 4L) == 0L) 1.0 else weakBeat
                v += accent * 0.7 * exp(-sinceBeat / 45) * sin(2 * PI * 55 * sinceBeat / 1000)
                val sinceHat = (tMs - firstBeatMs - period / 2).mod(period)
                v += 0.12 * exp(-sinceHat / 12) * (r.nextFloat() * 2 - 1)
            }
            if (barChords != null) {
                val bar = Math.floorDiv(((tMs - firstBeatMs) / (period * 4)).toLong(), 1L)
                val root = barChords[Math.floorMod(bar, barChords.size.toLong()).toInt()]
                for (iv in listOf(0, 4, 7)) v += 0.07 * sin(2 * PI * 261.63 * Math.pow(2.0, (root + iv) / 12.0) * tMs / 1000)
            }
            if (lead(tMs)) v += 0.25 * sin(2 * PI * 880 * tMs / 1000) + 0.15 * sin(2 * PI * 1320 * tMs / 1000)
            if (bass(tMs)) v += 0.3 * sin(2 * PI * 82 * tMs / 1000)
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

    @Test fun findsTheBarFromTheChords() {
        // Four even kicks to the bar: only the chords (changing on each bar's first beat) say where it starts.
        val pcm = song(122.0, 60_000, firstBeatMs = 410.0, weakBeat = 1.0, barChords = listOf(0, 9, 5, 7))
        val head = MixAnalysis.analyzeHead(pcm)!!
        val p = 60_000 / 122.0
        val down = head.grid!!.downbeatAtOrAfter(5_000.0)
        val bar = (down - 410.0).mod(4 * p)
        println("bar from chords: off by %.0f ms".format(minOf(bar, 4 * p - bar)))
        assertTrue("bar off by $bar ms", bar < 30 || 4 * p - bar < 30)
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
        assertTrue("16 or 32 beats (${plan.beats})", plan.beats == 16 || plan.beats == 32)
        assertEquals(plan.beats * 60_000 / 124.0, plan.lengthMs.toDouble(), 60_000 / 124.0 / 2)
    }

    @Test fun halfTimeStillMatches() {
        val dur = 200_000L
        val tail = MixAnalysis.analyzeTail(song(140.0, 45_000, startMs = dur - 45_000), dur)!!
        val head = MixAnalysis.analyzeHead(song(70.5, 40_000))!!
        val plan = MixPlanner.plan(tail, head, 6_000, dur - 45_000)
        assertEquals(plan.note, MixStyle.BEATMATCH, plan.style)
    }

    @Test fun blendsAFadeAndEchoesTheRest() {
        val dur = 200_000L
        val fading = MixAnalysis.analyzeTail(song(124.0, 45_000, startMs = dur - 45_000, fadeMs = 9_000), dur)!!
        val hard = MixAnalysis.analyzeTail(song(124.0, 45_000, startMs = dur - 45_000), dur)!!
        val slow = MixAnalysis.analyzeHead(song(88.0, 40_000))!!
        assertEquals(MixStyle.BLEND, MixPlanner.plan(fading, slow, 6_000, dur - 45_000).style)
        val echo = MixPlanner.plan(hard, slow, 6_000, dur - 45_000)
        println("echo: ${echo.note}, from ${echo.outStartMs}, drops at ${echo.outStartMs + echo.inDelayMs}")
        assertEquals(echo.note, MixStyle.ECHO, echo.style)
        assertTrue("${echo.lengthMs}", echo.lengthMs in 1_500..4_000)
        // The new song drops in on one of the old song's downbeats.
        val bar = (echo.outStartMs + echo.inDelayMs).toDouble().mod(4 * 60_000 / 124.0)
        assertTrue("drop on a bar ($bar)", bar < 25 || 4 * 60_000 / 124.0 - bar < 25)
    }

    @Test fun curvesNeverPileUpOrDrop() {
        for (style in MixStyle.values()) for (clash in 0..2) {
            val plan = MixPlan(style, 0, 2_400, 0, beats = if (style == MixStyle.BEATMATCH) 16 else 0, clash = clash, inDelayMs = if (style == MixStyle.ECHO) 480 else 0, echoMs = 360f)
            var t = 0f
            while (t <= 1f) {
                val f = MixPlanner.frame(plan, t)
                // The old song's own sound (an echo-out drops it in the processor, before the volume).
                val out = f.outGain * f.outDry
                val power = f.inGain * f.inGain + out * out
                // A DJ blend keeps both up through the middle (one of them without its bass): about +1 dB at most.
                val most = if (style == MixStyle.BEATMATCH || style == MixStyle.BLEND) 1.25f else 1.05f
                assertTrue("$style at $t: power $power", power <= most)
                if (style != MixStyle.ECHO) assertTrue("$style at $t: dip $power", power >= 0.45f)
                assertTrue(f.inBassDb <= 0f && f.outBassDb <= 0f && f.inMidDb <= 0f && f.outMidDb <= 0f)
                // Bass never doubled: one side or the other is cut at any moment past the start.
                if (style == MixStyle.BEATMATCH && t in 0.1f..0.9f) assertTrue("$style bass at $t", f.inBassDb < -6f || f.outBassDb < -6f)
                t += 0.02f
            }
            val end = MixPlanner.frame(plan, 1f)
            assertEquals(1f, end.inGain, 0.01f)
            assertEquals(0f, end.outGain * end.outDry, 0.01f)
        }
    }

    /** Triads of [chords] (pitch classes of their roots, major), two seconds each, round and round. */
    private fun chords(lengthMs: Long, roots: List<Int>, minorThird: Boolean = false): Pcm {
        val n = (lengthMs * rate / 1000).toInt()
        val out = FloatArray(n)
        for (i in 0 until n) {
            val tMs = i * 1000.0 / rate
            val root = roots[((tMs / 2_000).toInt()) % roots.size]
            var v = 0.0
            for (iv in listOf(0, if (minorThird) 3 else 4, 7)) {
                val midi = 48 + root + iv
                val f = 440.0 * Math.pow(2.0, (midi - 69) / 12.0)
                v += 0.12 * sin(2 * PI * f * tMs / 1000) + 0.05 * sin(2 * PI * 2 * f * tMs / 1000)
            }
            // The root again, an octave down.
            v += 0.1 * sin(2 * PI * 440.0 * Math.pow(2.0, (36 + root - 69) / 12.0) * tMs / 1000)
            out[i] = v.toFloat()
        }
        return Pcm(rate, 0, out)
    }

    @Test fun readsTheKeyAndKnowsWhatClashes() {
        fun key(roots: List<Int>) = MixAnalysis.findKey(MixAnalysis.spectrum(chords(30_000, roots)), 0.0, 30_000.0)
        val c = key(listOf(0, 5, 7, 0)) // C F G C
        val g = key(listOf(7, 0, 2, 7)) // G C D G
        val fs = key(listOf(6, 11, 1, 6)) // F# B C# F#
        println("keys: C ${c?.name} ${c?.strength}, G ${g?.name}, F# ${fs?.name}")
        assertNotNull(c); assertNotNull(g); assertNotNull(fs)
        assertEquals("C major is 8B (or its relative, 8A)", 8, c!!.camelot)
        assertEquals(0, MixAnalysis.keyClash(c, g))
        assertEquals(2, MixAnalysis.keyClash(c, fs))
        assertEquals(0, MixAnalysis.keyClash(c, null))
    }

    @Test fun comesInWhereTheSingingStops() {
        // 124 BPM, singing until four bars before the last beat, then drums only.
        val dur = 200_000L
        val p = 60_000 / 124.0
        val first = dur - 80_000 + 100.0
        // The song's last beat, and the bar line 16 beats before it.
        val lastBeat = first + Math.floor((dur - 1_000 - first) / (4 * p)) * 4 * p
        val stop = lastBeat - 16 * p
        val tail = MixAnalysis.analyzeTail(
            song(124.0, 80_000, startMs = dur - 80_000, firstBeatMs = first, silenceEndMs = (dur - lastBeat).toLong() - 300, lead = { it < stop }, bass = { it < stop }),
            dur,
        )!!
        val head = MixAnalysis.analyzeHead(song(124.0, 60_000, firstBeatMs = 0.0))!!
        val plan = MixPlanner.plan(tail, head, 6_000, dur - 80_000)
        println("singing stops at %.0f: ${plan.note}, from ${plan.outStartMs} for ${plan.beats} beats".format(stop))
        assertEquals(plan.note, MixStyle.BEATMATCH, plan.style)
        assertEquals(stop, plan.outStartMs.toDouble(), p / 2)
    }

    @Test fun mixesForAsLongAsTheIntro() {
        // The new song: 16 beats of kick only, then the bass and the lead come in.
        val dur = 200_000L
        val p = 60_000 / 126.0
        val tail = MixAnalysis.analyzeTail(song(125.0, 80_000, startMs = dur - 80_000, firstBeatMs = 40.0), dur)!!
        val head = MixAnalysis.analyzeHead(song(126.0, 60_000, firstBeatMs = 500.0, silenceStartMs = 500, lead = { it > 500 + 16 * p }, bass = { it > 500 + 16 * p }))!!
        println("intro lifts at ${head.riseMs} (expected %.0f)".format(500 + 16 * p))
        assertNotNull(head.riseMs)
        assertEquals(500 + 16 * p, head.riseMs!!.toDouble(), p)
        val plan = MixPlanner.plan(tail, head, 6_000, dur - 80_000)
        println("intro mix: ${plan.note}")
        assertEquals(plan.note, 16, plan.beats)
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
