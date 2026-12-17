package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SearchTest {
    @Test fun cleanGroupedTips() {
        fun group(label: String, vararg words: String) = obj(
            "LableName" to label,
            "RecordDatas" to JSONArray(words.map { obj("HintInfo" to it) })
        )
        val tips = obj("data" to JSONArray(listOf(
            group("歌手", "<em>陈</em>柏宇", "陈奕迅"),
            group("MV", "视频"),
            group("歌曲", "陈柏宇", "  ", "陈年"),
        )))
        assertEquals(listOf("陈柏宇", "陈奕迅", "陈年"), tips.suggestions())
    }

    @Test fun pagedCataloguesUseRawOffsetsAndStopAtTotal() = runBlocking {
        for ((kind, expected) in mapOf(
            "rank" to "rank_audio", "playlists" to "top_playlist", "playlist" to "playlist_track_all",
            "mine" to "playlist_track_all_new", "artist" to "artist_audios_new", "album" to "album_songs",
            "cloud" to "user_cloud", "releases" to "top_song", "comments" to "comment_music",
            "replies" to "comment_floor", "result" to "search",
        )) {
            val requests = mutableListOf<Pair<Int, Int>>()
            val api = object : KuGou({ "" }, "", { JSONObject() }) {
                override suspend fun call(module: String, args: JSONObject): JSONObject {
                    assertEquals(expected, module)
                    val page = args.getInt("page")
                    val size = args.getInt("pagesize")
                    requests.add(page to size)
                    val rows = JSONArray(((page - 1) * size + 1..page * size).map {
                        obj("id" to it, "name" to "歌单$it", "content" to "评论$it",
                            "SongName" to "歌$it", "FileHash" to "hash$it")
                    })
                    val data = obj("list" to rows, "total" to 60)
                    if (kind == "comments") data.put("hot_list", JSONArray().put(obj("id" to 1)))
                    return obj("data" to data)
                }
            }
            val e = Entry("测试", kind, if (kind == "result") "special" else "123")
            val first = api.nextBatch(e, PagedResults())
            assertEquals(kind, 50, first.count)
            assertTrue(kind, first.more)
            val second = api.nextBatch(e, first)
            assertEquals(kind, 60, second.count)
            assertFalse(kind, second.more)
            assertEquals(kind, listOf(1 to 50, 6 to 10), requests)
        }
    }

    @Test fun pageBoundaryAndDuplicates() = runBlocking {
        val requests = mutableListOf<Pair<Int, Int>>()
        val api = object : KuGou({ "" }, "", { JSONObject() }) {
            override suspend fun call(module: String, args: JSONObject): JSONObject {
                val page = args.getInt("page")
                requests.add(page to args.getInt("pagesize"))
                val range = when (page) {
                    1 -> 1..50
                    6 -> 50..59
                    else -> 60..62
                }
                return obj("data" to obj("lists" to JSONArray(range.map {
                    obj("SongName" to "歌$it", "FileHash" to "hash$it")
                })))
            }
        }
        val query = Entry("陈", "result", "song")
        val first = api.nextBatch(query, PagedResults())
        assertEquals(50, first.count)
        assertTrue(first.more)
        val second = api.nextBatch(query, first)
        assertEquals(59, second.count)
        assertTrue(second.more)
        val last = api.nextBatch(query, second)
        assertEquals(62, last.count)
        assertFalse(last.more)
        assertEquals(listOf(1 to 50, 6 to 10, 7 to 10), requests)
    }
}
