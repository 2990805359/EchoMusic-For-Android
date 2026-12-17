package com.hoowhoami.echomusic.mobile

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

private val platforms = mapOf(
    "music.163.com" to "网易云音乐", "163cn.tv" to "网易云音乐",
    "y.qq.com" to "QQ 音乐", "c6.y.qq.com" to "QQ 音乐",
    "kuwo.cn" to "酷我音乐", "qishui.douyin.com" to "汽水音乐",
    "qishui.com" to "汽水音乐", "open.spotify.com" to "Spotify",
    "spotify.link" to "Spotify", "music.apple.com" to "Apple Music"
)

fun platformName(link: String): String? {
    val url = link.trim().toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.port !in listOf(80,443)) return null
    return platforms.entries.firstOrNull { url.host == it.key || url.host.endsWith("." + it.key) }?.value
}

suspend fun KuGou.startImport(link: String): Long {
    require(platformName(link) != null)
    return call("import_playlist", obj("operation" to "add_task", "task_type" to 0, "url" to link.trim()))
        .child("data").optLong("id").takeIf { it > 0 } ?: throw MusicError("未获取到导入任务编号")
}

suspend fun KuGou.importStatus(id: Long): JSONObject {
    val response = call("import_playlist", obj("operation" to "query_task_status", "ids" to JSONArray().put(id)))
    val task = response.optJSONArray("data")?.optJSONObject(0) ?: response.child("data")
    val status = task.optInt("status", -1)
    if (status < 0 || task.optLong("id", id) != id) throw MusicError("未查询到该任务")
    return task
}

internal const val MAX_AUDIO = 256L * 1024 * 1024

// Keep the content provider open only while staging. Never pass a path or audio data to JS.
suspend fun KuGou.uploadAudio(
    folder: File, name: String, source: () -> InputStream,
    progress: (Int) -> Unit,
    send: (JSONObject, ByteArray?) -> JSONObject = KuGou.Companion::send,
) = withContext(Dispatchers.IO) {
    val ext = name.substringAfterLast('.', "").lowercase()
    if (ext !in setOf("mp3","flac","wav","m4a","ogg","aac","ape","opus","wma"))
        throw MusicError("请选择支持的音乐文件")
    val file = File.createTempFile("echo-upload-", ".tmp", folder)
    try {
        val digest = MessageDigest.getInstance("MD5")
        var size = 0L
        source().use { stream ->
            file.outputStream().use { out ->
                val buffer = ByteArray(65536)
                while (true) {
                    ensureActive()
                    val n = stream.read(buffer)
                    if (n < 0) break
                    size += n
                    if (size > MAX_AUDIO) throw MusicError("单文件上限为 256 MB")
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
        }
        if (size == 0L) throw MusicError("文件为空")
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val args = obj("size" to size, "filename" to hash, "name" to name, "extendname" to ext,
            "track_name" to name.substringBeforeLast('.'), "auto_match" to false)
        val result = RandomAccessFile(file, "r").use { audio ->
            execute("user_cloud_upload", args) { options ->
                if (!options.has("baseURL")) {
                    val url = options.getString("url").replaceFirst("http://", "https://").toHttpUrlOrNull()
                        ?: throw MusicError("上传节点不可用")
                    require(url.isHttps && url.host.endsWith(".kugou.com") && url.port == 443)
                    options.put("baseURL", "https://" + url.host).put("url", url.encodedPath)
                }
                val chunk = if (options.has("partStart")) {
                    val start = options.getLong("partStart")
                    val end = minOf(options.getLong("partEnd"), size)
                    require(options.getString("url") == "/v3/multipart/upload" && start >= 0 && end - start in 1..1048576L)
                    audio.seek(start)
                    ByteArray((end - start).toInt()).also { audio.readFully(it) }
                } else null
                send(options, chunk).also {
                    if (chunk != null) progress((audio.filePointer * 99 / size).toInt())
                }
            }
        }
        if (result.optInt("status") != 1) throw MusicError("云盘未确认保存，请刷新列表核对")
        progress(100)
    } finally {
        file.delete()
    }
}
