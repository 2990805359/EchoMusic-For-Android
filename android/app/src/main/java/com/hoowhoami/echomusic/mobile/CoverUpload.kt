package com.hoowhoami.echomusic.mobile

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Matches server/module/playlist_pic_upload.js. Send only re-encoded image data over HTTPS.
internal fun coverUpload(jpeg: ByteArray): String {
    val date = LocalDate.now(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.BASIC_ISO_DATE)
    val checksum = MessageDigest.getInstance("MD5").digest("${date}hewry678WEK23D".toByteArray())
        .joinToString("") { "%02x".format(it) }
    val request = Request.Builder()
        .url("https://imgphp.kugou.com/imageupload/stream.php?type=custom&extendName=.jpg&jsonResponse=1&md5=$checksum")
        .post(jpeg.toRequestBody("application/octet-stream".toMediaType())).build()
    return OkHttpClient.Builder().followRedirects(false).build().newCall(request).execute().use {
        if (!it.isSuccessful) throw MusicError("封面上传失败，请稍后重试")
        val data = JSONObject(it.body?.string().orEmpty())
        val file = data.text("FileName")
        if (!(data.optBoolean("IsSuccess") || data.optInt("IsSuccess") == 1) || file.isBlank())
            throw MusicError("酷狗未接受该图片，请重新选择")
        file
    }
}
