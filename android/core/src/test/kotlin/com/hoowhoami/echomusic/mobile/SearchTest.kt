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
        val first = api.searchBatch(query, SearchResults())
        assertEquals(50, first.count)
        assertTrue(first.more)
        val second = api.searchBatch(query, first)
        assertEquals(59, second.count)
        assertTrue(second.more)
        val last = api.searchBatch(query, second)
        assertEquals(62, last.count)
        assertFalse(last.more)
        assertEquals(listOf(1 to 50, 6 to 10, 7 to 10), requests)
    }
}
