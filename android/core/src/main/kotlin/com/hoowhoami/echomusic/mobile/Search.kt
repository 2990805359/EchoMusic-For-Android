package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

fun JSONObject.suggestions(): List<String> =
    rows().filterNot { it.text("LableName").equals("MV", true) }
        .flatMap { it.optJSONArray("RecordDatas").objects() }
        .map { it.text("HintInfo").clean() }
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }

data class CloudSpace(val capacity: Long, val used: Long?)

fun JSONObject.cloudSpace(): CloudSpace? {
    val total = text("max_size", "capacity", "total_space").toLongOrNull()?.takeIf { it > 0 } ?: return null
    val available = text("availble_size", "available_size", "available").toLongOrNull()?.takeIf { it in 0..total }
    val used = text("used_size", "used_space").toLongOrNull()?.takeIf { it in 0..total }
    return CloudSpace(total, used ?: available?.let { total - it })
}

data class PagedResults(
    val songs: List<Song> = emptyList(),
    val entries: List<Entry> = emptyList(),
    val comments: List<JSONObject> = emptyList(),
    val offset: Int = 0,
    val more: Boolean = false,
    val bytes: Long = 0,
    val total: Int? = null,
    val space: CloudSpace? = null,
) {
    val count get() = songs.size + entries.size + comments.size
}

private fun JSONObject.commentRows(): List<JSONObject> =
    listOf(this, child("data")).flatMap { root ->
        listOf("list", "comments", "comment_list", "reply_list").flatMap {
            root.optJSONArray(it).objects()
        }
    }.ifEmpty { rows() }

private fun JSONObject.commentKey(reply: Boolean) = (if (reply) text("pid", "id", "comment_id", "ori_cmt_id") else text("id", "tid", "comment_id")).ifBlank {
    listOf(text("user_id", "user_name"), text("addtime", "time"), text("content", "text")).joinToString("|")
}

suspend fun KuGou.nextBatch(e: Entry, previous: PagedResults, fillCollection: Boolean = false): PagedResults {
    // The first 50 raw rows occupy pages 1–5 at the subsequent page size.
    val size = if (previous.offset == 0 || (fillCollection && previous.offset % 50 == 0)) 50 else 10
    val page = previous.offset / size + 1
    val args = obj("page" to page, "pagesize" to size)
    val id = e.id
    val response = when (e.kind) {
        "result" -> {
            args.put("keywords", e.title)
            when (id) {
                "book" -> call("longaudio_search", args)
                "album" -> albums(e.title, page, size)
                else -> call("search", args.put("type", id))
            }
        }
        "mine" -> call("playlist_track_all_new", args.put("listid", id))
        "playlist" -> call("playlist_track_all", args.put("id", id))
        "playlists" -> call("top_playlist", args.put("category_id", id.ifBlank { "0" }))
        "rank" -> call("rank_audio", args.put("rankid", id))
        "album" -> call("album_songs", args.put("id", id))
        "artist" -> call("artist_audios_new", args.put("id", id).put("sort", e.artistSort))
        "cloud" -> call("user_cloud", args)
        "releases" -> call("top_song", args.put("tab", id))
        "comments" -> call("comment_music", args.put("mixsongid", id))
        "replies" -> {
            if (e.commentCode.isNotBlank()) args.put("code", e.commentCode)
            val floor = call("comment_floor", args.put("mixsongid", id).put("tid", e.sub).put("special_id", e.cover))
            if (floor.optInt("status", 1) == 0 || floor.child("data").optInt("err_code", floor.optInt("err_code")) != 0)
                throw MusicError("回复加载失败，请稍后重试")
            floor
        }
        "daily" -> call("everyday_recommend")
        "fm" -> call("personal_fm", obj("action" to "play", "mode" to "normal"))
        "style" -> call("everyday_style_recommend", obj("tagids" to id))
        "ranks" -> call("rank_list")
        else -> throw MusicError("暂不支持此列表")
    }
    if (e.kind in listOf("playlist", "mine") && response.optInt("status", 1) !in listOf(1, 200))
        throw MusicError("歌单读取失败，请检查登录状态或歌单权限")
    return withContext(Dispatchers.Default) {
        val category = when (e.kind) {
            "result" -> when (id) {
                "special" -> "playlist"
                "author" -> "artist"
                "book" -> "song"
                else -> id
            }
            "comments", "replies" -> "comment"
            "playlists" -> "playlist"
            "ranks" -> "rank"
            else -> "song"
        }
        val rows = if (category == "comment") response.commentRows() else response.rows()
        val consumed = if (e.kind == "result" && id == "album")
            response.optInt("sourceRowCount", rows.size) else rows.size
        val next = (page - 1) * size + consumed
        val playlist = e.kind == "mine" || e.kind == "playlist"
        val total = if (e.kind == "cloud") response.child("data").text("list_count", "count", "total").toIntOrNull()
            ?: previous.total ?: -1
        else if (playlist) {
            val hint = previous.total ?: e.trackCount?.takeIf { e.kind == "mine" && next >= 50 }
            response.trackTotal(next, hint) ?: -1
        } else response.child("data").optInt(if (e.kind == "replies") "comments_num" else "total",
            response.optInt("comments_num", response.child("data").optInt("total", response.optInt("total", -1))))
        val batch = when (category) {
            "song" -> PagedResults(songs = (previous.songs + rows.mapNotNull {
                Song.parse(it, e.kind == "cloud", playlist)
            }).distinctBy { it.id })
            "comment" -> {
                // Pinned comments may repeat on every page and do not advance the regular list.
                val hot = listOf(response, response.child("data")).flatMap { it.optJSONArray("hot_list").objects() }
                PagedResults(comments = (previous.comments + hot + rows).distinctBy { it.commentKey(e.kind == "replies") })
            }
            else -> PagedResults(entries = (previous.entries + rows.mapNotNull { it.entry(category) }).distinctBy { it.id })
        }
        val pageable = e.kind !in listOf("daily", "fm", "style", "ranks")
        // Some endpoints cap the initial request below 50. A reported total can
        // still establish that more rows exist. Never loop on a repeated page.
        val hasNext = if (total > 0) next < total else consumed >= size
        batch.copy(
            space = if (e.kind == "cloud") response.child("data").cloudSpace() ?: response.cloudSpace() ?: previous.space else null,
            offset = next,
            total = total.takeIf { it > 0 },
            more = pageable && hasNext && consumed > 0 && batch.count > previous.count,
            bytes = previous.bytes + response.toString().toByteArray().size,
        )
    }
}
