package com.sonora.player.playback

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Decodes a stretch of a song to mono at about 11 kHz, for [MixAnalysis] to listen to. It reads through the same
 * sources as playback (local files, the disk cache, YouTube streams, downloads), so what it fetches is cached and the
 * player reads it from there later: listening ahead costs no extra data.
 */
@OptIn(UnstableApi::class)
class MixDecoder(private val sources: DataSource.Factory) {

    /** [fromMs] → [toMs] of [uri] (song time), or null if it can't be read in [budgetMs]. */
    fun decode(uri: Uri, fromMs: Long, toMs: Long, budgetMs: Long = 20_000): Pcm? {
        val deadline = System.currentTimeMillis() + budgetMs
        val src = Source(sources, uri)
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(src)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = ex.getTrackFormat(track)
            ex.selectTrack(track)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            if (fromMs > 0) ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            var factor = max(1, (rate / 11_025.0).roundToInt())
            var out = FloatArray(((toMs - fromMs) / 1000 + 2).toInt() * (rate / factor + 1))
            var n = 0
            var startMs = -1L
            var acc = 0f
            var accN = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val buf = c.getInputBuffer(i)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0 || ex.sampleTime > toMs * 1000 + 200_000) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = Build.VERSION.SDK_INT >= 24 && f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    if (n == 0) {
                        factor = max(1, (rate / 11_025.0).roundToInt())
                        out = FloatArray(((toMs - fromMs) / 1000 + 2).toInt() * (rate / factor + 1))
                    }
                    continue
                }
                if (o < 0) continue
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val buf = c.getOutputBuffer(o)
                if (buf != null && info.size > 0) {
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    buf.order(ByteOrder.nativeOrder())
                    val bytes = if (floatPcm) 4 else 2
                    val frames = info.size / (bytes * channels)
                    val t0 = info.presentationTimeUs / 1000.0
                    for (k in 0 until frames) {
                        var s = 0f
                        for (ch in 0 until channels) s += if (floatPcm) buf.float else buf.short / 32768f
                        val tMs = t0 + k * 1000.0 / rate
                        if (tMs < fromMs) continue
                        if (tMs >= toMs) break
                        if (startMs < 0) startMs = tMs.toLong()
                        acc += s / channels
                        if (++accN == factor) {
                            if (n < out.size) out[n++] = acc / factor
                            acc = 0f; accN = 0
                        }
                    }
                    if (t0 + frames * 1000.0 / rate >= toMs) { c.releaseOutputBuffer(o, false); break }
                }
                c.releaseOutputBuffer(o, false)
                if (eos) break
            }
            if (startMs < 0 || n < rate / factor * 5) return null
            return Pcm(rate / factor, startMs, out.copyOf(n))
        } catch (e: Exception) {
            android.util.Log.w("SonoraMix", "couldn't listen ahead to $uri: ${e.message}")
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
            runCatching { src.close() }
        }
    }

    /** Lets MediaExtractor read through a Media3 DataSource (reopened at the new spot when it jumps). */
    private class Source(private val factory: DataSource.Factory, private val uri: Uri) : MediaDataSource() {
        private var ds: DataSource? = null
        private var pos = -1L
        private var length = -2L

        private fun open(at: Long) {
            runCatching { ds?.close() }
            ds = null
            val d = factory.createDataSource()
            val len = d.open(DataSpec.Builder().setUri(uri).setPosition(at).build())
            if (length == -2L) length = if (len == C.LENGTH_UNSET.toLong()) -1 else at + len
            ds = d
            pos = at
        }

        override fun getSize(): Long {
            if (length == -2L) runCatching { open(0) }.onFailure { length = -1 }
            return length
        }

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (length >= 0 && position >= length) return -1
            return try {
                if (ds == null || position != pos) open(position)
                val r = ds!!.read(buffer, offset, size)
                if (r == C.RESULT_END_OF_INPUT) -1 else { pos += r; r }
            } catch (e: java.io.IOException) {
                ds = null
                -1
            }
        }

        override fun close() { runCatching { ds?.close() }; ds = null }
    }
}
