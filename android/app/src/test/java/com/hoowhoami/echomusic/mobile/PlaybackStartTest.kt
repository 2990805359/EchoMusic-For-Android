package com.hoowhoami.echomusic.mobile

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackStartTest {
    @Test fun emptyPollBeforeFirstFramePreservesStereoSamples() {
        val processor = ImpulseProcessor()
        processor.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        org.junit.Assert.assertFalse(processor.output.hasRemaining())
        val frame = byteArrayOf(1, 2, 3, 4)
        processor.queueInput(ByteBuffer.wrap(frame))
        val output = processor.output
        org.junit.Assert.assertArrayEquals(frame, ByteArray(output.remaining()).also { output.get(it) })
    }

    @Test fun startsPcmTrack() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        val service = controller.get()
        try {
            val file = java.io.File(service.cacheDir, "test.wav")
            val size = 192000
            file.writeBytes(ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(size + 36).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(2).putInt(48000).putInt(192000)
                .putShort(4).putShort(16).put("data".toByteArray()).putInt(size).array())
            service.play(listOf(Song("test", "artist", local = file.toURI().toString())))
            val player = service.player
            val loop = Shadows.shadowOf(android.os.Looper.getMainLooper())
            repeat(500) {
                loop.idleFor(java.time.Duration.ofMillis(10))
                player.playerError?.let { throw it }
                if (player.playbackState == Player.STATE_READY) return
                Thread.sleep(5)
            }
            error("Playback state ${player.playbackState}")
        } finally {
            controller.destroy()
        }
    }
}
