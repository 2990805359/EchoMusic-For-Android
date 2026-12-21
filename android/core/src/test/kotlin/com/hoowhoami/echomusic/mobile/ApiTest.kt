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
    fun profileUsesReadOnlyRequests() = runBlocking {
        val paths = mutableListOf<String>()
        val api = KuGou(bundle, install, { obj("userid" to "17", "token" to "sample") }) { request ->
            paths.add(request.text("url"))
            val body = JSONObject(request.getString("data"))
            assertEquals(17, body.getInt("userid"))
            assertFalse(body.has("diff_sec"))
            assertTrue(body.getString("p").isNotBlank())
            obj("data" to obj("status" to 1), "headers" to JSONObject())
        }
        api.call("user_detail")
        api.call("user_grade_info")
        assertEquals(listOf("/v3/get_my_info", "/v2/get_grade_info"), paths)
    }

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
    fun rewardRequestsUseConceptApi() = runBlocking {
        val paths = mutableListOf<String>()
        val api = KuGou(bundle, install, { JSONObject() }) { request ->
            val path = request.text("url")
            paths.add(path)
            assertEquals("POST", request.text("method").uppercase())
            if (path.endsWith("receive_vip_listen_song")) {
                assertEquals(90139, request.child("params").getInt("source_id"))
                assertEquals("2026-12-17", request.child("params").getString("receive_day"))
            } else if (path.endsWith("/listen_song")) assertTrue(request.get("data").toString().contains("45678"))
            obj("data" to obj("status" to 1), "headers" to JSONObject())
        }
        api.call("youth_day_vip", obj("receive_day" to "2026-12-17"))
        api.call("youth_listen_song", obj("mixsongid" to 45678))
        api.call("youth_day_vip_upgrade", obj("userid" to "123"))
        assertEquals(listOf("/youth/v1/recharge/receive_vip_listen_song", "/youth/v2/report/listen_song",
            "/youth/v1/listen_song/upgrade_vip_reward"), paths)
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
    fun publicEffects() {
        assumeTrue(System.getProperty("live") == "true")
        val api = KuGou(bundle, install, { JSONObject() })
        runBlocking {
            val page = obj("page" to 1, "pagesize" to 30)
            val market = api.call("get_model", obj("page" to 1, "pagesize" to 30, "sort" to 2))
                .getJSONArray("data").objects()
            val descriptions = market.count { it.text("intro").isNotBlank() }
            println("Market descriptions: $descriptions of ${market.size}")
            assertTrue(descriptions > 0)
            val artists = api.call("effects_artist", page).getJSONArray("data")
            assertTrue(artists.getJSONObject(0).text("name").isNotEmpty())
            val brands = api.call("effects_brand", page).getJSONObject("data").getJSONArray("list")
            val id = brands.getJSONObject(0).getInt("brand_id")
            val models = api.call("effects_brand_detail", page.put("brand_id", id))
                .getJSONObject("data").getJSONArray("list")
            assertTrue(models.getJSONObject(0).getJSONObject("sound").getLong("id") > 0)
            val common = api.call("effects_match").getJSONObject("data").getJSONObject("common")
            assertTrue(common.getJSONObject("sound").getLong("id") > 0)
            println("Effects: artists=${artists.length()}, brands=${brands.length()}, models=${models.length()}, common=ok")
        }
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
