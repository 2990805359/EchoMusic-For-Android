package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.TimeoutCancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

// Only a tracker-provided HTTP URL may be offered for compatibility playback.
// A failed HTTPS URL is never converted to HTTP.
data class AudioRoutes(
    val secure: List<String>,
    val originalHttp: List<String>,
    val nativeCount: Int = secure.size,
) {
    fun candidates(compatibility: Boolean) =
        if (compatibility) secure.take(nativeCount) + originalHttp + secure.drop(nativeCount)
        else secure
}

fun HttpUrl.isOriginalMediaHost(): Boolean {
    if (scheme != "http" || port != 80 || username.isNotEmpty() || password.isNotEmpty())
        return false
    if (!(host.endsWith(".kugou.com") || host.endsWith(".kgimg.com"))) return false
    if (
        host in
            setOf(
                "gateway.kugou.com",
                "login-user.kugou.com",
                "login.user.kugou.com",
                "loginserviceretry.kugou.com",
            )
    )
        return false
    return queryParameterNames.none {
        it.lowercase() in
            setOf(
                "token",
                "userid",
                "vip_token",
                "password",
                "mobile",
                "authorization",
                "cookie",
                "access_token",
                "auth",
            )
    }
}

fun JSONObject.audioRoutes(): AudioRoutes {
    val direct = linkedSetOf<String>()
    val upgraded = linkedSetOf<String>()
    val original = linkedSetOf<String>()
    fun add(value: Any?, depth: Int) {
        if (depth > 7 || direct.size + upgraded.size >= 12) return
        when (value) {
            is String -> {
                val raw = value.trim()
                val url = raw.toHttpUrlOrNull() ?: return
                if (url.username.isNotBlank() || url.password.isNotBlank()) return
                if (url.isHttps) direct.add(url.toString())
                else {
                    if (url.isOriginalMediaHost()) original.add(url.toString())
                    upgraded.add(
                        url.newBuilder()
                            .scheme("https")
                            .apply { if (url.port == 80) port(443) }
                            .build()
                            .toString()
                    )
                }
            }
            is JSONArray -> for (i in 0 until value.length()) add(value.opt(i), depth + 1)
            is JSONObject -> {
                if (value.has("status") && value.optInt("status") !in listOf(1, 200)) return
                if (value.optInt("error_code") != 0 || value.optInt("errcode") != 0) return
                for (field in
                    listOf(
                        "url",
                        "play_url",
                        "playUrl",
                        "downurl",
                        "backupUrl",
                        "backup_url",
                        "backupUrls",
                        "backupdownurl",
                        "data",
                        "info",
                    )) {
                    add(value.opt(field), depth + 1)
                }
            }
        }
    }
    add(this, 0)
    return AudioRoutes((direct + upgraded).toList(), original.toList(), direct.size)
}

fun JSONObject.audioUrls() = audioRoutes().secure

fun JSONObject.audioUrl() = audioUrls().firstOrNull().orEmpty()

private suspend fun KuGou.playRequest(
    stage: String,
    module: String,
    args: JSONObject = obj(),
): JSONObject {
    val response =
        try {
            call(module, args)
        } catch (e: MusicError) {
            val suffix = if (e.code != 0) "（${e.code}）" else ""
            throw MusicError("$stage · ${e.message}$suffix", e.code, e.challenge)
        } catch (_: TimeoutCancellationException) {
            throw MusicError("$stage · 请求超时")
        }
    if (response.has("status") && response.optInt("status") !in listOf(1, 200)) {
        val reason =
            when (response.optInt("status")) {
                2 -> "需在酷狗确认播放权益"
                3 -> "该账号或地区暂不可播放"
                else -> "酷狗未许可此次播放"
            }
        throw MusicError("$stage · $reason")
    }
    return response
}

suspend fun KuGou.playbackRoutes(s: Song, quality: String): AudioRoutes {
    if (s.local.isNotEmpty()) return AudioRoutes(listOf(s.local), emptyList())
    val args = obj("hash" to s.hash, "album_id" to s.albumId, "album_audio_id" to s.mix)
    val result =
        if (s.cloud) {
            playRequest("云盘地址", "user_cloud_url", args.put("audio_id", s.file).put("name", s.title))
        } else {
            // Await each step so a rejected authorization cannot fall through to the next request.
            val verified = playRequest("账号授权", "user_verify")
            val auth = verified.child("data").text("auth")
            if (verified.optInt("status") != 1 || auth.isBlank()) throw MusicError("未取得账号播放授权")
            val grant = playRequest("歌曲授权", "song_auth", args.put("auth", auth)).child("data")
            if (grant.text("auth").isBlank() || grant.text("open_time").isBlank())
                throw MusicError("酷狗未返回完整歌曲授权")
            playRequest(
                "获取音频地址",
                "song_url_auth",
                args
                    .put("auth", grant.text("auth"))
                    .put("open_time", grant.get("open_time"))
                    .put("quality", quality),
            )
        }
    val routes = result.audioRoutes()
    if (routes.secure.isEmpty()) throw MusicError("未返回可用的音频地址，请检查歌曲权限和音质")
    return if (s.cloud) routes.copy(originalHttp = emptyList()) else routes
}

suspend fun KuGou.streams(s: Song, quality: String) = playbackRoutes(s, quality).secure

suspend fun KuGou.stream(s: Song, quality: String) = streams(s, quality).first()
