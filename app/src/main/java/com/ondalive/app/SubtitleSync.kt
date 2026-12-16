package com.ondalive.app

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

// 30 seconds in 100 ms bins. Keep only signal levels and whether a cue was visible.
internal class DialogueSample(val start: Long) {
    private val levels = DoubleArray(300)
    private val counts = IntArray(300)
    private val text = IntArray(300)
    private var visibleSince: Long? = null

    fun audio(time: Long, level: Double) {
        if (time - start !in 0L until 30_000L) return
        val bin = ((time - start) / 100).toInt()
        levels[bin] += level
        counts[bin]++
    }

    fun cue(time: Long, visible: Boolean) {
        fun index(t: Long) = ((t - start) / 100.0).roundToInt().coerceIn(0, 300)
        visibleSince?.let { if (time > it) text.fill(1, index(it), index(time)) }
        visibleSince = if (visible) time else null
    }

    fun match(): Int? {
        cue(start + 30_000, false)
        if ((50 until 250).any { counts[it] == 0 }) return null
        val audio = DoubleArray(300) { levels[it] / counts[it].coerceAtLeast(1) }
        val sorted = audio.sorted()
        val range = sorted[255] - sorted[30]
        if (range < 80) return null
        for (i in audio.indices) audio[i] = ((audio[i] - sorted[30]) / range).coerceIn(0.0, 1.0)
        // Score the same central 20 seconds for each candidate and reject repeated peaks.
        val scores = mutableMapOf<Int, Double>()
        for (shift in -50..50) {
            var x = 0.0
            var xx = 0.0
            var y = 0.0
            var xy = 0.0
            var starts = 0
            for (i in 50 until 250) {
                val visible = text[i - shift]
                x += audio[i]
                xx += audio[i] * audio[i]
                y += visible
                xy += audio[i] * visible
                if (visible == 1 && text.getOrNull(i - shift - 1) != 1) starts++
            }
            if (starts < 3 || y !in 25.0..175.0 || xx - x*x/200 < 1) continue
            scores[shift] = (xy - x*y/200) / sqrt((xx - x*x/200) * (y - y*y/200))
        }
        val best = scores.maxByOrNull { it.value } ?: return null
        if (best.value < .55 || abs(best.key) == 50 ||
            scores.any { abs(it.key - best.key) >= 8 && it.value > best.value - .1 }) return null
        return best.key * 100
    }
}

internal class SubtitleSync {
    @Volatile var delayUs = 0L
        private set
    @Volatile var durationUs = 0L
    @Volatile var sample: DialogueSample? = null
        private set
    var delay by mutableStateOf(0)
        private set
    var message by mutableStateOf("")
        private set
    var matching by mutableStateOf(false)
        private set
    var undo by mutableStateOf<Int?>(null)
        private set
    val offsets = mutableMapOf<String, Int>()
    private var track: String? = null

    fun select(id: String?) {
        if (id == track) return
        track = id
        adjust(offsets[id] ?: 0)
    }

    fun adjust(ms: Int) {
        cancel()
        undo = null
        delay = ms.coerceIn(-30_000, 30_000)
        delayUs = delay * 1000L
        track?.let { if (delay == 0) offsets.remove(it) else offsets[it] = delay }
    }

    fun cancel() {
        matching = false
        sample = null
        message = ""
    }

    fun start(position: Long) {
        undo = null
        matching = true
        // Buffers already queued at the audio output predate the tap.
        sample = DialogueSample(position + 1_500)
        message = "Matching 30 seconds of dialogue…"
    }

    fun update(position: Long) {
        val scan = sample ?: return
        val left = (scan.start + 30_000 - position + 999) / 1000
        if (left > 0) {
            message = "Matching dialogue… ${left.coerceAtMost(30)} s left"
            return
        }
        cancel()
        val correction = scan.match()
        message = when {
            correction == null || abs(delay + correction) > 30_000 -> "No clear match. Try a scene with more dialogue."
            correction == 0 -> "Already in sync."
            else -> {
                val before = delay
                adjust(delay + correction)
                undo = before
                "Timing adjusted. Check the next few lines."
            }
        }
    }
}

@OptIn(UnstableApi::class)
internal class TimedRenderers(context: Context, private val sync: SubtitleSync) : DefaultRenderersFactory(context) {
    private var offsetUs = 0L

    override fun buildTextRenderers(context: Context, output: TextOutput, outputLooper: Looper,
        extensionRendererMode: Int, out: ArrayList<Renderer>) {
        val text = TextRenderer(output, outputLooper)
        out.add(object : ForwardingRenderer(text) {
            override fun enable(configuration: RendererConfiguration, formats: Array<out Format>, stream: SampleStream,
                positionUs: Long, joining: Boolean, mayRenderStartOfStream: Boolean, startPositionUs: Long,
                offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
                this@TimedRenderers.offsetUs = offsetUs
                super.enable(configuration, formats, stream, positionUs, joining, mayRenderStartOfStream,
                    startPositionUs, offsetUs, mediaPeriodId)
            }

            override fun replaceStream(formats: Array<out Format>, stream: SampleStream, startPositionUs: Long,
                offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
                this@TimedRenderers.offsetUs = offsetUs
                super.replaceStream(formats, stream, startPositionUs, offsetUs, mediaPeriodId)
            }

            override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
                val delay = sync.delayUs
                // Media3 only forwards the final stream boundary to unwrapped TextRenderers.
                if (text.isCurrentStreamFinal && sync.durationUs > 0)
                    text.setFinalStreamEndPositionUs(offsetUs + sync.durationUs - delay)
                super.render(positionUs - delay, elapsedRealtimeUs)
            }

            override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long) =
                super.getDurationToProgressUs(positionUs - sync.delayUs, elapsedRealtimeUs)
        })
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink {
        val sink = super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)
        return object : ForwardingAudioSink(checkNotNull(sink)) {
            private var encoding = C.ENCODING_INVALID
            private var last = C.TIME_UNSET
            private var audioOffsetUs = 0L

            override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
                audioOffsetUs = outputStreamOffsetUs
                super.setOutputStreamOffsetUs(outputStreamOffsetUs)
            }

            override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
                encoding = inputFormat.pcmEncoding
                super.configure(inputFormat, specifiedBufferSize, outputChannels)
            }

            override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
                val scan = sync.sample
                if (scan != null && presentationTimeUs != last && buffer.hasRemaining() &&
                    (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT)) {
                    last = presentationTimeUs
                    val floating = encoding == C.ENCODING_PCM_FLOAT
                    val bytes = if (floating) 4 else 2
                    var sum = 0.0
                    val count = buffer.remaining() / bytes
                    for (i in 0 until count) {
                        val index = buffer.position() + i * bytes
                        val value = if (floating) buffer.getFloat(index) * 32768.0 else buffer.getShort(index).toDouble()
                        sum += value * value
                    }
                    if (count > 0) scan.audio((presentationTimeUs - audioOffsetUs) / 1000, sqrt(sum / count))
                }
                return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            }
        }
    }
}
