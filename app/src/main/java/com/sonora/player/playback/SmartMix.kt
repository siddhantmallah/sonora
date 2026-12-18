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
    /** A shelf on the highs (hi-hats, air) at 3.5 kHz; 0 is off. The DJ deck's HI knob. */
    @Volatile var highShelfDb = 0f
    /** A low-pass filter's cutoff, Hz; 0 is off. The DJ filter knob turned left. */
    @Volatile var lowPassHz = 0f

    fun reset() { lowShelfDb = 0f; midDb = 0f; highPassHz = 0f; dry = 1f; echoSend = 0f; highShelfDb = 0f; lowPassHz = 0f }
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
    private val hs = Biquad()
    private val lp = Biquad()
    private var curHs = 0f
    private var curLp = 0f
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

    private fun designHighShelf(db: Float) {
        // RBJ cookbook high shelf at 3.5 kHz, S = 1.
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * 3_500.0 / fs
        val cw = cos(w); val sw = sin(w)
        val sa = 2 * sqrt(a) * (sw / 2 * sqrt(2.0))
        val a0 = (a + 1) - (a - 1) * cw + sa
        hs.b0 = a * ((a + 1) + (a - 1) * cw + sa) / a0
        hs.b1 = -2 * a * ((a - 1) + (a + 1) * cw) / a0
        hs.b2 = a * ((a + 1) + (a - 1) * cw - sa) / a0
        hs.a1 = 2 * ((a - 1) - (a + 1) * cw) / a0
        hs.a2 = ((a + 1) - (a - 1) * cw - sa) / a0
    }

    private fun designLowPass(hz: Float) {
        // RBJ cookbook low-pass, Q = 0.707.
        val w = 2 * PI * hz.coerceIn(40f, fs * 0.45f) / fs
        val cw = cos(w); val alpha = sin(w) / (2 * 0.7071)
        val a0 = 1 + alpha
        lp.b0 = (1 - cw) / 2 / a0
        lp.b1 = (1 - cw) / a0
        lp.b2 = (1 - cw) / 2 / a0
        lp.a1 = -2 * cw / a0
        lp.a2 = (1 - alpha) / a0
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
        val targetHs = p.highShelfDb
        val targetLp = p.lowPassHz
        val hsOn = !(targetHs == 0f && abs(curHs) < 0.05f)
        // Off means wide open (20 kHz); the cutoff glides there before the filter drops out.
        val lpOn = !(targetLp <= 0f && (curLp == 0f || curLp >= 18_000f))
        if (!hsOn && curHs != 0f) { curHs = 0f; hs.reset() }
        if (!lpOn && curLp != 0f) { curLp = 0f; lp.reset() }
        if (targetSend > 0f) echoActive = true
        val dryOn = !(targetDry >= 1f && curDry >= 0.999f)
        if (!shelfOn && curDb != 0f) { curDb = 0f; shelf.reset() }
        if (!midOn && curMid != 0f) { curMid = 0f; mid.reset() }
        if (!hpOn && curHz != 0f) { curHz = 0f; hp.reset() }
        if (!dryOn) curDry = 1f
        if (!shelfOn && !midOn && !hpOn && !hsOn && !lpOn && !dryOn && !echoActive) {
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
        if (hsOn) {
            curHs += (targetHs - curHs).coerceIn(-0.8f, 0.8f)
            designHighShelf(curHs)
        }
        if (lpOn) {
            val from = if (curLp <= 0f) 20_000f else curLp
            val to = if (targetLp <= 0f) 20_000f else targetLp
            curLp = from * (to / from).coerceIn(1 / 1.08f, 1.08f)
            designLowPass(curLp)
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
                if (hsOn) v = hs.run(c, v)
                if (lpOn) v = lp.run(c, v)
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
        shelf.reset(); mid.reset(); hp.reset(); hs.reset(); lp.reset()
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
    /** A phone or video call is ringing or on: the deck (which doesn't handle audio focus itself) stays quiet. */
    private val inCall: () -> Boolean = { false },
) {
    private enum class Phase { IDLE, CUED, MIXING, HANDBACK, SWAP, SETTLE, MANUAL }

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
    /** On the DJ decks: when the lock last nudged deck B, and last jumped it into place. */
    private var lastNudge = 0L
    private val clockA = PosClock()
    private val clockB = PosClock()
    private var lastDeckLog = 0L
    private var lastLockSeek = 0L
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
                        phase == Phase.MANUAL -> 15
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
        // Scrubbing deck A on the DJ decks: deck B stays, back in step if it was synced.
        if (phase == Phase.MANUAL) { if (synced && deckStarted) syncNow(); publish(); return }
        when (phase) {
            Phase.CUED -> disarm()
            Phase.MIXING, Phase.HANDBACK, Phase.SWAP, Phase.SETTLE -> {
                android.util.Log.w(TAG, "seek during the mix: ending it"); finish()
            }
            Phase.IDLE, Phase.MANUAL -> Unit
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
            // Deck A ran out while deck B was playing: B takes over; otherwise B gets the new next song.
            Phase.MANUAL -> if (main.currentMediaItemIndex == mixIndex && deckStarted) { saveMix(); handBack() } else disarm()
            Phase.IDLE -> Unit
        }
        gridA = null; waveA = null; waveAKey = ""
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
            Phase.MANUAL -> return manualTick(now)
            else -> Unit
        }
        // The DJ decks are open: nothing automatic, the next song waits on deck B.
        if (manualOn) return manualIdle()
        val s = settings()
        val maxMix = s.crossfadeSec * 1000L
        val smart = s.smartMix
        // Mixes you've done by hand on the DJ decks set how long, and how, the automatic ones go.
        val learned = if (s.djLearn) DjMemory.learned else null
        val mixMs = learned?.lengthMs?.coerceIn(4_000L, 32_000L) ?: maxMix
        if (maxMix <= 0 || blocked()) { note("off: mix ${s.crossfadeSec} s, blocked ${blocked()}"); if (phase != Phase.IDLE) disarm(); return }
        if (!main.isPlaying) {
            // Paused while the next song was already rolling silently: start over when you play again.
            if (phase == Phase.CUED && deckStarted) disarm()
            note("not playing"); return
        }

        val dur = main.duration
        val pos = main.currentPosition
        if (dur == C.TIME_UNSET || dur < 45_000 || dur < mixMs * 3) { note("duration $dur"); return }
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
                val p = MixPlanner.plan(tail.v!!, head.v!!, mixMs, pos + 3_500).copy(learned = learned)
                if (p.outStartMs > pos + 3_000 && p.lengthMs >= 1_000) {
                    plan = p; planKey = key
                    android.util.Log.w(TAG, "plan: ${p.note}; old ${p.outStartMs}→${p.outEndMs} ms, new from ${p.inStartMs} ms")
                }
            }
            // Nothing heard in time (or Smart mix off): a plain equal-power blend over the end.
            val late = remaining < mixMs + 15_000
            if (plan == null && (late && (!smart || heard || remaining < mixMs + 9_000))) {
                val end = dur - 400
                plan = MixPlan(
                    if (smart) MixStyle.BLEND else MixStyle.PLAIN, max(pos + 3_000, end - mixMs), end, 0,
                    analysed = false, note = "plain blend", learned = if (smart) learned else null,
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
        if (cur.mediaId.startsWith("pod:") || next.mediaId.startsWith("pod:")) return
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
    private fun deckTick(d: ExoPlayer, p: MixPlan, reported: Long): Boolean {
        // The player's own position only moves about once a second: read both between its updates.
        val mp = if (reported == main.currentPosition) clockA.read(main) else reported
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
        val bPos = clockB.read(d)
        val err = (bPos - expected).toFloat()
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
        if (phase == Phase.MANUAL) {
            // By hand B can run a whole song under A, and a nudge takes a moment to be heard: correct gently and not
            // too often, or it swings back and forth. Well off while it's still faded out: one jump into place.
            if (now - lastNudge < 150) return true
            lastNudge = now
            if (now - lastDeckLog > 400) {
                lastDeckLog = now
                android.util.Log.w(TAG, "deck lock: off by ${e.toInt()} ms (B $bPos, want ${expected.toLong()}), B at ${"%.3f".format(d.playbackParameters.speed / b.speed)} for ${"%.3f".format(p.rate)}, A at ${mp}, state ${d.playbackState}, loaded ${d.bufferedPosition - d.currentPosition} ms ahead")
            }
            // A seek stalls a streamed song for a moment, so it lands late again: only for a gross miss.
            if (abs(e) > 300f && now - lastLockSeek > 4_000) {
                lastLockSeek = now
                d.seekTo((d.currentPosition - e).toLong().coerceAtLeast(0)); lockErr = Float.NaN
                return true
            }
            // Faded out, it can catch up quickly; once you can hear it, only a shade, so it never warbles.
            val quiet = fader < 0.15f
            val sp = if (abs(e) <= 8f) target
            else if (quiet) target * (1f - (e / 900f).coerceIn(-0.06f, 0.06f))
            else if (abs(e) <= 12f) target
            else target * (1f - (e / 2_500f).coerceIn(-0.01f, 0.01f))
            if (abs(sp - deckRate) > 0.0015f) { deckRate = sp; d.playbackParameters = PlaybackParameters(sp, b.pitch) }
            return true
        }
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
        if (!main.playWhenReady || main.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE || inCall()) {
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
        if (phase == Phase.MANUAL) {
            if (plan == null) plan = MixPlan(MixStyle.PLAIN, main.currentPosition, main.currentPosition, cueMs, (deckRate / base().speed).toDouble(), note = "manual")
            // The new song starts flat on the decks, the fader back on A (which it now is).
            eqA = DeckEq(); eqB = DeckEq(); fader = 0f; chanA = 1f; chanB = 1f; echoAt = 0L; synced = false; armed = false
        }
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
        if (!main.playWhenReady || main.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE || inCall()) {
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
        armed = false; synced = false; recStart = 0L; echoAt = 0L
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

    // ---------------------------------------------------------------- Manual: the DJ decks

    private var manualOn = false
    private var fader = 0f
    private var chanA = 1f
    private var chanB = 1f
    private var eqA = DeckEq()
    private var eqB = DeckEq()
    private var synced = false
    /** Deck B starts on deck A's next downbeat. */
    private var armed = false
    private var gridA: BeatGrid? = null
    private var gridB: BeatGrid? = null
    private var waveA: Wave? = null
    private var waveB: Wave? = null
    private var waveAKey = ""
    private var analysingA: Job? = null
    private var analysingB: Job? = null
    private var fullSince = 0L
    private var echoAt = 0L
    private var pausedWithMain = false
    private var lastPublish = 0L
    // The mix being recorded, to learn from.
    private var recStart = 0L
    private var recARemain = 0L
    private var recBEntry = 0L
    private var recSynced = false
    private var recLastSample = 0L
    private var recBackSince = 0L
    private val recSamples = ArrayList<FloatArray>()

    /** The DJ screen opened (true) or closed. While it's open the decks are yours and nothing mixes on its own. */
    fun setManual(on: Boolean) {
        if (manualOn == on) return
        manualOn = on
        if (on) {
            if (phase == Phase.CUED) disarm()
            fader = 0f; chanA = 1f; chanB = 1f; eqA = DeckEq(); eqB = DeckEq()
        } else if (phase == Phase.MANUAL) {
            // Closing mid-mix: whichever side the fader is on wins.
            if (deckStarted && fader >= 0.5f) { saveMix(); handBack() } else { mainEq.reset(); disarm() }
        }
        publish(force = true)
    }

    /** Puts queue song [index] on deck B, paused on its first beat. */
    fun djLoad(index: Int) {
        if (index !in 0 until main.mediaItemCount || index == main.currentMediaItemIndex) return
        if (phase != Phase.IDLE && phase != Phase.MANUAL) return
        if (phase == Phase.MANUAL && deckStarted && fader > 0.05f) return
        val item = main.getMediaItemAt(index)
        if (item.mediaId.startsWith("radio:") || item.mediaId.startsWith("pod:")) return
        val (d, eq) = deck?.let { it to deckEq!! } ?: makeDeck().also { deck = it.first; deckEq = it.second }
        eq.reset()
        d.volume = 0f
        val b = base()
        deckRate = b.speed
        d.playbackParameters = PlaybackParameters(deckRate, b.pitch)
        val head = heads[item.mediaId]?.v
        cueMs = head?.let { h -> h.grid?.downbeatAtOrAfter(h.startMs - 20.0)?.toLong()?.coerceAtLeast(0) ?: h.startMs } ?: 0L
        d.setMediaItem(item, cueMs)
        d.prepare()
        d.playWhenReady = false
        deckStarted = false; armed = false; synced = false; plan = null; recStart = 0L
        eqB = DeckEq(); applyKnobs()
        mixIndex = index
        phase = Phase.MANUAL
        gridB = head?.grid; waveB = null
        analyseB(item)
        publish(force = true)
    }

    /** Deck B's play button: starts it (on A's next downbeat when synced), or pauses and resumes it. */
    fun djPlayB() {
        val d = deck ?: return
        if (phase != Phase.MANUAL) return
        if (deckStarted) {
            if (d.isPlaying) { d.pause(); synced = false; plan = null } else d.play()
        } else if (synced && plan != null) {
            if (!armed) syncNow()
            armed = !armed
        } else {
            d.play(); deckStarted = true; deckStartedAt = System.currentTimeMillis()
        }
        publish(force = true)
    }

    /** Deck B back to its cue point (its first beat), stopped. */
    fun djCueB() {
        val d = deck ?: return
        if (phase != Phase.MANUAL || fader > 0.05f) return
        d.pause(); d.seekTo(cueMs)
        deckStarted = false; armed = false
        if (synced) syncNow()
        publish(force = true)
    }

    /** Sync: deck B to deck A's tempo, its beats on A's beats (its bars on A's bars). Again: off. */
    fun djSync() {
        if (phase != Phase.MANUAL) return
        if (synced) { synced = false; armed = false; plan = null; publish(force = true); return }
        if (gridA == null || gridB == null) return
        synced = true
        syncNow()
        publish(force = true)
    }

    private fun syncNow() {
        val ga = gridA ?: return
        val gb = gridB ?: return
        val d = deck ?: return
        val (_, rate) = listOf(1.0, 0.5, 2.0).map { m -> m to gb.periodMs * m / ga.periodMs }.minByOrNull { abs(kotlin.math.ln(it.second)) }!!
        if (abs(rate - 1) > MixAnalysis.MAX_SHORT_STRETCH * 1.5) { synced = false; return }
        val b = base()
        deckRate = (b.speed * rate).toFloat()
        d.playbackParameters = PlaybackParameters(deckRate, b.pitch)
        val mp = main.currentPosition.toDouble()
        if (!deckStarted) {
            // B waits on its cue (a downbeat) and drops in on A's next downbeat.
            val at = ga.downbeatAtOrAfter(mp + 400)
            plan = MixPlan(MixStyle.BEATMATCH, at.toLong(), at.toLong() + 3_600_000, cueMs, rate, note = "manual")
        } else {
            // B is playing: line its nearest bar up with A's, seeking if it's well off.
            val a0 = ga.downbeatAtOrBefore(mp)
            val elapsed = (mp - a0) * rate
            val bNow = d.currentPosition.toDouble()
            val bBar = gb.downbeatAtOrBefore(bNow - elapsed + 2 * gb.periodMs)
            val cand = listOf(bBar, bBar - 4 * gb.periodMs, bBar + 4 * gb.periodMs).minBy { abs(it + elapsed - bNow) }
            plan = MixPlan(MixStyle.BEATMATCH, a0.toLong(), a0.toLong() + 3_600_000, cand.toLong(), rate, note = "manual")
            val expected = cand + elapsed
            if (abs(expected - bNow) > 120) { d.seekTo((expected + startLatency * rate).toLong()) }
            lockErr = Float.NaN
        }
    }

    /** B's tempo, as a change from its own (-0.08..0.08). Moving it lets go of sync. */
    fun djTempoB(change: Float) {
        val d = deck ?: return
        synced = false; armed = false; plan = null
        val b = base()
        deckRate = b.speed * (1f + change.coerceIn(-0.08f, 0.08f))
        d.playbackParameters = PlaybackParameters(deckRate, b.pitch)
        publish(force = true)
    }

    fun djFader(x: Float) { fader = x.coerceIn(0f, 1f); applyVolumes(); publish() }
    fun djChannel(deckB: Boolean, v: Float) { if (deckB) chanB = v.coerceIn(0f, 1f) else chanA = v.coerceIn(0f, 1f); applyVolumes(); publish() }
    fun djEq(deckB: Boolean, e: DeckEq) { if (deckB) eqB = e else eqA = e; applyKnobs(); publish() }

    /** Echo-out on deck A: one beat into the echo, then A's own sound drops and its echoes trail away while the fader slides to B. */
    fun djEchoOut() {
        if (phase != Phase.MANUAL || !deckStarted) return
        mainEq.echoMs = (gridA?.periodMs?.toFloat() ?: 500f).let { if (it < 400) it else it * 0.75f }.coerceIn(220f, 560f)
        mainEq.echoSend = 1f
        echoAt = System.currentTimeMillis()
        publish(force = true)
    }

    /** Hand over now: deck B becomes the song that's playing. */
    fun djHandOver() {
        if (phase != Phase.MANUAL || !deckStarted) return
        saveMix()
        handBack()
    }

    fun djPosition(deckB: Boolean): Long = if (deckB) deck?.let { clockB.read(it) } ?: 0L else clockA.read(main)
    fun djRate(deckB: Boolean): Float = if (deckB) (deck?.playbackParameters?.speed ?: 1f) else main.playbackParameters.speed

    private fun applyVolumes() {
        if (phase != Phase.MANUAL) return
        val x = fader
        main.volume = (cos(x * PI.toFloat() / 2) * chanA).coerceIn(0f, 1f)
        deck?.volume = (sin(x * PI.toFloat() / 2) * chanB).coerceIn(0f, 1f)
    }

    private fun knobs(p: MixParams, e: DeckEq) {
        p.lowShelfDb = if (e.low < 0) e.low * 26f else e.low * 6f
        p.midDb = if (e.mid < 0) e.mid * 20f else e.mid * 6f
        p.highShelfDb = if (e.high < 0) e.high * 24f else e.high * 6f
        p.highPassHz = if (e.filter > 0.02f) 20f * 100f.pow(e.filter) else 0f
        p.lowPassHz = if (e.filter < -0.02f) 20_000f * 0.012f.pow(-e.filter) else 0f
    }

    private fun applyKnobs() {
        if (!manualOn) return
        knobs(mainEq, eqA)
        deckEq?.let { knobs(it, eqB) }
    }

    /** Nothing on deck B yet: put the next song there. */
    private fun manualIdle() {
        if (main.hasNextMediaItem() && main.repeatMode != Player.REPEAT_MODE_ONE) djLoad(main.nextMediaItemIndex)
        analyseA()
        publish()
    }

    private fun manualTick(now: Long) {
        val d = deck ?: return disarm()
        if (!main.playWhenReady || main.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE || inCall()) {
            if (d.isPlaying) { d.pause(); pausedWithMain = true }
            // Paused is when you set up the next mix: read deck A all the same.
            analyseA()
            publish(); return
        }
        if (pausedWithMain) { pausedWithMain = false; if (deckStarted && d.playbackState == Player.STATE_READY) d.play() }
        val mp = main.currentPosition
        if (d.playbackState == Player.STATE_ENDED) { disarm(); return }
        // Synced and waiting: keep its drop-in on A's next downbeat as A plays on.
        plan?.let { if (synced && !deckStarted && !armed && mp > it.outStartMs - 200) syncNow() }
        plan?.let { p ->
            if (armed || deckStarted) {
                val was = deckStarted
                if (!deckTick(d, p, mp)) { synced = false; armed = false; plan = null; return }
                if (!was && deckStarted) armed = false
            }
        }
        applyVolumes()
        // Echo-out: one beat into the echo, then A's own sound drops and the fader glides over.
        if (echoAt > 0L) {
            val beat = gridA?.periodMs?.toLong() ?: 500L
            if (now - echoAt > beat) { mainEq.dry = 0f; mainEq.echoSend = 0f; fader = (fader + 0.03f).coerceAtMost(1f) }
            if (fader >= 1f) echoAt = 0L
        }
        record(now, mp, d)
        // Fader all the way over and B playing for a moment: B takes over.
        if (deckStarted && d.isPlaying && fader >= 0.98f) {
            if (fullSince == 0L) fullSince = now else if (now - fullSince > 1_500) { fullSince = 0L; saveMix(); handBack(); return }
        } else fullSince = 0L
        analyseA()
        publish()
    }

    private fun record(now: Long, mp: Long, d: ExoPlayer) {
        if (recStart == 0L) {
            if (deckStarted && d.isPlaying && fader > 0.03f) {
                recStart = now; recARemain = (main.duration - mp).coerceAtLeast(0); recBEntry = d.currentPosition - cueMs
                recSynced = synced; recSamples.clear(); recLastSample = 0L; recBackSince = 0L
            } else return
        }
        // Pulled back to A for a few seconds: not a mix after all.
        if (fader < 0.01f) { if (recBackSince == 0L) recBackSince = now else if (now - recBackSince > 3_000) { recStart = 0L; return } } else recBackSince = 0L
        if (now - recLastSample >= 100) {
            recLastSample = now
            recSamples += floatArrayOf((now - recStart).toFloat(), fader, eqA.low, eqB.low)
        }
    }

    private fun saveMix() {
        if (recStart == 0L) return
        // Only a mix that went over to B teaches anything: a song that ended with B barely up is not how you mix.
        if ((recSamples.maxOfOrNull { it[1] } ?: 0f) < 0.9f) { recStart = 0L; android.util.Log.w(TAG, "hand mix not kept: the fader never went over"); return }
        val len = System.currentTimeMillis() - recStart
        DjMemory.record(DjMix(System.currentTimeMillis(), len, recARemain, recBEntry, recSynced, recSamples.toList()))
        android.util.Log.w(TAG, "learned a hand mix: ${len} ms, ${recSamples.size} samples, synced $recSynced (${DjMemory.count} kept)")
        recStart = 0L
    }

    /** Reads the minute around deck A's playhead: its beat, and its waveform for the deck. */
    private fun analyseA() {
        val item = main.currentMediaItem ?: return
        val uri = item.localConfiguration?.uri ?: return
        if (item.mediaId.startsWith("radio:") || item.mediaId.startsWith("pod:")) return
        val pos = main.currentPosition
        val w = waveA
        if (w != null && pos in w.startMs + 3_000 until w.endMs - 15_000) return
        val from = max(0L, pos - 5_000)
        val key = "${item.mediaId}@${from / 20_000}"
        if (key == waveAKey) return
        waveAKey = key
        analysingA?.cancel()
        analysingA = scope?.launch(Dispatchers.IO) {
            val pcm = decoder.decode(uri, from, from + 60_000) ?: return@launch
            val env = MixAnalysis.envelope(pcm)
            val grid = MixAnalysis.analyzeHead(pcm)?.grid ?: MixAnalysis.deckGrid(pcm)
            android.util.Log.w(TAG, "deck A: " + (grid?.let { "%.1f BPM, confidence %.2f".format(60_000 / it.periodMs, it.confidence) } ?: "no beat"))
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                if (main.currentMediaItem?.mediaId != item.mediaId) return@withContext
                waveA = Wave.of(env)
                if (grid != null || gridA == null) gridA = grid
                publish(force = true)
            }
        }
    }

    private fun analyseB(item: MediaItem) {
        val uri = item.localConfiguration?.uri ?: return
        analysingB?.cancel()
        analysingB = scope?.launch(Dispatchers.IO) {
            val pcm = decoder.decode(uri, 0, 60_000) ?: return@launch
            val env = MixAnalysis.envelope(pcm)
            val head = heads[item.mediaId]?.v ?: MixAnalysis.analyzeHead(pcm)?.also { heads[item.mediaId] = Heard(it) }
            val grid = head?.grid ?: MixAnalysis.deckGrid(pcm)
            android.util.Log.w(TAG, "deck B: " + (grid?.let { "%.1f BPM, confidence %.2f".format(60_000 / it.periodMs, it.confidence) } ?: "no beat"))
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                if (phase != Phase.MANUAL || runCatching { main.getMediaItemAt(mixIndex).mediaId }.getOrNull() != item.mediaId) return@withContext
                waveB = Wave.of(env)
                gridB = grid
                // Now the first beat is known: wait there.
                if (!deckStarted && head != null) {
                    val cue = grid?.downbeatAtOrAfter(head.startMs - 20.0)?.toLong()?.coerceAtLeast(0) ?: head.startMs
                    if (cue != cueMs) { cueMs = cue; deck?.seekTo(cue) }
                }
                publish(force = true)
            }
        }
    }

    private fun deckInfo(item: MediaItem?, durationMs: Long, grid: BeatGrid?, wave: Wave?, playing: Boolean, rate: Float, cue: Long): DeckInfo {
        val md = item?.mediaMetadata
        return DeckInfo(
            item?.mediaId, md?.title?.toString().orEmpty(), md?.artist?.toString().orEmpty(), md?.artworkUri,
            durationMs, grid?.bpm?.toFloat() ?: 0f, rate, playing, wave, grid, cue,
        )
    }

    private fun publish(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPublish < 120) return
        lastPublish = now
        if (!manualOn) { DjDesk.state.value = DjDesk.state.value.copy(open = false); return }
        val d = deck
        val bItem = if (phase == Phase.MANUAL) runCatching { main.getMediaItemAt(mixIndex) }.getOrNull() else null
        val next = ArrayList<UpNext>()
        val cur = main.currentMediaItemIndex
        for (i in (cur + 1) until min(main.mediaItemCount, cur + 12)) {
            val m = main.getMediaItemAt(i)
            if (m.mediaId.startsWith("radio:") || m.mediaId.startsWith("pod:")) continue
            next += UpNext(i, m.mediaMetadata.title?.toString().orEmpty(), m.mediaMetadata.artist?.toString().orEmpty(), m.mediaMetadata.artworkUri)
        }
        DjDesk.state.value = DjState(
            open = true,
            a = deckInfo(main.currentMediaItem, main.duration.coerceAtLeast(0), gridA, waveA, main.isPlaying, main.playbackParameters.speed, 0),
            b = if (bItem == null) DeckInfo() else deckInfo(bItem, d?.duration?.takeIf { it > 0 } ?: 0, gridB, waveB, d?.isPlaying == true, d?.playbackParameters?.speed ?: 1f, cueMs),
            bIndex = if (bItem == null) -1 else mixIndex,
            fader = fader, chanA = chanA, chanB = chanB, eqA = eqA, eqB = eqB,
            synced = synced, armed = armed, bStarted = deckStarted, handingOver = phase == Phase.HANDBACK || phase == Phase.SWAP,
            echoing = echoAt > 0L, learned = DjMemory.count, upNext = next,
        )
    }

    private companion object {
        const val TAG = "SonoraMix"
        const val PREROLL_MS = 2_500L
        /** How long before a song ends the mixer starts listening ahead. */
        const val LISTEN_MS = 150_000L
    }
}

/**
 * A player's position between its updates. ExoPlayer's [Player.getCurrentPosition] only moves about once a second here,
 * so beat-locking two players (or scrolling a waveform) on it measures noise of up to a second: this notes when the
 * reported position last changed and runs on from there at the player's speed.
 */
internal class PosClock {
    private var last = Long.MIN_VALUE
    private var at = 0L
    private var lastOut = 0L

    fun read(p: Player): Long {
        val now = android.os.SystemClock.elapsedRealtime()
        val c = p.currentPosition
        if (c != last) { last = c; at = now }
        if (!p.isPlaying) { lastOut = c; return c }
        val est = last + ((now - at) * p.playbackParameters.speed).toLong()
        // Never more than a second and a half ahead of what the player last said (a stall, a seek on its way).
        lastOut = est.coerceAtMost(c + 1_500)
        return lastOut
    }
}
