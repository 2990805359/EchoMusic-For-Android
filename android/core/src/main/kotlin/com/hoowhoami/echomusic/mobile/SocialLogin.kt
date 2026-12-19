package com.hoowhoami.echomusic.mobile

import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

private val qrClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).callTimeout(30, TimeUnit.SECONDS).readTimeout(27, TimeUnit.SECONDS).build()

internal fun socialRequest(options: JSONObject): JSONObject {
    val url = options.getString("url").toHttpUrl()
    val wx = url.host == "long.open.weixin.qq.com"
    require(url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty())
    require(if (wx) url.encodedPath == "/connect/l/qrconnect"
        else url.host in setOf("openmobile.qq.com", "xui.ptlogin2.qq.com", "ssl.ptlogin2.qq.com",
            "ptlogin2.qq.com", "graph.qq.com", "connect.qq.com"))
    val request = Request.Builder().url(url)
    val headers = options.child("headers")
    if (!wx) for (key in listOf("User-Agent", "Referer", "Cookie", "Accept", "Accept-Language")) {
        if (headers.has(key)) request.header(key, headers.getString(key))
    }
    return qrClient.newCall(request.build()).execute().use { response ->
        if (!response.isSuccessful && !(response.isRedirect && options.optInt("maxRedirects", -1) == 0))
            throw MusicError("扫码服务暂不可用")
        val body = response.body ?: throw MusicError("扫码响应为空")
        if (body.source().request(2_097_153)) throw MusicError("扫码响应过大")
        val result = obj("headers" to obj("set-cookie" to JSONArray(response.headers("Set-Cookie")),
            "location" to response.header("Location")))
        when {
            wx -> result.put("data", JSONObject(body.string()))
            options.optString("responseType") == "arraybuffer" ->
                result.put("binary", Base64.getEncoder().encodeToString(body.bytes()))
            else -> result.put("data", body.string())
        }
    }
}

// Only the user's own desktop API holds the WeChat application secret.
suspend fun wechatApi(server: String, code: String? = null): JSONObject = withContext(Dispatchers.IO) {
    val base = server.trim().toHttpUrl()
    require(base.isHttps && base.username.isEmpty() && base.password.isEmpty() && base.query == null && base.fragment == null)
    val url = base.newBuilder().addPathSegments(if (code == null) "login/wx/create" else "login/openplat")
        .addQueryParameter("timestamp", System.currentTimeMillis().toString())
    if (code != null) url.addQueryParameter("code", code)
    val request = Request.Builder().url(url.build()).header("Cache-Control", "no-store").build()
    qrClient.newCall(request).execute().use { response ->
        val body = response.body
        if (!response.isSuccessful || body == null || body.source().request(2_097_153))
            throw MusicError("微信登录服务不可用")
        JSONObject(body.string())
    }
}

suspend fun KuGou.waitForSocialScan(
    session: JSONObject, wechatServer: String?, pause: suspend (Long) -> Unit = { delay(it) },
    exchange: suspend (String, String) -> JSONObject = { server, code -> wechatApi(server, code) },
    status: (String) -> Unit,
): JSONObject {
    val wx = wechatServer != null
    val args = if (wx) {
        val uuid = session.text("uuid")
        if (!uuid.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) throw MusicError("微信二维码无效")
        obj("uuid" to uuid)
    } else JSONObject(session.toString()).apply {
        remove("qrcode")
        put("qqCookie", remove("cookie"))
    }
    while (true) {
        pause(2000)
        currentCoroutineContext().ensureActive()
        val reply = call(if (wx) "login_wx_check" else "login_qq_qr_check", args)
        currentCoroutineContext().ensureActive()
        if (wechatServer != null) {
            when (reply.optInt("wx_errcode", reply.optInt("status"))) {
                408 -> continue
                404 -> status("已扫码，请在微信中确认")
                402 -> throw MusicError(SCAN_EXPIRED)
                403 -> throw MusicError("微信授权已取消")
                405 -> {
                    val code = reply.text("wx_code")
                    if (code.isBlank()) throw MusicError("微信授权信息缺失")
                    val result = exchange(wechatServer, code)
                    if (result.optInt("status") == 1 || result.optInt("code") == 200)
                        return result.optJSONObject("data") ?: result.child("body").child("data")
                    throw MusicError("微信登录失败，请重试")
                }
                else -> throw MusicError("微信扫码状态异常")
            }
        } else when (reply.text("status")) {
            "wait", "66" -> continue
            "67" -> status("已扫码，请在 QQ 中确认")
            "65", "expired" -> throw MusicError(SCAN_EXPIRED)
            "1" -> return reply.child("data")
            else -> throw MusicError("QQ 授权未完成，请重新扫码")
        }
    }
}
