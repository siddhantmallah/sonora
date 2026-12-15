package com.sonora.player.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.sonora.player.data.AppSettings
import com.sonora.player.data.LibraryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The knobs the mixer turns on one deck while two songs overlap (0 = untouched). */
class MixParams {
    @Volatile var lowShelfDb = 0f
    /** A wide cut (or boost) around 1 kHz, where voices and chords sit; 0 is off. */
    @Volatile var midDb = 0f
    /** A high-pass filter's cutoff, Hz; 0 is off. The outgoing song leaves through it, as on a DJ mixer. */
    @Volatile var highPassHz = 0f
    /** The song's own sound, 0..1 (an echo-out drops it while its echoes play on). */
    @Volatile var dry = 1f
    /** How much of the song feeds the echo, 0..1; 0 lets the echoes die away. */
    @Volatile var echoSend = 0f
    /** Time between echoes, ms (set before the echo starts). */
    @Volatile var echoMs = 375f

    fun reset() { lowShelfDb = 0f; midDb = 0f; highPassHz = 0f; dry = 1f; echoSend = 0f }
}

/**
 * The mixer's EQ on one deck, as on a DJ mixer: a low shelf at 160 Hz (the bass swap), a wide mid band at 1 kHz (to
 * keep two songs' voices and chords apart), a high-pass (the filter sweep), and a beat-synced echo for an echo-out.
 * The EQ is RBJ biquads; every knob glides, never jumps. Passes audio through bit-for-bit while everything is at rest.
 */
@OptIn(UnstableApi::class)
class MixEqProcessor(private val p: MixParams) : BaseAudioProcessor() {
    private var channels = 2
    private var fs = 44_100f
    private var float = true
    private var curDb = 0f
    private var curMid = 0f
    private var curHz = 0f
    private var curDry = 1f
    private var curSend = 0f
    private val shelf = Biquad()
    private val mid = Biquad()
    private val hp = Biquad()
    // The echo: a ring buffer of up to 1.2 s, interleaved like the audio.
    private var line = FloatArray(0)
    private var lineAt = 0
    private var echoActive = false

    private class Biquad {
        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        val x1 = DoubleArray(2); val x2 = DoubleArray(2); val y1 = DoubleArray(2); val y2 = DoubleArray(2)
        fun reset() { x1.fill(0.0); x2.fill(0.0); y1.fill(0.0); y2.fill(0.0) }
        fun run(c: Int, x: Double): Double {
            val y = b0 * x + b1 * x1[c] + b2 * x2[c] - a1 * y1[c] - a2 * y2[c]
            x2[c] = x1[c]; x1[c] = x; y2[c] = y1[c]; y1[c] = y
            return y
        }
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        if (inputAudioFormat.channelCount !in 1..2) return AudioProcessor.AudioFormat.NOT_SET
        channels = inputAudioFormat.channelCount
        fs = inputAudioFormat.sampleRate.toFloat()
        float = enc == C.ENCODING_PCM_FLOAT
        line = FloatArray((fs * 1.2f).toInt() * channels)
        lineAt = 0
        echoActive = false
        return inputAudioFormat
    }

    private fun designShelf(db: Float) {
        // RBJ cookbook low shelf, S = 1.
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * 160.0 / fs
        val cw = cos(w); val sw = sin(w)
        val alpha = sw / 2 * sqrt(2.0)
        val sa = 2 * sqrt(a) * alpha
        val a0 = (a + 1) + (a - 1) * cw + sa
        shelf.b0 = a * ((a + 1) - (a - 1) * cw + sa) / a0
        shelf.b1 = 2 * a * ((a - 1) - (a + 1) * cw) / a0
        shelf.b2 = a * ((a + 1) - (a - 1) * cw - sa) / a0
        shelf.a1 = -2 * ((a - 1) + (a + 1) * cw) / a0
        shelf.a2 = ((a + 1) + (a - 1) * cw - sa) / a0
    }

    private fun designMid(db: Float) {
        // RBJ cookbook peaking EQ at 1 kHz, Q 0.7 (about two octaves wide: 400 Hz to 2.5 kHz).
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * 1000.0 / fs
        val cw = cos(w); val alpha = sin(w) / (2 * 0.7)
        val a0 = 1 + alpha / a
        mid.b0 = (1 + alpha * a) / a0
        mid.b1 = -2 * cw / a0
        mid.b2 = (1 - alpha * a) / a0
        mid.a1 = -2 * cw / a0
        mid.a2 = (1 - alpha / a) / a0
    }

    private fun designHighPass(hz: Float) {
        // RBJ cookbook high-pass, Q = 0.707 (no resonant bump: a clean sweep).
        val w = 2 * PI * hz.coerceAtMost(fs * 0.45f) / fs
        val cw = cos(w); val alpha = sin(w) / (2 * 0.7071)
        val a0 = 1 + alpha
        hp.b0 = (1 + cw) / 2 / a0
        hp.b1 = -(1 + cw) / a0
        hp.b2 = (1 + cw) / 2 / a0
        hp.a1 = -2 * cw / a0
        hp.a2 = (1 - alpha) / a0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputBuffer.remaining()
        if (n == 0) return
        val out = replaceOutputBuffer(n)
        val targetDb = p.lowShelfDb
        val targetMid = p.midDb
        val targetHz = p.highPassHz
        val targetDry = p.dry.coerceIn(0f, 1f)
        val targetSend = p.echoSend.coerceIn(0f, 1f)
        val shelfOn = !(targetDb == 0f && abs(curDb) < 0.05f)
        val midOn = !(targetMid == 0f && abs(curMid) < 0.05f)
        val hpOn = !(targetHz < 20f && curHz < 22f)
        if (targetSend > 0f) echoActive = true
        val dryOn = !(targetDry >= 1f && curDry >= 0.999f)
        if (!shelfOn && curDb != 0f) { curDb = 0f; shelf.reset() }
        if (!midOn && curMid != 0f) { curMid = 0f; mid.reset() }
        if (!hpOn && curHz != 0f) { curHz = 0f; hp.reset() }
        if (!dryOn) curDry = 1f
        if (!shelfOn && !midOn && !hpOn && !dryOn && !echoActive) {
            out.put(inputBuffer).flip()
            return
        }
        // Glide the knobs per buffer (buffers are ~10-20 ms), never jump.
        if (shelfOn) {
            curDb += (targetDb - curDb).coerceIn(-0.8f, 0.8f)
            designShelf(curDb)
        }
        if (midOn) {
            curMid += (targetMid - curMid).coerceIn(-0.8f, 0.8f)
            designMid(curMid)
        }
        if (hpOn) {
            val from = max(curHz, 20f)
            val to = max(targetHz, 20f)
            curHz = (from * (to / from).coerceIn(1 / 1.08f, 1.08f)).let { if (targetHz < 20f && it < 22f) 0f else it }
            if (curHz > 0f) designHighPass(curHz)
        }
        val runHp = curHz > 0f
        val inB = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        out.order(ByteOrder.LITTLE_ENDIAN)
        val bps = if (float) 4 else 2
        val frames = n / (bps * channels)
        // Dry level and echo send move sample by sample within a buffer (a step would click), at most 0.25 a buffer.
        val dryTo = curDry + (targetDry - curDry).coerceIn(-0.25f, 0.25f)
        val sendTo = curSend + (targetSend - curSend).coerceIn(-0.25f, 0.25f)
        val delay = ((p.echoMs.coerceIn(60f, 1_150f) * fs / 1000f).toInt() * channels).coerceAtMost(line.size - channels)
        var wetPeak = 0f
        for (f in 0 until frames) {
            val u = (f + 1).toFloat() / frames
            val dryG = curDry + (dryTo - curDry) * u
            val sendG = curSend + (sendTo - curSend) * u
            for (c in 0 until channels) {
                val x = if (float) inB.float else inB.short / 32768f
                var y = x * dryG
                if (echoActive && line.isNotEmpty()) {
                    var r = lineAt - delay
                    if (r < 0) r += line.size
                    val wet = line[r]
                    // Each echo comes back at 45 % of the last.
                    line[lineAt] = x * sendG + wet * 0.45f
                    y += wet
                    wetPeak = max(wetPeak, abs(wet))
                    if (++lineAt == line.size) lineAt = 0
                }
                var v = y.toDouble()
                if (shelfOn) v = shelf.run(c, v)
                if (midOn) v = mid.run(c, v)
                if (runHp) v = hp.run(c, v)
                val o = v.toFloat()
                if (float) out.putFloat(o) else out.putShort((o.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
        }
        curDry = dryTo
        curSend = sendTo
        // The echoes have died away: back to passing audio straight through.
        if (echoActive && targetSend == 0f && curSend == 0f && wetPeak < 1e-4f) { echoActive = false; line.fill(0f); lineAt = 0 }
        while (inB.hasRemaining()) out.put(inB.get())
        out.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        shelf.reset(); mid.reset(); hp.reset()
        line.fill(0f); lineAt = 0; echoActive = false
        curSend = 0f; curDry = 1f
    }
}

/**
 * A Smart mix in progress, for the player's cover: the song going out, the one coming in (with its cover) and how far
 * the mix had got, 0..1, at [at] (SystemClock.elapsedRealtime), moving on by [perMs] each millisecond (0 while
 * paused; 1 from the hand-back until the mix is over). The player projects it forward every frame, so it moves
 * smoothly however often this is updated.
 */
data class MixMoment(val fromId: String, val nextId: String, val nextArt: Uri?, val progress: Float, val at: Long = 0L, val perMs: Float = 0f, val fromArt: Uri? = null) {
    fun progressAt(now: Long): Float = (progress + (now - at).coerceAtLeast(0L) * perMs).coerceIn(0f, 1f)
}

/** What Smart mix is doing right now (null: no mix). The player and the service share a process. */
object MixState {
    val now = kotlinx.coroutines.flow.MutableStateFlow<MixMoment?>(null)
}

/**
 * Radioly's mixer, a two-deck auto-DJ that listens before it mixes.
 *
 * Two and a half minutes before a song ends, it decodes the song's last 80 seconds and the next song's first 60
 * (through the player's own cache, so this is data the player needs anyway) and reads them (see MixAnalysis): where
 * the sound really stops and starts, fades, the beat and its bars, where the phrases change, how loud the bass, the
 * voice and the highs are in each bar, and the key. [MixPlanner] then scores every way in and keeps the best:
 * - BEATMATCH: the next song is nudged to the old one's tempo (pitch kept) and dropped in on a bar line, kick on kick,
 *   at a phrase where the old one winds down, for as long as the new one's intro lasts. It stays locked to the beat
 *   while both play; the bass changes hands on the middle bar line; clashing keys keep their mids apart; the old song
 *   leaves through a rising high-pass filter. Afterwards the new song eases back to its own tempo, too slowly to hear.
 * - BLEND: across a fade-out, under a quiet intro, or between two songs with no beat to clash, a long equal-power
 *   blend with the bass swapped in the middle.
 * - ECHO: two full-on songs whose beats don't fit: on the old one's last downbeat it hits an echo and drops out, the
 *   echoes climb away through the filter, and the new song lands on that downbeat, so two rhythms never fight.
 * Silence at the end of the old song and the start of the new one is skipped, and the two are levelled in loudness.
 *
 * The next song plays on a second deck (same audio session, so your EQ and effects sound the same). When the mix is
 * over, the main player takes the new song back: it starts silently at the deck's spot, locks to it sample-close, and
 * a 250 ms equal-power swap hands it over with no seam. If the songs can't be read in time, a plain crossfade is used.
 */
@OptIn(UnstableApi::class)
class SmartMixer(
    private val main: ExoPlayer,
    private val mainEq: MixParams,
    private val tap: AudioTap,
    private val library: LibraryRepository,
    private val settings: () -> AppSettings,
    private val blocked: () -> Boolean,
    private val makeDeck: () -> Pair<ExoPlayer, MixParams>,
    private val decoder: MixDecoder,
) {
    private enum class Phase { IDLE, CUED, MIXING, HANDBACK, SWAP, SETTLE }

    private var scope: CoroutineScope? = null
    private var deck: ExoPlayer? = null
    private var deckEq: MixParams? = null
    private var phase = Phase.IDLE
    private var job: Job? = null

    // The transition being run.
    private var plan: MixPlan? = null
    private var planKey = ""
    private var mixIndex = C.INDEX_UNSET
    private var stageStarted = 0L
    private var deckStarted = false
    private var deckStartedAt = 0L
    private var cueMs = 0L
    /** How long a deck takes from play() to sound, ms (learned at each beat-matched mix). */
    private var startLatency = 150L
    private var latencyLearned = false
    private var lastLog = 0L
    /** Corrective seeks of the main player during the handback, and when the last one was. */
    private var fixes = 0
    private var lastFix = 0L
    private var lockErr = Float.NaN
    private var deckRate = 1f
    private var mainRate = 1f
    private var skipThisTrack = false
    private var selfSeek = false

    // What was heard ahead of time, by song (a failed read is remembered too, as null).
    private class Heard<T>(val v: T?)
    private val tails = ConcurrentHashMap<String, Heard<TailShape>>()
    private val heads = ConcurrentHashMap<String, Heard<HeadShape>>()
    private var listening: Job? = null
    private var listeningKey = ""

    // Live loudness from the visualizer tap, for dead air at the end when the song couldn't be read ahead.
    private var bodyDb = Float.NaN
    private var nowDb = Float.NaN
    private val snap = FloatArray(2048)

    fun start(scope: CoroutineScope) {
        this.scope = scope
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                runCatching { tick() }.onFailure { android.util.Log.w(TAG, "mixer tick failed", it) }
                // Tight timing around the start of a mix and the handback, relaxed otherwise, and slow while nothing
                // plays (the service can sit paused for hours: no need to wake the main thread for that).
                delay(
                    when {
                        phase == Phase.HANDBACK || phase == Phase.SWAP -> 15
                        phase == Phase.CUED && plan?.let { main.currentPosition > it.outStartMs - PREROLL_MS - 1_500 } == true -> 10
                        phase == Phase.MIXING -> if (deckStarted) 25 else 10
                        phase == Phase.IDLE && !main.isPlaying -> 500
                        else -> 40
                    },
                )
            }
        }
    }

    /** The second deck is sounding (two songs overlap right now). */
    val deckPlaying: Boolean get() = deck?.isPlaying == true

    fun release() {
        MixState.now.value = null
        job?.cancel()
        listening?.cancel()
        deck?.release(); deck = null
    }

    /** You dragged the seek bar or skipped: a mix in progress ends cleanly, and the mixer re-reads the song. */
    fun onUserSeek() {
        if (selfSeek) { selfSeek = false; return }
        when (phase) {
            Phase.CUED -> disarm()
            Phase.MIXING, Phase.HANDBACK, Phase.SWAP, Phase.SETTLE -> {
                android.util.Log.w(TAG, "seek during the mix: ending it"); finish()
            }
            Phase.IDLE -> Unit
        }
        plan = null; planKey = ""
        skipThisTrack = false
    }

    /** The main player moved to another song (on its own, by a skip, or because the mixer handed a song back). */
    fun onTrackChanged() {
        bodyDb = Float.NaN; nowDb = Float.NaN
        skipThisTrack = false
        when (phase) {
            Phase.CUED -> disarm()
            // The old song ran out a hair before the mix did: take the new one back now.
            Phase.MIXING -> if (main.currentMediaItemIndex == mixIndex && deckStarted) handBack() else finish()
            Phase.HANDBACK, Phase.SWAP -> if (main.currentMediaItemIndex != mixIndex) finish()
            Phase.SETTLE -> finish()
            Phase.IDLE -> Unit
        }
        if (phase == Phase.IDLE) { plan = null; planKey = "" }
    }

    private fun base() = settings().let { PlaybackParameters(it.playbackSpeed, it.playbackPitch) }

    private fun tick() {
        val now = System.currentTimeMillis()
        when (phase) {
            Phase.MIXING -> return mixTick()
            Phase.HANDBACK -> return handbackTick(now)
            Phase.SWAP -> return swapTick(now)
            Phase.SETTLE -> return settleTick(now)
            else -> Unit
        }
        val s = settings()
        val maxMix = s.crossfadeSec * 1000L
        val smart = s.smartMix
        if (maxMix <= 0 || blocked()) { note("off: mix ${s.crossfadeSec} s, blocked ${blocked()}"); if (phase != Phase.IDLE) disarm(); return }
        if (!main.isPlaying) {
            // Paused while the next song was already rolling silently: start over when you play again.
            if (phase == Phase.CUED && deckStarted) disarm()
            note("not playing"); return
        }

        val dur = main.duration
        val pos = main.currentPosition
        if (dur == C.TIME_UNSET || dur < 45_000 || dur < maxMix * 3) { note("duration $dur"); return }
        if (!main.hasNextMediaItem() || main.repeatMode == Player.REPEAT_MODE_ONE) { note("no next song"); if (phase != Phase.IDLE) disarm(); return }
        val remaining = dur - pos
        val cur = main.currentMediaItem ?: return
        val nextIdx = main.nextMediaItemIndex
        val next = main.getMediaItemAt(nextIdx)
        val key = "${cur.mediaId}@$dur>${next.mediaId}"
        if (phase == Phase.CUED && key != planKey) { android.util.Log.i(TAG, "the queue changed: re-planning"); disarm() }

        measure(pos, remaining)
        if (skipThisTrack) { note("skipping this song"); return }
        if (smart && phase == Phase.IDLE && remaining < LISTEN_MS && gaplessAlbum()) { skipThisTrack = true; android.util.Log.i(TAG, "same album: gapless"); return }

        // Listen ahead, then plan.
        if (smart && remaining < LISTEN_MS) listenAhead(cur, dur, next)
        if (plan == null || planKey != key) {
            plan = null
            val tail = tails["${cur.mediaId}@$dur"]
            val head = heads[next.mediaId]
            val heard = tail != null && head != null
            if (smart && heard && tail!!.v != null && head!!.v != null) {
                // A blend can start a few seconds from now; a beat-matched mix adds its own pre-roll (in the planner).
                val p = MixPlanner.plan(tail.v!!, head.v!!, maxMix, pos + 3_500)
                if (p.outStartMs > pos + 3_000 && p.lengthMs >= 1_000) {
                    plan = p; planKey = key
                    android.util.Log.w(TAG, "plan: ${p.note}; old ${p.outStartMs}→${p.outEndMs} ms, new from ${p.inStartMs} ms")
                }
            }
            // Nothing heard in time (or Smart mix off): a plain equal-power blend over the end.
            val late = remaining < maxMix + 15_000
            if (plan == null && (late && (!smart || heard || remaining < maxMix + 9_000))) {
                val end = dur - 400
                plan = MixPlan(
                    if (smart) MixStyle.BLEND else MixStyle.PLAIN, max(pos + 3_000, end - maxMix), end, 0,
                    analysed = false, note = "plain blend",
                )
                planKey = key
                android.util.Log.w(TAG, "plan: plain blend over the last ${end - plan!!.outStartMs} ms")
            }
        }
        val p = plan ?: return note("listening ahead")

        when (phase) {
            Phase.IDLE -> if (pos >= p.outStartMs - 12_000) cue(next, nextIdx, p)
            Phase.CUED -> {
                val d = deck ?: return disarm()
                if (smart && !p.analysed && !nowDb.isNaN() && nowDb < -50f && remaining < 15_000 && pos > dur / 2) {
                    android.util.Log.i(TAG, "dead air at the end, skipping to the next song")
                    disarm()
                    selfSeek = true
                    main.seekToNextMediaItem()
                    return
                }
                // A beat-matched song starts early and silent, so it's locked to the beat before you hear it.
                if (!deckTick(d, p, pos)) return
                if (pos < p.outStartMs - 12) return
                if (d.playbackState != Player.STATE_READY && !deckStarted) {
                    if (pos > p.outStartMs + 1_000) {
                        android.util.Log.w(TAG, "next song not ready (state ${d.playbackState}, ${d.playerError?.message})")
                        disarm(); skipThisTrack = true
                    }
                    return
                }
                stageStarted = now
                phase = Phase.MIXING
                android.util.Log.w(TAG, "mixing: ${p.note}")
                mixTick()
            }
            else -> Unit
        }
    }

    /** Reads the end of this song and the start of the next one in the background. */
    private fun listenAhead(cur: MediaItem, dur: Long, next: MediaItem) {
        val key = "${cur.mediaId}@$dur>${next.mediaId}"
        if (listeningKey == key) return
        val curUri = cur.localConfiguration?.uri ?: return
        val nextUri = next.localConfiguration?.uri ?: return
        if (cur.mediaId.startsWith("radio:") || next.mediaId.startsWith("radio:")) return
        listeningKey = key
        listening?.cancel()
        listening = scope?.launch(Dispatchers.IO) {
            val tailKey = "${cur.mediaId}@$dur"
            if (tails.size > 24) tails.clear()
            if (heads.size > 24) heads.clear()
            if (!tails.containsKey(tailKey)) {
                val t0 = System.currentTimeMillis()
                val tail = decoder.decode(curUri, max(0, dur - 80_000), dur)?.let { MixAnalysis.analyzeTail(it, dur) }
                tails[tailKey] = Heard(tail)
                android.util.Log.w(TAG, "heard the end of this song in ${System.currentTimeMillis() - t0} ms: " +
                    if (tail == null) "unreadable" else "ends ${tail.endMs} (useful to ${tail.usefulEndMs}, last beat ${tail.beatEndMs}), fade ${tail.outroStartMs}, " +
                        "${tail.grid?.let { "%.1f BPM (%.2f)".format(it.bpm, it.confidence) } ?: "no steady beat"}, ${tail.bars.count { it.phrase }} phrases, key ${tail.key?.name}")
            }
            if (!heads.containsKey(next.mediaId)) {
                val t0 = System.currentTimeMillis()
                val head = decoder.decode(nextUri, 0, 60_000)?.let { MixAnalysis.analyzeHead(it) }
                heads[next.mediaId] = Heard(head)
                android.util.Log.w(TAG, "heard the start of the next song in ${System.currentTimeMillis() - t0} ms: " +
                    if (head == null) "unreadable" else "starts ${head.startMs}, intro to ${head.introEndMs}, lifts at ${head.riseMs}, " +
                        "${head.grid?.let { "%.1f BPM (%.2f)".format(it.bpm, it.confidence) } ?: "no steady beat"}, key ${head.key?.name}")
            }
        }
    }

    /** Loads the next song on the deck, paused at its first note (or bar), at the tempo it'll be mixed at. */
    private fun cue(next: MediaItem, nextIdx: Int, p: MixPlan) {
        val (d, eq) = deck?.let { it to deckEq!! } ?: makeDeck().also { deck = it.first; deckEq = it.second }
        eq.reset()
        mainEq.reset()
        mainEq.echoMs = if (p.echoMs > 0f) p.echoMs else 375f
        d.volume = 0f
        val b = base()
        deckRate = (b.speed * p.rate).toFloat()
        d.playbackParameters = PlaybackParameters(deckRate, b.pitch)
        // Cue a little before the first beat (up to 2.5 s of it) to lock in silence; a blend or cut starts on it.
        cueMs = if (p.style == MixStyle.BEATMATCH) max(0L, p.inStartMs - (PREROLL_MS * p.rate).toLong()) else p.inStartMs
        d.setMediaItem(next, cueMs)
        d.prepare()
        d.playWhenReady = false
        deckStarted = false
        lockErr = Float.NaN
        mixIndex = nextIdx
        phase = Phase.CUED
        android.util.Log.i(TAG, "cued the next song at $cueMs ms")
    }

    /**
     * Starts the deck when its moment comes (early by how long a deck takes to start sounding, learned as it goes) and
     * keeps a beat-matched song on the beat by nudging its tempo: firmly while it's still silent, gently once it's
     * heard. False: the deck failed to start, and the mix is off.
     */
    private fun deckTick(d: ExoPlayer, p: MixPlan, mp: Long): Boolean {
        val due = p.outStartMs + p.inDelayMs - ((p.inStartMs - cueMs) / p.rate).toLong()
        if (!deckStarted) {
            if (mp < due - startLatency) return true
            if (d.playbackState == Player.STATE_READY) {
                d.play(); deckStarted = true; deckStartedAt = System.currentTimeMillis(); latencyLearned = false
            } else if (mp > p.outStartMs + p.inDelayMs + 1_000) {
                android.util.Log.w(TAG, "next song stalled before it came in: letting this one end normally")
                skipThisTrack = true
                if (phase == Phase.CUED) disarm() else finish()
                return false
            }
            return true
        }
        if (p.style != MixStyle.BEATMATCH || !main.isPlaying || !d.isPlaying) return true
        val expected = p.inStartMs + (mp - p.outStartMs - p.inDelayMs) * p.rate
        val err = (d.currentPosition - expected).toFloat()
        val now = System.currentTimeMillis()
        // How late the deck really started sounding: start that much earlier next time.
        if (!latencyLearned && now - deckStartedAt > 400) {
            latencyLearned = true
            startLatency = (startLatency - err * 0.6f / p.rate.toFloat()).coerceIn(0f, 700f).toLong()
        }
        lockErr = if (lockErr.isNaN()) err else lockErr + (err - lockErr) * 0.35f
        if (now - lastLog > 500) { lastLog = now; android.util.Log.d(TAG, "beat lock: off by ${err.toInt()} ms at ${mp - p.outStartMs} ms") }
        val b = base()
        val target = (b.speed * p.rate).toFloat()
        val e = lockErr
        val silent = mp < p.outStartMs + 300
        val speed = when {
            abs(e) <= 5f -> target
            silent -> target * (1f - (e / 500f).coerceIn(-0.2f, 0.2f))
            abs(e) > 60f -> target * (1f - (e / 600f).coerceIn(-0.08f, 0.08f))
            else -> target * (1f - (e / 1_000f).coerceIn(-0.03f, 0.03f))
        }
        if (abs(speed - deckRate) > 0.0015f) {
            deckRate = speed
            d.playbackParameters = PlaybackParameters(speed, b.pitch)
        }
        return true
    }

    private fun db(x: Float) = 10f.pow(x / 20f)
    private fun smooth(x: Float): Float { val c = x.coerceIn(0f, 1f); return c * c * (3 - 2 * c) }

    private fun mixTick() {
        val d = deck ?: return finish()
        val p = plan ?: return finish()
        if (blocked()) return finish()
        // Pausing pauses both decks; the mix carries on where it was when you play again. That includes a call or
        // another app taking audio focus for a moment: the main player is only suppressed then, not paused, and the
        // deck (which doesn't handle focus itself) must not keep playing over it.
        if (!main.playWhenReady || main.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
            if (d.isPlaying) d.pause()
            return
        }
        val mp = main.currentPosition
        // The new song starts on its beat: right away for a blend, as the old one leaves for a cut.
        if (!deckTick(d, p, mp)) return
        if (deckStarted && main.isPlaying && !d.isPlaying && d.playbackState == Player.STATE_READY) d.play()
        if (d.playbackState == Player.STATE_ENDED) return finish()

        val t = ((mp - p.outStartMs).toFloat() / p.lengthMs).coerceIn(0f, 1f)
        if (deckStarted) show(t, if (main.isPlaying) main.playbackParameters.speed / p.lengthMs else 0f)
        val f = MixPlanner.frame(p, t)
        // Loudness: the old song eases down to meet the new one at the start, the new one eases back up to its own
        // level over the second half (so the main player takes it over at full volume).
        val inDb = p.inGainDb * (1f - smooth((t - 0.5f) / 0.45f))
        val outDb = p.outGainDb * smooth(t / 0.3f)
        main.volume = (f.outGain * db(outDb)).coerceIn(0f, 1f)
        d.volume = (f.inGain * db(inDb)).coerceIn(0f, 1f)
        if (p.style != MixStyle.PLAIN) {
            mainEq.lowShelfDb = f.outBassDb
            mainEq.midDb = f.outMidDb
            mainEq.highPassHz = f.outHighPassHz
            mainEq.dry = f.outDry
            mainEq.echoSend = f.outEcho
            deckEq?.lowShelfDb = f.inBassDb
            deckEq?.midDb = f.inMidDb
        }

        if (t >= 1f || main.playbackState == Player.STATE_ENDED) { if (deckStarted) handBack() else finish() }
    }

    /** The mix is over: the main player takes the new song from the deck (silently, then locks, then swaps). */
    private fun handBack() {
        val d = deck ?: return finish()
        val p = plan ?: return finish()
        main.volume = 0f
        d.volume = 1f
        mainEq.reset()
        deckEq?.reset()
        val b = base()
        deckRate = (b.speed * p.rate).toFloat()
        d.playbackParameters = PlaybackParameters(deckRate, b.pitch)
        mainRate = deckRate
        main.playbackParameters = PlaybackParameters(mainRate, b.pitch)
        val at = d.currentPosition + 350
        // The phase first: the seek below reports the track change straight away, and that must not hand back again.
        stageStarted = System.currentTimeMillis()
        fixes = 0; lastFix = stageStarted
        phase = Phase.HANDBACK
        android.util.Log.w(TAG, "mix done: handing the new song back to the main player")
        // The old song can end before the mix had planned to: the cover's opening finishes from wherever it is, over
        // a moment, rather than jumping.
        MixState.now.value?.let { m ->
            val now = android.os.SystemClock.elapsedRealtime()
            val at = m.progressAt(now)
            MixState.now.value = m.copy(progress = at, at = now, perMs = (1f - at) / 900f)
        }
        selfSeek = true
        if (main.currentMediaItemIndex != mixIndex) main.seekTo(mixIndex, at) else main.seekTo(at)
    }

    /** Tells the player how far the mix has got, and how fast it's moving. */
    private fun show(t: Float, perMs: Float) {
        val cur = MixState.now.value
        // The player's position moves in steps: only a new step (or a pause) is news.
        if (cur != null && cur.progress == t && (cur.perMs == 0f) == (perMs == 0f)) return
        val next = runCatching { main.getMediaItemAt(mixIndex) }.getOrNull() ?: return
        val from = cur?.fromId ?: main.currentMediaItem?.mediaId ?: return
        val fromArt = if (cur != null) cur.fromArt else main.currentMediaItem?.mediaMetadata?.artworkUri
        MixState.now.value = MixMoment(from, next.mediaId, next.mediaMetadata.artworkUri, t, android.os.SystemClock.elapsedRealtime(), perMs, fromArt)
    }

    /**
     * The main player plays the new song, muted, and nudges its tempo until it sits within a few milliseconds of the
     * deck (nobody hears that: it's silent). Then it's safe to swap.
     */
    private fun handbackTick(now: Long) {
        val d = deck ?: return finish()
        if (!main.playWhenReady || main.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
            if (d.isPlaying) d.pause()
            return
        }
        if (!d.isPlaying && d.playbackState == Player.STATE_READY) d.play()
        if (d.playbackState == Player.STATE_ENDED) return finish()
        if (!main.isPlaying) {
            // Still loading: wait (the deck keeps playing), but not forever.
            if (now - stageStarted > 8_000) { android.util.Log.w(TAG, "main player didn't start: swapping anyway"); startSwap(now) }
            return
        }
        val drift = d.currentPosition - main.currentPosition // > 0: the main player is behind
        val target = deckRate
        // Far off (a stream that started late or early): jump the silent main player to the deck, then fine-tune.
        if (abs(drift) > 120 && now - lastFix > 1_200 && fixes < 4) {
            fixes++; lastFix = now
            selfSeek = true
            main.seekTo(d.currentPosition + (drift.coerceIn(-400L, 400L) / 4) + 80)
            android.util.Log.w(TAG, "handback: drift $drift ms, re-seeking the main player")
            return
        }
        if (now - lastLog > 400) { lastLog = now; android.util.Log.d(TAG, "handback: drift $drift ms, main ${main.playbackParameters.speed}, deck ${d.playbackParameters.speed}") }
        if (abs(drift) <= 6 || (now - stageStarted > 5_000 && abs(drift) <= 30)) {
            mainRate = target
            main.playbackParameters = PlaybackParameters(target, base().pitch)
            android.util.Log.w(TAG, "locked after ${now - stageStarted} ms (drift $drift ms)")
            return startSwap(now)
        }
        if (now - stageStarted > 8_000) {
            android.util.Log.w(TAG, "couldn't lock (drift $drift ms): swapping anyway")
            return startSwap(now)
        }
        // Close the gap in about half a second, never faster than ±20 %.
        val speed = target * (1f + (drift / 500f).coerceIn(-0.2f, 0.2f))
        if (abs(speed - mainRate) > 0.005f) {
            mainRate = speed
            main.playbackParameters = PlaybackParameters(speed, base().pitch)
        }
    }

    private fun startSwap(now: Long) {
        stageStarted = now
        phase = Phase.SWAP
    }

    /** 250 ms equal-power handover of the new song from the deck to the main player. */
    private fun swapTick(now: Long) {
        val d = deck ?: return finish()
        val t = ((now - stageStarted) / 250f).coerceIn(0f, 1f)
        d.volume = cos(t * PI.toFloat() / 2)
        main.volume = sin(t * PI.toFloat() / 2)
        if (t < 1f) return
        main.volume = 1f
        d.stop(); d.clearMediaItems()
        val b = base()
        if (abs(mainRate - b.speed) > 0.002f) {
            stageStarted = now
            phase = Phase.SETTLE
        } else {
            finish()
        }
    }

    /** After a beat-matched mix the new song eases back to its own tempo over a few seconds, too slowly to hear. */
    private fun settleTick(now: Long) {
        val b = base()
        val from = (b.speed * (plan?.rate ?: 1.0)).toFloat()
        // You changed the speed meanwhile: yours wins.
        if (abs(main.playbackParameters.speed - mainRate) > 0.01f) return finish(restoreSpeed = false)
        // Longer the further it has to go: about 3 % of tempo every 8 seconds.
        val settleMs = (8_000f * abs(from - b.speed) / b.speed / 0.03f).coerceIn(8_000f, 24_000f)
        val u = ((now - stageStarted) / settleMs).coerceIn(0f, 1f)
        val speed = from + (b.speed - from) * smooth(u)
        if (abs(speed - mainRate) > 0.001f || u >= 1f) {
            mainRate = if (u >= 1f) b.speed else speed
            main.playbackParameters = PlaybackParameters(mainRate, b.pitch)
        }
        if (u >= 1f) finish()
    }

    private fun disarm() {
        MixState.now.value = null
        deck?.let { it.stop(); it.clearMediaItems() }
        deckEq?.reset()
        mainEq.reset()
        main.volume = 1f
        phase = Phase.IDLE
        plan = null; planKey = ""
    }

    private fun finish(restoreSpeed: Boolean = true) {
        MixState.now.value = null
        deck?.let { it.stop(); it.clearMediaItems() }
        deckEq?.reset()
        mainEq.reset()
        main.volume = 1f
        if (restoreSpeed) {
            val b = base()
            if (main.playbackParameters != b) main.playbackParameters = b
        }
        phase = Phase.IDLE
        mixIndex = C.INDEX_UNSET
        plan = null; planKey = ""
    }

    private fun rmsDb(): Float {
        var sum = 0.0
        for (v in snap) sum += v * v
        return (20 * log10(sqrt(sum / snap.size) + 1e-9)).toFloat()
    }

    /** Running loudness: the body of the song (slow) and what's playing right now (fast). */
    private fun measure(pos: Long, remaining: Long) {
        if (!tap.snapshot(snap, pos)) return
        val db = rmsDb()
        nowDb = if (nowDb.isNaN()) db else nowDb + (db - nowDb) * 0.25f
        if (pos > 20_000 && remaining > 40_000 && db > -45f) bodyDb = if (bodyDb.isNaN()) db else bodyDb + (db - bodyDb) * 0.01f
    }

    /** The next track is the next one on the same album (live albums, DJ mixes, concept albums play straight on). */
    private fun gaplessAlbum(): Boolean {
        val cur = main.currentMediaItem?.mediaId?.toLongOrNull()?.let { library.song(it) } ?: return false
        val nextIdx = main.nextMediaItemIndex
        if (nextIdx == C.INDEX_UNSET) return false
        val next = main.getMediaItemAt(nextIdx).mediaId.toLongOrNull()?.let { library.song(it) } ?: return false
        return next.albumId == cur.albumId && next.trackNumber % 1000 == cur.trackNumber % 1000 + 1
    }

    private var why = ""
    private var whyAt = 0L

    /** Logs why the mixer is waiting, when that changes (and at most every 5 s while counting down). */
    private fun note(reason: String) {
        val now = System.currentTimeMillis()
        if (reason.substringBefore(':') != why.substringBefore(':') || now - whyAt > 5_000) {
            why = reason; whyAt = now
            android.util.Log.i(TAG, reason)
        }
    }

    private companion object {
        const val TAG = "SonoraMix"
        const val PREROLL_MS = 2_500L
        /** How long before a song ends the mixer starts listening ahead. */
        const val LISTEN_MS = 150_000L
    }
}
