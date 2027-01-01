package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ShareLinksTest {
    private val hash = "0123456789abcdef".repeat(2)

    @Test fun publicRoundTrip() {
        val song = Song("示例", "歌手", hash, "456")
        assertEquals(SharedTarget("song", "456", hash), shareUrl("酷狗分享 ${song.publicLink()}。")?.target())
        assertNull(song.copy(cloud = true).publicLink())
        for (kind in listOf("playlist", "artist")) {
            val link = Entry("测试", kind, "123").shareLink()!!
            assertEquals(SharedTarget(kind, "123"), shareUrl(link)?.target())
        }
        assertEquals("collection_3_1_2_3", shareUrl("https://activity.kugou.com/share/?global_specialid=collection_3_1_2_3")?.target()?.id)
        assertEquals("123", shareUrl("https://m.kugou.com/?singerid=123")?.target()?.id)
        assertEquals(SharedTarget("artist", "123"), shareUrl("https://www.kugou.com/singer/info/123.html?mixsongid=55")?.target())
        assertEquals(SharedTarget("song", "55"), shareUrl("https://m.kugou.com/?singerid=123&albumAudioId=55&gid=3")?.target())
        assertEquals(SharedTarget("playlist", "123"), shareUrl("https://m.kugou.com/playlist/index.html?id=123")?.target())
        assertEquals(SharedTarget("artist", "123"), shareUrl("https://m.kugou.com/artist/index.html?id=123")?.target())
        assertNull(shareUrl("https://kugou.com.other.org/song/?hash=$hash"))
        assertNull(shareUrl("https://example.com@www.kugou.com/"))
        assertNull(shareUrl("https://www.kugou.com/song/#hash=bad")?.target())
    }

    @Test fun requestsAndSort() = runBlocking {
        val paths = mutableListOf<String>()
        val sorts = mutableListOf<Int>()
        val api = KuGou({ File("../app/src/main/assets/music-api.js").readText() },
            "0123456789abcdef".repeat(2), { obj("userid" to 12, "token" to "fixture") }) { request ->
            paths.add(request.text("url"))
            if (request.child("params").has("sort")) sorts.add(request.child("params").getInt("sort"))
            obj("data" to obj("status" to 1, "data" to JSONObject()), "headers" to JSONObject())
        }
        val artist = Entry("测试", "artist", "12")
        api.nextBatch(artist, PagedResults())
        api.nextBatch(artist.copy(artistSort = "hot"), PagedResults(offset = 50))
        assertEquals(listOf(2, 1), sorts)
        for (name in listOf("artist_detail", "artist_follow", "artist_unfollow", "user_follow"))
            api.call(name, obj("id" to 12))
        assertEquals(listOf("/kmr/v3/author", "/followservice/v3/follow_singer",
            "/followservice/v3/unfollow_singer", "/v4/follow_list"), paths.takeLast(4))
    }

    @Test fun shareMetadata() = runBlocking {
        val api = object : KuGou({ "" }, "", { JSONObject() }) {
            override suspend fun call(module: String, args: JSONObject) = obj("data" to org.json.JSONArray()
                .put(obj("base" to obj("songname" to "标题", "author_name" to "歌手", "album_audio_id" to 456),
                    "album_info" to obj("cover" to "https://imge.kugou.com/{size}/x.jpg"))))
        }
        val song = api.sharedSong(SharedTarget("song", "456", hash))
        assertEquals("标题", song.title)
        assertEquals("https://imge.kugou.com/400/x.jpg", song.cover)
        assertEquals(hash, song.hash)
    }
}
