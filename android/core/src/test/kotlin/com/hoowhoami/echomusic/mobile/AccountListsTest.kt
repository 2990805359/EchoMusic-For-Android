package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class AccountListsTest {
    private fun fixture(block: (String, JSONObject) -> JSONObject) =
        object : KuGou({ "" }, "", { obj() }) {
            override suspend fun call(module: String, args: JSONObject) = block(module, args)
        }

    @Test fun combinedPlaylistEditKeepsOtherFields() {
        var writes = 0
        var version = 3L
        val api = fixture { module, args ->
            if (module == "user_playlist") obj("data" to obj("total_ver" to version))
            else {
                assertEquals("playlist_update", module)
                assertEquals("新名字", args.text("name"))
                assertEquals("文字", args.text("intro"))
                assertEquals("保留", args.text("tags"))
                assertEquals("custom/test.jpg", args.text("pic"))
                assertEquals(2, args.optInt("sort"))
                assertFalse(args.has("is_pri"))
                writes++
                obj("status" to 1)
            }
        }
        val list = AccountList(Entry("旧名", "mine", "1"), ShelfGroup.OWN, false, 2, 1, version, "保留")
        runBlocking { api.editPlaylist(list, "新名字", "文字", "test.jpg") }
        version++
        assertThrows(MusicError::class.java) { runBlocking { api.editPlaylist(list, "新名字", "文字", "test.jpg") } }
        assertEquals(1, writes)
    }

    @Test fun missingPlaylistTracksRetainFileIdsAndNames() {
        val row = obj("fileid" to 23, "addtime" to 1234, "filename" to "歌手 - 曲目")
        assertNull(Song.parse(row))
        val track = Song.parse(row, playlist = true)!!
        assertEquals("曲目", track.title)
        assertEquals("23", track.file)
        assertEquals(1234L, track.addedAt)
        assertEquals(track, decodeSongs(listOf(track).encode()).single())
    }

    @Test fun privacyAndSharingUseGlobalIdAndVerifyServerState() {
        val row = obj("name" to "自建", "listid" to 22, "list_create_gid" to "collection_3_11_22_1",
            "is_pri" to 0, "total_ver" to 5)
        val list = row.accountList("11")!!
        assertEquals("collection_3_11_22_1", playlistId(list.kugouLink("11")!!))
        val saved = row.accountList("33")!!
        assertTrue(saved.kugouLink("33")!!.endsWith("&cType=1"))
        assertNull(list.copy(privateList = true).kugouLink("11"))
        assertNull(list.copy(globalId = "").kugouLink("11"))
        var accept = true
        val api = fixture { module, args ->
            when (module) {
                "user_playlist" -> obj("data" to obj("total_ver" to 5, "info" to JSONArray().put(row)))
                "playlist_update" -> {
                    assertEquals(22, args.getInt("listid"))
                    if (accept) row.put("is_pri", args.getInt("is_pri"))
                    obj("status" to 1)
                }
                else -> error(module)
            }
        }
        runBlocking {
            api.updatePrivacy("11", list, true)
            api.updatePrivacy("11", row.accountList("11")!!, false)
        }
        accept = false
        assertThrows(MusicError::class.java) { runBlocking { api.updatePrivacy("11", list, true) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.updatePrivacy("33", saved, true) } }
    }

    @Test fun batchAddPreservesSelectionOrderAndDeduplicates() = runBlocking {
        val api = fixture { module, args ->
            assertEquals("playlist_tracks_add", module)
            assertEquals("42", args.text("listid"))
            assertEquals("甲 - 歌，名|AA|1|2,乙 - 歌｜名|BB|3|4", args.text("data"))
            obj("status" to 1)
        }
        val first = Song("歌,名", "甲", "AA", mix = "2", albumId = "1")
        val second = Song("歌|名", "乙", "BB", mix = "4", albumId = "3")
        api.addTracks(Entry("歌单", "mine", "42"), listOf(first, second, first))
    }

    @Test fun cloudHeartUsesOwnedFlagAndPlaylistFile() {
        val defaults = obj("name" to "默认收藏", "type" to 0, "is_def" to 1, "listid" to 1).accountList("17")!!
        val liked = obj("name" to "红心", "is_def" to 2, "listid" to 2).accountList("17")!!
        val foreign = obj("name" to "我喜欢", "list_create_userid" to 90, "listid" to 3).accountList("17")!!
        assertNull(listOf(defaults, foreign).likedEntry())
        val entry = listOf(defaults, foreign, liked).likedEntry()!!
        assertEquals("2", entry.id)
        val log = mutableListOf<Pair<String, JSONObject>>()
        val api = fixture { name, args -> log.add(name to args); obj("status" to 1) }
        val song = Song("a,b", "c|d", hash = "abc", mix = "78", albumId = "56")
        val row = Song.parse(obj("fileid" to 55, "song_info" to obj("hash" to "ABC", "songname" to "a,b")))!!
        assertTrue(row.matchesLiked(song))
        runBlocking {
            api.changeTrack(entry, song)
            api.changeTrack(entry, row, remove = true)
        }
        assertEquals(listOf("playlist_tracks_add", "playlist_tracks_del"), log.map { it.first })
        assertEquals("c｜d - a，b|abc|56|78", log.first().second.getString("data"))
        assertEquals("55", log.last().second.getString("fileids"))
    }

    @Test fun guardAccountOperations() {
        val log = mutableListOf<Pair<String, JSONObject>>()
        val api = fixture { name, args -> log.add(name to args); obj("status" to 1) }
        val list = obj("name" to "收藏", "listid" to 94, "list_create_gid" to "collection_3_11_22_1")
            .accountList("33")!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { api.manageList(list.copy(pinned = true), null) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { api.manageList(list, "改名") }
        }
        assertTrue(log.isEmpty())
        runBlocking {
            api.manageList(list, null)
            api.savePublicList(list.entry, "33")
            api.manageList(list.copy(group = ShelfGroup.OWN, intro = "简介"), " 新名字 ")
        }
        assertEquals(listOf("playlist_del", "playlist_add", "playlist_update"), log.map { it.first })
        assertEquals(94L, log[0].second.getLong("listid"))
        assertEquals(22L, log[1].second.getLong("list_create_listid"))
        assertEquals("新名字", log[2].second.getString("name"))
        assertEquals("简介", log[2].second.getString("intro"))
    }

    @Test
    fun allPagesWithDifferentIdentifiers() = runBlocking {
        val requests = mutableListOf<Int>()
        val api = fixture { name, args ->
            assertEquals("user_playlist", name)
            assertEquals(30, args.getInt("pagesize"))
            val page = args.getInt("page")
            requests.add(page)
            val rows = JSONArray()
            if (page == 1) {
                for (i in 1..30) rows.put(
                    obj(
                        "listid" to i,
                        "list_create_userid" to 17,
                        "name" to "歌曲$i",
                        "sort" to (31 - i),
                    )
                )
            } else {
                rows.put(obj("listid" to 30, "name" to "歌曲30", "type" to 0, "sort" to 1))
                rows.put(
                    obj(
                        "listid" to 111,
                        "name" to "我的最爱",
                        "is_def" to 2,
                        "list_create_gid" to "collection_3_17_99_0",
                        "song_count" to 43,
                    )
                )
                rows.put(
                    obj(
                        "listid" to 45,
                        "name" to "他人歌单",
                        "list_create_userid" to 20,
                        "list_create_gid" to "collection_3_20_31_1",
                    )
                )
                rows.put(
                    obj("listid" to 46, "name" to "专辑", "source" to 2, "list_create_listid" to 123)
                )
            }
            obj("status" to 1, "data" to obj("info" to rows))
        }
        val lists = api.accountPlaylists("17")
        assertEquals(listOf(1, 2), requests)
        assertEquals(33, lists.size)
        assertEquals(Entry("我的最爱", "mine", "99", "43 首", trackCount = 43), lists.first().entry)
        assertEquals("30", lists[1].entry.id)
        assertEquals("collection_3_20_31_1", lists.single { it.group == ShelfGroup.SAVED }.entry.id)
        assertEquals("123", lists.single { it.group == ShelfGroup.ALBUM }.entry.id)
    }

    @Test
    fun repeatedPageStopsAndDenialIsNotAnEmptyShelf() {
        var calls = 0
        val api = fixture { _, _ ->
            calls++
            check(calls <= 2)
            obj(
                "info" to JSONArray().put(obj("name" to "我的", "listid" to 12, "type" to 0)),
                "total" to 300,
            )
        }
        assertEquals(1, runBlocking { api.accountPlaylists("1") }.size)
        assertEquals(2, calls)
        assertThrows(MusicError::class.java) {
            runBlocking { fixture { _, _ -> obj("status" to 0) }.accountPlaylists("1") }
        }
    }

    @Test
    fun entireCloudPlaylistUsesAccountListId() = runBlocking {
        val api = fixture { name, args ->
            assertEquals("playlist_track_all_new", name)
            assertEquals("55", args.text("listid"))
            val rows = JSONArray()
            val page = args.optInt("page")
            val size = args.optInt("pagesize")
            for (i in ((page - 1) * size + 1)..minOf(305, page * size)) rows.put(
                obj("name" to "艺人 - 曲目$i", "hash" to "hash$i", "album_audio_id" to i)
            )
            obj("data" to obj("info" to rows, "total" to 305))
        }
        val progress = mutableListOf<Int>()
        val tracks = api.playlist("55", true) { progress.add(it) }
        assertEquals(listOf(300, 305), progress)
        assertEquals("艺人", tracks.last().artist)
        assertEquals("曲目305", tracks.last().title)
    }

    @Test
    fun playlistAfterDeletionUsesFreshTotalAndIgnoresPageCount() = runBlocking {
        val shorter = fixture { _, _ ->
            val rows = JSONArray()
            for (i in 1..50) rows.put(obj("songname" to "曲目$i", "hash" to "hash$i"))
            obj("data" to obj("info" to rows, "total" to 50))
        }
        val first = shorter.nextBatch(Entry("自建", "mine", "55", trackCount = 51), PagedResults())
        assertEquals(50, first.total)
        assertFalse(first.more)
        val api = fixture { _, args ->
            val page = args.getInt("page")
            check(page <= 2)
            val rows = JSONArray()
            val size = args.getInt("pagesize")
            for (i in ((page - 1) * size + 1)..minOf(301, page * size))
                rows.put(obj("songname" to "曲目$i", "hash" to "hash$i"))
            val data = obj("info" to rows, "count" to rows.length())
            if (page == 2) data.put("total", 301)
            obj("data" to data)
        }
        assertEquals(301, api.playlist("55", true, expected = 302) {}.size)
    }

    @Test
    fun explicitCreationRespectsVisibilityAndConfirmation() {
        var sent = 0
        val api = fixture { module, args ->
            assertEquals("playlist_add", module)
            assertEquals("17", args.text("list_create_userid"))
            assertEquals("旅行", args.text("name"))
            assertEquals(0, args.getInt("type"))
            assertEquals(if (sent == 0) 1 else 0, args.getInt("is_pri"))
            obj("status" to if (sent++ == 0) 1 else 0)
        }
        runBlocking { api.createAccountPlaylist("17", " 旅行 ", true) }
        assertThrows(MusicError::class.java) {
            runBlocking { api.createAccountPlaylist("17", "旅行", false) }
        }
        assertEquals(2, sent)
        assertNotEquals(
            Entry("a", "mine", "1").resumeKey("17"),
            Entry("a", "mine", "1").resumeKey("18"),
        )
    }
}
