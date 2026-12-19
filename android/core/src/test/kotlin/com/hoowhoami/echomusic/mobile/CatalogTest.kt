package com.hoowhoami.echomusic.mobile

import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    @Test
    fun songBadgesSurviveCacheAndDistinguishPaidTracks() {
        fun song(fields: String) = Song.parse(JSONObject("""{"hash":"abc",$fields}"""))!!
        val vip = song(""""Privilege":10,"PayType":3,"HQ":{"Hash":"abc"},"Res":{"Hash":"def"}""")
        assertTrue(vip.vip)
        assertEquals("Hi-Res", vip.quality)
        assertEquals(vip, decodeSongs(listOf(vip).encode()).single())
        assertFalse(song(""""privilege":10,"pay_type":2""").vip)
        assertEquals("SQ", song(""""relate_goods":[{"quality":"320"},{"level":5}]""").quality)
        assertEquals("HQ", song(""""trans_param":{"qualitymap":{"bits":"0010"}}""").quality)
        assertEquals("", Song.restore(obj("title" to "old")).quality)
    }

    @Test
    fun yrcUsesAbsoluteTimes() {
        val line = Lyrics.parse("[2340,1200](2340,600,0)风(2940,600,0)起").single()
        assertEquals("风起", line.text)
        assertEquals(2940L, line.words.last().at)
    }

    @Test
    fun collectionProgressTracksIds() {
        val first = Song("旧歌", "乐队", hash = "abc")
        val second = Song("新歌", "歌手", hash = "def", ms = 40000)
        val saved = "15234|${second.id}"
        assertEquals(1 to 15234L, resumePoint(saved, listOf(first, second)))
        assertEquals(0 to 15234L, resumePoint(saved, listOf(second, first)))
        assertNull(resumePoint(saved, listOf(first)))
        assertEquals(0 to 0L, resumePoint("40000|${second.id}", listOf(second)))
        assertNotEquals(Entry("甲", "album", "1").resumeKey(), Entry("乙", "artist", "1").resumeKey())
    }

    @Test
    fun sharePublicResources() {
        assertEquals("235", playlistId(Entry("歌单", "playlist", "235").shareLink()!!))
        assertNull(Entry("我的歌单", "playlistLocal", "235").shareLink())
        assertNull(Entry("", "mine", "123").shareLink())
        assertNull(Entry("", "album", "a&b").shareLink())
    }

    @Test
    fun playlistLinks() {
        assertEquals(
            "1234",
            playlistId("https://hoowhoami.github.io/EchoMusic/share/?type=playlist&id=1234"),
        )
        assertEquals("ab12", playlistId("echomusic://playlist/ab12"))
        assertEquals("1223", playlistId("https://www.kugou.com/list?gid=1223"))
        assertNull(playlistId("https://example.org/list?gid=123"))
    }

    @Test
    fun searchAndPlaylistUseOneIdentity() {
        val fromSearch =
            Song.parse(
                obj(
                    "FileHash" to "ABC",
                    "SongName" to "<em>回</em>声",
                    "SingerName" to "甲",
                    "MixSongID" to 9876,
                    "Duration" to 201,
                    "Image" to "http://c1.kgimg.com/{size}/f.jpg",
                )
            )!!
        val fromList =
            Song.parse(
                obj(
                    "filename" to "甲 - 回声.mp3",
                    "hash" to "abc",
                    "mixsongid" to 9876,
                    "timelength" to 201000,
                )
            )!!
        val fromRadio =
            Song.parse(obj("songname" to "回声", "hash_128" to "abc", "time_length" to 201))!!
        assertEquals("回声", fromSearch.title)
        assertEquals("回声", fromList.title)
        assertEquals(fromList.id, fromSearch.id)
        assertEquals(201000L, fromRadio.ms)
        assertEquals(fromSearch.ms, fromList.ms)
        assertEquals("https://imge.kugou.com/400/f.jpg", fromSearch.cover)
    }

    @Test
    fun queueRoundTrip() {
        val tracks =
            listOf(
                Song("本地", "乐队", local = "content://music/audio/33", ms = 104000),
                Song(
                    "🔊",
                    "Echo",
                    hash = "ab34",
                    mix = "2",
                    albumId = "8",
                    mv = "video",
                    quality = "HQ",
                ),
            )
        assertEquals(tracks, decodeSongs(tracks.encode()))
        assertEquals(emptyList<Song>(), decodeSongs("invalid"))
        assertEquals("1:00:00", time(3600000L))
    }

    @Test
    fun krcWithTranslation() {
        val data =
            obj(
                "content" to
                    JSONArray()
                        .put(
                            obj(
                                "type" to 1,
                                "lyricContent" to JSONArray().put(JSONArray().put("再见")),
                            )
                        )
            )
        val meta = Base64.getEncoder().encodeToString(data.toString().toByteArray())
        val row = Lyrics.parse("[language:$meta]\n[500,1200]<0,300,0>Good<300,900,0>bye").single()
        assertEquals("Goodbye", row.text)
        assertEquals("再见", row.translation)
        assertEquals(800L, row.words[1].at)
    }

    @Test
    fun lrcRepeatedEnhancedAndTranslation() {
        val rows =
            Lyrics.parse(
                "[00:01.00][00:05.00]<00:01.00>Hello <00:01.50>world<00:02.00>\n[00:01.00]你好"
            )
        assertEquals(2, rows.size)
        assertEquals("你好", rows.first().translation)
        assertEquals(5500L, rows.last().words.last().at)
        assertEquals("Hello world", rows.last().text)
    }

    @Test
    fun playbackNeverSkipsAuthorization() {
        val calls = mutableListOf<String>()
        val client =
            object : KuGou({ "" }, "", { JSONObject() }) {
                override suspend fun call(module: String, args: JSONObject): JSONObject {
                    calls += module
                    return obj("status" to 0)
                }
            }
        assertThrows(MusicError::class.java) {
            runBlocking { client.stream(Song("线上", "歌手", "A"), "128") }
        }
        assertEquals(listOf("user_verify"), calls)
        val local = Song("本地", "歌手", local = "content://audio/42")
        assertEquals(local.local, runBlocking { client.stream(local, "128") })
        assertEquals(1, calls.size)
        assertTrue(obj("url" to "file:///data").audioUrl().isBlank())
    }

    @Test
    fun playbackAndCloudResponseFormats() {
        assertEquals(
            "https://media.example.org/audio",
            obj("url" to JSONArray().put("http://media.example.org/audio")).audioUrl(),
        )
        assertEquals(
            "https://media.example.org/audio",
            obj("data" to obj("url" to "https://media.example.org/audio")).audioUrl(),
        )
    }
}
