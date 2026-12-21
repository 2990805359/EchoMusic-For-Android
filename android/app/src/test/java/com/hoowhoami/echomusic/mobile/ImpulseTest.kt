package com.hoowhoami.echomusic.mobile

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ImpulseTest {
    @Test fun delayedDirectSoundDoesNotDoubleTheDrySignal() {
        val left = FloatArray(10240)
        left[14] = .001f
        left[8191] = 1f
        val right = FloatArray(left.size)
        right[8198] = -.8f
        right[9000] = .2f
        val aligned = alignDirectSound(arrayOf(left, right), 44100)
        assertEquals(-.8f, aligned[1][7], .0001f)
        assertEquals(.2f, aligned[1][809], .0001f)
        val convolver = Convolver(aligned[0], 1.0)
        repeat(10) { block ->
            val data = FloatArray(1024)
            if (block == 0) data[0] = 1000f
            convolver.process(data, .4f)
            if (block == 0) assertEquals(1000f, data[0], .01f)
            data.forEachIndexed { i, sample ->
                if (block != 0 || i != 0) assertEquals(0f, sample, .01f)
            }
        }
    }

    @Test fun preservesShortOnsetsAndSilentChannels() {
        val silent = arrayOf(FloatArray(1200))
        assertSame(silent, alignDirectSound(silent, 48000))
        val early = arrayOf(FloatArray(5000).apply { this[30] = .3f; this[4500] = 1f })
        assertSame(early, alignDirectSound(early, 48000))
    }

    @Test fun overlapAndPartitionDelay() {
        val kernel = FloatArray(1030)
        kernel[1] = .5f
        kernel[1025] = .25f
        val filter = Convolver(kernel, 1.0)
        val data = FloatArray(1024)
        data[1023] = 1000f
        filter.process(data, 1f)
        assertEquals(0f, data[0], .01f)
        data.fill(0f)
        filter.process(data, 1f)
        assertEquals(500f, data[0], .01f)
        data.fill(0f)
        filter.process(data, 1f)
        assertEquals(250f, data[0], .01f)
    }

    @Test fun wavReaderBoundsAndSamples() {
        val bytes = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(38).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(48000).putInt(96000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(2).putShort(16384).array()
        assertEquals(.5f, decodeImpulse("test", bytes).channels.single().single(), .001f)
        assertThrows(IllegalArgumentException::class.java) { decodeImpulse("test", bytes.copyOf(45)) }
    }
}
