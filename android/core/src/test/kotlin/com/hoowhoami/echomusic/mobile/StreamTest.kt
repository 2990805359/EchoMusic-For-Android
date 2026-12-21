package com.hoowhoami.echomusic.mobile

import java.io.File
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class StreamTest {
    private fun fake(transport: (JSONObject) -> JSONObject) =
        KuGou(
            { File("../app/src/main/assets/music-api.js").readText() },
            "0123456789abcdef0123456789abcdef",
            { obj() },
        ) {
            obj("headers" to obj(), "data" to transport(it))
        }

    private val track = Song("test", "test", hash = "abc", mix = "23", albumId = "14")

    @Test
    fun authorizedPlaybackWithBackups() {
        val stages = mutableListOf<String>()
        val api = fake { request ->
            val path = request.text("url")
            stages.add(path)
            when (path) {
                "/v1/user_verify" -> obj("status" to 1, "data" to obj("auth" to "test1"))
                "/v1/authorization" -> {
                    assertEquals("23", request.child("params").text("album_audio_id"))
                    assertEquals("test1", request.child("params").text("authorization"))
                    obj("status" to 1, "data" to obj("auth" to "test2", "open_time" to 123))
                }
                "/tracker/v5/url" -> {
                    assertEquals("test2", request.child("params").text("auth"))
                    obj(
                        "status" to 1,
                        "url" to JSONArray().put("").put("http://primary.example/audio?path=a%2Fb"),
                        "backupUrl" to
                            JSONArray()
                                .put("https://secondary.example/audio")
                                .put("https://secondary.example/audio"),
                    )
                }
                else -> error("unexpected request")
            }
        }
        assertEquals(
            listOf("https://secondary.example/audio", "https://primary.example/audio?path=a%2Fb"),
            runBlocking { api.streams(track, "128") },
        )
        assertEquals(3, stages.size)
    }

    private fun restricted(free: Boolean, sample: Boolean) = fake { req ->
        when (req.text("url")) {
            "/v1/user_verify" -> obj("status" to 1, "data" to obj("auth" to "account"))
            "/v1/authorization" -> obj("status" to 1, "data" to obj("auth" to "track", "open_time" to 99))
            "/tracker/v5/url" ->
                if (free && req.child("params").text("quality") == "128")
                    obj("status" to 1, "url" to "https://test.example/standard")
                else obj("status" to 2, "url" to "https://test.example/denied")
            "/v5/url" -> {
                assertEquals(1, req.child("params").getInt("IsFreePart"))
                assertFalse(req.child("params").has("auth"))
                obj("status" to if (sample) 1 else 2, "url" to "https://test.example/clip")
            }
            else -> throw AssertionError("unexpected request")
        }
    }

    @Test fun songEffectsUseMagicQualityOnlyForPlayback() = runBlocking {
        val requests = mutableListOf<String>()
        val api = fake { req ->
            when (req.text("url")) {
                "/v1/user_verify" -> obj("status" to 1, "data" to obj("auth" to "test"))
                "/v1/authorization" -> obj("status" to 1, "data" to obj("auth" to "grant", "open_time" to 4))
                "/tracker/v5/url" -> {
                    requests.add(req.child("params").text("quality"))
                    obj("status" to 1, "url" to "http://fs.kugou.com/file")
                }
                else -> error("unexpected call")
            }
        }
        assertEquals("vocal", api.playbackRoutes(track, "320", effect = "vocal").effect)
        assertEquals("none", api.playbackRoutes(track, "flac", download = true, effect = "dj").effect)
        assertEquals(listOf("magic_acappella", "flac"), requests)
        assertEquals("none", restricted(true, false).playbackRoutes(track, "128", effect = "dj").effect)
    }

    @Test fun highQualityFallsBackToStandard() = runBlocking {
        val route = restricted(true, false).playbackRoutes(track, "flac")
        assertEquals("128", route.fallbackQuality)
        assertFalse(route.preview)
        assertEquals(listOf("https://test.example/standard"), route.secure)
    }

    @Test fun unavailableQualityTriesHighestLowerOrExplicitChoice() = runBlocking {
        val attempts = mutableListOf<String>()
        val api = fake { req ->
            when (req.text("url")) {
                "/v1/user_verify" -> obj("status" to 1, "data" to obj("auth" to "account"))
                "/v1/authorization" -> obj("status" to 1, "data" to obj("auth" to "track", "open_time" to 99))
                "/tracker/v5/url" -> {
                    val level = req.child("params").text("quality")
                    attempts += level
                    if (level == "high") obj("status" to 1)
                    else obj("status" to 1, "url" to "https://test.example/$level")
                }
                else -> error("unexpected request")
            }
        }
        assertEquals("flac", api.playbackRoutes(track, "high").fallbackQuality)
        assertEquals(listOf("high", "flac"), attempts)
        attempts.clear()
        assertEquals("320", api.playbackRoutes(track, "high", download = true, fallback = "320").fallbackQuality)
        assertEquals(listOf("high", "320"), attempts)
    }

    @Test fun downloadUsesSelectedHashAndRejectsSilentDowngrade() = runBlocking {
        val options = mapOf("320" to obj("hash" to "hq"), "flac" to obj("hash" to "sq"))
        val api = fake { req ->
            val params = req.child("params")
            when (req.text("url")) {
                "/v1/user_verify" -> obj("status" to 1, "data" to obj("auth" to "account"))
                "/v1/authorization" -> obj("status" to 1, "data" to obj("auth" to "track", "open_time" to 99))
                "/tracker/v5/url" -> {
                    val level = params.text("quality")
                    assertEquals(options[level]?.text("hash"), params.text("hash"))
                    obj("status" to 1, "quality" to if (level == "flac") "128" else level,
                        "url" to "https://test.example/$level")
                }
                else -> error("unexpected request")
            }
        }
        val route = api.playbackRoutes(track, "flac", download = true, downloadOptions = options)
        assertEquals("320", route.fallbackQuality)
        assertEquals(listOf("https://test.example/320"), route.secure)
        assertThrows(MusicError::class.java) {
            runBlocking { api.playbackRoutes(track, "flac", download = true, fallback = "off", downloadOptions = options) }
        }
        Unit
    }

    @Test fun releaseYearAndDownloadLevelSurvivePersistence() {
        val song = Song.parse(obj("hash" to "abc", "songname" to "Test", "publish_date" to "2017-05-12"))!!
        assertEquals("2017", song.year)
        assertEquals("2021", releaseYear("1609459200000"))
        assertEquals("", releaseYear("0000-00-00"))
        val saved = song.copy(downloadedLevel = "flac")
        assertEquals(saved, Song.restore(saved.json()))
        assertEquals("", Song.restore(obj("title" to "legacy")).year)
    }

    @Test fun qualityPreferences() {
        assertEquals(listOf("high", "flac", "320", "128"), qualityOrder("high", "auto"))
        assertEquals(listOf("320", "128"), qualityOrder("320", "auto"))
        assertEquals(listOf("high", "128"), qualityOrder("high", "128"))
        assertEquals(listOf("flac", "high", "320", "128"), qualityOrder("flac", "high"))
        assertEquals(listOf("320", "128"), qualityOrder("320", "320"))
    }

    @Test fun downloadsUseAuthorizedFallbackButNeverSaveClips() {
        val route = runBlocking { restricted(true, true).playbackRoutes(track, "flac", download = true) }
        assertEquals("128", route.fallbackQuality)
        assertEquals(listOf("https://test.example/standard"), route.secure)
        assertThrows(MusicError::class.java) {
            runBlocking { restricted(false, true).playbackRoutes(track, "128", download = true) }
        }
    }

    @Test fun onlyAuthorizedPreview() = runBlocking {
        val route = restricted(false, true).playbackRoutes(track, "128")
        assertTrue(route.preview)
        assertEquals(listOf("https://test.example/clip"), route.secure)
    }

    @Test fun noClip() {
        val error = assertThrows(MusicError::class.java) {
            runBlocking { restricted(false, false).playbackRoutes(track, "128") }
        }
        assertTrue(error.rights)
    }

    @Test
    fun rejectsInvalidOrDeniedUrls() {
        assertTrue(obj("status" to 3, "url" to "https://deny.example/audio").audioUrls().isEmpty())
        val payload =
            obj(
                "info" to
                    obj(
                        "playUrl" to "file:///anything",
                        "backupUrls" to
                            JSONArray()
                                .put("https://invalid:bad@cdn.example/a")
                                .put("https://ok.example/song"),
                    )
            )
        assertEquals(listOf("https://ok.example/song"), payload.audioUrls())
    }

    @Test
    fun refusesWithoutTrackAuthorization() {
        var calls = 0
        val api = fake {
            if (++calls == 1) obj("status" to 1, "data" to obj("auth" to "test"))
            else obj("status" to 0, "error_code" to 20018)
        }
        val error =
            assertThrows(MusicError::class.java) { runBlocking { api.stream(track, "128") } }
        assertTrue(error.message.orEmpty().contains("歌曲授权"))
        assertEquals(20018, error.code)
        assertEquals(2, calls)
    }

    @Test
    fun smsUsesHttpsAndNeverEchoesTransportErrors() {
        for (problem in
            listOf(
                UnknownHostException("PRIVATE") to "域名解析",
                SSLHandshakeException("PRIVATE") to "HTTPS",
            )) {
            var requests = 0
            val api = fake {
                requests++
                assertEquals("https://login-user.kugou.com", it.text("baseURL"))
                throw problem.first
            }
            val error =
                assertThrows(MusicError::class.java) { runBlocking { api.sendCode("13900000000") } }
            assertTrue(error.message.orEmpty().contains(problem.second))
            assertFalse(error.message.orEmpty().contains("PRIVATE"))
            assertEquals(1, requests)
        }
    }

    @Test
    fun mediaProtocolIsScopedAndOptIn() {
        val original = "http://fs.example.kugou.com/audio/song.mp3?key=a%2Fb&n=42"
        val secure = "https://webfs.kugou.com/audio/song.mp3"
        val routes = obj("url" to original, "backupUrl" to secure).audioRoutes()
        assertEquals(listOf(secure, original.replace("http:", "https:")), routes.candidates(false))
        assertEquals(
            listOf(secure, original, original.replace("http:", "https:")),
            routes.candidates(true),
        )
        for (bad in
            listOf(
                "https://fs.kugou.com/song",
                "http://notkugou.com/song",
                "http://fs.kugou.com.evil.org/song",
                "http://fs.kugou.com:8080/song",
                "http://fs.kugou.com/song?token=secret",
                "http://gateway.kugou.com/song",
                "http://127.0.0.1/file",
                "http://u:p@fs.kugou.com/song",
            )) {
            assertTrue(obj("url" to bad).audioRoutes().originalHttp.isEmpty())
        }
    }
}
