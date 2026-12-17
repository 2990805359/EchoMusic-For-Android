package com.hoowhoami.echomusic.mobile

import java.io.IOException
import kotlinx.coroutines.*
import org.json.JSONObject

fun validMobile(phone: String) = Regex("1[3-9][0-9]{9}").matches(phone)

fun validOtp(code: String) = Regex("[0-9]{4,8}").matches(code)

data class LoginChoice(val id: String, val label: String)

fun JSONObject.loginChoices(): List<LoginChoice> {
    if (optInt("error_code") != 34175) return emptyList()
    return child("data")
        .optJSONArray("info_list")
        .objects()
        .mapNotNull {
            val id = it.text("userid")
            if ((id.toLongOrNull() ?: 0) <= 0L) null
            else LoginChoice(id, it.text("nickname", "username").ifBlank { "酷狗用户" })
        }
        .distinctBy { it.id }
}

suspend fun KuGou.sendCode(phone: String) {
    if (!validMobile(phone)) throw MusicError("请输入正确的 11 位手机号")
    val reply = call("captcha_sent", obj("mobile" to phone))
    if (reply.optInt("status") != 1) throw MusicError("发送失败，请稍后重试")
}

suspend fun KuGou.signInByCode(phone: String, code: String, account: LoginChoice?): JSONObject {
    if (!validMobile(phone) || !validOtp(code)) throw MusicError("请检查手机号和验证码")
    val args = obj("mobile" to phone, "code" to code)
    if (account != null) args.put("userid", account.id)
    val reply = call("login_cellphone", args)
    if (reply.loginChoices().isNotEmpty()) return reply
    if (reply.optInt("status") != 1 || reply.child("data").text("token").isBlank())
        throw MusicError("登录失败，请检查验证码或重新获取")
    return reply
}

const val SCAN_WAIT = "请用另一台设备上的酷狗音乐扫码"
const val SCAN_CONFIRM = "已扫码，请在酷狗客户端确认"
const val SCAN_EXPIRED = "二维码已过期，请重新获取"

// Callers own the lifetime of this loop. Switching tabs or refreshing cancels it.
suspend fun KuGou.waitForScan(
    key: String,
    pause: suspend (Long) -> Unit = { delay(it) },
    status: (String) -> Unit,
): JSONObject {
    var backoff = 2200L
    var scanned = false
    while (true) {
        pause(backoff)
        currentCoroutineContext().ensureActive()
        val data =
            try {
                call("login_qr_check", obj("key" to key)).child("data")
            } catch (e: IOException) {
                if (e is MusicError && (e.challenge || e.code != 0)) throw e
                null
            }
        currentCoroutineContext().ensureActive()
        when (data?.optInt("status", -1)) {
            0 -> throw MusicError(SCAN_EXPIRED)
            1,
            2 -> {
                scanned = scanned || data.optInt("status") == 2
                status(if (scanned) SCAN_CONFIRM else SCAN_WAIT)
                backoff = 2200L
            }
            4 -> return data
            else -> {
                backoff = (backoff * 2).coerceAtMost(10000L)
                status("暂时无法查询扫码状态，正在自动重试…")
            }
        }
    }
}
