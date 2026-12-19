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
    @Test fun fullAudioOnlyAndLocalPersistence() = runBlocking {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        try {
            val service = controller.get()
            val provider = Robolectric.buildContentProvider(MediaProvider::class.java).create("media").get()
            val bytes = "fLaC".toByteArray() + ByteArray(1024)
            var calls = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                calls++
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(if (calls == 1) "<html>invalid</html>".toResponseBody() else bytes.toResponseBody())
                    .build()
            }.build()
            val downloads = MusicDownloads(service, this, client)
            val song = Song("A/B", "歌手", hash = "ABC", ms = 123000)
            val routes = AudioRoutes(listOf("https://audio.invalid/1", "https://audio.invalid/2"), emptyList())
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
