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

data class SearchResults(
    val songs: List<Song> = emptyList(),
    val entries: List<Entry> = emptyList(),
    val offset: Int = 0,
    val more: Boolean = false,
    val bytes: Long = 0,
) {
    val count get() = songs.size + entries.size
}

suspend fun KuGou.searchBatch(e: Entry, previous: SearchResults): SearchResults = withContext(Dispatchers.Default) {
    // Page numbers are one-based. Count raw rows, including duplicates, when advancing.
    val size = if (previous.offset == 0) 50 else 10
    val page = previous.offset / size + 1
    val args = obj("page" to page, "pagesize" to size, "keywords" to e.title)
    val response = when (e.id) {
        "book" -> call("longaudio_search", args)
        "album" -> albums(e.title, page, size)
        else -> call("search", args.put("type", e.id))
    }
    val rows = response.rows()
    val category = when (e.id) {
        "special" -> "playlist"
        "author" -> "artist"
        "book" -> "song"
        else -> e.id
    }
    val songs = if (category == "song") (previous.songs + response.tracks()).distinctBy { it.id } else emptyList()
    val entries = if (category == "song") emptyList()
        else (previous.entries + rows.mapNotNull { it.entry(category) }).distinctBy { it.id }
    val next = previous.offset + rows.size
    val total = response.child("data").optInt("total", -1)
    SearchResults(
        songs, entries, next,
        rows.size >= size && (total <= 0 || next < total) && songs.size + entries.size > previous.count,
        previous.bytes + response.toString().toByteArray().size,
    )
}
