package com.sonora.player.playback

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow

/** A deck's EQ knobs, each -1..1 (0 = flat; -1 kills the band). [filter]: left low-pass, right high-pass. */
data class DeckEq(val low: Float = 0f, val mid: Float = 0f, val high: Float = 0f, val filter: Float = 0f)

/** Loudness along a stretch of a song, 0..1 every [stepMs], for drawing its waveform on the deck. */
class Wave(val startMs: Long, val stepMs: Double, val v: FloatArray) {
    val endMs: Long get() = startMs + (v.size * stepMs).toLong()
    fun at(ms: Long): Float {
        val i = ((ms - startMs) / stepMs).toInt()
        return if (i in v.indices) v[i] else -1f
    }

    companion object {
        /** From an [Envelope]: 20 ms steps, scaled so the song's loud parts fill the deck. */
        fun of(env: Envelope): Wave {
            val k = 2
            val n = env.size / k
            val out = FloatArray(n)
            var top = -60f
            for (d in env.db) if (d > top) top = d
            for (i in 0 until n) {
                var m = -90f
                for (j in 0 until k) m = maxOf(m, env.db[i * k + j])
                out[i] = ((m - (top - 36f)) / 36f).coerceIn(0f, 1f)
            }
            return Wave(env.startMs, env.hopMs * k, out)
        }
    }
}

data class DeckInfo(
    val mediaId: String? = null,
    val title: String = "",
    val artist: String = "",
    val art: Uri? = null,
    val durationMs: Long = 0,
    val bpm: Float = 0f,
    val rate: Float = 1f,
    val playing: Boolean = false,
    val wave: Wave? = null,
    val grid: BeatGrid? = null,
    val cueMs: Long = 0,
)

data class UpNext(val index: Int, val title: String, val artist: String, val art: Uri?)

data class DjState(
    val open: Boolean = false,
    val a: DeckInfo = DeckInfo(),
    val b: DeckInfo = DeckInfo(),
    /** Which queue song is on deck B (-1: none). */
    val bIndex: Int = -1,
    val fader: Float = 0f,
    val chanA: Float = 1f,
    val chanB: Float = 1f,
    val eqA: DeckEq = DeckEq(),
    val eqB: DeckEq = DeckEq(),
    val synced: Boolean = false,
    /** Deck B will drop in on A's next downbeat. */
    val armed: Boolean = false,
    val bStarted: Boolean = false,
    val handingOver: Boolean = false,
    val echoing: Boolean = false,
    /** How many hand mixes the app has learned from. */
    val learned: Int = 0,
    val upNext: List<UpNext> = emptyList(),
)

/** The DJ decks, for the DJ screen: the service and the screen share a process. Call from the main thread. */
object DjDesk {
    @Volatile var mixer: SmartMixer? = null
    val state = MutableStateFlow(DjState())
}
