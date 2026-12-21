package com.hoowhoami.echomusic.mobile

import android.content.*
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadTest {
    @Test fun rejectStandardAudioForHighQualityDownloads() {
        assertFalse(matchesDownload("320", "mp3", 1600000, 0, 100000))
        assertTrue(matchesDownload("320", "ogg", 4000000, 4000000, 100000))
        assertFalse(matchesDownload("flac", "ogg", 1600000, 0, 100000))
        assertFalse(matchesDownload("high", "flac", 16000000, 32000000, 100000))
        assertTrue(matchesDownload("high", "flac", 32000000, 32000000, 100000))
    }

    @Test fun locateExactTrackBeforeMatchingDownloadedCopies() {
        val song = Song("原曲", "歌手", hash = "A", mix = "12")
        val local = song.copy(local = "content://music/123")
        assertEquals(1, listOf(local, song).playingIndex(song))
        assertEquals(0, listOf(song).playingIndex(local))
        assertEquals(-1, listOf(song).playingIndex(null))
    }

    class MediaProvider : ContentProvider() {
        lateinit var file: File
        var published = false
        override fun onCreate() = true
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            file = File(requireNotNull(context).cacheDir, values!!.getAsString("_display_name"))
            return ContentUris.withAppendedId(uri, 42)
        }
        override fun openFile(uri: Uri, mode: String) = ParcelFileDescriptor.open(file,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE)
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
            published = values?.getAsInteger("is_pending") == 0
            return 1
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
        override fun getType(uri: Uri) = "audio/flac"
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    }
    @Test fun processorFlushesPartialStereoBlock() {
        val processor = ImpulseProcessor()
        processor.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(
            48000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.selected = Impulse("test", 48000, arrayOf(floatArrayOf(.5f)))
        processor.mix = 1f
        val input = java.nio.ByteBuffer.allocateDirect(4100).order(java.nio.ByteOrder.nativeOrder())
        repeat(1025) { input.putShort(1000).putShort(-500) }
        input.flip()
        processor.queueInput(input)
        val first = processor.output
        assertEquals(4096, first.remaining())
        assertEquals(500, first.short.toInt())
        assertEquals(-250, first.short.toInt())
        processor.queueEndOfStream()
        val last = processor.output
        assertEquals(4, last.remaining())
        assertEquals(500, last.short.toInt())
        assertEquals(-250, last.short.toInt())
    }

    @Test fun fullAudioOnlyAndLocalPersistence() = runBlocking {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        try {
            val service = controller.get()
            val provider = Robolectric.buildContentProvider(MediaProvider::class.java).create("media").get()
            val bytes = "fLaC".toByteArray() + ByteArray(1024)
            var calls = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                calls++
                if (calls == 2) {
                    assertEquals("http://fs.kugou.com/2", chain.request().url.toString())
                    assertNull(chain.request().header("Cookie"))
                    assertNull(chain.request().header("Authorization"))
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(if (calls == 1) 200 else 206).message("OK")
                    .header("Content-Range", "bytes 0-1027/1028")
                    .body(if (calls == 1) "<html>invalid</html>".toResponseBody() else bytes.toResponseBody())
                    .build()
            }.build()
            val downloads = MusicDownloads(service, this, client)
            val song = Song("A/B", "歌手", hash = "ABC", ms = 123000)
            val routes = AudioRoutes(listOf("https://audio.invalid/1"), listOf("http://fs.kugou.com/2"))
            assertTrue(runCatching { downloads.save(song, null, routes.copy(preview = true)) }.exceptionOrNull() is MusicError)
            assertEquals(0, calls)
            val uri = downloads.save(song, null, routes)
            assertEquals(2, calls)
            assertTrue(provider.published)
            val file = provider.file
            assertTrue(file.name.endsWith(".flac"))
            assertArrayEquals(bytes, file.readBytes())
            service.library.addDownload(song, uri)
            service.library.addDownload(song, uri)
            val restored = service.library.load("local").single()
            assertEquals(uri.toString(), restored.local)
            assertEquals(song.title, restored.title)
            assertEquals(song.ms, restored.ms)
        } finally {
            controller.destroy()
        }
    }
}
