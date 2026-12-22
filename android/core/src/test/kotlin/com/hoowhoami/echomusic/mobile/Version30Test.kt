package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Version30Test {
    private fun fake(action: (String, JSONObject) -> JSONObject) = object : KuGou({ "" }, "", { obj() }) {
        override suspend fun call(module: String, args: JSONObject) = action(module, args)
    }

    @Test fun listParsing() {
        val song = Song("雨爱（司风版）", "时年先生", "h")
        assertEquals(song, matchImport("时年先生 - 雨爱(司风版)", listOf(song)))
        assertNull(matchImport("雨爱", listOf(song)))
        assertEquals(listOf("雨爱", "夜曲"), importNames("1. 雨爱\n夜曲\n夜曲"))
        assertEquals("网易云音乐", platformName(importLink("分享歌单 https://music.163.com/playlist?id=123，点击查看")))
    }

    @Test fun repliesShareThreadButHaveUniqueIds() = runBlocking {
        val api = fake { module, args ->
            assertEquals("comment_floor", module)
            assertEquals("root", args.text("tid"))
            assertEquals("child", args.text("special_id"))
            obj("data" to obj("comments_num" to 2, "list" to JSONArray(listOf(
                obj("tid" to "root", "pid" to 1), obj("tid" to "root", "pid" to 2)))))
        }
        assertEquals(2, api.nextBatch(Entry("", "replies", "123", "root", "child"), PagedResults()).count)
    }

    @Test fun highResolutionMetadata() = runBlocking {
        val api = fake { _, _ ->
            obj("status" to 1, "data" to JSONArray().put(obj("hash" to "A", "relate_goods" to
                JSONArray().put(obj("level" to 6, "quality" to "res", "hash" to "B", "info" to obj("filesize" to 67108864))))))
        }
        val high = api.qualitiesFor(Song("", "", "a")).getValue("high")
        assertEquals("B", high.text("hash"))
        assertEquals("64.0M", high.text("size_text"))
    }

    @Test fun chartAudioAndSearchMetadataSurvivePersistence() = runBlocking {
        val api = fake { module, args ->
            assertEquals("rank_audio", module)
            assertEquals("11", args.text("rankid"))
            obj("data" to obj("list" to JSONArray().put(obj("audio_info" to
                obj("hash_128" to "normal", "hash_high" to "high", "filesize_high" to 1234,
                    "audio_name" to "测试歌曲")))))
        }
        val track = api.nextBatch(Entry("榜单", "rank", "11"), PagedResults()).songs.single()
        assertEquals("测试歌曲", track.title)
        assertEquals("high", Song.restore(track.json()).highHash)
        assertEquals(1234L, Song.restore(track.json()).highBytes)
    }

    @Test fun screenshotTaskUsesSameSerial() = runBlocking {
        val api = fake { module, args ->
            assertEquals("import_playlist", module)
            assertEquals("12345", args.text("task_sn"))
            if (args.text("operation") == "submit_img") obj("status" to 1)
            else {
                assertEquals(1, args.getInt("task_type"))
                assertEquals(42, args.getInt("listid"))
                obj("data" to obj("id" to 9))
            }
        }
        api.submitScreenshot("12345", "encoded")
        assertEquals(9L, api.startScreenshotImport("12345", Entry("新歌单", "mine", "42")))
    }
}
