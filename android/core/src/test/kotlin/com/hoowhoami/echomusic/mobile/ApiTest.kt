package com.hoowhoami.echomusic.mobile

import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ApiTest {
    private val bundle = { File("../app/src/main/assets/music-api.js").readText() }
    private val install = UUID.randomUUID().toString().replace("-", "")

    @Test
    fun bundledApi() = runBlocking {
        val api =
            KuGou(bundle, install, { JSONObject() }) { request ->
                assertEquals("夜曲🎶", request.child("params").text("keyword"))
                obj(
                    "data" to obj("status" to 1, "data" to obj("text" to "🎵回声🎵")),
                    "headers" to JSONObject(),
                )
            }
        val response = api.call("search", obj("keywords" to "夜曲🎶"))
        assertEquals("🎵回声🎵", response.child("data").text("text"))
    }

    @Test
    fun apiHonorsAccessRefusal() {
        val api =
            KuGou(bundle, install, { JSONObject() }) {
                obj("data" to obj("status" to 0, "error_code" to 35002), "headers" to JSONObject())
            }
        assertThrows(MusicError::class.java) { runBlocking { api.call("user_verify") } }
    }

    @Test
    fun publicCatalogue() {
        assumeTrue(System.getProperty("live") == "true")
        val api = KuGou(bundle, install, { JSONObject() })
        runBlocking {
            val first = api.call("search", obj("keywords" to "稻香")).tracks().first()
            assertTrue(first.mix.isNotEmpty())
            assertTrue(first.title.contains("稻香"))
            val rank = api.call("rank_list").rows().firstNotNullOf { it.entry("rank") }
            val list = api.call("top_playlist").rows().firstNotNullOf { it.entry("playlist") }
            for ((module, params) in
                listOf(
                    "rank_audio" to obj("rankid" to rank.id),
                    "playlist_track_all" to obj("id" to list.id),
                    "everyday_style_recommend" to JSONObject(),
                    "everyday_recommend" to JSONObject(),
                    "top_song" to JSONObject(),
                    "personal_fm" to JSONObject(),
                    "album_songs" to obj("id" to first.albumId),
                    "artist_audios_new" to obj("id" to first.singerId),
                )) {
                val tracks = api.call(module, params).tracks()
                println("$module — ${tracks.size} tracks")
                assertTrue(module, tracks.isNotEmpty())
                assertTrue("$module duration", tracks.any { it.ms > 1000 })
            }
            for ((type, kind) in
                listOf("author" to "artist", "special" to "playlist", "mv" to "mv")) {
                val rows = api.call("search", obj("type" to type, "keywords" to "周杰伦")).rows()
                assertTrue(type, rows.any { it.entry(kind) != null })
            }
            assertTrue(api.albums("周杰伦", 1).rows().any { it.entry("album") != null })
            assertTrue(api.call("comment_music", obj("mixsongid" to first.mix)).rows().isNotEmpty())
            assertTrue(Lyrics.parse(api.lyric(first)).isNotEmpty())
        }
    }
}
