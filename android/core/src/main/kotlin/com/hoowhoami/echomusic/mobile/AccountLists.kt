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
    val own = if (creator.isNotBlank()) creator == owner else optInt("type", -1) == 0
    val pinned =
        own &&
            (optInt("is_def") in 1..2 ||
                optInt("is_default") == 1 ||
                name in setOf("默认收藏", "我喜欢", "我最喜爱"))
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
    val count = text("song_count", "songcount", "count").toIntOrNull()?.let { "$it 首" }
    val nick =
        if (!own)
            text("nickname", "username", "list_create_username").clean().takeIf { it.isNotBlank() }
        else null
    val sub = listOfNotNull(count, nick).joinToString(" · ")
    return AccountList(
        Entry(name, kind, id, sub, text("pic", "imgurl", "cover", "img").cover()),
        group,
        pinned,
        optInt("sort", Int.MAX_VALUE),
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
        for (row in rows) row.accountList(owner)?.let { lists[it.entry.kind to it.entry.id] = it }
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
