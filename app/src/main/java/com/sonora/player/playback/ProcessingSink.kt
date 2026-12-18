package com.sonora.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs Radioly's audio stage (Enhance, pre-amp, balance, mono, the visualizer tap, the mixer's EQ) in front of
 * Media3's own sink.
 *
 * Why not hand them to DefaultAudioSink.setAudioProcessors: with Hi-Res output on, Media3 asks every decoder for 32-bit
 * float and then plays float audio *without running any audio processor at all*. So Enhance, pre-amp, balance and mono
 * silently did nothing, the visualizer went flat and the mixer's bass swap was lost, on every song. Here they run on
 * the decoded audio before Media3 sees it, in 16-bit or float, so they work whether Hi-Res output is on or off.
 * 24- and 32-bit integer audio (hi-res WAV/FLAC) is turned into float first, losslessly, so the stage can work on it
 * without cutting it down to 16 bits.
 *
 * Every processor here turns all the bytes it gets into the same number of frames straight away, so the timing Media3
 * keeps (frames written = time played) stays exact.
 */
@OptIn(UnstableApi::class)
class ProcessingSink(sink: AudioSink, processors: Array<AudioProcessor>) : ForwardingAudioSink(sink) {
    private val pipeline = AudioProcessingPipeline(
        ImmutableList.builder<AudioProcessor>().add(HiResToFloat()).add(*processors).build(),
    )
    /** The current stream is PCM that goes through the stage (compressed / offloaded audio goes straight on). */
    private var processing = false
    private var needsFlush = true
    /** The next song started gaplessly (a new output offset, no flush): tell the stage where it starts. */
    private var newStream = false
    private val streamAware = processors.filterIsInstance<StreamAware>()
    /** Processed audio Media3 hasn't taken yet (it was full): offered again on the next call. */
    private var pending: ByteBuffer? = null
    private var pendingPtsUs = 0L
    private var streamOffsetUs = 0L
    private var timeline: Timeline = Timeline.EMPTY
    private var periodUid: Any? = null
    private val period = Timeline.Period()

    override fun configure(config: AudioSink.AudioSinkConfig) {
        val f = config.format
        timeline = config.timeline
        periodUid = config.mediaPeriodId?.periodUid
        pending = null
        needsFlush = true
        processing = false
        if (f.sampleMimeType == MimeTypes.AUDIO_RAW && Util.isEncodingLinearPcm(f.pcmEncoding)) {
            val inFormat = AudioProcessor.AudioFormat(f)
            val out = runCatching { pipeline.configure(inFormat) }.getOrNull()
            if (out != null && out != AudioProcessor.AudioFormat.NOT_SET) {
                processing = true
                if (out.encoding != f.pcmEncoding) {
                    // Hi-res integer audio comes out as float: tell Media3 what it's getting now.
                    super.configure(
                        AudioSink.AudioSinkConfig.Builder(f.buildUpon().setPcmEncoding(out.encoding).build())
                            .setPreferredBufferSizeOverride(config.preferredBufferSizeOverride)
                            .setOutputChannelMapping(config.outputChannelMapping)
                            .setTimeline(config.timeline)
                            .setMediaPeriodId(config.mediaPeriodId)
                            .build(),
                    )
                    return
                }
            }
        }
        super.configure(config)
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        if (outputStreamOffsetUs != streamOffsetUs) newStream = true
        streamOffsetUs = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (!processing) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        if (needsFlush || newStream) {
            // A new stream (song, seek, format): the stage starts fresh, stamped with where in the song it starts
            // (the visualizer uses that to show what you hear right now), worked out the same way Media3 does.
            var posUs = presentationTimeUs - streamOffsetUs
            val uid = periodUid
            if (uid != null && !timeline.isEmpty) posUs += runCatching { timeline.getPeriodByUid(uid, period).positionInWindowUs }.getOrDefault(0L)
            if (needsFlush) {
                pipeline.flush(
                    AudioProcessor.StreamMetadata.Builder().setTimeline(timeline).setPeriodUid(uid).setPositionOffsetUs(posUs).build(),
                )
            } else {
                // Gapless: the sound carries on untouched; only the song clock restarts.
                streamAware.forEach { it.onNewStream(posUs) }
            }
            needsFlush = false
            newStream = false
        }
        if (!pipeline.isOperational) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        var out = pending
        if (out == null) {
            if (!buffer.hasRemaining()) return true
            pipeline.queueInput(buffer)
            out = pipeline.output
            if (!out.hasRemaining()) return !buffer.hasRemaining()
            pending = out
            pendingPtsUs = presentationTimeUs
        }
        if (!super.handleBuffer(out, pendingPtsUs, encodedAccessUnitCount)) return false
        pending = null
        return !buffer.hasRemaining()
    }

    override fun flush() {
        pending = null
        needsFlush = true
        super.flush()
    }

    override fun reset() {
        pending = null
        needsFlush = true
        processing = false
        pipeline.reset()
        super.reset()
    }
}

/** 24- or 32-bit integer PCM to 32-bit float (exact: float holds every 24-bit value). Idle for anything else. */
@OptIn(UnstableApi::class)
private class HiResToFloat : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT ->
                AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT)
            else -> AudioProcessor.AudioFormat.NOT_SET
        }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val inB = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val bytes = if (inputAudioFormat.encoding == C.ENCODING_PCM_24BIT) 3 else 4
        val samples = inB.remaining() / bytes
        if (samples == 0) { inB.position(inB.limit()); return }
        val out = replaceOutputBuffer(samples * 4).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes == 3) {
            repeat(samples) {
                val v = (inB.get().toInt() and 0xff) or ((inB.get().toInt() and 0xff) shl 8) or (inB.get().toInt() shl 16)
                out.putFloat(v / 8_388_608f)
            }
        } else {
            repeat(samples) { out.putFloat(inB.int / 2_147_483_648f) }
        }
        inB.position(inB.limit())
        out.flip()
    }
}
