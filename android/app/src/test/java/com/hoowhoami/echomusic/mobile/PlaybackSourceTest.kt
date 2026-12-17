package com.hoowhoami.echomusic.mobile

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackSourceTest {
    @Test
    fun publicAudioOverHttps() {
        org.junit.Assume.assumeTrue(System.getProperty("mediaLive") == "true")
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val ok =
                pool.submit<Boolean> {
                    val client = OkHttpClient.Builder().followSslRedirects(false).build()
                    val upstream =
                        DefaultDataSource.Factory(
                                RuntimeEnvironment.getApplication(),
                                OkHttpDataSource.Factory(client),
                            )
                            .createDataSource()
                    val source =
                        PlaybackSource(upstream) {
                            listOf("https://storage.googleapis.com/exoplayer-test-media-0/play.mp3")
                        }
                    val extractor = androidx.media3.extractor.mp3.Mp3Extractor()
                    try {
                        val length = source.open(DataSpec(Uri.parse("echo://music/test")))
                        val input =
                            androidx.media3.extractor.DefaultExtractorInput(source, 0L, length)
                        extractor.sniff(input) && source.uri?.scheme == "https"
                    } finally {
                        extractor.release()
                        source.close()
                    }
                }
            assertTrue(ok.get(45, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun httpFailoverAndResume() {
        val song = Song("测试", "Echo", hash = "abc", mix = "321")
        val media = Uri.Builder().scheme("echo").authority("music").appendPath(song.id).build()
        val bytes = ByteArray(4096) { it.toByte() }
        val requests = mutableListOf<String>()
        // Real Media3 HTTP data source with an in-memory origin. No account or external traffic.
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    requests.add(req.url.host)
                    val response =
                        Response.Builder().protocol(Protocol.HTTP_1_1).request(req).message("test")
                    val range = req.header("Range")
                    val position = range?.removePrefix("bytes=")?.substringBefore("-")?.toInt() ?: 0
                    val content = bytes.copyOfRange(position, bytes.size)
                    val code =
                        if (req.url.host == "first.example") 503 else if (position > 0) 206 else 200
                    if (req.url.host == "third.example") assertEquals("bytes=152-", range)
                    response
                        .code(code)
                        .body(content.toResponseBody("audio/wav".toMediaType()))
                        .build()
                }
                .build()
        val factory =
            DefaultDataSource.Factory(
                RuntimeEnvironment.getApplication(),
                OkHttpDataSource.Factory(client),
            )
        val delegate = factory.createDataSource()
        val flaky =
            object : DataSource by delegate {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (requests.size == 2 && offsetRead) throw IOException("connection lost")
                    offsetRead = true
                    return delegate.read(buffer, offset, length)
                }

                var offsetRead = false
            }
        val source =
            PlaybackSource(flaky) {
                assertEquals(song.id, it.lastPathSegment)
                listOf(
                    "https://first.example/file",
                    "https://second.example/file",
                    "https://third.example/file",
                )
            }
        val actual = ByteArrayOutputStream()
        try {
            val size = source.open(DataSpec.Builder().setUri(media).setPosition(24).build())
            assertEquals(4072L, size)
            val chunk = ByteArray(128)
            while (true) {
                val read = source.read(chunk, 0, chunk.size)
                if (read == C.RESULT_END_OF_INPUT) break
                actual.write(chunk, 0, read)
            }
        } finally {
            source.close()
        }
        assertEquals(listOf("first.example", "second.example", "third.example"), requests)
        assertArrayEquals(bytes.copyOfRange(24, 4096), actual.toByteArray())
    }

    @Test
    fun tlsFailureCanRetryOriginalFileAfterConsent() {
        val original = "http://fs.sample.kugou.com/track.mp3?key=a%2Fb"
        val routes = obj("url" to original).audioRoutes()
        val attempts = mutableListOf<String>()
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    attempts.add(req.url.toString())
                    if (req.url.isHttps)
                        throw javax.net.ssl.SSLHandshakeException("test TLS failure")
                    assertNull(req.header("Authorization"))
                    assertNull(req.header("Cookie"))
                    Response.Builder()
                        .protocol(Protocol.HTTP_1_1)
                        .request(req)
                        .code(200)
                        .message("ok")
                        .body(byteArrayOf(9, 6, 1).toResponseBody("audio/mpeg".toMediaType()))
                        .build()
                }
                .build()
        val factory =
            DefaultDataSource.Factory(
                RuntimeEnvironment.getApplication(),
                OkHttpDataSource.Factory(client),
            )
        val spec = DataSpec(Uri.parse("echo://music/fixture"))
        val secure = PlaybackSource(factory.createDataSource()) { routes.candidates(false) }
        try {
            assertThrows(IOException::class.java) { secure.open(spec) }
        } finally {
            secure.close()
        }
        assertEquals(listOf(original.replace("http:", "https:")), attempts)
        val permitted = PlaybackSource(factory.createDataSource()) { routes.candidates(true) }
        try {
            assertEquals(3L, permitted.open(spec))
            val data = ByteArray(3)
            assertEquals(3, permitted.read(data, 0, 3))
            assertArrayEquals(byteArrayOf(9, 6, 1), data)
            assertEquals(original, attempts.last())
        } finally {
            permitted.close()
        }
    }
}
