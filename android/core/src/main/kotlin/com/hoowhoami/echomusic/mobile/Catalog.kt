package com.hoowhoami.echomusic.mobile

import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

fun String.clean() = replace(Regex("<[^>]+>"), "").replace("&amp;", "&").trim()

fun String.secure() =
    replaceFirst(Regex("^http://"), "https://").takeIf { it.startsWith("https://") }.orEmpty()

fun String.cover() = secure().replace("{size}", "400").replace("c1.kgimg.com", "imge.kugou.com")

fun time(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
    else "%02d:%02d".format(Locale.ROOT, s / 60, s % 60)
}

fun releaseYear(value: String): String {
    val date = value.trim()
    if (date.length in listOf(10, 13) && date.all { it.isDigit() }) {
        val stamp = date.toLong()
        return java.time.Instant.ofEpochMilli(if (date.length == 10) stamp * 1000 else stamp)
            .atOffset(java.time.ZoneOffset.ofHours(8)).year.takeIf { it in 1900..2100 }?.toString().orEmpty()
    }
    return date.take(4).takeIf { it.toIntOrNull() in 1000..2100 }.orEmpty()
}

data class Song(
    val title: String,
    val artist: String,
    val hash: String = "",
    val mix: String = "",
    val album: String = "",
    val albumId: String = "",
    val cover: String = "",
    val ms: Long = 0,
    val local: String = "",
    val mv: String = "",
    val cloud: Boolean = false,
    val file: String = "",
    val singerId: String = "",
    val quality: String = "",
    val vip: Boolean = false,
    val year: String = "",
    val downloadedLevel: String = "",
    val highHash: String = "",
    val highBytes: Long = 0,
    val cloudKey: String = "",
    val alias: String = "",
    val addedAt: Long = 0,
    val missingRef: String = "",
) {
    val id
        get() = local.ifEmpty {
            if (hash.isEmpty() && file.isNotBlank()) "unavailable:$file"
            else (if (cloud) "cloud:" else "kg:") + hash.lowercase() + ":" + mix
        }

    fun json() =
        obj(
            "title" to title,
            "artist" to artist,
            "hash" to hash,
            "mix" to mix,
            "album" to album,
            "albumId" to albumId,
            "cover" to cover,
            "ms" to ms,
            "local" to local,
            "mv" to mv,
            "cloud" to cloud,
            "file" to file,
            "singerId" to singerId,
            "quality" to quality,
            "vip" to vip,
            "year" to year,
            "downloadedLevel" to downloadedLevel,
            "highHash" to highHash,
            "highBytes" to highBytes,
            "cloudKey" to cloudKey,
            "alias" to alias,
            "addedAt" to addedAt,
            "missingRef" to missingRef,
        )

    companion object {
        fun restore(j: JSONObject) =
            Song(
                j.text("title"),
                j.text("artist"),
                j.text("hash"),
                j.text("mix"),
                j.text("album"),
                j.text("albumId"),
                j.text("cover"),
                j.optLong("ms"),
                j.text("local"),
                j.text("mv"),
                j.optBoolean("cloud"),
                j.text("file"),
                j.text("singerId"),
                j.text("quality"),
                j.optBoolean("vip"),
                j.text("year"),
                j.text("downloadedLevel"),
                j.text("highHash"),
                j.optLong("highBytes"),
                j.text("cloudKey"),
                j.text("alias"),
                j.optLong("addedAt"),
                j.optString("missingRef"),
            )

        // Search, chart, FM, artist, album and saved playlist responses use different schemas.
        fun parse(raw: JSONObject, cloud: Boolean = false, playlist: Boolean = false): Song? {
            val r = raw.optJSONObject("song_info") ?: raw
            val a = r.child("audio_info")
            val album =
                r.optJSONObject("album_info")
                    ?: r.optJSONArray("album")?.optJSONObject(0)
                    ?: r.child("albuminfo")
            val base = r.child("base")
            val extra =
                r.optJSONObject("trans_param") ?: r.child("copyright").child("trans_param_departed")
            val high = sequenceOf(r, a, raw, base, extra).mapNotNull { item ->
                val res = item.child("Res")
                val hash = res.text("Hash", "hash").ifBlank { item.text("hash_high", "ResHash", "reshash") }
                if (hash.isBlank()) null else hash to (res.text("FileSize", "filesize", "size")
                    .ifBlank { item.text("filesize_high", "ResFileSize", "resfilesize") }.toLongOrNull() ?: 0L)
            }.firstOrNull()
            val goods = r.optJSONArray("relate_goods")?.optJSONObject(0) ?: JSONObject()
            fun field(vararg names: String) =
                sequenceOf(r, base, a, extra, goods, goods.child("info"))
                    .map { it.text(*names) }
                    .firstOrNull { it.isNotEmpty() }
                    .orEmpty()
                    .clean()
            val hash =
                field(
                    "FileHash",
                    "hash",
                    "hash_128",
                    "filehash",
                    "hash_std",
                    "file_hash",
                    "audio_hash",
                    "Hash",
                )
            if (hash.isEmpty() && !(playlist && raw.text("fileid", "file_id").isNotBlank())) return null
            val full =
                field("FileName", "filename", "file_name", "name")
                    .replace(Regex("(?i)\\.(mp3|flac|m4a|wav|ogg)$"), "")
            val persons =
                (r.optJSONArray("Singers")
                        ?: r.optJSONArray("authors")
                        ?: r.optJSONArray("singer_info"))
                    .objects()
                    .map { it.optJSONObject("base") ?: it }
            val artist =
                field(
                        "SingerName",
                        "author_name",
                        "singername",
                        "singer_name",
                        "singer",
                        "author",
                        "artist",
                    )
                    .ifEmpty {
                        persons.joinToString("、") { it.text("name", "author_name", "singername") }
                    }
                    .ifEmpty { full.substringBefore(" - ", "未知歌手") }
            val title =
                field("SongName", "songname", "audio_name", "song_name", "title")
                    .ifEmpty { full }
                    .substringAfter(" - ")
                    .ifEmpty { "未知歌曲" }
            val dur =
                field("timelen", "timelength", "duration_128", "timelength_128").toLongOrNull()
                    ?: (field("time_length", "Duration", "duration").toLongOrNull() ?: 0).let {
                        if (it > 86400) it else it * 1000
                    }
            val cover =
                field(
                        "Image",
                        "album_sizable_cover",
                        "sizable_cover",
                        "album_cover",
                        "union_cover",
                        "imgurl",
                        "img",
                        "pic",
                        "cover",
                    )
                    .ifEmpty { album.text("sizable_cover", "album_cover", "cover", "img") }
                    .cover()
            val privilege = field("privilege", "Privilege", "media_privilege", "audio_privilege")
                .ifEmpty { r.child("privilege_download").text("privilege") }
                .ifEmpty { raw.text("privilege", "Privilege", "media_privilege") }
            val payType = (r.optJSONArray("download") ?: raw.optJSONArray("download"))
                ?.optJSONObject(0)?.text("pay_type", "PayType").orEmpty()
                .ifEmpty { field("pay_type", "PayType", "payType", "media_pay_type") }
                .ifEmpty { raw.text("pay_type", "PayType", "media_pay_type") }
            return Song(
                title,
                artist,
                hash,
                field(
                    "MixSongID",
                    "mixsongid",
                    "album_audio_id",
                    "mix_song_id",
                    "audio_id",
                    "Audioid",
                ),
                field("AlbumName", "album_name", "albumname").ifEmpty {
                    album.text("album_name", "albumname", "name")
                },
                field("AlbumID", "AlbumId", "albumid", "album_id", "ori_album_id").ifEmpty {
                    album.text("id", "album_id", "albumid")
                },
                cover,
                dur,
                addedAt = if (playlist) raw.text("addtime", "add_time", "collect_time", "collecttime", "create_time")
                    .ifBlank { field("addtime", "add_time", "collect_time", "collecttime") }
                    .toLongOrNull() ?: 0 else 0,
                mv = field("MVHash", "mvhash", "video_hash", "mv_hash"),
                cloud = cloud,
                cloudKey = if (cloud) raw.text("kv_id", "kvid", "cloud_file_id")
                    .ifBlank { field("kv_id", "kvid", "cloud_file_id") } else "",
                file = if (cloud) field("audio_id", "audioid", "fileid", "file_id")
                    else raw.text("fileid", "file_id").ifBlank { field("fileid", "file_id") },
                singerId =
                    persons.firstOrNull()?.text("id", "author_id", "singerid").orEmpty().ifEmpty {
                        field("author_id", "singerid", "SingerId")
                    },
                year = sequenceOf(r, a, base, extra, raw, album).map {
                    releaseYear(it.text("audio_publish_date", "publish_date", "publish_time", "publishtime", "PublishTime",
                        "PublishDate", "publishdate", "release_date", "publish_year", "year"))
                }.firstOrNull { it.isNotEmpty() }.orEmpty(),
                quality = if (cloud) cloudQuality(field("bitrate", "bit_rate"), field("ext", "extendname")
                    .ifBlank { field("filename", "file_name", "name").substringAfterLast('.', "") })
                    else highestQuality(listOf(r, a, raw, base, extra).distinct()),
                highHash = high?.first.orEmpty(),
                highBytes = high?.second ?: 0L,
                vip = privilege == "10" && payType == "3",
            )
        }
    }
}

internal fun cloudQuality(rate: String, extension: String): String {
    val value = rate.toIntOrNull() ?: 0
    val kbps = if (value > 10000) value / 1000 else value
    return when {
        value == 5 -> "Hi-Res"
        value == 4 || extension.lowercase() in setOf("flac", "ape", "alac") -> "SQ"
        value == 3 -> "HQ"
        value in 1..2 -> "标准"
        kbps >= 16 -> "$kbps kbps"
        extension.lowercase() in setOf("mp3", "wav", "m4a", "aac", "ogg", "opus") -> extension.uppercase()
        else -> "原文件"
    }
}

private fun highestQuality(records: List<JSONObject>): String {
    var level = 0
    var mask = 0
    for (r in records) {
        val map = r.optJSONObject("qualitymap")
        if (map != null) {
            mask = mask or (map.text("attr0").toIntOrNull()?.takeIf { it >= 0 }
                ?: map.text("bits").takeLast(8).toLongOrNull(16)?.toInt() ?: 0)
        }
        fun hasHash(key: String, vararg names: String) =
            r.optJSONObject(key)?.text("Hash", "hash").orEmpty().isNotEmpty() ||
                r.text(*names).isNotEmpty()
        if (hasHash("Res", "hash_high", "reshash", "ResHash")) return "Hi-Res"
        if (hasHash("SQ", "hash_flac", "sqhash", "SQHash")) level = maxOf(level, 5)
        if (hasHash("HQ", "hash_320", "320hash", "HQHash")) level = maxOf(level, 4)
        for (good in (r.optJSONArray("relate_goods") ?: r.optJSONArray("relateGoods")).objects()) {
            val q = good.text("quality", "Quality", "q").lowercase()
            if (q.startsWith("viper")) continue
            val rank = when (q) {
                "high", "hires", "hi-res", "res" -> 6
                "flac", "sq" -> 5
                "320", "hq" -> 4
                else -> good.text("level", "quality_level", "qualityLevel", "quality").toIntOrNull()
            }
            if (rank != null && rank in 4..6) level = maxOf(level, rank)
        }
    }
    return when {
        level == 6 || mask and 64 != 0 -> "Hi-Res"
        level == 5 || mask and 32 != 0 -> "SQ"
        level == 4 || mask and 16 != 0 -> "HQ"
        else -> ""
    }
}

fun List<Song>.encode() = JSONArray(map { it.json() }).toString()

fun decodeSongs(data: String?) =
    runCatching { JSONArray(data ?: "[]").objects().map(Song::restore) }.getOrDefault(emptyList())

fun JSONObject.rows(): List<JSONObject> {
    val d = child("data")
    for (root in listOf(d, d.child("songs"), d.child("info"), child("info"), this)) {
        for (key in
            listOf(
                "lists",
                "special_list",
                "list",
                "info",
                "song_list",
                "songlist",
                "songs",
                "data",
                "items",
                "audio_list",
                "music_list",
                "files",
                "file_list",
                "authors",
                "album_list",
                "hot_list",
                "comments",
                "comment_list",
                "listinfo",
                "rank_list",
            )) {
            val rows = root.optJSONArray(key).objects()
            if (rows.isNotEmpty()) return rows
        }
    }
    return emptyList()
}

fun JSONObject.tracks(cloud: Boolean = false) =
    rows().mapNotNull { Song.parse(it, cloud) }.distinctBy { it.id }

data class Entry(
    val title: String,
    val kind: String,
    val id: String = "",
    val sub: String = "",
    val cover: String = "",
    val trackCount: Int? = null,
    val commentCode: String = "",
    val artistSort: String = "new",
)

// Share only public catalog identifiers.
fun Entry.shareLink(): String? {
    if (kind !in setOf("album", "artist", "playlist") || !Regex("[A-Za-z0-9_-]{1,128}").matches(id))
        return null
    return when (kind) {
        "artist" -> "https://www.kugou.com/singer/info/$id.html"
        "playlist" -> "https://activity.kugou.com/share/v-a00a45b0/index.html?global_specialid=$id&cType=1"
        else -> "https://www.kugou.com/album/info/$id.html"
    }
}

fun Entry.resumeKey(owner: String = ""): String? =
    when (kind) {
        "album",
        "artist",
        "playlist",
        "playlistLocal",
        "mine",
        "rank",
        "local" ->
            if (kind == "mine" && owner.isNotBlank()) "resume:mine:$owner:$id"
            else "resume:$kind:$id"
        else -> null
    }

// Always match by ID. Tracks can move, e.g. after a playlist edit or chart update.
fun resumePoint(raw: String?, tracks: List<Song>): Pair<Int, Long>? {
    if (raw.isNullOrBlank()) return null
    val at = raw.substringBefore('|').toLongOrNull() ?: return null
    val idx = tracks.indexOfFirst { it.id == raw.substringAfter('|', "") }
    if (idx < 0 || at < 0) return null
    val duration = tracks[idx].ms
    return idx to (if (duration > 0 && at >= duration) 0L else at)
}

fun JSONObject.entry(kind: String): Entry? {
    val name =
        text(
                "rankname",
                "rank_name",
                "specialname",
                "SpecialName",
                "AlbumName",
                "album_name",
                "albumname",
                "MVName",
                "MvName",
                "video_name",
                "mvname",
                "FileName",
                "name",
                "title",
                "SingerName",
                "AuthorName",
                "author_name",
                "singername",
            )
            .clean()
    val id =
        when (kind) {
            "rank" -> text("rankid", "rank_id", "id")
            "artist" ->
                text("AuthorId", "AuthorID", "SingerId", "SingerID", "author_id", "singerid", "id")
            "album",
            "book" -> text("AlbumID", "AlbumId", "album_id", "albumid", "id")
            "mv" -> text("MvHash", "MVHash", "FileHash", "Hash", "hash", "mvhash", "video_hash")
            "mine" -> text("listid", "id")
            else ->
                text(
                    "list_create_gid",
                    "global_collection_id",
                    "GlobalCollectionId",
                    "GlobalCollectionID",
                    "gid",
                    "SpecialID",
                    "specialid",
                    "id",
                )
        }
    if (id.isEmpty() || name.isEmpty()) return null
    return Entry(
        name,
        kind,
        id,
        text(
                "nickname",
                "SingerName",
                "singername",
                "AuthorName",
                "author_name",
                "intro",
                "description",
            )
            .clean(),
        text(
                "Image",
                "Avatar",
                "Pic",
                "imgurl",
                "img",
                "cover",
                "pic",
                "sizable_cover",
                "avatar",
                "sizable_avatar",
                "banner7url",
                "ImgUrl",
                "album_cover",
            )
            .cover(),
        trackCount = if (kind == "playlist") text("song_count", "songcount", "SongCount").toIntOrNull() else null,
    )
}

suspend fun KuGou.lyricChoices(song: Song, keywords: String = ""): List<JSONObject> {
    val res =
        call(
            "search_lyric",
            if (keywords.isNotBlank()) obj("keywords" to keywords.trim(), "man" to "yes")
            else obj("hash" to song.hash, "duration" to song.ms, "album_audio_id" to song.mix),
        )
    return listOf(res, res.child("data"))
            .flatMap { (it.optJSONArray("candidates") ?: it.optJSONArray("info")).objects() }
            .filter { it.text("id").isNotBlank() }
            .distinctBy { it.text("id") }
}

suspend fun KuGou.lyric(song: Song): String =
    lyricChoices(song).firstOrNull()?.let { fetchLyric(it) }.orEmpty()

suspend fun KuGou.fetchLyric(c: JSONObject): String {
    val lrc =
        call(
            "lyric",
            obj(
                "id" to c.text("id"),
                "accesskey" to c.text("accesskey"),
                "fmt" to "krc",
                "decode" to true,
            ),
        )
    return lrc.text("decodeContent", "lyric").ifEmpty {
        lrc.child("data").text("decodeContent", "lyric")
    }
}

data class Word(val at: Long, val duration: Long, val value: String)

data class Line(
    val at: Long,
    val text: String,
    val words: List<Word> = emptyList(),
    val translation: String = "",
    val roma: String = "",
)

object Lyrics {
    private val lrc = Regex("""\[(\d+):(\d+(?:\.\d+)?)\]""")
    private val krc = Regex("""^\[(\d+),\d+\](.*)""")
    private val tag = Regex("""<(\d+),(\d+),\d+>([^<]+)""")
    private val yrc = Regex("""\((\d+),(\d+),\d+\)(.*?)(?=\(\d+,\d+,\d+\)|$)""")
    private val enhanced = Regex("""<(\d+):(\d+(?:\.\d+)?)>([^<]*)""")

    private fun stamp(m: MatchResult) =
        m.groupValues[1].toLong() * 60000 + (m.groupValues[2].toDouble() * 1000).toLong()

    fun parse(raw: String): List<Line> {
        val input =
            raw.removePrefix("\uFEFF")
                .replace("&apos;", "'")
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .lines()
        val lang =
            runCatching {
                    val b64 =
                        input
                            .first { it.startsWith("[language:") }
                            .substringAfter(':')
                            .substringBeforeLast(']')
                    JSONObject(String(Base64.getDecoder().decode(b64)))
                        .optJSONArray("content")
                        .objects()
                        .associate { it.optInt("type") to it.optJSONArray("lyricContent") }
                }
                .getOrDefault(emptyMap())
        val rows = mutableListOf<Line>()
        var row = 0
        for (line in input) {
            val k = krc.matchEntire(line)
            if (k != null) {
                val t = k.groupValues[1].toLongOrNull() ?: continue
                // YRC timings are absolute, KRC timings are relative to the line.
                val body = k.groupValues[2]
                val absolute = body.startsWith("(") && yrc.containsMatchIn(body)
                val words =
                    (if (absolute) yrc else tag)
                        .findAll(body)
                        .map { m ->
                            Word(
                                (if (absolute) 0L else t) + (m.groupValues[1].toLongOrNull() ?: 0),
                                m.groupValues[2].toLongOrNull() ?: 1,
                                m.groupValues[3],
                            )
                        }
                        .toList()
                fun secondary(mode: Int): String {
                    val s = lang[mode]?.optJSONArray(row) ?: return ""
                    return (0 until s.length()).joinToString(" ") { s.optString(it) }.trim()
                }
                rows +=
                    Line(
                        t,
                        if (absolute) words.joinToString("") { it.value } else body.clean(),
                        words,
                        secondary(1),
                        secondary(0),
                    )
                row++
            } else {
                val times =
                    lrc.findAll(line).mapNotNull { runCatching { stamp(it) }.getOrNull() }.toList()
                val text = lrc.replace(line, "").clean()
                if (times.isEmpty() || text.isEmpty()) continue
                val tags = enhanced.findAll(line).filter { it.groupValues[1].length <= 6 }.toList()
                for (t in times) {
                    val words =
                        tags.mapIndexedNotNull { i, m ->
                            val value = m.groupValues[3]
                            if (value.isEmpty()) null
                            else
                                Word(
                                    stamp(m) + t - times[0],
                                    (tags.getOrNull(i + 1)?.let(::stamp) ?: (stamp(m) + 500)) -
                                        stamp(m),
                                    value,
                                )
                        }
                    rows += Line(t, text, words)
                }
            }
        }
        return rows
            .sortedBy { it.at }
            .groupBy { it.at }
            .values
            .map { group ->
                val first = group.first()
                if (group.size == 2 && first.text != group[1].text)
                    first.copy(translation = group[1].text)
                else first
            }
    }
}

// A search shard can return songs while its album index is unavailable.
suspend fun KuGou.albums(query: String, page: Int, size: Int = 50): JSONObject {
    val params = obj("keywords" to query, "page" to page, "pagesize" to size)
    try {
        val result = call("search", params.put("type", "album").put("category", "1"))
        if (result.rows().any { it.entry("album") != null }) return result
    } catch (_: MusicError) {
        /* Derive album cards from public song metadata below. */
    }
    val source = call("search", params.put("type", "song"))
    val matches =
        source.tracks()
            .filter { it.album.isNotBlank() && it.albumId.isNotBlank() && it.albumId != "0" }
            .distinctBy { it.albumId }
    return obj(
        // Derived album cards can collapse many songs. Advance by the source page length.
        "sourceRowCount" to source.rows().size,
        "data" to
            JSONArray(
                matches.map {
                    obj(
                        "AlbumID" to it.albumId,
                        "AlbumName" to it.album,
                        "SingerName" to it.artist,
                        "Image" to it.cover,
                    )
                }
            )
    )
}

fun playlistId(input: String): String? {
    val raw = input.trim()
    val valid = Regex("[A-Za-z0-9_-]{1,128}")
    if (valid.matches(raw)) return raw
    val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return null
    val params =
        uri.rawQuery.orEmpty().split('&').associate {
            it.substringBefore('=') to it.substringAfter('=', "")
        }
    val id =
        when {
            uri.scheme == "echomusic" && uri.host == "playlist" -> uri.path.trim('/')
            uri.host == "hoowhoami.github.io" &&
                uri.path.startsWith("/EchoMusic/share") &&
                params["type"] == "playlist" -> params["id"]
            uri.host == "www.kugou.com" || uri.host?.endsWith(".kugou.com") == true ->
                params["gid"] ?: params["global_collection_id"] ?: params["global_specialid"]
            else -> null
        }
    return id?.takeIf(valid::matches)
}

internal fun JSONObject.trackTotal(consumed: Int, hint: Int?): Int? {
    // The shelf can still include deleted tracks. A page's "count" alone is not a new list total.
    val roots = listOf(child("data"), this)
    val total = roots.maxOf { root ->
        listOf("total", "song_count", "songcount", "file_count", "total_count", "total_num")
            .maxOf { root.optInt(it, -1) }
    }
    if (total > 0 && total >= consumed) return total
    return maxOf(hint ?: 0, roots.maxOf { it.optInt("count", -1) }).takeIf { it > 0 }
}

suspend fun KuGou.playlist(
    id: String,
    owned: Boolean = false,
    expected: Int? = null,
    progress: (Int) -> Unit,
): List<Song> {
    var total = expected
    var consumed = 0
    val songs = linkedMapOf<String, Song>()
    var page = 1
    while (true) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val response =
            if (owned)
                call(
                    "playlist_track_all_new",
                    obj("listid" to id, "page" to page, "pagesize" to 300),
                )
            else call("playlist_track_all", obj("id" to id, "page" to page, "pagesize" to 100))
        if (response.optInt("status", 1) !in listOf(1, 200)) throw MusicError("歌单读取失败，请检查登录状态或歌单权限")
        val before = songs.size
        val rows = response.rows()
        for (row in rows) Song.parse(row, playlist = true)?.let { songs[it.id] = it }
        progress(songs.size)
        consumed += rows.size
        total = response.trackTotal(consumed, total)
        if (songs.size == before) {
            if (rows.isNotEmpty() || consumed < (total ?: 0)) throw MusicError("歌单未完整加载，请重试")
            break
        }
        if (total?.let { consumed >= it } ?: (rows.size < if (owned) 300 else 100)) break
        page++
    }
    return songs.values.toList()
}
