package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

enum class ShelfGroup(val label: String) {
    OWN("自建歌单"),
    SAVED("收藏歌单"),
    ALBUM("收藏专辑"),
}

data class AccountList(
    val entry: Entry,
    val group: ShelfGroup,
    val pinned: Boolean,
    val order: Int,
    val accountId: Long = 0,
    val version: Long = 0,
    val tags: String = "",
    val intro: String = "",
    val likedList: Boolean = false,
    val globalId: String = "",
    val privateList: Boolean? = null,
)

private val collectionId = Regex("collection_3_([0-9]+)_([0-9]+)_[0-9]+")

fun JSONObject.accountList(owner: String): AccountList? {
    val name =
        text("name", "specialname", "albumname", "album_name").clean().ifBlank {
            return null
        }
    fun identifier(vararg fields: String) =
        fields
            .firstNotNullOfOrNull {
                text(it).takeUnless { value -> value.isEmpty() || value == "0" || value == "-1" }
            }
            .orEmpty()
    val publicId = identifier("list_create_gid", "global_collection_id", "gid", "specialid")
    val collection = collectionId.matchEntire(publicId)?.groupValues
    val creator = collection?.get(1) ?: identifier("list_create_userid")
    val likedList = optInt("is_def") == 2 || optInt("is_default") == 2
    val own = if (creator.isNotBlank()) creator == owner else likedList || optInt("type", -1) == 0
    val pinned =
        own &&
            (likedList || optInt("is_def") == 1 ||
                optInt("is_default") == 1 ||
                name == "默认收藏" || name in likedNames)
    val listId = identifier("listid")
    val ownId =
        (collection?.get(2) ?: identifier("listid", "list_create_listid")).toLongOrNull()?.takeIf {
            it > 0
        }
    val group: ShelfGroup
    val kind: String
    val id: String
    when {
        optInt("source") == 2 -> {
            group = ShelfGroup.ALBUM
            kind = "album"
            id = identifier("list_create_listid", "musiclib_id", "album_id", "albumid", "specialid")
        }
        own && ownId != null -> {
            group = ShelfGroup.OWN
            kind = "mine"
            id = ownId.toString()
        }
        else -> {
            group = if (own) ShelfGroup.OWN else ShelfGroup.SAVED
            kind = if (publicId.isNotEmpty()) "playlist" else "mine"
            id = publicId.ifBlank { listId }
        }
    }
    if (id.isEmpty()) return null
    val trackCount = text("song_count", "songcount", "count").toIntOrNull()
    val count = trackCount?.let { "$it 首" }
    val nick =
        if (!own)
            text("nickname", "username", "list_create_username").clean().takeIf { it.isNotBlank() }
        else null
    val sub = listOfNotNull(count, nick).joinToString(" · ")
    return AccountList(
        Entry(name, kind, id, sub, text("pic", "imgurl", "cover", "img").let {
            if (it.startsWith("custom/")) "https://imge.kugou.com/custom/400/${it.substringAfterLast('/')}" else it.cover()
        }, trackCount),
        group,
        pinned,
        optInt("sort", Int.MAX_VALUE),
        listId.toLongOrNull() ?: 0,
        optLong("total_ver"),
        text("tags"),
        text("intro"),
        likedList,
        publicId,
        when (optString("is_pri")) {
            "1", "true" -> true
            "0", "false" -> false
            else -> null
        },
    )
}

suspend fun KuGou.accountPlaylists(owner: String): List<AccountList> {
    require((owner.toLongOrNull() ?: 0) > 0)
    val lists = linkedMapOf<Pair<String, String>, AccountList>()
    val size = 30
    var page = 1
    var seen = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val response = call("user_playlist", obj("page" to page, "pagesize" to size))
        currentCoroutineContext().ensureActive()
        val data = response.child("data")
        val rows = response.rows()
        if (
            response.optInt("status", 1) !in listOf(1, 200) ||
                (rows.isEmpty() &&
                    !data.has("info") &&
                    !response.has("info") &&
                    !data.has("list") &&
                    data.optInt("total", -1) != 0 &&
                    response.optJSONArray("data") == null)
        )
            throw MusicError("未能读取账号歌单，请刷新或重新登录")
        val before = lists.size
        for (row in rows) row.accountList(owner)?.let {
            lists[it.entry.kind to it.entry.id] = it.copy(version = data.optLong("total_ver", it.version))
        }
        seen += rows.size
        val total = data.optInt("total", response.optInt("total"))
        if (
            rows.isEmpty() ||
                lists.size == before ||
                (if (total > 0) seen >= total else rows.size < size)
        )
            break
        page++
    }
    return lists.values.sortedWith(
        compareByDescending<AccountList> { it.pinned }.thenBy { it.order }
    )
}

suspend fun KuGou.createAccountPlaylist(owner: String, title: String, privateList: Boolean) {
    require(title.trim().length in 1..40)
    val userId = owner.toLongOrNull()?.takeIf { it > 0 } ?: throw MusicError("请先登录酷狗")
    val response =
        call(
            "playlist_add",
            obj(
                "name" to title.trim(),
                "type" to 0,
                "source" to 1,
                "list_create_userid" to userId,
                "is_pri" to if (privateList) 1 else 0,
            ),
        )
    if (response.optInt("status") != 1) throw MusicError("未确认创建成功，请先刷新歌单")
}

// Long URL used by server/module/playlist_share_official.js before shortening.
fun AccountList.kugouLink(owner: String): String? {
    if (group == ShelfGroup.ALBUM || privateList == true ||
        !globalId.matches(Regex("[A-Za-z0-9_-]{1,128}")) || (owner.toLongOrNull() ?: 0) <= 0) return null
    val own = group == ShelfGroup.OWN
    return "https://activity.kugou.com/share/v-a00a45b0/index.html?u=$owner" +
        "&h1=143298444507010930495471534764048014549&h2=406dd14b2efd5e51affd6da64c84d0f6" +
        "&specialid=${if (own) "-2147483648" else "0"}&global_specialid=$globalId&cType=${if (own) 0 else 1}"
}

suspend fun KuGou.updatePrivacy(owner: String, list: AccountList, privateList: Boolean): List<AccountList> {
    require(list.group == ShelfGroup.OWN && list.accountId > 0 && !list.pinned)
    val latest = call("user_playlist", obj("page" to 1, "pagesize" to 1)).child("data")
    if (latest.optLong("total_ver", -1L) != list.version) throw MusicError("歌单信息已变化，请刷新后重试")
    val result = call("playlist_update", obj("listid" to list.accountId, "total_ver" to list.version,
        "type" to 0, "sort" to (list.order.takeUnless { it == Int.MAX_VALUE } ?: 0),
        "intro" to list.intro, "tags" to list.tags, "is_pri" to if (privateList) 1 else 0))
    if (result.optInt("status") != 1) throw MusicError("酷狗未接受隐私设置")
    val lists = accountPlaylists(owner)
    val updated = lists.find { it.group == ShelfGroup.OWN && it.accountId == list.accountId }
    if (updated?.privateList != privateList) throw MusicError("酷狗尚未确认隐私设置，请刷新后核对")
    return lists
}

suspend fun KuGou.editPlaylist(list: AccountList, name: String, intro: String, filename: String?) {
    require(list.group == ShelfGroup.OWN && list.accountId > 0 && !list.pinned)
    require(name.trim().length in 1..40 && intro.length <= 1000)
    val args = obj("listid" to list.accountId, "total_ver" to list.version, "type" to 0,
        "sort" to (list.order.takeUnless { it == Int.MAX_VALUE } ?: 0),
        "intro" to intro, "tags" to list.tags)
    if (name.trim() != list.entry.title) args.put("name", name.trim())
    if (filename != null) {
        require(filename.matches(Regex("[A-Za-z0-9_-]+[.](jpg|jpeg|png)", RegexOption.IGNORE_CASE)))
        args.put("pic", "custom/$filename")
    }
    val latest = call("user_playlist", obj("page" to 1, "pagesize" to 1)).child("data")
    if (latest.optLong("total_ver", -1L) != list.version) throw MusicError("歌单信息已变化，请刷新后重试")
    if (call("playlist_update", args).optInt("status") != 1)
        throw MusicError("歌单更新未确认，请刷新后核对")
}

suspend fun KuGou.manageList(list: AccountList, newName: String?) {
    require(list.accountId > 0 && !list.pinned)
    val args = obj("listid" to list.accountId)
    val response = if (newName == null) {
        call("playlist_del", args)
    } else {
        require(list.group == ShelfGroup.OWN && newName.trim().length in 1..40)
        call("playlist_update", args.put("name", newName.trim()).put("total_ver", list.version)
            .put("type", 0).put("sort", list.order.takeUnless { it == Int.MAX_VALUE } ?: 0)
            .put("intro", list.intro).put("tags", list.tags))
    }
    if (response.optInt("status") != 1) throw MusicError("未确认操作成功，请刷新歌单核对")
}

suspend fun KuGou.savePublicList(entry: Entry, owner: String) {
    val parts = collectionId.matchEntire(entry.id)?.groupValues ?: throw MusicError("缺少公开歌单编号")
    require(owner.isNotBlank() && parts[1] != owner)
    val response = call("playlist_add", obj("name" to entry.title, "type" to 1, "source" to 1,
        "list_create_userid" to parts[1].toLong(), "list_create_listid" to parts[2].toLong(),
        "list_create_gid" to entry.id))
    if (response.optInt("status") != 1) throw MusicError("未确认收藏成功，请刷新歌单核对")
}

private val likedNames = setOf("我喜欢", "我喜欢的音乐", "我最喜爱", "我的最爱")

fun List<AccountList>.likedEntry(): Entry? {
    val owned = filter { it.group == ShelfGroup.OWN && it.entry.kind == "mine" }
    return (owned.firstOrNull { it.likedList }
        ?: owned.singleOrNull { it.entry.title in likedNames })?.entry
}

fun Song.matchesLiked(other: Song): Boolean =
    if (mix.isNotBlank() && mix != "0" && other.mix.isNotBlank() && other.mix != "0")
        mix == other.mix
    else hash.isNotBlank() && hash.equals(other.hash, ignoreCase = true)

suspend fun KuGou.removeTracks(entry: Entry, songs: List<Song>) {
    require(entry.kind == "mine" && songs.isNotEmpty())
    val ids = songs.map { song ->
        require(song.local.isEmpty() && !song.cloud)
        song.file.toLongOrNull()?.takeIf { it > 0 } ?: throw MusicError("缺少歌单歌曲编号，请刷新后重试")
    }
    val result = call("playlist_tracks_del", obj("listid" to entry.id, "fileids" to ids.distinct().joinToString(",")))
    if (result.optInt("status") != 1) throw MusicError("酷狗未确认歌单更新，请刷新后重试")
}

suspend fun KuGou.changeTrack(entry: Entry, song: Song, remove: Boolean = false) {
    require(entry.kind == "mine")
    if (remove) removeTracks(entry, listOf(song)) else addTracks(entry, listOf(song))
}

suspend fun KuGou.addTracks(entry: Entry, songs: List<Song>) {
    require(entry.kind == "mine" && songs.isNotEmpty())
    val records = songs.distinctBy { it.id }.joinToString(",") { song ->
        require(song.hash.isNotBlank() && song.local.isEmpty() && !song.cloud)
        val name = "${song.artist} - ${song.title}".replace(',', '，').replace('|', '｜')
        "$name|${song.hash}|${song.albumId}|${song.mix}"
    }
    val result = call("playlist_tracks_add", obj("listid" to entry.id, "data" to records))
    if (result.optInt("status") != 1) throw MusicError("酷狗未确认歌单更新，请刷新后重试")
}
