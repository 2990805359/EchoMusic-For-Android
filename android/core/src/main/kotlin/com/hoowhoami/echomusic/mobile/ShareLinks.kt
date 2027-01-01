package com.hoowhoami.echomusic.mobile

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class SharedTarget(val kind: String, val id: String, val hash: String = "")

private val hashPattern = Regex("[a-fA-F0-9]{32}")
private val numericId = Regex("[1-9][0-9]{0,17}")
private val playlistPattern = Regex("[a-zA-Z0-9_-]{1,128}")

internal fun Song.publicLink(): String? {
    if (cloud || !hashPattern.matches(hash)) return null
    return "https://www.kugou.com/song/#hash=$hash" +
        (if (albumId.matches(numericId)) "&album_id=$albumId" else "") +
        (if (mix.matches(numericId)) "&album_audio_id=$mix" else "")
}

private fun HttpUrl.safeShare() = (host == "kugou.com" || host.endsWith(".kugou.com")) &&
    username.isEmpty() && password.isEmpty() && port == (if (isHttps) 443 else 80)

internal fun shareUrl(input: String): HttpUrl? = Regex("""(?i)https?://[^\s，。；！、】）》<>\"'）]+""")
    .findAll(input).mapNotNull { it.value.trimEnd('.', ',', ')').toHttpUrlOrNull() }
    .firstOrNull { it.safeShare() }?.newBuilder()?.scheme("https")?.port(443)?.build()

internal fun HttpUrl.target(): SharedTarget? {
    if (!safeShare()) return null
    val params = (query.orEmpty() + "&" + fragment.orEmpty().substringAfter('?')).split('&')
        .associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
    fun param(vararg names: String) = names.firstNotNullOfOrNull { params[it]?.takeIf(String::isNotBlank) }
    val path = encodedPath.lowercase()
    val artistPath = Regex("/(?:artist|singer)/(?:info/|home/)?([0-9]+)(?:[./-]|$)").find(path)?.groupValues?.get(1)
    if (artistPath != null && artistPath.matches(numericId)) return SharedTarget("artist", artistPath)
    val list = param("global_specialid", "global_collection_id", "globalid", "global_id")
        ?: Regex("/(?:playlist|special)/(?:info/)?([a-zA-Z0-9_-]+)").find(encodedPath)?.groupValues?.get(1)
            ?.takeIf { it.any(Char::isDigit) }
    if (list != null && list.matches(playlistPattern)) return SharedTarget("playlist", list)
    val hash = param("hash", "filehash", "file_hash", "music_hash")?.takeIf(hashPattern::matches)
    val mix = param("album_audio_id", "mixsongid", "mix_song_id", "mixsong_id", "album_audioid", "albumaudioid")
        ?.takeIf(numericId::matches)
    if (mix != null || hash != null) return SharedTarget("song", mix.orEmpty(), hash.orEmpty())
    param("gid", "specialid", "special_id")?.takeIf(playlistPattern::matches)?.let {
        return SharedTarget("playlist", it)
    }
    val artist = param("singerid", "singer_id", "author_id", "authorid", "artist_id", "artistid")

    if (artist != null && artist.matches(numericId)) return SharedTarget("artist", artist)
    val id = param("id") ?: return null
    if (("singer" in path || "artist" in path) && id.matches(numericId)) return SharedTarget("artist", id)
    if (("playlist" in path || "special" in path) && id.matches(playlistPattern)) return SharedTarget("playlist", id)
    return null
}

private val links by lazy { OkHttpClient.Builder().followRedirects(false).callTimeout(8, TimeUnit.SECONDS).build() }

internal suspend fun resolveShare(start: HttpUrl): SharedTarget = withContext(Dispatchers.IO) {
    var url = start
    repeat(5) {
        currentCoroutineContext().ensureActive()
        require(url.safeShare() && url.isHttps)
        url.target()?.let { return@withContext it }
        links.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isRedirect) {
                val next = checkNotNull(url.resolve(checkNotNull(response.header("Location"))))
                require(next.safeShare())
                url = next.newBuilder().scheme("https").port(443).build()
            } else {
                check(response.isSuccessful && response.body?.contentType()?.type == "text")
                val html = response.peekBody(512000).string()
                fun field(key: String, value: String) =
                    Regex("""(?i)["']?(?:$key)["']?\s*[:=]\s*["']?($value)""").find(html)?.groupValues?.get(1)
                val path = url.encodedPath.lowercase()
                if ("singer" in path || "artist" in path) {
                    field("singer_?id|author_?id|artist_?id", "[1-9][0-9]{0,17}")?.let {
                        return@withContext SharedTarget("artist", it)
                    }
                }
                if ("song" in path || "/play/" in path || "/share/" in path && "special" !in path && "playlist" !in path) {
                    val hash = field("hash|fileHash", "[0-9a-f]{32}")
                    val mix = field("album_audio_id|mixsongid", "[1-9][0-9]{0,17}")
                    if (hash != null || mix != null) return@withContext SharedTarget("song", mix.orEmpty(), hash.orEmpty())
                }
                field("global_specialid|global_collection_id", "[a-z0-9_-]{1,128}")?.let {
                    return@withContext SharedTarget("playlist", it)
                }
                error("unsupported")
            }
        }
    }
    error("redirect")
}

internal suspend fun KuGou.sharedSong(target: SharedTarget): Song {
    val info = if (target.id.isNotEmpty()) runCatching {
        call("krm_audio", obj("album_audio_id" to target.id))
    }.getOrElse {
        currentCoroutineContext().ensureActive()
        if (target.hash.isEmpty()) throw it else JSONObject()
    } else JSONObject()
    val item = info.optJSONArray("data")?.optJSONObject(0)?.takeIf {
        val base = it.child("base")
        it.optInt("__status", 1) == 1 && base.text("album_audio_id").ifBlank { target.id } == target.id &&
            base.text("songname", "audio_name").isNotEmpty()
    }
    if (target.hash.isNotBlank()) {
        if (item != null) {
            item.put("hash", target.hash)
            Song.parse(item)?.let { return it.copy(mix = target.id) }
        }
        val response = call("privilege_lite", obj("hash" to target.hash))
        val row = response.optJSONArray("quality_vip")?.optJSONObject(0)
            ?: response.optJSONArray("data")?.optJSONObject(0)
        return row?.let { Song.parse(it.put("hash", target.hash)) }
            ?: Song("酷狗分享歌曲", "未知歌手", hash = target.hash, mix = target.id)
    }
    val base = checkNotNull(item).child("base")
    val term = listOf(base.text("songname"), base.text("author_name").substringBefore("、")).joinToString(" ").trim()
    require(term.isNotBlank())
    val matches = call("search", obj("keywords" to term, "type" to "song", "pagesize" to 50)).rows()
        .flatMap { listOf(it) + it.optJSONArray("Group").objects() + it.optJSONArray("group").objects() }
        .mapNotNull { Song.parse(it) }
    return matches.first { it.mix == target.id }
}
