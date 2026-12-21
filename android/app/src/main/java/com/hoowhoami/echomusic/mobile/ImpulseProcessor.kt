package com.hoowhoami.echomusic.mobile

import android.content.Context
import androidx.compose.runtime.*
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun effectRenderers(context: Context, processor: ImpulseProcessor) =
    object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean) =
            DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf(processor))
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
    }

internal class Impulse(val name: String, val rate: Int, val channels: Array<FloatArray>)

// WAV and WAV-based IRS, bounded before allocating from untrusted chunk lengths.
internal fun decodeImpulse(name: String, bytes: ByteArray): Impulse {
    val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    require(b.int == 0x46464952 && b.getInt(8) == 0x45564157)
    var offset = 12
    var format = 0
    var count = 0
    var rate = 0
    var bits = 0
    while (offset <= bytes.size - 8) {
        val tag = b.getInt(offset)
        val length = b.getInt(offset + 4)
        offset += 8
        require(length in 0..(bytes.size - offset))
        b.position(offset)
        if (tag == 0x20746d66) {
            require(length >= 16)
            format = b.short.toInt()
            count = b.short.toInt()
            rate = b.int
            bits = b.getShort(offset + 14).toInt()
            if (format == -2 && length >= 40) format = b.getShort(offset + 24).toInt()
        } else if (tag == 0x61746164) {
            require(rate in 8000..192000 && count in 1..2)
            require(format == 1 && bits in listOf(16, 24, 32) || format == 3 && bits == 32)
            val frames = length / (count * bits / 8)
            require(frames in 1..rate * 4)
            val channels = Array(count) { FloatArray(frames) }
            for (i in 0 until frames) for (samples in channels) {
                val value = when {
                    format == 3 -> b.float
                    bits == 16 -> b.short / 32768f
                    bits == 24 -> ((b.short.toInt() and 65535) or (b.get().toInt() shl 16)) / 8388608f
                    else -> b.int / 2147483648f
                }
                require(value.isFinite() && abs(value) <= 16f)
                samples[i] = value
            }
            // Keep the pre-delay of explicitly imported room responses. Online
            // presets often contain long padding before the direct sound.
            val aligned = if (name.startsWith("本地 · ")) channels else alignDirectSound(channels, rate)
            return Impulse(name, rate, aligned)
        }
        offset += length + length % 2
    }
    error("音效文件缺少采样数据")
}

// Trim a shared quiet lead-in before resampling and partitioning. Independent
// offsets would remove interaural timing. Keep the reflections following onset.
internal fun alignDirectSound(channels: Array<FloatArray>, rate: Int): Array<FloatArray> {
    var peak = 0f
    for (channel in channels) for (sample in channel) peak = max(peak, abs(sample))
    if (peak == 0f) return channels
    val threshold = peak * .05f
    val onset = channels.minOf { channel ->
        channel.indexOfFirst { abs(it) >= threshold }.let { if (it < 0) channel.size else it }
    }
    if (onset < rate / 200) return channels
    return Array(channels.size) { channels[it].copyOfRange(onset, channels[it].size) }
}

private const val BLOCK = 1024
private const val N = BLOCK * 2

// Uniform partitioned convolution. Each block is zero-padded, transformed once,
// multiplied by the impulse partitions, and overlap-added after the inverse FFT.
private object Transform {
    val cosines = FloatArray(N / 2) { cos(2 * PI * it / N).toFloat() }
    val sines = FloatArray(N / 2) { sin(2 * PI * it / N).toFloat() }
    fun fft(a: FloatArray, inverse: Boolean = false) {
        var j = 0
        for (i in 1 until N) {
            var bit = N / 2
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) for (k in 0..1) {
                val tmp = a[2*i+k]
                a[2*i+k] = a[2*j+k]
                a[2*j+k] = tmp
            }
        }
        var half = 1
        while (half < N) {
            val stride = N / (2 * half)
            for (base in 0 until N step 2 * half) for (i in 0 until half) {
                val x = 2 * (base + i)
                val y = x + 2 * half
                val c = cosines[i * stride]
                val s = if (inverse) sines[i * stride] else -sines[i * stride]
                val re = c * a[y] - s * a[y+1]
                val im = c * a[y+1] + s * a[y]
                a[y] = a[x] - re
                a[y+1] = a[x+1] - im
                a[x] += re
                a[x+1] += im
            }
            half *= 2
        }
    }
}

internal class Convolver(samples: FloatArray, ratio: Double) {
    // Bound the cost per audio callback on mobile, even for long room responses.
    private val size = (samples.size * ratio).roundToInt().coerceIn(1, 32 * BLOCK)
    private val filters = Array((size + BLOCK - 1) / BLOCK) { FloatArray(N * 2) }
    private val history = Array(filters.size) { FloatArray(N * 2) }
    private val sum = FloatArray(N * 2)
    private val tail = FloatArray(BLOCK)
    private var cursor = 0

    init {
        var energy = 0.0
        for (i in 0 until size) {
            val t = i / ratio
            val k = t.toInt().coerceAtMost(samples.lastIndex)
            val v = samples[k] + (samples[min(k+1, samples.lastIndex)] - samples[k]) * (t - k).toFloat()
            filters[i / BLOCK][2 * (i % BLOCK)] = v
            energy += v * v
        }
        val scale = max(1f, sqrt(energy).toFloat())
        for (f in filters) {
            for (i in f.indices) f[i] /= scale
            Transform.fft(f)
        }
    }

    fun process(data: FloatArray, mix: Float) {
        val x = history[cursor]
        x.fill(0f)
        for (i in data.indices) x[2*i] = data[i]
        Transform.fft(x)
        sum.fill(0f)
        for (p in filters.indices) {
            val h = filters[p]
            val z = history[(cursor + history.size - p) % history.size]
            for (j in sum.indices step 2) {
                sum[j] += z[j]*h[j] - z[j+1]*h[j+1]
                sum[j+1] += z[j+1]*h[j] + z[j]*h[j+1]
            }
        }
        cursor = (cursor + 1) % history.size
        Transform.fft(sum, true)
        for (i in data.indices) {
            val wet = sum[i*2] / N + tail[i]
            tail[i] = sum[(i+BLOCK)*2] / N
            data[i] += (wet - data[i]) * mix
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class ImpulseProcessor : BaseAudioProcessor() {
    @Volatile var boost = 1f
    @Volatile var detectBeat = false
    val rhythm = BeatMeter()
    var selected by mutableStateOf<Impulse?>(null)
    var mix by mutableFloatStateOf(.4f)
    private var active: Impulse? = null
    private var filters = emptyArray<Convolver>()
    private var data = emptyArray<FloatArray>()
    private var frames = 0

    override fun onConfigure(input: AudioProcessor.AudioFormat) =
        if (input.encoding == C.ENCODING_PCM_16BIT && input.channelCount in 1..2) input
        else AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush() {
        rhythm.reset()
        frames = 0
        active = null
        filters = emptyArray()
        data = Array(inputAudioFormat.channelCount.coerceIn(0, 2)) { FloatArray(BLOCK) }
    }

    override fun queueInput(input: ByteBuffer) {
        // Media3 can poll with EMPTY_BUFFER, also used as our initial output buffer.
        // Leave pending frames for the next input or onQueueEndOfStream().
        if (!input.hasRemaining()) return
        if (detectBeat) rhythm.accept(input, inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        val ir = selected
        val out = replaceOutputBuffer(input.remaining() + frames * inputAudioFormat.bytesPerFrame)
        if (ir !== active) {
            if (frames > 0) writeBlock(out)
            active = ir
            filters = if (ir == null) emptyArray() else Array(data.size) {
                Convolver(ir.channels[it % ir.channels.size], inputAudioFormat.sampleRate.toDouble() / ir.rate)
            }
        }
        val gain = boost
        if (ir == null && gain == 1f) out.put(input)
        else if (ir == null) while (input.hasRemaining()) {
            out.putShort((input.short * gain).roundToInt().coerceIn(-32768, 32767).toShort())
        }
        else while (input.hasRemaining()) {
            for (channel in data) channel[frames] = input.short.toFloat()
            if (++frames == BLOCK) writeBlock(out)
        }
        out.flip()
    }

    private fun writeBlock(out: ByteBuffer) {
        for (i in data.indices) {
            data[i].fill(0f, frames)
            filters[i].process(data[i], mix)
        }
        for (j in 0 until frames) for (channel in data)
            out.putShort((channel[j] * boost).roundToInt().coerceIn(-32768, 32767).toShort())
        frames = 0
    }

    override fun onQueueEndOfStream() {
        if (frames > 0) {
            val out = replaceOutputBuffer(frames * inputAudioFormat.bytesPerFrame)
            writeBlock(out)
            out.flip()
        }
    }
}
