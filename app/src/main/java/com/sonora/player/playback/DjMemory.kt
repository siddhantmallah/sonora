package com.sonora.player.playback

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One mix you did by hand on the DJ decks. Times in ms; [samples] are (ms from the start, fader 0..1, A's bass knob, B's bass knob). */
class DjMix(
    val at: Long,
    val lengthMs: Long,
    /** How much of the old song was left when the new one came in. */
    val aRemainMs: Long,
    /** How far past its first beat the new song was when it came in. */
    val bEntryMs: Long,
    val synced: Boolean,
    val samples: List<FloatArray>,
)

/** What your hand mixes add up to, for the automatic mixer. */
class LearnedMix(
    val count: Int,
    val lengthMs: Long,
    /** Fader position (0 = old song, 1 = new) at 11 even steps through a mix. */
    val fader: FloatArray,
    /** When in a mix (0..1) you hand the bass over. */
    val bassSwapAt: Float,
    /** How often you sync the beats, 0..1. */
    val syncShare: Float,
) {
    /** Fader at [t] (0..1), between the learned steps. */
    fun faderAt(t: Float): Float {
        val x = t.coerceIn(0f, 1f) * 10f
        val i = x.toInt().coerceAtMost(9)
        return fader[i] + (fader[i + 1] - fader[i]) * (x - i)
    }
}

/**
 * The mixes you've done by hand, kept on the phone (the last 40), and what they teach: how long you mix for, how you
 * move the fader, when you swap the bass. The automatic mixer mixes like that once you've done a couple.
 */
object DjMemory {
    private var file: File? = null
    private val mixes = ArrayList<DjMix>()
    @Volatile var learned: LearnedMix? = null; private set

    fun init(dir: File) {
        if (file != null) return
        file = File(dir, "dj_mixes.json")
        runCatching {
            val arr = JSONArray(file!!.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val s = o.getJSONArray("s")
                mixes += DjMix(
                    o.getLong("at"), o.getLong("len"), o.getLong("aRem"), o.getLong("bIn"), o.getBoolean("sync"),
                    List(s.length()) { k -> s.getJSONArray(k).let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } } },
                )
            }
        }
        learned = learn()
    }

    val count: Int get() = synchronized(mixes) { mixes.size }

    fun record(m: DjMix) {
        if (m.lengthMs < 1_500 || m.samples.size < 5) return
        synchronized(mixes) {
            mixes += m
            while (mixes.size > 40) mixes.removeAt(0)
        }
        learned = learn()
        val f = file ?: return
        val arr = JSONArray()
        synchronized(mixes) {
            for (x in mixes) arr.put(JSONObject().apply {
                put("at", x.at); put("len", x.lengthMs); put("aRem", x.aRemainMs); put("bIn", x.bEntryMs); put("sync", x.synced)
                put("s", JSONArray().apply { x.samples.forEach { s -> put(JSONArray().apply { s.forEach { v -> put(v.toDouble()) } }) } })
            })
        }
        runCatching { f.writeText(arr.toString()) }
    }

    fun forget() {
        synchronized(mixes) { mixes.clear() }
        learned = null
        runCatching { file?.delete() }
    }

    private fun learn(): LearnedMix? {
        val recent = synchronized(mixes) { mixes.takeLast(20).toList() }
        if (recent.size < 2) return null
        val lengths = recent.map { it.lengthMs }.sorted()
        val fader = FloatArray(11)
        val swaps = ArrayList<Float>()
        for (m in recent) {
            val len = m.lengthMs.toFloat()
            for (k in 0..10) {
                val t = len * k / 10f
                // The sample at or just before t.
                val s = m.samples.lastOrNull { it[0] <= t } ?: m.samples.first()
                fader[k] += s[1] / recent.size
            }
            // The bass changes hands where the new song's bass comes back up, or the old one's goes.
            val swap = m.samples.firstOrNull { it[3] > -0.4f && m.samples.first()[3] <= -0.4f }
                ?: m.samples.firstOrNull { it[2] <= -0.4f }
            swap?.let { swaps += (it[0] / len).coerceIn(0.1f, 0.9f) }
        }
        // A fader always ends fully over.
        fader[0] = fader[0].coerceAtMost(0.2f); fader[10] = 1f
        for (k in 1..10) fader[k] = maxOf(fader[k], fader[k - 1])
        return LearnedMix(
            recent.size, lengths[lengths.size / 2], fader,
            swaps.sorted().getOrNull(swaps.size / 2) ?: 0.5f,
            recent.count { it.synced }.toFloat() / recent.size,
        )
    }
}
