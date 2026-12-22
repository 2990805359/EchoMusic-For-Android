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
    @Test fun cloudAndLocalMetadataNeverReplaceAudio() {
        val raw = obj("filename" to "歌手 - 歌名.flac", "hash" to "own", "audio_id" to 82, "bitrate" to 4)
        val cloud = requireNotNull(Song.parse(raw, cloud = true))
        val local = cloud.copy(local = "content://music/12", cloud = false, hash = "", cover = "embedded")
        val hit = Song("歌名", "歌手", hash = "online", mix = "900", album = "专辑", cover = "image", vip = true)
        val result = cloud.withMetadata(cloud.matchCandidate(listOf(hit.copy(artist = "同名"), hit)))
        assertEquals("image", result.cover)
        assertEquals("own", result.hash)
        assertEquals("82", result.file)
        assertEquals("SQ", result.quality)
        assertEquals(cloud.id, result.id)
        assertEquals(local.copy(album = "专辑"), local.withMetadata(hit))
        assertNull(local.matchCandidate(listOf(hit.copy(title = "歌名 (Live)"))))
        assertEquals(CloudSpace(9000000000L, 2000000000L),
            obj("max_size" to 9000000000L, "availble_size" to 7000000000L).cloudSpace())
        assertNull(obj("count" to 80).cloudSpace())
        assertNull(obj("capacity" to 300).cloudSpace()?.used)
    }

    @Test fun recordingFoldersAndTaskCancellation() {
        assertTrue(recordingPath("MIUI/sound_recorder/电话录音/a.mp3"))
        assertTrue(recordingPath("Recordings/Voice Recorder/file.m4a"))
        assertFalse(recordingPath("Music/Artist/song.flac"))
        val task = DownloadTask(Song("Song", "Artist"))
        task.cancel()
        assertTrue(runCatching { task.finish() }.isFailure)
        val done = DownloadTask(task.song)
        done.finish()
        done.cancel()
        assertFalse(done.cancelled)
    }

    @Test fun batchRemovalUsesPlaylistFileIds() = runBlocking {
        var calls = 0
        val api = object : KuGou({ "" }, "", { obj() }) {
            override suspend fun call(module: String, args: org.json.JSONObject): org.json.JSONObject {
                assertEquals("playlist_tracks_del", module)
                assertEquals("23,54", args.text("fileids"))
                assertEquals("7", args.text("listid"))
                calls++
                return obj("status" to 1)
            }
        }
        val list = Entry("歌单", "mine", "7")
        val first = Song("歌曲", "歌手", hash = "ABC", file = "23")
        val second = first.copy(file = "54", hash = "DEF")
        api.removeTracks(list, listOf(first, second))
        assertTrue(runCatching { api.removeTracks(list, listOf(first, second.copy(file = ""))) }.isFailure)
        assertTrue(runCatching { api.addTracks(list, listOf(first.copy(local = "file:///a"))) }.isFailure)
        assertEquals(1, calls)
    }

    @Test fun readsTimedId3LyricsAndIgnoresTruncatedAudio() {
        val lyric = "[00:01.20]歌词"
        val frame = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(0) + lyric.toByteArray()
        val tag = "ID3".toByteArray() + byteArrayOf(3, 0, 0, 0, 0, 0, (10 + frame.size).toByte()) +
            "USLT".toByteArray() + byteArrayOf(0, 0, 0, frame.size.toByte(), 0, 0) + frame
        assertEquals(lyric, embeddedLyrics(tag.inputStream()))
        assertNull(embeddedLyrics(tag.copyOf(15).inputStream()))
    }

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
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) =
            if (file.delete()) 1 else 0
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
            val song = Song("A/B", "歌手", hash = "ABC", ms = 123000, vip = true)
            val routes = AudioRoutes(listOf("https://audio.invalid/1"), listOf("http://fs.kugou.com/2"))
            assertTrue(runCatching { downloads.save(song, null, routes.copy(preview = true)) }.exceptionOrNull() is MusicError)
            assertEquals(0, calls)
            val cancelled = DownloadTask(song).apply { cancel() }
            val temp = File.createTempFile("test", ".part", service.cacheDir).apply { writeBytes(bytes) }
            try {
                val error = runCatching {
                    storeAudio(service, null, song, temp, requireNotNull(audioFormat(bytes)), cancelled)
                }.exceptionOrNull()
                assertTrue(error is kotlinx.coroutines.CancellationException)
                assertFalse(provider.file.exists())
                assertFalse(provider.published)
            } finally { temp.delete() }
            val uri = downloads.save(song, null, routes)
            assertEquals(2, calls)
            assertTrue(provider.published)
            val file = provider.file
            assertTrue(file.name.endsWith(".flac"))
            assertArrayEquals(bytes, file.readBytes())
            service.library.addDownload(song, uri)
            service.library.addDownload(song, uri)
            val restored = service.library.load("local").single()
            assertFalse(restored.vip)
            assertEquals(uri.toString(), restored.local)
            assertEquals(song.title, restored.title)
            assertEquals(song.ms, restored.ms)
        } finally {
            controller.destroy()
        }
    }
}
