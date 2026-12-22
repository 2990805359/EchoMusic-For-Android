package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.TimeoutCancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

val songEffects = linkedMapOf(
    "none" to "原声", "piano" to "钢琴", "vocal" to "人声", "accompaniment" to "伴奏",
    "subwoofer" to "骨笛", "ancient" to "尤克里里", "surnay" to "唢呐", "dj" to "DJ"
)

// Only a tracker-provided HTTP URL may be offered for compatibility playback.
// A failed HTTPS URL is never converted to HTTP.
data class AudioRoutes(
    val secure: List<String>,
    val originalHttp: List<String>,
    val nativeCount: Int = secure.size,
    val preview: Boolean = false,
    val fallbackQuality: String? = null,
    val effect: String = "none",
    val loudness: Loudness? = null,
    val mv: Boolean = false,
    val quality: String? = null,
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
    return AudioRoutes((direct + upgraded).toList(), original.toList(), direct.size, loudness = loudness())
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
    if (module == "song_url_auth" && response.optInt("status") == 2) return response
    if (response.has("status") && response.optInt("status") !in listOf(1, 200)) {
        if (response.optInt("status") == 2) throw MusicError("本曲暂未获得播放许可", rights = module != "user_cloud_url")
        val reason =
            when (response.optInt("status")) {
                3 -> "该账号或地区暂不可播放"
                else -> "酷狗未许可此次播放"
            }
        throw MusicError("$stage · $reason")
    }
    return response
}

private val qualityLevels = listOf("128", "320", "flac", "high")

internal fun qualityOrder(requested: String, fallback: String): List<String> {
    val first = requested.ifBlank { "128" }
    if (fallback == "off") return listOf(first)
    if (first in viperNames)
        return (qualityLevels + listOf("viper_clear", "viper_tape", "viper_atmos")).takeWhile { it != first }
            .plus(first).reversed()
    val start = qualityLevels.indexOf(fallback).takeIf { it >= 0 } ?: (qualityLevels.indexOf(first) - 1)
    return listOf(first) + (start downTo 0).map { qualityLevels[it] }.filterNot { it == first }
}

suspend fun KuGou.playbackRoutes(
    s: Song, quality: String, download: Boolean = false, effect: String = "none", fallback: String = "auto",
    terms: List<VipTerm> = emptyList(),
    downloadOptions: Map<String, JSONObject> = emptyMap(),
): AudioRoutes {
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
            suspend fun authorized(hash: String): JSONObject {
                val request = obj("hash" to hash, "album_id" to s.albumId, "album_audio_id" to s.mix, "auth" to auth)
                val grant = playRequest("歌曲授权", "song_auth", request).child("data")
                if (grant.text("auth").isBlank() || grant.text("open_time").isBlank())
                    throw MusicError("酷狗未返回完整歌曲授权")
                return request.put("auth", grant.text("auth")).put("open_time", grant.get("open_time"))
            }
            val standard = authorized(s.hash)
            if (!download && effect in songEffects && effect != "none") {
                val mode = if (effect == "vocal" || effect == "accompaniment") "acappella" else effect
                try {
                    val special = playRequest("歌曲音效", "song_url_auth", standard.put("quality", mode))
                    val routes = special.audioRoutes()
                    if (special.optInt("status") == 1 && routes.secure.isNotEmpty())
                        return routes.copy(effect = effect)
                } catch (e: MusicError) {
                    if (e.challenge || e.code in listOf(20017, 20018)) throw e
                }
            }
            val access = if (download) downloadOptions else if (quality in viperNames) try {
                qualitiesFor(s)
            } catch (e: java.io.IOException) {
                if (e is MusicError && (e.challenge || e.code in listOf(20017, 20018))) throw e
                emptyMap()
            } else emptyMap()
            var denied = false
            for ((index, level) in qualityOrder(quality, fallback).withIndex()) {
                val info = access[level]
                if (level in viperNames) {
                    val reason = qualityRestriction(level, info, terms)
                    if (reason.isNotEmpty()) {
                        if (fallback == "off") throw MusicError(reason)
                        continue
                    }
                }
                if (download && info?.has("exists") == true && !info.optBoolean("exists") && info.optInt("exists") != 1) continue
                val hash = if (level in viperNames || download && level != "128") info?.text("hash").orEmpty().ifBlank { s.hash } else s.hash
                val response = try {
                    val source = if (hash.equals(s.hash, true)) standard else authorized(hash)
                    playRequest("获取音频地址", "song_url_auth", source.put("quality", level))
                } catch (e: MusicError) {
                    if (download || level == "128" || fallback == "off" || e.challenge || e.code in listOf(20017, 20018)) throw e
                    continue
                }
                if (response.optInt("status") == 2) {
                    denied = true
                    continue
                }
                if (download) {
                    val actual = response.text("quality").ifBlank { response.child("data").text("quality") }
                    if (actual in qualityLevels && actual != level) continue
                    val returnedHash = response.text("hash").ifBlank { response.child("data").text("hash") }
                    if (returnedHash.isNotBlank() && access.any { (other, data) ->
                            other != level && returnedHash.equals(data.text("hash"), true) && !returnedHash.equals(hash, true)
                        }) continue
                }
                val routes = response.audioRoutes()
                if (routes.secure.isNotEmpty())
                    return routes.copy(quality = level, fallbackQuality = level.takeIf { index > 0 })
            }
            if (download) throw MusicError("没有可下载的音质，请检查权限或调整下载音质", rights = denied)
            if (fallback == "off" && quality != "128") throw MusicError("所选音质不可用", rights = denied)
            if (!denied) throw MusicError("未返回可用的音频地址，请检查歌曲权限和音质")
            run {
                // A paywall response is never itself a playable URL. Request only the
                // service-provided free segment, using the same track and account.
                val sample = try {
                    call("song_url", obj("hash" to s.hash, "album_id" to s.albumId,
                        "album_audio_id" to s.mix, "quality" to "128", "free_part" to true))
                } catch (e: MusicError) {
                    if (e.challenge || e.code in listOf(20017, 20018)) throw e
                    throw MusicError("当前歌曲需要会员，暂时无法获取试听片段", e.code, rights = true)
                }
                if (sample.optInt("status") != 1 || sample.audioUrls().isEmpty())
                    throw MusicError("当前歌曲需要会员，暂无可用试听片段", rights = true)
                return sample.audioRoutes().copy(preview = true)
            }
        }
    val routes = result.audioRoutes()
    if (routes.secure.isEmpty()) throw MusicError("未返回可用的音频地址，请检查歌曲权限和音质")
    return if (s.cloud) routes.copy(originalHttp = emptyList()) else routes
}

suspend fun KuGou.streams(s: Song, quality: String) = playbackRoutes(s, quality).secure

suspend fun KuGou.stream(s: Song, quality: String) = streams(s, quality).first()
