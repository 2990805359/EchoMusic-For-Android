package com.hoowhoami.echomusic.mobile

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalView
import androidx.core.view.descendants
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class Fixture : KuGou({ "" }, "", { JSONObject() }) {
    var fail = false
    var expired = false
    var claimCode = 0
    var listenCode = 0
    var grantOnReport = false
    var noGrant = false
    var musicOnly = false
    var upgradeCode = 0
    private var granted = false
    var claimDate = ""
    var liked = false
    val calls = mutableListOf<String>()
    var pending: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    var holdPlaylist: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun call(module: String, args: JSONObject): JSONObject {
        calls.add(module)
        if (module == "artist_detail") return obj("data" to obj("author_name" to "歌手甲", "fansnums" to 12345,
            "intro" to "歌手简介", "song_count" to 91, "album_count" to 5, "mv_count" to 7))
        if (module == "artist_audios_new") return obj("data" to obj("lists" to JSONArray().put(
            obj("songname" to if (args.text("sort") == "hot") "热门作品" else "近期作品", "hash" to "abc"))))
        if (module == "user_follow") return obj("data" to obj("info" to JSONArray().put(obj("singerid" to 123))))
        if (module == "artist_unfollow" || module == "artist_follow") return obj("status" to 1)
        if (module == "krm_audio") return obj("data" to JSONArray().put(obj("base" to obj(
            "songname" to "分享单曲", "author_name" to "歌手甲", "album_audio_id" to 66))))
        if (module == "search_lyric" && args.text("hash") == "choice")
            return obj("candidates" to JSONArray().put(obj("id" to "123")).put(obj("id" to "555", "accesskey" to "fresh")))
        if (module == "lyric" && args.text("id") == "555") {
            Assert.assertEquals("fresh", args.text("accesskey"))
            return obj("decodeContent" to "[00:01.00]测试版本")
        }
        if (module == "user_verify") return obj("status" to 1, "data" to obj("auth" to "fixture"))
        if (module == "song_auth") return obj("status" to 1, "data" to obj("auth" to "fixture", "open_time" to "1"))
        if (module == "song_url_auth" && args.text("hash") == "startup")
            return if (args.text("quality") == "128") obj("status" to 1, "url" to "https://example.invalid/test")
                else obj("status" to 2)
        if (module == "privilege_lite" && args.text("hash") == "viptest") {
            val qualities = JSONArray()
            for (id in qualityNames.keys + viperNames.keys) {
                qualities.put(obj("quality" to id, "exists" to (id != "high"), "obtainable" to (id in qualityNames),
                    "require_vip_type" to if (id in viperNames) "suvip" else ""))
            }
            return obj("status" to 1, "quality_vip" to JSONArray().put(obj("hash" to "viptest", "qualities" to qualities)))
        }
        if (module == "user_detail") return obj("data" to obj("province" to "吉林省", "city" to "长春市", "gender" to 1))
        if (module == "user_grade_info") return obj("data" to obj("p_grade" to 1, "d_sec" to 30480))
        if (module == "effects_artist") return obj("status" to 1, "data" to JSONArray().put(
            obj("id" to 7, "name" to "歌手定制", "vpf" to JSONArray().put("https://fs.kugou.com/a.vpf")))
            .put(obj("id" to 8, "name" to "组合音效", "privilege" to 1, "sound" to "https://fs.kugou.com/b.irs")))
        if (module == "effects_brand") return obj("status" to 1, "data" to obj("total" to 1,
            "list" to JSONArray().put(obj("brand" to "测试品牌", "brand_id" to 12, "model_count" to 1))))
        if (module == "effects_match") return obj("status" to 1, "data" to obj("common" to
            obj("model" to "通用调音", "sound" to obj("id" to 51, "name" to "通用"))))
        if (module == "effects_brand_detail") {
            Assert.assertEquals(12, args.getInt("brand_id"))
            return obj("status" to 1, "data" to obj("list" to JSONArray().put(
                obj("model" to "测试型号", "model_id" to 98, "is_unlocked" to 0,
                    "sound" to obj("id" to 52, "name" to "调音", "sound" to "https://fs.kugou.com/test.irs")))))
        }
        if (module == "get_model") return obj("status" to 1, "data" to JSONArray().put(
            obj("id" to 4, "name" to "音乐厅", "intro" to "自然的厅堂混响", "author" to "调音师", "label" to JSONArray().put("现场"), "sound" to "http://fs.kugou.com/test.irs")))
        if (module == "playlist_detail") return obj("data" to JSONArray().put(obj("song_count" to 60)))
        if (module == "youth_day_vip_upgrade") {
            if (upgradeCode != 0) throw MusicError("升级失败", upgradeCode)
            musicOnly = false
            return obj("status" to 1)
        }
        if (musicOnly && granted && module in listOf("user_vip_detail", "youth_union_vip"))
            return obj("data" to obj("busi_vip" to JSONArray().put(
                obj("product_type" to "tvip", "is_vip" to 1, "vip_end_time" to "2099-01-01 00:00:00"))))
        if (module == "youth_day_vip") {
            claimDate = args.getString("receive_day")
            if (claimCode == 0 || claimCode == 131001) granted = true
            if (claimCode != 0) throw MusicError("领取失败", claimCode)
            return obj("status" to 1)
        }
        if (module == "youth_listen_song") return obj("status" to 1, "error_code" to listenCode)
        if (module == "playlist_tags")
            return JSONObject("""{"data":[{"tag_name":"场景","son":[{"tag_name":"学习","tag_id":"587"}]}]}""")
        if (module == "top_album")
            return JSONObject("""{"data":{"chn":[{"albumname":"新专辑","albumid":10}],"kor":[{"albumname":"韩国新碟","albumid":11}]}}""")
        if (module == "artist_lists")
            return JSONObject("""{"data":{"info":[{"title":"热门","singer":[{"singername":"热门歌手","singerid":1}]},{"title":"A","singer":[{"singername":"Alice","singerid":2}]}]}}""")
        if (module == "rank_list")
            return obj("data" to obj("list" to JSONArray().put(obj("rankid" to 5, "rankname" to "TOP500",
                "songs" to JSONArray().put(obj("songname" to "榜单预览曲目"))))))
        if (module == "top_playlist" && args.has("category_id")) {
            val title = when (args.text("category_id")) {
                "11292" -> "高清精选"
                "587" -> "学习精选"
                else -> "长歌单"
            }
            return obj("data" to obj("list" to JSONArray().put(obj("gid" to "public1", "name" to title))))
        }
        if ((module == "search" && args.optString("keywords") == "分页") ||
            module == "rank_audio" || (module == "playlist_track_all" && args.optString("id") == "public1")) {
            if (module == "playlist_track_all" && args.optInt("pagesize") > 50) holdPlaylist?.await()
            val page = args.getInt("page")
            if (page == 6 && fail) throw MusicError("续载失败")
            val rows = JSONArray()
            val size = args.getInt("pagesize")
            for (n in ((page - 1) * size + 1)..minOf(page * size, 60))
                rows.put(obj("songname" to "曲目$n", "hash" to "h$n"))
            if (module == "playlist_track_all") return obj("data" to obj("lists" to rows))
            return obj("data" to obj("lists" to rows, "total" to 60))
        }
        if (module == "search_suggest") {
            val hint = args.getString("keywords") + "柏宇"
            return obj("data" to JSONArray().put(obj("RecordDatas" to JSONArray().put(obj("HintInfo" to hint)))))
        }
        if (module == "playlist_tracks_add" || module == "playlist_tracks_del") {
            Assert.assertEquals("777", args.getString("listid"))
            if (module == "playlist_tracks_del") Assert.assertEquals("42", args.getString("fileids"))
            liked = module == "playlist_tracks_add"
            return obj("status" to 1)
        }
        if (module == "playlist_track_all_new" && args.optString("listid") == "777") {
            val list = JSONArray()
            if (liked) list.put(obj("fileid" to 42, "hash" to "ABC", "songname" to "红心测试"))
            return obj("data" to obj("info" to list))
        }
        if (module == "top_song") pending?.await()
        if (module == "playlist_track_all_new" && fail) throw MusicError("歌单读取失败")
        if (module == "youth_union_vip" && (noGrant || !granted && !(grantOnReport && "youth_listen_song" in calls)))
            return obj("data" to obj("busi_vip" to JSONArray()))
        if (module == "youth_union_vip") return obj("data" to obj("busi_vip" to JSONArray().put(
            obj("product_type" to "svip", "is_vip" to 1, "vip_end_time" to "2099-01-01 00:00:00"))))
        if (module == "user_vip_detail")
            return obj(
                "status" to 1,
                "data" to
                    obj(
                        "user_type" to 16,
                        "su_vip_begin_time" to "2025-08-08 12:00:00",
                        "su_vip_end_time" to if (expired) "2020-08-08 12:00:00" else "2029-08-08 12:00:00",
                    ),
            )
        if (module == "user_playlist") {
            if (fail) throw MusicError("同步失败")
            val rows = JSONArray()
            for ((i, title) in
                listOf("默认收藏", "城市夜色", "通勤路上", "华语经典", "轻音乐精选", "春日来信").withIndex()) {
                rows.put(
                    obj(
                        "name" to title,
                        "listid" to (100 + i),
                        "list_create_userid" to if (i < 3) 17 else 90,
                        "global_collection_id" to "gid$i",
                        "song_count" to (26 + i * 13),
                        "source" to if (i == 5) 2 else 1,
                        "list_create_listid" to (300 + i),
                    )
                )
            }
            return obj("data" to obj("info" to rows))
        }

        if (module == "captcha_sent") return obj("status" to 1)
        if (module == "login_cellphone") throw MusicError("验证码错误")
        val songs = JSONArray()
        listOf("雪夜", "回声", "远方", "海岸", "今夜", "初夏").forEachIndexed { i, title ->
            songs.put(
                obj(
                    "songname" to title,
                    "author_name" to "Echo Music",
                    "hash" to i.toString(),
                    "time_length" to 205,
                    "hash_flac" to "quality",
                )
            )
        }
        val tags =
            JSONArray()
                .put(obj("name" to "华语流行", "id" to "1", "default" to 1))
                .put(obj("name" to "粤语流行", "id" to "2"))
                .put(obj("name" to "欧美流行", "id" to "3"))
        val groups = JSONArray()
        listOf("风格", "语种", "心情", "场景").forEach { groups.put(obj("name" to it, "child" to tags)) }
        return obj("data" to obj("song_list" to songs, "tag_info" to groups))
    }
}

class TestPlaybackService : PlaybackService() {
    override fun createLibrary() =
        Library(this, Fixture(), kotlinx.coroutines.Dispatchers.Unconfined)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var view: android.view.View
    private var cleanup: () -> Unit = {}

    @After
    fun releaseSession() {
        cleanup()
    }

    @Test
    fun artistShareOpensNewestAndSorts() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.library.username = "测试"
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent { CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) } }
        compose.onNodeWithText("搜索音乐、歌手、专辑").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("https://www.kugou.com/singer/info/123.html")
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("近期作品").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("歌手简介").assertExists()
        compose.onNodeWithText("已关注", substring = true).performClick()
        compose.runOnIdle { Assert.assertTrue("artist_unfollow" in (service.library.api as Fixture).calls) }
        compose.onNodeWithText("最新").performClick()
        compose.onNodeWithText("最热").performClick()
        compose.onNodeWithText("热门作品").assertExists()
    }

    @Test
    fun songShareOpensPausedByDefault() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent { CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) } }
        compose.onNodeWithText("搜索音乐、歌手、专辑").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("https://www.kugou.com/song/#hash=0123456789abcdef0123456789abcdef&album_audio_id=66")
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.waitUntil(5000) { service.current?.title == "分享单曲" }
        compose.runOnIdle { Assert.assertFalse(service.player.playWhenReady) }
        compose.onNodeWithContentDescription("专辑封面").assertExists()
    }

    @Test
    fun diagnosticsRotateClearAndStop() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val lib = controller.get().library
        kotlinx.coroutines.runBlocking {
            Diagnostics.clear()
            Diagnostics.resize(1024)
            Diagnostics.enable(lib, true)
            repeat(70) { Diagnostics.record("测试事件 $it") }
            Diagnostics.enable(lib, false)
            Diagnostics.record("关闭后")
            val text = Diagnostics.copyText()
            Assert.assertTrue(text.toByteArray().size <= 1024)
            Assert.assertTrue("测试事件 69" in text)
            Assert.assertFalse("关闭后" in text)
            Diagnostics.clear()
            Assert.assertTrue(Diagnostics.preview().isEmpty())
        }
    }

    @Test
    fun playlistOrderSearchAndEditor() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val lib = service.library
        lib.changePlaylist("测试顺序", (1..4).map { Song("测试$it", "歌手", local = "content://music/$it") })
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent { CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) } }
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("导入").assertExists()
        compose.onNodeWithText("测试顺序").performClick()
        compose.onNodeWithContentDescription("在歌单里搜索").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("测试2")
        compose.onNodeWithText("测试1").assertDoesNotExist()
        compose.onNode(hasText("测试2") and !hasSetTextAction()).performTouchInput { longClick() }
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("已选 1").assertExists()
        compose.onNodeWithContentDescription("取消多选").performClick()
        compose.onNode(hasText("测试2") and hasClickAction() and !hasSetTextAction()).assertExists()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("测试1").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("长按拖动测试1").performTouchInput {
            down(center)
            advanceEventTime(750)
            move()
            repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(0f, height * .165f), 24) }
            up()
        }
        compose.runOnIdle { Assert.assertEquals("测试2", lib.localPlaylist("测试顺序").first().title) }
        compose.onNodeWithContentDescription("取消多选").performClick()
        compose.onNodeWithContentDescription("歌单设置").performClick()
        compose.onNodeWithText("歌曲排序").performClick()
        compose.onNodeWithText("按歌手名排序").performClick()
        compose.onNodeWithText("测试2").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("长按拖动测试2").assertDoesNotExist()
        compose.onNodeWithContentDescription("取消多选").performClick()
        compose.onNodeWithContentDescription("歌单设置").performClick()
        compose.onNodeWithText("编辑歌单").performClick()
        compose.onNodeWithText("更换封面").assertExists()
        compose.onNodeWithText("标签").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("新名称")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("新简介")
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("新简介").assertExists()
        compose.runOnIdle {
            Assert.assertEquals("新简介", lib.playlistIntro("新名称"))
            Assert.assertEquals(4, lib.localPlaylist("新名称").size)
            Assert.assertFalse("测试顺序" in lib.playlists)
        }
    }

    @Test
    fun playlistReferencesRestoreOnlyLocalAudio() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val lib = controller.get().library
        val source = Song("版本甲", "原歌手", local = "content://music/7", ms = 180000)
        val chosen = Song("版本甲", "正确歌手", hash = "choice", album = "专辑", cover = "https://imge.kugou.com/a.jpg")
        lib.rememberMatch(source, source.replaceTags(chosen))
        lib.saveLyricRef(source, obj("id" to "555", "accesskey" to "never-export"), chosen)
        lib.matchedLyrics(source).writeText("private-content")
        val text = lib.exportConfig("示例", listOf(source))
        Assert.assertFalse(text.contains("private-content") || text.contains("content:") || text.contains("never-export"))
        val rows = parseConfig(text).rows
        val missing = rows.single()
        Assert.assertTrue(missing.missing)
        Assert.assertEquals(chosen.cover, missing.cover)
        Assert.assertEquals("555", JSONObject(missing.missingRef).child("lyric").text("id"))
        lib.changePlaylist("示例", rows)
        lib.relinkPlaylists(listOf(chosen, source.copy(artist = "其他人"), source.copy(ms = 280000)))
        Assert.assertTrue(lib.localPlaylist("示例").single().missing)
        val audio = source.copy(local = "content://library/90")
        lib.relinkPlaylists(listOf(audio))
        val restored = lib.localPlaylist("示例").single()
        Assert.assertEquals(audio.local, restored.local)
        Assert.assertFalse(restored.missing)
        Assert.assertEquals(chosen.cover, restored.cover)
        Assert.assertEquals("555", JSONObject(lib.prefs.getString("restoreRef:" + audio.id, null)!!).text("id"))
        val lyrics = kotlinx.coroutines.runBlocking { lib.loadLyrics(audio) }
        Assert.assertEquals("测试版本", lyrics.single().text)
        Assert.assertFalse(lib.prefs.contains("restoreRef:" + audio.id))
        lib.markFilesMissing(setOf(audio.id))
        Assert.assertTrue(lib.localPlaylist("示例").single().missing)
        Assert.assertTrue(runCatching { parseConfig("{}") }.isFailure)
    }

    @Test
    fun legacyPlaylistReusesTheChosenLyricsOffline() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val lib = controller.get().library
        val song = Song("原曲", "歌手", local = "content://music/88")
        lib.prefs.edit().putString("lyricsMode:" + song.id, "selected").apply()
        lib.chosenLyrics(song).writeText("[00:01.00]手动选择")
        lib.matchedLyrics(song).writeText("[00:01.00]自动匹配")
        val config = parseConfig(lib.exportConfig("旧版", listOf(song)))
        lib.changePlaylist(config.name, config.rows)
        lib.relinkPlaylists(listOf(song))
        val lyrics = kotlinx.coroutines.runBlocking { lib.loadLyrics(song) }
        Assert.assertEquals("手动选择", lyrics.single().text)
        Assert.assertEquals("selected", lib.prefs.getString("lyricsMode:" + song.id, ""))
        Assert.assertFalse(lib.prefs.contains("restoreRef:" + song.id))
        Assert.assertFalse("search_lyric" in (lib.api as Fixture).calls)
    }

    @Test
    fun playlistRestoreNeverDropsAmbiguousRows() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val lib = controller.get().library
        val a = Song("标题", "歌手", album = "专辑甲", local = "content://music/1", ms = 100000)
        val b = a.copy(album = "专辑乙", local = "content://music/2")
        val config = parseConfig(lib.exportConfig("还原", listOf(a, b)))
        lib.changePlaylist(config.name, config.rows)
        lib.relinkPlaylists(listOf(a.copy(album = "其他专辑")))
        Assert.assertEquals(2, lib.localPlaylist(config.name).count { it.missing })
        lib.relinkPlaylists(listOf(a.copy(album = "")))
        Assert.assertEquals(2, lib.localPlaylist(config.name).size)
        Assert.assertTrue(lib.localPlaylist(config.name).last().missing)
        lib.relinkPlaylists(listOf(b))
        Assert.assertEquals(listOf(a.id, b.id), lib.localPlaylist(config.name).map { it.id })
    }

    @Test
    fun playlistSortingAndDownloads() {
        val a = Song("B", "赵", hash = "a", file = "22", addedAt = 22)
        val b = Song("A", "安", hash = "b", file = "11", addedAt = 11)
        val c = Song("C", "王", hash = "c", file = "33", addedAt = 33)
        val all = listOf(b, c, a)
        val custom = listOf(b.orderKey, a.orderKey)
        Assert.assertEquals(listOf(c, b, a), all.ordered(PlaylistSort.MANUAL, custom, false))
        Assert.assertEquals(listOf(c, a, b), all.ordered(PlaylistSort.NEW, custom, false))
        Assert.assertEquals(listOf(b, a, c), all.ordered(PlaylistSort.OLD, custom, false))
        Assert.assertEquals(listOf(b, a, c), all.ordered(PlaylistSort.TITLE, custom, false))
        Assert.assertEquals(2, listOf(a, b.copy(file = a.file)).ordered(PlaylistSort.MANUAL, custom, false).size)
        Assert.assertEquals(7, sortOptions(true, false).size)
        Assert.assertEquals(4, sortOptions(false, false).size)
        val file = a.copy(downloadedLevel = "128", local = "content://media/1")
        Assert.assertEquals(listOf(file), playlistDownloads(listOf(file, file.copy(downloadedLevel = ""),
            file.copy(hash = "other", local = "content://media/2")), all))
        Assert.assertFalse(Entry("网络", "mine", "12").removalPrompt("测试").contains("原文件"))
        Assert.assertTrue(Entry("本机", "playlistLocal", "本机").removalPrompt("测试").contains("原文件"))
        Assert.assertEquals("0 B/S", downloadRate(0, 500))
        Assert.assertEquals("256 B/S", downloadRate(128, 500))
        Assert.assertEquals("1.5 KB/S", downloadRate(768, 500))
        Assert.assertEquals("2.0 MB/S", downloadRate(1048576, 500))
        Assert.assertTrue(edgeSpeed(1f, 0, 600, 80f) < edgeSpeed(60f, 0, 600, 80f))
        Assert.assertEquals(420f, edgeSpeed(700f, 0, 600, 80f), 0f)
    }

    @Test
    fun localPlaylistRemovalNeedsConfirmation() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val lib = service.library
        val song = Song("离线测试", "歌手", local = "content://music/1", mix = "12", mv = "mv", vip = true)
        lib.changePlaylist("测试本机歌单", listOf(song, song.copy(title = "第二首", local = "content://music/2")))
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("测试本机歌单").performTouchInput { longClick() }
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("测试本机歌单").performClick()
        compose.onNodeWithContentDescription("离线测试 的更多操作").performClick()
        compose.onNodeWithText("歌曲评论").assertDoesNotExist()
        compose.onNodeWithText("观看 MV").assertDoesNotExist()
        compose.onNodeWithText("从歌单删除歌曲").performClick()
        compose.runOnIdle { Assert.assertEquals(2, lib.localPlaylist("测试本机歌单").size) }
        compose.onNodeWithText("确认").performClick()
        compose.onNodeWithText("第二首").performTouchInput { longClick() }
        compose.onNodeWithText("删除").performClick()
        compose.onNodeWithText("确认").performClick()
        compose.runOnIdle { Assert.assertTrue(lib.localPlaylist("测试本机歌单").isEmpty()) }
    }

    @Test
    fun longPressAddsMultipleSongsWithoutPlayback() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val lib = service.library
        lib.changePlaylist("收藏测试", emptyList())
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("搜索音乐、歌手、专辑").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("分页")
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("曲目1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("曲目1").performTouchInput { longClick() }
        compose.onNodeWithText("曲目2").performClick()
        compose.onNodeWithText("已选 2").assertIsDisplayed()
        compose.onNodeWithText("批量下载").assertIsDisplayed()
        compose.onNodeWithText("批量下载").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { Assert.assertTrue(service.downloads.active.isEmpty()) }
        compose.onNodeWithText("添加到歌单").performClick()
        compose.onNodeWithText("确认").performClick()
        compose.onNodeWithText("收藏测试").performClick()
        compose.runOnIdle {
            Assert.assertEquals(setOf("曲目1", "曲目2"), lib.localPlaylist("收藏测试").map { it.title }.toSet())
            Assert.assertTrue(service.queue.isEmpty())
        }
        compose.onNodeWithContentDescription("曲目2 的更多操作").performClick()
        compose.onNodeWithText("下载歌曲").performClick()
        compose.onNodeWithText("选择下载音质").assertExists()
        for (badge in listOf("SD", "HQ", "SQ", "HR"))
            compose.onNodeWithText(badge).assertExists()
        compose.runOnIdle { Assert.assertFalse((lib.api as Fixture).calls.contains("user_verify")) }
        compose.onNodeWithText("无损").performClick()
        compose.runOnIdle {
            Assert.assertEquals("128", lib.downloadQuality)
            Assert.assertTrue((lib.api as Fixture).calls.contains("user_verify"))
        }
    }

    @Test
    fun profileAndSettingsDuringPlayback() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.library.shelf = AccountShelf("17")
        service.library.username = "Echo"
        service.play(listOf(Song("测试曲", "歌手", hash = "ABC")), autoplay = false)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithContentDescription("查看个人主页").performClick()
        compose.onNodeWithText("个人主页").assertIsDisplayed()
        compose.onNodeWithText("吉林省 · 长春市").assertExists()
        compose.onNodeWithText("8 小时 28 分钟").assertExists()
        compose.onNodeWithText("Lv.1").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithContentDescription("播放队列").assertDoesNotExist()
        compose.onNodeWithText("其他").performScrollTo().performClick()
        compose.onNodeWithText("插件管理").performScrollTo().performClick()
        compose.onNodeWithContentDescription("播放队列").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("插件管理").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()
        compose.runOnIdle {
            Assert.assertEquals("测试曲", service.current?.title)
            val controls = NotificationControls(service)
            Assert.assertEquals(listOf("我喜欢", "开启桌面歌词"), controls.buttons().map { it.displayName })
            org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
            service.desktop.configure(service.desktop.style.copy(enabled = true))
            Assert.assertEquals("测试曲", service.desktop.displayedText)
            service.desktop.setLocked(true)
            Assert.assertEquals("解锁桌面歌词", controls.buttons().last().displayName)
            controls.perform(controls.buttons().last().sessionCommand!!)
            Assert.assertFalse(service.desktop.style.locked)
            Assert.assertTrue(service.desktop.style.enabled)
            Assert.assertEquals("关闭桌面歌词", controls.buttons().last().displayName)
            controls.perform(controls.buttons().last().sessionCommand!!)
            Assert.assertFalse(service.desktop.style.enabled)
            service.pages().syncLikes(Entry("我喜欢", "mine", "777"))
            controls.perform(controls.buttons().first().sessionCommand!!)
            Assert.assertTrue((service.library.api as Fixture).liked)
            Assert.assertEquals("取消喜欢", controls.buttons().first().displayName)
            service.library.prefs.edit().putString("account", "stored-token-placeholder").commit()
        }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("插件管理").assertDoesNotExist()
        compose.onNodeWithText("关于").performScrollTo().performClick()
        compose.onNodeWithText("EchoMusic · Android ${BuildConfig.VERSION_NAME}").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("退出登录").performScrollTo().performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("退出登录").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()
        compose.onNodeWithText("登录酷狗").assertIsDisplayed()
        compose.runOnIdle {
            Assert.assertFalse(service.library.prefs.contains("account"))
            Assert.assertFalse(Library(service).signedIn)
            Assert.assertEquals("测试曲", service.current?.title)
        }
    }

    @Test
    fun playbackModeShowsSelectedChoice() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("播放体验").performScrollTo().performClick()
        compose.onNodeWithText("播放模式").performScrollTo().performClick()
        compose.onNode(isSelected() and hasText(modes[service.mode])).assertExists()
        compose.onNodeWithText("随机播放").performClick()
        compose.runOnIdle { Assert.assertEquals(2, service.mode) }
        compose.onNodeWithText("播放模式").performClick()
        compose.onNode(isSelected() and hasText("随机播放")).assertExists()
        compose.onNodeWithText("列表循环").assertIsNotSelected()
    }

    @Test
    fun artistPrivilegeIsScopedToCompatibleArtistFiles() {
        val row = obj("name" to "组合音效", "id" to 8, "privilege" to 1,
            "sound" to "https://fs.kugou.com/b.irs")
        val artist = PlazaItem(row, false, singer = true)
        Assert.assertTrue(artist.vip)
        Assert.assertEquals("组合音效", effectTitle(artist.name))
        Assert.assertEquals("房间 · 大厅", effectTitle("本地 · 房间 · 大厅"))
        Assert.assertEquals(1, artist.urls.size)
        Assert.assertTrue(PlazaItem(row, false).urls.isEmpty())
        Assert.assertTrue(PlazaItem(obj("sound" to row), true).urls.isEmpty())
        row.put("singer_privilege", 1)
        Assert.assertTrue(PlazaItem(row, false, true).urls.isEmpty())
        row.put("singer_privilege", 0).put("sound", "https://other.example/b.irs")
        Assert.assertTrue(PlazaItem(row, false, true).urls.isEmpty())
    }

    @Test
    fun launchPaletteUsesSavedThemeBeforePlaybackStarts() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("echo", 0)
        val plugins = context.getSharedPreferences("extensions", 0)
        val backgrounds = accents.indices.map { index ->
            prefs.edit().putInt("theme", 1).putInt("accent", index).apply()
            val palette = launchPalette(prefs, plugins, true)
            Assert.assertFalse(palette.dark)
            Assert.assertEquals(accents[index], palette.primary)
            palette.wash
        }
        Assert.assertEquals(accents.size, backgrounds.distinct().size)
        prefs.edit().putInt("theme", 2).apply()
        val night = launchPalette(prefs, plugins, false)
        Assert.assertTrue(night.dark)
        Assert.assertNotEquals(backgrounds.last(), night.wash)
        Assert.assertNotEquals(accents.last(), night.primary)
        prefs.edit().putInt("theme", 0).apply()
        Assert.assertEquals(night, launchPalette(prefs, plugins, true))
        plugins.edit().putStringSet("installed", setOf(STATIC)).putStringSet("enabled", setOf(STATIC)).apply()
        val blue = launchPalette(prefs, plugins, false)
        plugins.edit().putInt("theme", 1).apply()
        val pink = launchPalette(prefs, plugins, false)
        Assert.assertNotEquals(blue.primary, pink.primary)
        Assert.assertNotEquals(blue.wash, pink.wash)
        plugins.edit().putBoolean("safe", true).apply()
        Assert.assertEquals(accents.last(), launchPalette(prefs, plugins, false).primary)
    }

    @Test
    fun rewardLookupCannotRevokeArtistEffectButFullExpiryCan() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val p = controller.get()
        val api = p.library.api as Fixture
        val shelf = AccountShelf("17")
        val name = "VIP · 现场 · 42"
        fun dispatchChanges() {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        compose.setContent { }
        compose.runOnIdle {
            p.library.shelf = shelf
            kotlinx.coroutines.runBlocking { shelf.refreshVip(api) }
            p.library.prefs.edit().putString("impulse", name).apply()
            p.impulse.selected = Impulse(name, 44100, arrayOf(floatArrayOf(1f)))
            dispatchChanges()
        }
        compose.runOnIdle {
            kotlinx.coroutines.runBlocking { shelf.refreshVip(api, concept = true) }
            dispatchChanges()
            Assert.assertTrue(shelf.terms.isEmpty())
            Assert.assertTrue(shelf.accountTerms.any { it.active(shelf.now) })
        }
        compose.runOnIdle {
            Assert.assertEquals(name, p.impulse.selected?.name)
            Assert.assertEquals(name, p.library.prefs.getString("impulse", null))
            api.expired = true
            kotlinx.coroutines.runBlocking { shelf.refreshVip(api) }
            Assert.assertFalse(shelf.accountTerms.any { it.active(shelf.now) })
            dispatchChanges()
        }
        compose.waitUntil(5000) { p.impulse.selected == null }
        Assert.assertFalse(p.library.prefs.contains("impulse"))
    }

    @Test
    fun importsKeepBothCopiesAndShowTmpTitles() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val p = controller.get()
        val dir = p.effectsDir()
        fun wav(sample: Short) = java.nio.ByteBuffer.allocate(46).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(38).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(48000).putInt(96000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(2).putShort(sample).array()
        val first = saveLocalImpulse(dir, "现场.tmp.wav", wav(16384))
        val second = saveLocalImpulse(dir, "现场.tmp.irs", wav(8192))
        Assert.assertEquals("本地 · 现场.tmp (2)", second.name)
        Assert.assertArrayEquals(wav(16384), File(dir, first.name).readBytes())
        Assert.assertArrayEquals(wav(8192), File(dir, second.name).readBytes())
        File(dir, "ir-123.tmp").writeText("partial")
        val icons = JSONObject(p.assets.open("icons.json").bufferedReader().readText())
        compose.setContent { CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(p) } }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("播放体验").performScrollTo().performClick()
        compose.onNodeWithText("歌曲音效").performScrollTo().performClick()
        compose.onNodeWithText("音效").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("现场.tmp").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("现场.tmp (2)").assertExists()
        compose.onNode(hasText("音效市场") and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("ir-123.tmp").assertDoesNotExist()
    }

    @Test
    fun savedEffectsDeleteByLongPress() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val p = controller.get()
        val icons = JSONObject(p.assets.open("icons.json").bufferedReader().readText())
        val active = File(p.effectsDir(), "现场 · 1")
        val inactive = File(p.effectsDir(), "低频 · 2")
        val prefs = p.library.prefs
        for (file in listOf(active, inactive)) {
            file.writeText("fixture")
            prefs.edit().putString("irSource.${file.name}", EffectSource.MARKET.name).apply()
        }
        prefs.edit().putString("impulse", active.name).apply()
        p.impulse.selected = Impulse(active.name, 44100, arrayOf(floatArrayOf(1f)))
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(p) }
        }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("播放体验").performScrollTo().performClick()
        compose.onNodeWithText("歌曲音效").performScrollTo().performClick()
        compose.onNodeWithText("音效").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("低频").fetchSemanticsNodes().isNotEmpty() }
        val off = compose.onNodeWithText("低频")
        off.performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithText("删除音效？").assertExists()
        compose.onNodeWithText("取消").performClick()
        Assert.assertTrue(inactive.exists())
        off.performTouchInput { longClick() }
        compose.onNodeWithText("删除").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("低频").fetchSemanticsNodes().isEmpty() }
        Assert.assertFalse(inactive.exists())
        Assert.assertFalse(prefs.contains("irSource.${inactive.name}"))
        Assert.assertEquals(active.name, prefs.getString("impulse", null))
        Assert.assertEquals(active.name, p.impulse.selected?.name)
        compose.onNodeWithContentDescription("现场开关").assertIsOn()
        compose.onNode(hasText("现场") and hasAnyDescendant(hasContentDescription("现场开关")))
            .performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithText("关闭并删除").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("暂无收藏", substring = true).fetchSemanticsNodes().isNotEmpty() }
        Assert.assertFalse(active.exists())
        Assert.assertNull(p.impulse.selected)
        Assert.assertFalse(prefs.contains("impulse"))
        Assert.assertFalse(prefs.contains("irSource.${active.name}"))
    }

    @Test
    fun statusLyricsOpensWithPreview() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("歌词").performScrollTo().performClick()
        compose.onNodeWithText("歌词设置").assertExists()
        Assert.assertFalse(service.library.appleMusicLyrics)
        val style = compose.onNodeWithText("仿 Apple Music 歌词样式")
        style.performScrollTo().performClick()
        compose.runOnIdle { Assert.assertTrue(service.library.prefs.getBoolean("appleMusicLyrics", false)) }
        style.performClick()
        compose.runOnIdle { Assert.assertFalse(service.library.prefs.getBoolean("appleMusicLyrics", true)) }
        compose.onNodeWithText("状态栏歌词").performScrollTo().performClick()
        compose.onNodeWithText("开启状态栏歌词").assertIsDisplayed()
        compose.onNodeWithText("风把星光吹进夜里").assertExists()
        compose.onNodeWithText("点击播放暂停").assertDoesNotExist()
    }

    @Test
    fun settingsOpenEffectsAndPlaza() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("播放体验").performScrollTo().performClick()
        compose.onNodeWithText("DLNA 投放").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("原始音频线路").assertDoesNotExist()
        compose.onNodeWithText("歌曲音效").performClick()
        compose.onNodeWithText("钢琴").performClick()
        compose.runOnIdle { Assert.assertEquals("piano", service.songEffect) }
        compose.onNodeWithText("均衡器").performClick()
        val expected = compose.runOnIdle {
            when {
                service.eq != null -> "系统均衡器"
                service.sessionNumber > 0 -> "当前设备不支持系统均衡器"
                else -> "请先播放音乐"
            }
        }
        compose.onNodeWithText(expected).assertExists()
        compose.onNodeWithText("音效").performClick()
        compose.onNodeWithText("我的音效").assertExists()
        compose.onNodeWithText("音效强度").assertExists()
        compose.onNodeWithText("引擎预设").performClick()
        compose.onNodeWithText("低音与响度").assertExists()
        compose.onNodeWithText("我的音效").performClick()
        compose.onNodeWithText("本地导入").performClick()
        compose.onNodeWithText("导入").assertExists()
        compose.onNodeWithText("音效广场").performClick()
        compose.onNodeWithText("音效市场").assertExists()
        compose.onNodeWithText("音乐厅").performClick()
        compose.onNodeWithText("自然的厅堂混响").assertExists()
        compose.onNodeWithText("音效作者  调音师").assertExists()
        compose.onNode(hasText("关闭") and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithText("添加并应用").assertExists()
        val name = "音乐厅 · 4"
        val file = File(service.filesDir, "impulses/$name")
        compose.runOnIdle {
            file.parentFile!!.mkdirs()
            file.writeText("fixture")
            service.library.prefs.edit().putString("impulse", name).apply()
            service.impulse.selected = Impulse(name, 44100, arrayOf(floatArrayOf(1f)))
        }
        compose.onNodeWithText("音乐厅").assertDoesNotExist()
        compose.onNodeWithText("音效").performClick()
        compose.onNode(hasText("音效市场") and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("音乐厅开关").fetchSemanticsNodes().isNotEmpty() }
        val savedEffect = compose.onNode(hasText("音乐厅") and hasAnyDescendant(hasContentDescription("音乐厅开关")))
        savedEffect.performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithText("取消").performClick()
        Assert.assertTrue(file.exists())
        savedEffect.performTouchInput { longClick() }
        compose.onNodeWithText("关闭并删除").performClick()
        compose.onNodeWithText("音效广场").performClick()
        compose.onNodeWithText("添加并应用").assertExists()
        Assert.assertFalse(file.exists())
        Assert.assertNull(service.impulse.selected)
        Assert.assertFalse(service.library.prefs.contains("impulse"))
        compose.onNode(hasSetTextAction()).performTextInput("现场")
        compose.onNodeWithText("音乐厅").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("找不到")
        compose.onNodeWithText("没有匹配的音效").assertExists()
        compose.onNodeWithText("歌手音效").performClick()
        compose.onNodeWithText("歌手定制").assertExists()
        compose.onNodeWithText("需要 VPF 引擎").assertExists()
        compose.onNodeWithContentDescription("歌手定制开关").assertIsNotEnabled()
        val toggle = compose.onNodeWithContentDescription("组合音效开关")
        toggle.assertIsEnabled().assertIsOff()
        val saved = "VIP · 组合音效 · 8"
        val copy = File(service.filesDir, "impulses/$saved")
        compose.runOnIdle {
            copy.writeBytes(java.nio.ByteBuffer.allocate(46).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(38).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(48000).putInt(96000)
                .putShort(2).putShort(16).put("data".toByteArray()).putInt(2).putShort(16384).array())
            service.impulse.selected = Impulse(name, 44100, arrayOf(floatArrayOf(1f)))
        }
        toggle.performClick()
        compose.runOnIdle {
            Assert.assertEquals(name, service.impulse.selected?.name)
            service.library.shelf = AccountShelf("17")
            kotlinx.coroutines.runBlocking { service.library.shelf.refreshVip(service.library.api) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            service.impulse.selected = Impulse(saved, 44100, arrayOf(floatArrayOf(1f)))
        }
        toggle.assertIsOn().performClick()
        toggle.assertIsOff()
        Assert.assertTrue(copy.exists())
        compose.onNodeWithText("音效").performClick()
        compose.onNodeWithText("歌手音效").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("组合音效").fetchSemanticsNodes().isNotEmpty() }
        toggle.performClick()
        compose.waitUntil(5000) { service.impulse.selected?.name == saved }
        toggle.assertIsOn().performClick()
        compose.onNodeWithText("音效广场").performClick()
        compose.onNodeWithText("耳机专属").performClick()
        compose.onNodeWithText("通用调音").assertExists()
        compose.onNodeWithText("测试品牌").performClick()
        compose.onNodeWithText("测试型号").assertExists()
        compose.onNodeWithText("不可用").assertIsNotEnabled()
        compose.onNodeWithText("尚未解锁").performClick()
        compose.onNodeWithText("知道了").performClick()
        compose.onNodeWithText("返回品牌").performClick()
        compose.onNodeWithText("测试品牌").assertExists()
    }

    @Test
    fun startupResolvesFallbackWithoutPlaying() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val queue = listOf(Song("测试", "歌手", "startup", "42"))
        app.getSharedPreferences("echo", 0).edit().putString("queue", queue.encode()).putString("quality", "320").apply()
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        Assert.assertFalse(service.player.playWhenReady)
        Assert.assertEquals("标准音质", service.playingQualityLabel)
        Assert.assertEquals("128", service.library.prefs.getString("lastQuality", null))
    }

    @Test
    fun skipOnlyTheSelectedAutomaticUpdate() {
        val release = AppRelease("0.1.40", "", "", "", 1)
        Assert.assertTrue(release.shouldPrompt(false, null))
        Assert.assertFalse(release.shouldPrompt(false, "0.1.40"))
        Assert.assertTrue(release.shouldPrompt(true, "0.1.40"))
        Assert.assertTrue(release.copy(version = "0.1.41").shouldPrompt(false, "0.1.40"))
    }

    @Test
    fun originalCoverOnlyChangesImageSize() {
        val image = "https://imge.kugou.com/stdmusic/400/a.jpg?name=/400/"
        Assert.assertEquals(image.replaceFirst("/400/", "/0/"), originalCover(image))
        for (url in listOf("content://media/400/1", "https://example.org/400/a", "file:///400/song.jpg"))
            Assert.assertEquals(url, originalCover(url))
    }

    @Test
    fun playbackLabelUsesResolvedQualityOnly() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.library.quality = "high"
        val songs = listOf("320", "flac", "").mapIndexed { i, level ->
            Song("本地$i", "歌手", local = "content://test/$i", downloadedLevel = level)
        }
        service.play(songs, autoplay = false)
        Assert.assertEquals("极高音质", service.playingQualityLabel)
        // Media3 batches index and quality updates in onEvents on the main looper.
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        service.player.seekTo(1, 0)
        looper.idle()
        Assert.assertEquals("无损音质", service.playingQualityLabel)
        service.player.seekTo(2, 0)
        looper.idle()
        Assert.assertEquals("", service.playingQualityLabel)
    }

    @Test
    fun desktopControlsHideAndWakeWithoutLocking() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        val desktop = controller.get().desktop
        desktop.configure(DesktopStyle(enabled = true, locked = false))
        val panel = org.robolectric.util.ReflectionHelpers.getField<android.widget.LinearLayout>(desktop, "root")
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        fun advance(ms: Long) = looper.idleFor(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        advance(2900)
        Assert.assertNotNull(panel.background)
        advance(200)
        Assert.assertNull(panel.background)
        Assert.assertEquals(1, panel.childCount)
        Assert.assertFalse(desktop.style.locked)
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(0L, 0L, action, 15f, 15f, 0)
            panel.dispatchTouchEvent(event)
            event.recycle()
        }
        Assert.assertNotNull(panel.background)
        advance(3100)
        Assert.assertNull(panel.background)
        desktop.hide()
    }

    @Test
    fun qualityResetsOnTrackChange() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val songs = listOf(Song("甲", "歌手", hash = "a"), Song("乙", "歌手", hash = "b"))
        service.library.quality = "320"
        service.library.saveSettings()
        service.play(songs, ms = 3000, autoplay = false)
        service.selectQuality(songs[0], "high")
        Assert.assertEquals("high", service.currentQuality)
        Assert.assertEquals(3000L, service.player.currentPosition)
        Assert.assertFalse(service.player.playWhenReady)
        Assert.assertEquals("320", service.library.prefs.getString("quality", null))
        service.player.seekTo(1, 0)
        Assert.assertEquals("320", service.currentQuality)
        service.player.seekTo(0, 0)
        Assert.assertEquals("320", service.currentQuality)
    }

    @Test
    fun karaokeTimingAndReleaseChecks() {
        val row = Line(100, "一二三", listOf(Word(100, 400, "一二"), Word(700, 100, "三")))
        Assert.assertEquals(.5f, row.sungOffset(200, null))
        Assert.assertEquals(2f, row.sungOffset(600, null))
        Assert.assertEquals(2.5f, row.sungOffset(750, null))
        Assert.assertEquals(3f, row.sungOffset(900, null))
        Assert.assertEquals(1.5f, row.copy(words = emptyList()).sungOffset(600, 1100))
        val name = "EchoMusic-Android-0.1.34-standard.apk"
        val url = "https://github.com/orangetree618/EchoMusic-For-Android/releases/download/v0.1.34/$name"
        val asset = JSONObject().put("name", name).put("size", 123).put("browser_download_url", url)
            .put("digest", "sha256:" + "a".repeat(64))
        val json = JSONObject().put("tag_name", "v0.1.34").put("assets", org.json.JSONArray().put(asset))
            .put("body", "## 本次更新\n- 更新说明\n## 标准版")
        Assert.assertNull(parseRelease(json, "0.1.34"))
        Assert.assertNull(parseRelease(json, "0.2.0"))
        val release = requireNotNull(parseRelease(json, "0.1.9"))
        Assert.assertEquals("• 更新说明", release.notes)
        Assert.assertEquals("https://example.com/$url", githubRoute(release.url, Mirror("https://example.com", "")))
        asset.put("digest", "bad")
        Assert.assertTrue(runCatching { parseRelease(json, "0.1.33") }.isFailure)
    }

    @Test
    fun desktopLyricsFollowOffsetAndPause() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val song = Song("本地", "歌手", local = "content://test/song")
        service.play(listOf(song), autoplay = false)
        service.library.lyricsFile(song).writeText("[00:01.00]第一句\n[00:04.00]第二句")
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        service.playing = true
        service.position = 1300
        val desktop = service.desktop
        desktop.configure(DesktopStyle(enabled = true))
        desktop.update()
        Assert.assertEquals("第一句\n第二句", desktop.displayedText)

        service.library.prefs.edit().putInt("offset:${song.id}", 3000).apply()
        desktop.update()
        Assert.assertEquals("第二句", desktop.displayedText)
        val bar = service.statusLyrics
        bar.save(BarStyle(true, false, false, false, true, 50, 28, 54, 0, 13, 2))
        service.playing = false
        bar.update()
        Assert.assertEquals("歌曲已暂停，即将隐藏歌词", bar.displayedText)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(3100))
        bar.update()
        Assert.assertNull(bar.displayedText)
        desktop.update()
        Assert.assertEquals("第二句", desktop.displayedText)
        Assert.assertTrue(desktop.style.enabled)
        service.clearQueue()
        desktop.update()
        Assert.assertEquals("EchoMusic · 等待播放", desktop.displayedText)
        val nav = Navigation(service)
        nav.go("搜索", "search")
        nav.searchType = "album"
        nav.search("测试曲")
        nav.back()
        nav.go("搜索", "search")
        Assert.assertEquals("", nav.searchText)
        Assert.assertEquals("", nav.searchFor)
        Assert.assertEquals("song", nav.searchType)
    }

    @Test
    fun viperMenuRespectsMembership() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val p = controller.get()
        val song = Song("测试歌曲", "歌手", hash = "viptest")
        p.play(listOf(song), autoplay = false)
        val icons = JSONObject(p.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) {
                androidx.compose.foundation.layout.Column { QualityChoices(p, song, true) {} }
            }
        }
        compose.onNodeWithText("蝰蛇母带").assertDoesNotExist()
        compose.runOnIdle { p.library.viper = true }
        compose.onNodeWithText("Hi-Res").assertIsNotEnabled()
        compose.onAllNodesWithText("需超级 VIP").assertCountEquals(3)
        for (name in viperNames.values) compose.onNodeWithText(name).assertIsNotEnabled()
        compose.onNodeWithText("标准").assertIsEnabled()
    }

    @Test
    fun playbackExperienceSwitchesAndMigration() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val p = controller.get()
        val prefs = p.library.prefs
        prefs.edit().putBoolean("fade", true).apply()
        val old = PlaybackExperience(prefs)
        Assert.assertEquals("fade", old.transition)
        Assert.assertEquals(900, old.fadeMs)
        val icons = JSONObject(p.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(p) }
        }
        compose.onNodeWithContentDescription("设置").performClick()
        for (name in listOf("播放体验", "歌词", "外观", "缓存管理", "下载设置", "其他", "关于"))
            compose.onNodeWithContentDescription("展开$name").assertIsDisplayed()
        compose.onNodeWithText("检查更新").assertDoesNotExist()
        capture("settings-collapsed")
        compose.onNodeWithText("关于").performClick()
        compose.onNodeWithText("检查更新").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("关于").performClick()
        compose.onNodeWithText("检查更新").assertDoesNotExist()
        compose.onNodeWithText("播放体验").performScrollTo().performClick()
        capture("playback-experience")
        for (label in listOf("启动时自动播放", "音频播放失败时尝试 MV 音频", "自动跳过错误"))
            compose.onNodeWithText(label).performScrollTo().performClick()
        compose.onNodeWithText("失败后切换延迟").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("连续跳过上限").assertExists()
        compose.runOnIdle {
            val restored = PlaybackExperience(prefs)
            Assert.assertTrue(restored.skip && restored.autoPlay && restored.mv)
        }
    }

    @Test
    fun independentQualitySettings() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val lib = service.library
        Assert.assertEquals(1, lib.accent)
        Assert.assertEquals("auto", lib.playbackFallback)
        Assert.assertEquals("auto", lib.downloadFallback)
        lib.quality = "320"
        lib.saveSettings()
        Assert.assertEquals("128", lib.downloadQuality)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithContentDescription("设置").performClick()
        fun select(title: String, option: String) {
            compose.onNodeWithText(title).performScrollTo().performClick()
            compose.onAllNodesWithText(option).onLast().performClick()
        }
        compose.onNodeWithText("下载设置").performScrollTo().performClick()
        select("批量下载音质", "无损")
        select("下载备用音质", "Hi-Res")
        compose.onNodeWithText("播放体验").performScrollTo().performClick()
        select("默认音质", "标准")
        compose.onNodeWithText("智能兼容模式").performScrollTo().performClick()
        compose.onNodeWithText("开启蝰蛇音质").performScrollTo().performClick()
        select("默认音质", "蝰蛇母带")
        compose.runOnIdle {
            val restored = Library(service, Fixture())
            Assert.assertEquals("flac", restored.downloadQuality)
            Assert.assertEquals("high", restored.downloadFallback)
            Assert.assertEquals("off", restored.playbackFallback)
            Assert.assertTrue(restored.viper)
            Assert.assertEquals("viper_tape", restored.quality)
        }
    }

    @Test
    fun searchScrollUpdatesQueueWithoutChangingTrack() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val p = controller.get()
        val icons = JSONObject(p.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(p) }
        }
        compose.onNodeWithText("搜索音乐、歌手、专辑").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("分页")
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("曲目2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("曲目2").performClick()
        compose.onNodeWithContentDescription("收起播放页").performClick()
        compose.runOnIdle { Assert.assertEquals(50, p.queue.size) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(49)
        compose.waitUntil(5000) { compose.runOnIdle { p.queue.size == 60 } }
        compose.runOnIdle {
            Assert.assertEquals("曲目2", p.current?.title)
            Assert.assertEquals(60, p.player.mediaItemCount)
            Assert.assertEquals(2, (p.library.api as Fixture).calls.count { it == "search" })
        }
    }

    @Test
    fun playlistSearchDoesNotWaitForLastPage() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val api = service.library.api as Fixture
        val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
        api.holdPlaylist = hold
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        val nav = Navigation(service)
        val entry = Entry("长歌单", "playlist", "public1", trackCount = 60)
        nav.open(entry)
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons, LocalPages provides service.pages()) {
                Catalogue(nav, entry)
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("曲目2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("在歌单里搜索").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("曲目60")
        compose.onNode(hasText("曲目60") and !hasSetTextAction()).assertDoesNotExist()
        hold.complete(Unit)
        compose.waitUntil(5000) {
            compose.onAllNodes(hasText("曲目60") and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun playlistDeleteUpdatesEvictedVisiblePage() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val nav = Navigation(service)
        val entry = Entry("自建", "mine", "777")
        val song = Song("测试", "歌手", hash = "abc", file = "42")
        val pages = service.pages()
        val data = pages.results(entry)
        data.replaceData(PagedResults(songs = listOf(song), total = 1, offset = 1))
        pages.activePlaylist = entry to data
        pages.clear()
        nav.open(entry)
        nav.toggleSelection(song)
        compose.setContent { }
        compose.runOnIdle { pages.removeTracks(nav, entry, listOf(song)) }
        compose.waitUntil(5000) { data.data.songs.isEmpty() }
        Assert.assertEquals(0, data.data.total)
        Assert.assertTrue(nav.selection.isEmpty())
        Assert.assertTrue(pages.visibleTracks(entry, listOf(song)).isEmpty())
        Assert.assertEquals(1, pages.visibleTracks(entry, listOf(song.copy(file = "43"))).size)
    }

    @Test
    fun wholePlaylistFromFirstPage() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("发现").performClick()
        compose.onNodeWithText("精选歌单").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("长歌单").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("长歌单").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("曲目2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("单曲 · 60").assertIsDisplayed()
        compose.onNodeWithText("曲目2").performTouchInput { longClick() }
        compose.onNodeWithText("全选").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("已选 60").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("取消多选").performClick()
        compose.onNodeWithText("曲目2").performClick()
        compose.waitUntil(5000) { service.queue.size == 60 }
        compose.runOnIdle {
            Assert.assertEquals("曲目2", service.current?.title)
            Assert.assertEquals("曲目60", service.queue.last().title)
        }
    }

    @Test
    fun queueExtendsNearEndAndRejectsStaleResults() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val p = controller.get()
        val e = Entry("分页", "result", "song")
        val first = kotlinx.coroutines.runBlocking { p.library.api.nextBatch(e, PagedResults()) }
        compose.setContent { }
        compose.runOnIdle {
            p.play(first.songs, 0, autoplay = false, source = e, page = first)
            Assert.assertEquals(50, p.queue.size)
            p.select(48)
            Assert.assertEquals(48, p.index)
        }
        compose.waitUntil(5000) { compose.runOnIdle { p.queue.size == 60 } }
        compose.runOnIdle {
            Assert.assertEquals(60, p.player.mediaItemCount)
            Assert.assertEquals(48, p.index)
            Assert.assertEquals(60, p.queue.distinctBy { it.id }.size)
            val old = p.feed!!
            p.play(old.data.songs, 0, autoplay = false, source = e, page = old.data)
            Assert.assertEquals(50, p.queue.size)
            p.extendQueue()
            Assert.assertEquals(60, p.queue.size)
            p.play(first.songs.take(1), autoplay = false)
            p.acceptPage(old, old.data)
            Assert.assertEquals(1, p.queue.size)
            Assert.assertNull(p.feed)
        }
    }

    @Test
    fun pendingVersionRequiresExplicitConfirmation() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val source = Song("测试", "未知歌手", cloud = true, hash = "own", cloudKey = "cloud-id")
        val a = Song("第一版", "歌手甲", hash = "1")
        val b = Song("第二版", "歌手乙", hash = "2")
        val lib = service.library
        lib.save("pending:" + source.id, listOf(a, b))
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        lib.changePlaylist("匹配测试", listOf(source))
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("匹配测试").performClick()
        compose.onNodeWithContentDescription("选择匹配版本").performClick()
        compose.onNodeWithText("第二版").performClick()
        compose.onNodeWithText("预览匹配结果").assertIsDisplayed()
        Assert.assertEquals(source, lib.resolved(source))
        compose.onNodeWithText("返回").performClick()
        compose.onNodeWithText("第一版").performClick()
        compose.onNodeWithText("确认应用").performClick()
        compose.waitForIdle()
        Assert.assertEquals(source.copy(artist = "歌手甲"), lib.resolved(source))
        compose.onNodeWithContentDescription("选择匹配版本").assertDoesNotExist()
    }

    @Test
    fun chartsAndPublicPlaylistsAppendOnScroll() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        for ((menu, title) in listOf("排行榜" to "TOP500", "精选歌单" to "长歌单")) {
            if (menu == "精选歌单") compose.onNodeWithText("发现").performClick()
            compose.onNodeWithText(menu).performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(title).performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("曲目1").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(if (title == "长歌单") "单曲 · 60" else "单曲").assertIsDisplayed()
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToIndex(49)
            compose.waitUntil(5000) {
                // The first page can still be visible while the next page is being appended.
                try {
                    list.performScrollToIndex(59)
                } catch (e: IllegalArgumentException) {
                    if (e.message?.contains("out of bounds") == true) return@waitUntil false
                    throw e
                }
                compose.onAllNodesWithText("曲目60").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("下一页").assertDoesNotExist()
            list.performScrollToIndex(0)
            compose.onNodeWithText("曲目1").assertIsDisplayed()
            repeat(2) { compose.onNodeWithContentDescription("返回").performClick() }
        }
    }

    @Test
    fun searchScrollAndRetry() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val api = service.library.api as Fixture
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("搜索音乐、歌手、专辑").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("分页")
        compose.onNodeWithContentDescription("搜索").performClick()
        fun awaitText(text: String) = compose.waitUntil(5000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        awaitText("曲目1")
        compose.onNodeWithText("单曲 ·", substring = true).assertDoesNotExist()
        api.fail = true
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(49)
        compose.waitUntil(5000) { api.calls.count { it == "search" } >= 2 }
        list.performScrollToIndex(51)
        compose.waitUntil(5000) {
            list.performScrollToIndex(51)
            compose.onAllNodesWithText("加载失败，点击重试").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("曲目50").assertIsDisplayed()
        api.fail = false
        compose.onNodeWithText("加载失败，点击重试").performScrollTo().performClick()
        compose.waitUntil(5000) {
            list.performScrollToIndex(51)
            compose.onAllNodesWithText("曲目51").fetchSemanticsNodes().isNotEmpty()
        }
        list.performScrollToIndex(59)
        compose.onNodeWithText("曲目60").assertIsDisplayed()
        compose.onNodeWithText("下一页").assertDoesNotExist()
        Assert.assertEquals(3, api.calls.count { it == "search" })
    }

    @Test
    fun playlistOriginFollowsInsertedTracks() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val nav = Navigation(service)
        val first = Entry("甲", "playlistLocal", "甲")
        val second = Entry("乙", "playlistLocal", "乙")
        val song = Song("歌曲", "歌手", local = "content://music/1")
        service.play(listOf(song), autoplay = false, origin = first.resumeKey())
        Assert.assertTrue(nav.isSource(first))
        Assert.assertFalse(nav.isSource(second))
        service.enqueue(song, true, origin = second.resumeKey())
        service.select(1)
        Assert.assertTrue(nav.isSource(second))
        Assert.assertFalse(nav.isSource(first))
        service.move(1, 0)
        Assert.assertTrue(nav.isSource(second))
        service.clearQueue()
        Assert.assertFalse(nav.isSource(second))
    }

    @Test
    fun searchEditingAndPageCache() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val api = service.library.api as Fixture
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        lateinit var dispatcher: androidx.activity.OnBackPressedDispatcher
        compose.setContent {
            dispatcher = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("搜索音乐、歌手、专辑").performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("陈")
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("陈柏宇").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("雪夜").fetchSemanticsNodes().isNotEmpty() }
        field.performTouchInput { click() }
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithContentDescription("填入陈柏宇").assertIsDisplayed()
        compose.onNodeWithText("雪夜").assertDoesNotExist()
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.onNodeWithText("雪夜").assertIsDisplayed()
        field.performTouchInput { click() }
        field.performTextReplacement("陈柏")
        compose.onNodeWithText("雪夜").assertDoesNotExist()
        field.performTextReplacement("陈")
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("陈柏宇").performClick()
        compose.onNodeWithText("雪夜").assertIsDisplayed()
        field.performTextClearance()
        compose.onNodeWithText("本地音乐").assertIsDisplayed()
        compose.onNodeWithText("雪夜").assertDoesNotExist()
        Assert.assertEquals(1, api.calls.count { it == "search" })
        Assert.assertEquals(1, api.calls.count { it == "search_hot" })
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("隐藏默认歌单").assertDoesNotExist()
        compose.onNodeWithText("下载设置").performScrollTo().performClick()
        compose.onNodeWithText("下载位置").assertExists()
        compose.onNodeWithText("缓存管理").performScrollTo().performClick()
        compose.onNodeWithText("页面缓存上限").performScrollTo().performClick()
        compose.onNodeWithText("8 MB").performClick()
        Assert.assertEquals(8, service.library.prefs.getInt("pageCacheMb", -1))
        compose.onNodeWithText("清除页面缓存").performScrollTo().performClick()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("搜索音乐、歌手、专辑").performClick()
        compose.onNodeWithText("本地音乐").assertIsDisplayed()
        Assert.assertEquals(2, api.calls.count { it == "search_hot" })
    }

    @Test
    fun recordRetractsDuringPlaybackAndBufferingAndShowsOnPause() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.plugins.chooseCover("record")
        val nav = Navigation(service)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) {
                AlbumArtwork(nav, Song("示例", "歌手"), 240, null)
            }
        }
        // Sample the right edge, outside the sleeve only when the record is exposed.
        fun edge(): Int {
            val bounds = compose.onNodeWithContentDescription("专辑封面").fetchSemanticsNode().boundsInRoot
            return compose.runOnIdle {
                val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(image))
                image.getPixel((bounds.left + bounds.width * .94f).toInt(), bounds.center.y.toInt())
            }
        }
        val paused = edge()
        Assert.assertNotEquals(0xff30333b.toInt(), paused)
        compose.runOnIdle { service.playing = true }
        val playing = edge()
        Assert.assertNotEquals(paused, playing)
        Assert.assertEquals(0xff30333b.toInt(), playing)
        compose.runOnIdle { service.playing = false; service.waiting = true }
        Assert.assertEquals(playing, edge())
        compose.runOnIdle { service.waiting = false }
        Assert.assertEquals(paused, edge())
    }

    @Test
    fun rapidRecordChangesFinishOnLatestDecodedCover() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.plugins.chooseCover("record")
        val nav = Navigation(service)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        service.playing = true
        val colors = listOf(android.graphics.Color.RED, android.graphics.Color.GREEN,
            android.graphics.Color.BLUE, android.graphics.Color.YELLOW)
        val covers = colors.map { color ->
            val image = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            coil.request.ImageRequest.Builder(service).data(image).size(32).build()
        }
        val selected = androidx.compose.runtime.mutableIntStateOf(0)
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) {
                val painter = coil.compose.rememberAsyncImagePainter(covers[selected.intValue])
                AlbumArtwork(nav, Song("示例", "歌手"), 200, painter)
            }
        }
        val bounds = compose.onNodeWithContentDescription("专辑封面").fetchSemanticsNode().boundsInRoot
        val frame = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        fun pixel(x: Float): Int = compose.runOnIdle {
            view.draw(android.graphics.Canvas(frame))
            frame.getPixel((bounds.left + bounds.width * x).toInt(), bounds.center.y.toInt())
        }
        compose.waitUntil(5000) { pixel(.5f) == colors.first() }
        compose.mainClock.autoAdvance = false
        try {
            for (index in 1..3) {
                selected.intValue = index
                compose.mainClock.advanceTimeBy(100)
                // A gap moves with the sleeves. At least one layer must still be on screen.
                Assert.assertTrue(pixel(.25f) in colors || pixel(.75f) in colors)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitUntil(5000) { pixel(.1f) == colors.last() && pixel(.9f) == colors.last() }
        compose.runOnIdle { service.playing = false }
        Assert.assertEquals(colors.last(), pixel(.15f))
        Assert.assertEquals(colors.last(), pixel(.85f))
        Assert.assertNotEquals(colors.last(), pixel(.93f))
    }

    @Test
    fun recordPreloadTracksMatchedCoverAndSkipsSameArtwork() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val first = Song("当前", "歌手", local = "content://test/current", cover = "same")
        val next = Song("下一首", "歌手", local = "content://test/next")
        service.play(listOf(first, next), autoplay = false)
        val lib = service.library
        lib.save("matched:" + next.id, listOf(next.copy(cover = "matched")))
        compose.setContent { Label(service.nextRecordCover(first.cover) ?: "无需预加载") }
        compose.onNodeWithText("matched").assertIsDisplayed()
        compose.runOnIdle {
            lib.save("matched:" + next.id, listOf(next.copy(cover = first.cover)))
            lib.matchChanges[next.id] = 1
        }
        compose.onNodeWithText("无需预加载").assertIsDisplayed()
    }

    @Test
    fun cloudLongPressExplainsActionWithoutActivatingIt() {
        var clicks = 0
        compose.setContent {
            androidx.compose.foundation.layout.Row {
                CloudAction("upload", "上传音乐") { clicks++ }
                CloudAction("brush", "一键刮削") { clicks++ }
            }
        }
        for (label in listOf("上传音乐", "一键刮削")) {
            compose.onNodeWithContentDescription(label).performTouchInput { longClick() }
            compose.onNodeWithText(label).assertIsDisplayed()
            compose.mainClock.advanceTimeBy(2000)
        }
        Assert.assertEquals(0, clicks)
        compose.onNodeWithContentDescription("上传音乐").performTouchInput { click() }
        Assert.assertEquals(1, clicks)
    }

    @Test
    fun homePlaylistMenuOpensSelectedCatalogue() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        fun checkList(title: String, list: String) {
            compose.onNodeWithText(title).performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText(list).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(list).assertIsDisplayed()
            compose.onNodeWithText("更多").performClick()
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText(list).assertIsDisplayed()
            compose.onNodeWithContentDescription("返回").performClick()
            compose.onNodeWithText(title).assertIsDisplayed()
        }
        compose.onNodeWithText("推荐歌单").performClick()
        checkList("Hi-Res 歌单", "高清精选")
        compose.onNodeWithText("Hi-Res 歌单").performClick()
        checkList("推荐歌单", "长歌单")
    }

    @Test
    fun exploreFiltersAndSwitchesCatalogues() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        fun tap(name: String) { compose.onNodeWithText(name).performClick() }
        tap("发现")
        tap("歌单")
        compose.onNodeWithText("Hi-Res").assertDoesNotExist()
        compose.onNodeWithText("推荐").assertDoesNotExist()
        compose.onNodeWithText("长歌单").assertIsDisplayed()
        tap("全部分类")
        tap("学习")
        compose.onNodeWithText("场景 · 学习").assertIsDisplayed()
        compose.onNodeWithText("学习精选").assertIsDisplayed()
        tap("全部分类")
        tap("重置")
        compose.onNodeWithText("场景 · 学习").assertDoesNotExist()
        compose.onNodeWithText("长歌单").assertIsDisplayed()
        tap("全部分类")
        tap("学习")
        tap("全部分类")
        tap("推荐")
        compose.onNodeWithText("长歌单").assertIsDisplayed()
        tap("新碟上架")
        tap("韩国")
        compose.onNodeWithText("韩国新碟").assertIsDisplayed()
        compose.onNodeWithText("新专辑").assertDoesNotExist()
        tap("歌手")
        tap("A")
        compose.onNodeWithText("Alice").assertIsDisplayed()
        tap("排行榜")
        tap("热门")
        compose.onNodeWithText("TOP500").assertIsDisplayed()
        compose.onNodeWithText("1   榜单预览曲目").assertIsDisplayed()
        tap("新歌速递")
        compose.onNodeWithText("韩国").assertExists()
    }

    @Test
    fun recommendationsSurviveNavigationAndRefreshIndependently() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val api = service.library.api as Fixture
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        fun requests(module: String) = compose.runOnIdle { api.calls.count { it == module } }
        compose.onNodeWithText("粤语流行").performClick()
        compose.onNodeWithText("发现").performClick()
        compose.onNodeWithText("华语").performClick()
        compose.onNodeWithText("排行榜").assertIsDisplayed()
        compose.onNodeWithText("首页").performClick()
        compose.onNodeWithText("排行榜").performClick()
        compose.onNodeWithContentDescription("刷新").performClick()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("发现").performClick()
        Assert.assertEquals(2, requests("everyday_style_recommend"))
        Assert.assertEquals(1, requests("top_playlist"))
        Assert.assertEquals(2, requests("top_song"))
        Assert.assertEquals(2, requests("rank_list"))
        val wait = kotlinx.coroutines.CompletableDeferred<Unit>()
        api.pending = wait
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("雪夜")))
            .performTouchInput { swipeDown() }
        Assert.assertEquals(3, requests("top_song"))
        val spinner = SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        compose.onNode(spinner).assertIsDisplayed()
        compose.onNodeWithText("雪夜").assertIsDisplayed()
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("发现").performClick()
        compose.runOnIdle { wait.complete(Unit) }
        compose.waitUntil(5000) { compose.onAllNodes(spinner).fetchSemanticsNodes().isEmpty() }
        compose.onNode(spinner).assertDoesNotExist()
        Assert.assertEquals(3, requests("top_song"))
        compose.onNodeWithText("首页").performClick()
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("搜索音乐、歌手、专辑"))).performTouchInput { swipeDown() }
        Assert.assertEquals(4, requests("everyday_style_recommend"))
        Assert.assertEquals(2, requests("top_playlist"))
        Assert.assertEquals(3, requests("top_song"))
        compose.runOnIdle {
            service.library.shelf = AccountShelf("17")
            service.library.username = "测试用户"
        }
        compose.onNodeWithText("我的歌单").assertIsDisplayed()
        Assert.assertEquals(5, requests("everyday_style_recommend"))
        Assert.assertEquals(3, requests("top_playlist"))
        compose.onNodeWithText("发现").performClick()
        Assert.assertEquals(4, requests("top_song"))
    }

    @Test
    fun localPlaylistCacheTracksEditsAndDeletion() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val lib = controller.get().library
        val song = Song("回声", "Echo Music", local = "content://test/1")
        lib.changePlaylist("通勤", listOf(song))
        val first = lib.localPlaylist("通勤")
        Assert.assertSame(first, lib.localPlaylist("通勤"))
        lib.add("通勤", song.copy(title = "海岸", local = "content://test/2"))
        Assert.assertEquals(2, lib.localPlaylist("通勤").size)
        lib.changePlaylist("通勤", null)
        Assert.assertTrue(lib.localPlaylist("通勤").isEmpty())
    }

    @Test
    fun shelfInFirstLevel() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        val fixture = service.library.api as Fixture
        service.library.shelf = AccountShelf("17")
        service.library.username = "Echo"
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("我的歌单").assertIsDisplayed()
        compose.onNodeWithText("默认收藏").assertIsDisplayed()
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("酷狗歌单").assertDoesNotExist()
        compose.onNodeWithText("默认收藏").assertIsDisplayed()
        compose.onNodeWithText("华语经典").assertIsDisplayed()
        compose.onNodeWithText("超级VIP").assertIsDisplayed()
        capture("account")
        compose.runOnIdle { service.library.hideDefault = true }
        compose.onNodeWithText("默认收藏").assertDoesNotExist()
        compose.onNodeWithText("城市夜色").assertIsDisplayed()
        compose.runOnIdle { service.library.hideDefault = false }
        compose.onNodeWithText("默认收藏").assertIsDisplayed()
        compose.onNodeWithContentDescription("新建酷狗歌单").performClick()
        compose.onNodeWithText("私密歌单").assertIsDisplayed()
        compose.onNodeWithText("创建").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("城市夜色")
        compose.onNodeWithText("已有同名歌单").assertIsDisplayed()
        compose.onNodeWithText("创建").assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("城市夜色").performClick()
        compose.onNodeWithText("替换封面").assertDoesNotExist()
        compose.onNodeWithContentDescription("歌单设置").performClick()
        for (item in listOf("编辑歌单", "歌曲排序", "清空下载文件", "分享歌单", "删除歌单"))
            compose.onNodeWithText(item).assertIsDisplayed()
        compose.onNodeWithText("歌单隐私权限").performClick()
        compose.onNodeWithText("私密歌单", substring = true).performClick()
        compose.onNodeWithText("确认同步").assertIsEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("雪夜").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("雪夜").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("城市夜色").performClick()
        compose.onNodeWithText("雪夜").assertIsDisplayed()
        Assert.assertEquals(1, fixture.calls.count { it == "playlist_track_all_new" })
        fixture.fail = true
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("雪夜")))
            .performTouchInput { swipeDown() }
        compose.onNodeWithText("雪夜").assertIsDisplayed()
        Assert.assertEquals(2, fixture.calls.count { it == "playlist_track_all_new" })
        fixture.fail = false
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("收藏").performClick()
        compose.onNodeWithText("默认收藏").assertDoesNotExist()
        compose.onNodeWithText("华语经典").performClick()
        compose.onNodeWithContentDescription("歌单设置").performClick()
        compose.onNodeWithText("分享歌单").assertIsDisplayed()
        compose.onNodeWithText("歌单隐私权限").assertDoesNotExist()
        compose.onNodeWithText("取消收藏").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("雪夜").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("雪夜").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        fixture.fail = true
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("华语经典"))).performTouchInput { swipeDown() }
        compose.onNodeWithText("重新加载歌单").assertIsDisplayed()
        compose.onNodeWithText("华语经典").assertIsDisplayed()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("关于").performScrollTo().performClick()
        compose.onNodeWithText("退出登录").performScrollTo().performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("华语经典").assertDoesNotExist()
        compose.onNodeWithText("登录酷狗").assertIsDisplayed()
    }

    private fun capture(name: String) {
        val dir = File("build/test-snapshots").apply { mkdirs() }
        val image =
            compose.runOnIdle {
                Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                    view.draw(android.graphics.Canvas(it))
                }
            }
        File(dir, "$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        Assert.assertTrue(image.width > 0 && image.height > 0)
    }

    @Test
    fun phoneLogin() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.play(listOf(Song("测试曲", "歌手", hash = "ABC")), autoplay = false)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("登录酷狗").performClick()
        compose.onNodeWithText("扫码登录").assertIsDisplayed()
        compose.onNodeWithText("获取验证码").assertIsNotEnabled()
        compose.onNodeWithContentDescription("播放队列").assertDoesNotExist()
        capture("login")
        compose.onNodeWithText("微信登录").performClick()
        compose.onNodeWithText("微信扫码登录").assertIsDisplayed()
        compose.onNodeWithText("QQ 登录").performClick()
        compose.onNodeWithText("QQ扫码登录").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放队列").assertDoesNotExist()
        compose.onNodeWithText("验证码登录").performClick()
        val inputs = compose.onAllNodes(hasSetTextAction())
        inputs[0].performTextInput("13900000000")
        compose.onNodeWithText("获取验证码").assertIsEnabled().performClick()
        compose.onNodeWithText("验证码已发送，请查看短信").assertIsDisplayed()
        compose.onNodeWithText("秒后重发", substring = true).assertIsNotEnabled()
        compose.onNodeWithText("登录酷狗账号").assertIsNotEnabled()
        inputs[1].performTextInput("000123")
        compose.onNodeWithText("登录酷狗账号").assertIsEnabled().performClick()
        compose.onNodeWithText("验证码错误").assertIsDisplayed()
        inputs[0].performTextClearance()
        compose.onNodeWithText("登录酷狗账号").assertIsNotEnabled()
        compose.onNodeWithContentDescription("返回").performClick()
    }

    @Test
    fun nativeExtensions() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("播放体验").performScrollTo().performClick()
        compose.onNodeWithText("允许与其他应用同时播放").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText("外观").performScrollTo().performClick()
        compose.onNodeWithText("隐藏默认收藏").performScrollTo().assertIsOff().performClick()
        compose.runOnIdle {
            val restored = Library(service)
            Assert.assertTrue(restored.hideDefault && restored.simultaneous)
        }
        compose.onNodeWithText("外观").performScrollTo().performClick()
        compose.onNodeWithText("歌曲封面设置").assertDoesNotExist()
        compose.onNodeWithText("外观").performClick()
        compose.onNodeWithText("歌曲封面设置").performScrollTo().performClick()
        compose.onNodeWithContentDescription("全屏封面开关").performScrollTo().assertIsOn()
        compose.onNodeWithContentDescription("唱片封面开关").performScrollTo().performClick()
        compose.onNodeWithContentDescription("全屏封面开关").assertIsOff()
        compose.runOnIdle { Assert.assertEquals("record", service.plugins.coverStyle) }
        compose.onNodeWithText("歌曲封面设置").performScrollTo().performClick()
        compose.onNodeWithContentDescription("唱片封面开关").assertDoesNotExist()
        compose.onNodeWithText("歌曲封面设置").performClick()
        compose.onNodeWithContentDescription("唱片封面开关").assertIsOn()
        compose.onNodeWithContentDescription("黑胶封面开关").performScrollTo().performClick()
        compose.onNodeWithContentDescription("唱片封面开关").assertIsOff()
        compose.onNodeWithText("唱片转速").performScrollTo().performClick()
        compose.onNodeWithText("36秒/圈").performClick()
        compose.runOnIdle {
            Assert.assertTrue(service.plugins.vinyl)
            Assert.assertEquals(36, service.plugins.period)
            service.plugins.safety(true)
            Assert.assertTrue(service.plugins.vinyl)
            Assert.assertFalse(VINYL in service.plugins.installed)
        }
    }

    @Test
    fun acceleratorImportAndSettings() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val host = service.plugins
        host.install(ACCELERATOR, host.acceleratorPackage)
        Assert.assertFalse(host.active(ACCELERATOR))
        val settings = host.mirrors
        val choice = Mirror("https://fast.example.org", "测试")
        settings.show(listOf(choice))
        settings.choose(choice)
        Assert.assertEquals(choice, settings.current)
        Assert.assertNull(host.mirror)
        host.uninstall(ACCELERATOR)
        Assert.assertFalse(settings.open)
        Assert.assertNull(settings.current)
        Assert.assertNull(host.read(ACCELERATOR))
    }

    @Test
    fun sourceDetailsAndCustomRepository() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("其他").performScrollTo().performClick()
        compose.onNodeWithText("插件管理").performScrollTo().performClick()
        compose.onNodeWithText("已安装").assertIsDisplayed()
        compose.onNodeWithText("官方插件源").assertDoesNotExist()
        compose.onNodeWithText("可用插件").assertDoesNotExist()
        compose.onNodeWithText("导入").performClick()
        compose.onNodeWithText("导入本地插件").assertIsDisplayed()
        compose.onNodeWithText("从 GitHub 导入").performClick()
        compose.onNodeWithText("仓库地址").assertIsDisplayed()
        capture("plugins")
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land")
    fun landscapeKeepsArtworkBesideScrollableControls() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val song = Song("横屏测试", "歌手", hash = "ABC", mix = "123")
        service.play(listOf(song), autoplay = false)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service, true) {} }
        }
        val cover = compose.onNodeWithContentDescription("专辑封面").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val title = compose.onAllNodesWithText(song.title).onLast().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        Assert.assertTrue(cover.height > 100 && cover.right <= title.left)
        compose.onNodeWithContentDescription("定时停止").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun playerActionsSitAboveFullWidthTitle() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val song = Song("Whataya Want from Me (你要的到底是什么)", "Adam Lambert", hash = "ABC", mix = "123")
        service.play(listOf(song), autoplay = false)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service, true) {} }
        }
        // The full player is drawn after the mini player, which also contains the title.
        val title = compose.onAllNodesWithText(song.title).onLast().assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val actions = listOf("下载歌曲", "添加到歌单", "评论", "我喜欢").map {
            compose.onNodeWithContentDescription(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        Assert.assertTrue(actions.all { it.bottom <= title.top + 1f })
        Assert.assertTrue(actions.zipWithNext().all { (a, b) -> a.right <= b.left })
        Assert.assertTrue(title.left < actions.first().left && title.right >= actions.last().right - 1f)
    }

    @Test
    fun notificationOpensCurrentSongOnce() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.play(listOf(Song("测试单曲", "歌手", hash = "ABC")), autoplay = false)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        val pending = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) {
                EchoMusic(service, pending.value) { pending.value = false }
            }
        }
        compose.onNodeWithContentDescription("收起播放页").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.runOnIdle { pending.value = true }
        compose.onNodeWithContentDescription("收起播放页").assertIsDisplayed()
        compose.runOnIdle {
            Assert.assertFalse(pending.value)
            Assert.assertEquals("测试单曲", service.current?.title)
            Assert.assertFalse(service.player.playWhenReady)
        }
    }

    @Test
    fun rewardOnEntryWithoutPlaybackAndOncePerAccount() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val lib = service.library
        val api = lib.api as Fixture
        lib.shelf = AccountShelf("791")
        api.noGrant = true
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.runOnIdle { Assert.assertEquals("", api.claimDate) }
        compose.mainClock.advanceTimeBy(1200)
        compose.runOnIdle {
            Assert.assertEquals(rewardDay().toString(), api.claimDate)
            Assert.assertTrue(service.rewards.pending)
            Assert.assertFalse(service.rewards.claimed)
            service.rewards.start()
            lib.shelf = AccountShelf("791")
            service.rewards.start()
            Assert.assertEquals(1, api.calls.count { it == "youth_day_vip" })
            Assert.assertFalse("youth_listen_song" in api.calls)
            lib.shelf = AccountShelf("792")
            service.rewards.configure(claim = false)
            service.rewards.start()
            Assert.assertEquals(1, api.calls.count { it == "youth_day_vip" })
            lib.shelf = AccountShelf("793")
            service.rewards.start()
            Assert.assertEquals(2, api.calls.count { it == "youth_day_vip" })
        }
    }

    @Test
    fun rewardNoticeWaitsUntilAssistantCloses() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.library.shelf = AccountShelf("notice")
        service.rewards.configure(claim = false)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithContentDescription("酷狗奖励").performClick()
        compose.runOnIdle { service.rewards.notice = "领取结果测试" }
        compose.mainClock.advanceTimeBy(5500)
        compose.onNodeWithText("领取结果测试").assertDoesNotExist()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("领取结果测试").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(5500)
        compose.onNodeWithText("领取结果测试").assertDoesNotExist()
    }

    @Test
    fun rewardNoticesRequireVerifiedExpiryAndRespectDailyAttempts() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val api = service.library.api as Fixture
        service.library.shelf = AccountShelf("entry1")
        api.claimCode = 20018
        service.rewards.enter()
        Assert.assertTrue(service.rewards.notice.contains("失败"))
        service.library.shelf = AccountShelf("entry1")
        service.rewards.enter()
        Assert.assertEquals(1, api.calls.count { it == "youth_day_vip" })
        service.library.shelf = AccountShelf("entry2")
        api.claimCode = 0
        api.musicOnly = true
        service.rewards.enter()
        Assert.assertTrue(service.rewards.notice.contains("成功，概念VIP有效期至209"))
    }

    @Test
    fun rewardEntryUpgradesMusicOnceAndChecksActualProduct() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val api = service.library.api as Fixture
        compose.runOnIdle {
            for (code in listOf(0, 297002)) {
                val owner = "795$code"
                service.library.shelf = AccountShelf(owner)
                api.calls.clear()
                api.musicOnly = true
                api.upgradeCode = code
                val rewards = service.rewards
                rewards.start()
                Assert.assertTrue(rewards.upgradeRequested)
                Assert.assertEquals(code == 0, rewards.claimed)
                service.library.shelf = AccountShelf(owner)
                service.rewards.start()
                Assert.assertEquals(listOf("youth_day_vip", "youth_day_vip_upgrade"),
                    api.calls.filter { it.startsWith("youth_day_vip") })
                Assert.assertFalse("youth_listen_song" in api.calls)
            }
        }
    }

    @Test
    fun rewardUpgradeNeedsMusicAndVerifiesConcept() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val api = service.library.api as Fixture
        compose.runOnIdle {
            service.library.shelf = AccountShelf("794")
            val rewards = service.rewards
            api.musicOnly = true
            rewards.configure(claim = false)
            rewards.upgrade()
            rewards.submit(false)
            Assert.assertTrue(rewards.musicExtended && rewards.canUpgrade)
            Assert.assertFalse(rewards.claimed)
            Assert.assertFalse("youth_day_vip_upgrade" in api.calls)
            rewards.upgrade()
            rewards.upgrade()
            Assert.assertTrue(rewards.claimed)
            Assert.assertEquals(1, api.calls.count { it == "youth_day_vip_upgrade" })
        }
    }

    @Test
    fun rewardLegacyMarkersDoNotBlockRetryWithoutVip() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val lib = service.library
        lib.shelf = AccountShelf("754")
        lib.prefs.edit().putString("reward.754.claim", rewardDay().toString())
            .putString("reward.754.listen", rewardDay().toString()).apply()
        val api = lib.api as Fixture
        compose.runOnIdle {
            val rewards = service.rewards
            api.noGrant = true
            Assert.assertTrue(rewards.pending)
            Assert.assertFalse(rewards.reported)
            rewards.configure(listen = true)
            rewards.completed(Song("歌", "歌手", "hash", "76543"))
            rewards.runPending()
            Assert.assertFalse(rewards.claimed)
            Assert.assertTrue(rewards.pending)
            rewards.completed(Song("歌", "歌手", "hash", "76543"))
            Assert.assertEquals(1, api.calls.count { it == "youth_day_vip" })
            api.claimCode = 131001
            rewards.submit(false)
            Assert.assertFalse(rewards.claimed)
            api.noGrant = false
            rewards.runPending()
            Assert.assertTrue(rewards.claimed)
            Assert.assertEquals(2, api.calls.count { it == "youth_day_vip" })
        }
    }

    @Test
    fun rewardStopCodesDoNotConfirmVipOrRepeatRequests() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val api = service.library.api as Fixture
        compose.runOnIdle {
            api.noGrant = true
            api.claimCode = 131001
            for (code in listOf(130012, 130022)) {
                service.library.shelf = AccountShelf(code.toString())
                api.listenCode = code
                api.calls.clear()
                val rewards = service.rewards
                rewards.configure(listen = true)
                repeat(2) { rewards.completed(Song("歌", "歌手", "hash", "76543")) }
                rewards.runPending()
                Assert.assertTrue(rewards.dailyClosed && rewards.listenClosed)
                Assert.assertFalse(rewards.claimed || rewards.reported)
                Assert.assertEquals(1, api.calls.count { it == "youth_listen_song" })
                Assert.assertEquals(1, api.calls.count { it == "youth_day_vip" })
                Assert.assertTrue("user_vip_detail" in api.calls)
            }
        }
    }

    @Test
    fun rewardLegacyPlaybackSettingsDoNotTriggerClaims() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.library.prefs.edit().putBoolean("reward.781.claimAfterListen", true)
            .putBoolean("reward.781.timedClaim", true).apply()
        service.library.shelf = AccountShelf("781")
        val api = service.library.api as Fixture
        compose.runOnIdle {
            val rewards = service.rewards
            Assert.assertFalse(api.calls.any { it == "youth_day_vip" || it == "youth_listen_song" })
            val song = Song("歌", "歌手", "hash", "123456")
            rewards.completed(song)
            Assert.assertFalse(rewards.reported)
            rewards.configure(listen = true)
            repeat(2) { rewards.completed(song) }
            Assert.assertEquals(1, api.calls.count { it == "youth_listen_song" })
            Assert.assertFalse("youth_day_vip" in api.calls)
        }
    }

    @Test
    fun rewardGrantedByReportSkipsExtraClaim() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.library.shelf = AccountShelf("753")
        val api = service.library.api as Fixture
        compose.runOnIdle {
            api.grantOnReport = true
            service.rewards.configure(listen = true)
            service.rewards.completed(Song("测试歌曲", "歌手", "hash", "76543"))
            Assert.assertTrue(service.rewards.claimed)
            Assert.assertFalse("youth_day_vip" in api.calls)
        }
    }

    @Test
    fun rewardManualClaimAfterPlaybackRequiresSuccessfulReport() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        service.library.shelf = AccountShelf("752")
        val api = service.library.api as Fixture
        compose.runOnIdle {
            val rewards = service.rewards
            val song = Song("测试歌曲", "歌手", "hash", "76543")
            rewards.configure(listen = true)
            rewards.completed(song.copy(mix = "0"))
            Assert.assertFalse("youth_listen_song" in api.calls)
            api.listenCode = 20018
            rewards.completed(song)
            Assert.assertFalse(rewards.reported)
            Assert.assertFalse("youth_day_vip" in api.calls)
            api.listenCode = 0
            api.claimCode = 20018
            rewards.completed(song)
            Assert.assertTrue(rewards.reported)
            Assert.assertFalse(rewards.claimed)
            Assert.assertFalse("youth_day_vip" in api.calls)
            rewards.runPending()
            Assert.assertEquals(1, api.calls.count { it == "youth_day_vip" })
            api.claimCode = 0
            rewards.completed(song)
            rewards.runPending()
            Assert.assertTrue(rewards.claimed)
            Assert.assertEquals(2, api.calls.count { it == "youth_listen_song" })
            Assert.assertEquals(2, api.calls.count { it == "youth_day_vip" })
        }
    }

    @Test
    fun rewardFailuresRetryAndLogsSurviveReopen() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val lib = service.library
        lib.shelf = AccountShelf("751")
        val api = lib.api as Fixture
        compose.runOnIdle {
            val rewards = service.rewards
            api.claimCode = 20018
            rewards.submit(false)
            Assert.assertFalse(rewards.claimed)
            Assert.assertTrue(rewards.claimError.contains("登录已失效"))
            api.claimCode = 131001
            rewards.submit(false)
            Assert.assertEquals(rewardDay().toString(), api.claimDate)
            Assert.assertTrue(rewards.claimed)
            Assert.assertFalse(rewards.reported)
            rewards.advanced("987", 25)
            Assert.assertEquals(987L, rewards.mix(null))
            Assert.assertEquals(432L, rewards.mix(Song("歌", "歌手", "ABC", "432")))
            repeat(85) { rewards.log("记录 $it") }
            lib.shelf = AccountShelf("752")
            Assert.assertTrue(service.rewards.logs.isEmpty())
            lib.shelf = AccountShelf("751")
            Assert.assertEquals(80, service.rewards.logs.size)
            Assert.assertTrue(service.rewards.logs.first().endsWith("记录 84"))
            Assert.assertEquals(25, service.rewards.timeout)
            service.rewards.clearLogs()
            Assert.assertTrue(service.rewards.logs.isEmpty())
        }
    }

    @Test
    fun dailyRewardsUseCurrentAccount() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val lib = service.library
        lib.shelf = AccountShelf("17")
        lib.username = "测试用户"
        service.rewards.configure(claim = false)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        for (tab in listOf("首页", "发现", "我的")) {
            compose.onNodeWithText(tab).performClick()
            compose.onNodeWithContentDescription("酷狗奖励").performClick()
            compose.onNodeWithText("每日奖励领取").assertIsDisplayed()
            if (tab == "首页") {
                compose.onNodeWithText("高级设置与诊断").performScrollTo().performClick()
                compose.onNodeWithContentDescription("增加请求超时（秒）").performScrollTo().performClick()
                compose.onNodeWithText("保存设置").assertIsDisplayed().performClick()
                compose.runOnIdle { Assert.assertEquals(21, service.rewards.timeout) }
                compose.onNodeWithText("上报").performScrollTo().assertIsNotEnabled()
                compose.onNodeWithText("领取").performScrollTo().performClick()
                compose.onNodeWithText("今日已完成").assertIsDisplayed()
                compose.runOnIdle {
                    service.rewards.completed(Song("测试歌曲", "歌手", "hash", "98765"))
                }
                compose.onNodeWithText("领取每日奖励").performScrollTo().performClick()
                compose.runOnIdle {
                    Assert.assertTrue(service.rewards.reported)
                    val calls = (lib.api as Fixture).calls
                    Assert.assertEquals(1, calls.count { it == "youth_day_vip" })
                    Assert.assertTrue("youth_union_vip" in calls)
                    Assert.assertEquals(1, calls.count { it == "youth_listen_song" })
                }
            }
            compose.onNodeWithText("关闭").performClick()
        }
        compose.runOnIdle {
            Assert.assertTrue(service.rewards.claimed)
            lib.shelf = AccountShelf("18")
            Assert.assertFalse(service.rewards.claimed)
        }
    }

    @Test
    fun expiredVipOnHomeAndAccount() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        (service.library.api as Fixture).expired = true
        service.library.shelf = AccountShelf("17")
        service.library.username = "Echo"
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("VIP 已过期").assertIsDisplayed()
        capture("expired-home")
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("VIP 已过期").performClick()
        compose.onNodeWithText("已过期").assertIsDisplayed()
    }

    @Test
    fun vipPopup() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        service.library.shelf = AccountShelf("17")
        service.library.username = "Echo"
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("超级VIP").performClick()
        compose.onNodeWithText("2029-08-08", substring = true).assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("会员信息").assertDoesNotExist()
    }

    @Test
    fun hdrSwitchRespectsDeviceAndPersistsUserChoice() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val lib = service.library
        val supported = androidx.compose.runtime.mutableStateOf(false)
        var notices = 0
        compose.setContent {
            LyricHdrOption(lib, supported.value) {
                Assert.assertEquals("歌词 HDR 增强需要 Android 16 或更高版本", it)
                notices++
            }
        }
        Assert.assertEquals("此设备不支持HDR", lyricHdrUnavailableReason(36))
        compose.onNodeWithText("歌词 HDR 增强需要 Android 16 或更高版本").assertIsDisplayed()
        val option = compose.onNodeWithText("歌词 HDR 增强")
        option.performClick()
        compose.runOnIdle {
            Assert.assertEquals(1, notices)
            Assert.assertFalse(lib.lyricHdr)
            supported.value = true
        }
        option.assertIsOff().performClick()
        option.assertIsOn()
        compose.runOnIdle {
            Assert.assertTrue(Library(service, Fixture()).lyricHdr)
            supported.value = false
        }
        option.performClick()
        compose.runOnIdle {
            Assert.assertEquals(2, notices)
            Assert.assertTrue(lib.lyricHdr)
        }
    }

    @Test
    fun lyricsAlignAndResizeIndependently() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val nav = Navigation(service)
        val line = Line(0, "原文示例", words = listOf(Word(0, 1000, "原文示例")), translation = "译文示例", roma = "Example")
        val lib = service.library
        lib.roma = true
        compose.setContent { view = LocalView.current; LyricView(nav, Song("示例", "歌手"), listOf(line), false) }
        fun layout(text: String): androidx.compose.ui.text.TextLayoutInput {
            val result = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true)
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(result) }
            return result.single().layoutInput
        }
        Assert.assertEquals(androidx.compose.ui.text.style.TextAlign.Center, layout(line.text).style.textAlign)
        for (option in LyricAlignment.entries) {
            compose.runOnIdle {
                lib.lyricAlignment = option
                lib.lyricSize = 29
                lib.translationSize = 19
                lib.saveSettings()
                val saved = Library(service, Fixture())
                Assert.assertEquals(option, saved.lyricAlignment)
                Assert.assertEquals(29, saved.lyricSize)
                Assert.assertEquals(19, saved.translationSize)
            }
            for (text in listOf(line.text, line.translation, line.roma))
                Assert.assertEquals(option.align, layout(text).style.textAlign)
            Assert.assertEquals(29f, layout(line.text).style.fontSize.value)
            Assert.assertEquals(19f, layout(line.translation).style.fontSize.value)
        }
        compose.runOnIdle { lib.appleMusicLyrics = true }
        val native = awaitLyrics()
        val style = native.currentTypography
        Assert.assertEquals(29f * 1.12f, style.mainTextSizeSp)
        Assert.assertEquals(19f, style.translationTextSizeSp)
        Assert.assertEquals(lib.lyricAlignment == LyricAlignment.CENTER, style.centered)
        val row = native.getChildAt(0)
        Assert.assertEquals(native.height / 2f, row.top + row.height / 2f, 1f)
        val description = row.contentDescription.toString()
        Assert.assertTrue(description.contains(line.translation) && description.contains(line.roma))
        compose.runOnIdle { lib.appleMusicLyrics = false }
        Assert.assertEquals(29f, layout(line.text).style.fontSize.value)
    }

    @Test
    fun lyricsOpenOnCurrentLine() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val nav = Navigation(service)
        service.library.appleMusicLyrics = true
        val lines = List(180) { Line(it * 1000L, "歌词第${it}行") }
        val song = Song("测试歌曲", "歌手")
        service.seek(143000L)
        val showing = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            view = LocalView.current
            val prepared = rememberAppleLyrics(nav, song, lines)
            if (showing.value) LyricView(nav, song, lines, false, readyLyrics = prepared)
        }
        var native = awaitLyrics()
        repeat(2) {
            compose.runOnIdle { showing.value = false }
            compose.runOnIdle { showing.value = true }
            compose.runOnIdle {
                val reopened = (view.rootView as android.view.ViewGroup).descendants
                    .filterIsInstance<EchoLyricsView>().single()
                Assert.assertNotSame(native, reopened)
                val current = reopened.layoutManager!!.findViewByPosition(143)!!
                Assert.assertEquals(reopened.height * .5f, current.y + current.height / 2f, 1f)
                Assert.assertEquals(0f, current.translationY, .01f)
                native = reopened
            }
        }
        fun focusedTop(index: Int): Int {
            val row = checkNotNull(native.layoutManager!!.findViewByPosition(index)) {
                "sample=${service.position}, height=${native.height}, children=" +
                    (0 until native.childCount).map { native.getChildAt(it).contentDescription }
            }
            Assert.assertTrue(row.contentDescription.toString().contains(lines[index].text))
            Assert.assertTrue(row.top in 0 until native.height)
            return row.top + row.height / 2
        }
        val focus = focusedTop(143)
        Assert.assertEquals(native.height * .5f, focus.toFloat(), 1f)
        Assert.assertNull(native.layoutManager!!.findViewByPosition(0))
        compose.runOnIdle { service.seek(179000L) }
        advanceLyrics()
        Assert.assertEquals("sample=${service.position} focus=${native.focusedLine} height=${native.height} " +
            "padding=${native.paddingTop},${native.paddingBottom} layout=${native.isLayoutRequested}",
            focus.toFloat(), focusedTop(179).toFloat(), 1f)
        compose.runOnIdle { service.seek(10000L) }
        advanceLyrics()
        Assert.assertEquals(focus.toFloat(), focusedTop(10).toFloat(), 1f)
        compose.runOnIdle {
            native.lyricOffsetMs = -250
            native.sample(service.position, false, 39750)
        }
        advanceLyrics()
        Assert.assertEquals(40, native.focusedLine)
        Assert.assertEquals(10000L, service.position)
        compose.runOnIdle {
            native.sample(service.position, false, null)
        }
        advanceLyrics()
        Assert.assertEquals(10, native.focusedLine)
        compose.runOnIdle {
            native.layoutManager!!.findViewByPosition(11)!!.performClick()
        }
        Assert.assertEquals(10750L, service.position)
    }

    private fun advanceLyrics() {
        // RecyclerView requests a new Compose layout after the Android frame callback.
        repeat(6) {
            compose.mainClock.advanceTimeBy(200)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(200, java.util.concurrent.TimeUnit.MILLISECONDS)
            compose.waitForIdle()
        }
    }

    private fun awaitLyrics(): EchoLyricsView {
        fun native() = (view.rootView as android.view.ViewGroup).descendants.filterIsInstance<EchoLyricsView>().firstOrNull()
        compose.waitUntil(15000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            native() != null
        }
        advanceLyrics()
        return native()!!
    }

    @Test
    fun cloudHeartAndSeek() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val library = service.library
        library.shelf = AccountShelf("17")
        library.username = "Echo"
        val nav = Navigation(service)
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        val song = Song("红心测试", "歌手", hash = "abc", ms = 200000)
        service.play(listOf(song), autoplay = false)
        compose.setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val pages = androidx.compose.runtime.remember { PageCache(scope, library.api) }
            androidx.compose.runtime.LaunchedEffect(library.shelf.revision) { pages.syncLikes(Entry("我喜欢", "mine", "777")) }
            CompositionLocalProvider(LocalIcons provides icons, LocalPages provides pages) {
                if (nav.full) PlayerScreen(nav) else MiniPlayer(nav)
            }
        }
        val slider = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress)
        fun centerY(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().boundsInRoot.center.y
        Assert.assertTrue(centerY(compose.onNode(slider)) < centerY(compose.onNodeWithText("红心测试")))
        compose.onNodeWithText("00:00").assertIsDisplayed()
        compose.onNodeWithText("03:20").assertIsDisplayed()
        compose.onNode(slider).performTouchInput { swipeRight() }
        compose.runOnIdle {
            Assert.assertTrue(service.position > 100000)
            Assert.assertFalse(nav.full)
            nav.full = true
        }
        compose.onNodeWithContentDescription("下载歌曲").performClick()
        compose.runOnIdle {
            Assert.assertEquals("download", nav.sheet)
            Assert.assertEquals(song, nav.actionSong)
            nav.sheet = ""
        }
        compose.onNodeWithContentDescription("DLNA 投放").assertDoesNotExist()
        compose.onNodeWithContentDescription("歌曲音效").performClick()
        compose.runOnIdle {
            Assert.assertEquals("effects", nav.sheet)
            nav.sheet = ""
        }
        val fullY = centerY(compose.onNode(slider))
        Assert.assertTrue(fullY > centerY(compose.onNodeWithText("红心测试")))
        Assert.assertTrue(fullY < centerY(compose.onNodeWithContentDescription("下一首")))
        compose.onNode(slider).performTouchInput { swipeLeft() }
        compose.runOnIdle { Assert.assertTrue(service.position < 100000) }
        compose.onNodeWithContentDescription("我喜欢").performClick()
        compose.runOnIdle { Assert.assertTrue((library.api as Fixture).liked) }
        compose.onNodeWithContentDescription("取消喜欢").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消喜欢").performClick()
        compose.runOnIdle { Assert.assertFalse((library.api as Fixture).liked) }
    }

    @Test
    fun previewQueueAndCommentReturn() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val nav = Navigation(service)
        val songs = List(38) { Song("歌曲$it", "歌手", local = "content://test/$it") }
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            CompositionLocalProvider(LocalIcons provides icons) {
                androidx.compose.foundation.lazy.LazyColumn { tracks(nav, songs, cards = true, limit = 6) }
            }
        }
        compose.onNodeWithText("歌曲6").assertDoesNotExist()
        compose.onNodeWithText("歌曲3").performClick()
        compose.runOnIdle {
            Assert.assertEquals(songs, service.queue)
            Assert.assertEquals(songs[3], service.current)
            nav.go("歌曲评论", "comments", "1")
            nav.go("回复", "replies", "2")
            nav.back()
            Assert.assertFalse(nav.full)
            nav.back()
            Assert.assertTrue(nav.full)
            Assert.assertNull(nav.page)
            service.library.insertSingle = true
            service.library.saveSettings()
            Assert.assertTrue(service.library.prefs.getBoolean("insertSingle", false))
            val extra = Song("插播", "歌手", local = "content://test/extra")
            nav.playTrack(listOf(extra), 0)
            Assert.assertEquals(extra, service.current)
            Assert.assertEquals(songs.take(4) + extra + songs.drop(4), service.queue)
            service.step(true)
            Assert.assertEquals(songs[4], service.current)
            nav.play(songs)
            Assert.assertEquals(songs, service.queue)
        }
    }

    @Test
    fun navigationAndQueue() {
        val controller = Robolectric.buildService(TestPlaybackService::class.java).create()
        cleanup = { controller.destroy() }
        val service = controller.get()
        val icons = JSONObject(service.assets.open("icons.json").bufferedReader().readText())
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalIcons provides icons) { EchoMusic(service) }
        }
        compose.onNodeWithText("每日推荐").assertIsDisplayed()
        compose.onNodeWithText("雪夜").assertIsDisplayed()
        capture("home")
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("本地音乐").performClick()
        compose.onNodeWithText("扫描歌曲").assertDoesNotExist()
        compose.onNodeWithContentDescription("本地音乐设置").performClick()
        compose.onNodeWithText("一键刮削封面和歌词").assertIsDisplayed()
        compose.onNodeWithText("从设备导入音乐").assertIsDisplayed()
        compose.onNodeWithText("扫描歌曲").assertIsDisplayed()
        compose.onNodeWithText("刷新下载").performClick()
        compose.onNodeWithText("扫描歌曲").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        val song = Song("回声", "Echo Music", ms = 205000, local = "content://test/1")
        compose.runOnIdle {
            service.play(
                listOf(song, song.copy(title = "海岸", local = "content://test/2")),
                autoplay = false,
                origin = "resume:album:test",
                ms = 500L,
            )
            service.library
                .lyricsFile(song)
                .writeText("[00:00.00]风吹过海岸\n[00:04.00]听见你的回声\n[01:50.00]海浪轻轻摇晃")
            service.plugins.install(VINYL)
            service.seek(76000)
            service.player.playWhenReady = true
        }
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
        compose.onNodeWithContentDescription("暂停").performClick()
        compose.runOnIdle { Assert.assertFalse(service.player.playWhenReady) }
        capture("progress")
        compose.onNodeWithContentDescription("播放").assertIsDisplayed()
        compose.onNodeWithText("回声").performClick()
        compose.onNodeWithText("听见你的回声").assertIsDisplayed()
        compose.onNodeWithText("海浪轻轻摇晃").assertIsDisplayed()
        capture("cover")
        val lyricsList = hasScrollAction() and hasAnyDescendant(hasText("听见你的回声"))
        compose.onNodeWithText("听见你的回声").performTouchInput { swipeLeft() }
        compose.onNode(lyricsList).assertIsDisplayed()
        compose.onNode(lyricsList).performTouchInput { swipeRight() }
        compose.onNode(lyricsList).assertDoesNotExist()
        compose.onNodeWithText("听见你的回声").assertIsDisplayed()
        compose.onNodeWithContentDescription("我喜欢").performClick()
        compose.onNodeWithText("歌词").performClick()
        compose.waitUntil(8_000) {
            compose.onAllNodesWithText("风吹过海岸").fetchSemanticsNodes().isNotEmpty()
        }
        capture("lyrics")
        compose.onNodeWithContentDescription("歌词设置").performClick()
        compose.onNodeWithText("居右").performScrollTo().performClick()
        compose.onNodeWithText("原文字体大小  25").assertExists()
        val translationSlider = SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(16f, 12f..30f))
        compose.onNode(translationSlider).performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText("译文字体大小  21").assertIsDisplayed()
        compose.runOnIdle {
            val restored = Library(service, Fixture())
            Assert.assertEquals(LyricAlignment.RIGHT, restored.lyricAlignment)
            Assert.assertEquals(21, restored.translationSize)
            Assert.assertEquals(25, restored.lyricSize)
        }
        compose.onNodeWithText("歌词字体").performScrollTo().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("衬线体").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("衬线体").performClick()
        compose.onNodeWithText("设为歌词字体").performClick()
        compose.runOnIdle { Assert.assertEquals("衬线体", service.library.fonts.current.name) }
        compose.onNodeWithText("封面歌词").performScrollTo().performClick()
        compose.runOnIdle {
            Assert.assertFalse(service.library.coverLyrics)
            Assert.assertFalse(service.library.prefs.getBoolean("coverLyrics", true))
        }
        compose.onNodeWithText("封面歌词").performClick()
        compose.onNodeWithText("封面页歌词大小调整  16").performScrollTo().assertIsDisplayed()
        val coverSlider = SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(16f, 12f..28f))
        compose.onNode(coverSlider).performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText("封面页歌词大小调整  20").assertIsDisplayed()
        compose.runOnIdle {
            Assert.assertEquals(20, service.library.prefs.getInt("coverLyricSize", -1))
            Assert.assertEquals(25, service.library.lyricSize)
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(
            androidx.compose.ui.semantics.SemanticsActions.Dismiss)).performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.Dismiss)
        compose.onNodeWithContentDescription("收起播放页").performClick()
        compose.onNodeWithText("我最喜爱").assertDoesNotExist()
        compose.onNodeWithText("本机喜爱").assertDoesNotExist()
        compose.runOnIdle {
            Assert.assertTrue(service.library.load("likes").isEmpty())
            Assert.assertEquals(
                "76000|${song.id}",
                service.library.prefs.getString("resume:album:test", null),
            )
            service.move(1, 0)
            Assert.assertEquals(song, service.current)
            service.move(0, 1)
            service.remove(1)
            Assert.assertEquals(1, service.player.mediaItemCount)
            service.changeMode(2)
            Assert.assertTrue(service.player.shuffleModeEnabled)
            service.sleep(15)
            Assert.assertEquals(900, service.timer)
            service.sleep(0)
            service.clearQueue()
            Assert.assertEquals(0, service.player.mediaItemCount)
            Assert.assertNull(service.current)
            Assert.assertTrue(service.library.load("queue").isEmpty())
        }
    }
}
