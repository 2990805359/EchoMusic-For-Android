package com.hoowhoami.echomusic.mobile

import org.json.JSONObject

val albumRegions = mapOf("全部" to "", "华语" to "chn", "欧美" to "eur", "日本" to "jpn", "韩国" to "kor")
val artistTypes = mapOf("全部" to 0, "华语" to 1, "粤语" to 7, "闽南语" to 8, "韩国" to 6,
    "日本" to 5, "欧美" to 2, "音乐人" to 0, "其他" to 4)
val artistGenders = listOf("全部", "男", "女", "组合")

fun artistQuery(gender: String, type: String) = obj(
    "sextypes" to artistGenders.indexOf(gender).coerceAtLeast(0),
    "type" to artistTypes.getValue(type), "musician" to if (type == "音乐人") 3 else 0,
    "hotsize" to 200,
)

fun JSONObject.newAlbums(region: String): List<Entry> {
    val data = child("data")
    return albumRegions.values.filter { it.isNotEmpty() && (region == "全部" || it == albumRegions[region]) }
        .flatMap { data.optJSONArray(it).objects() }
        .sortedByDescending { it.text("publishtime") }
        .mapNotNull { row ->
            val album = row.entry("album") ?: return@mapNotNull null
            album.copy(sub = listOf(album.sub, row.text("publishtime").take(10))
                .filter { it.isNotBlank() }.joinToString(" · "))
        }.distinctBy { it.id }
}

fun JSONObject.artistGroups() = child("data").optJSONArray("info").objects()
    .filter { it.optJSONArray("singer")?.length() ?: 0 > 0 }
    .associate { it.text("title") to it.optJSONArray("singer").objects() }

fun Map<String, List<JSONObject>>.artists(initial: String) =
    (if (initial == "全部") values.flatten() else get(initial).orEmpty()).mapNotNull { row ->
        val artist = row.entry("artist") ?: return@mapNotNull null
        val fans = row.optLong("fanscount", -1)
        val count = if (fans >= 10000) "%.1f万".format(fans / 10000.0) else fans.toString()
        artist.copy(sub = if (fans >= 0) "$count 粉丝" else "")
    }.distinctBy { it.id }
