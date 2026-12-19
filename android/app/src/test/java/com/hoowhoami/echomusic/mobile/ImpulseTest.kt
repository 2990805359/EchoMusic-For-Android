package com.hoowhoami.echomusic.mobile

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ImpulseTest {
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
