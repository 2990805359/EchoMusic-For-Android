package com.hoowhoami.echomusic.mobile

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SocialLoginTest {
    private val bundle = { File("../app/src/main/assets/music-api.js").readText() }

    @Test
    fun qqSessionStaysSeparate() = runBlocking {
        var step = 0
        val api = KuGou(bundle, "12345678901234567890123456789012", { error("unexpected account") }) { request ->
            assertTrue(request.getBoolean("socialQr"))
            assertFalse(request.text("url").contains("undefined"))
            when (step++) {
                0 -> obj("data" to "src = \"https://xui.ptlogin2.qq.com/login?test=1\"")
                1 -> obj("headers" to obj("set-cookie" to JSONArray().put("pt_login_sig=one; Secure")))
                2 -> obj("headers" to obj("set-cookie" to JSONArray().put("qrsig=two; Secure")), "binary" to "AQID")
                else -> {
                    assertTrue(request.child("headers").text("Cookie").contains("qrsig=two"))
                    val code = if (step == 4) "67" else "65"
                    obj("data" to "ptuiCB('$code','0','','0','state')")
                }
            }
        }
        val session = api.call("login_qq_qr_create")
        assertEquals("AQID", session.text("qrcode"))
        var status = ""
        val failure = runCatching { api.waitForSocialScan(session, null, {}) { status = it } }.exceptionOrNull()
        assertEquals("已扫码，请在 QQ 中确认", status)
        assertEquals(SCAN_EXPIRED, failure?.message)
    }

    @Test
    fun qqCallbackExchangesOnlyWithKugou() = runBlocking {
        var exchanged = false
        val api = KuGou(bundle, "12345678901234567890123456789012", { error("unexpected account") }) { request ->
            val url = request.text("url")
            when {
                url.contains("/ssl/ptqrlogin") -> obj("data" to "ptuiCB('0','0','https://ssl.ptlogin2.qq.com/check_sig','0','ok')")
                url.endsWith("/check_sig") -> obj("headers" to obj("location" to "auth://tauth.qq.com/#openid=test&access_token=sample"))
                else -> {
                    assertEquals("/v6/login_by_openplat", url)
                    assertFalse(request.toString().contains("qrsig=two"))
                    exchanged = true
                    obj("headers" to obj(), "data" to obj("status" to 0))
                }
            }
        }
        val args = obj("qrsig" to "two", "ptqrtoken" to 123, "pt_login_sig" to "one",
            "pt_openlogin_data" to "test", "xlogin_url" to "https://xui.ptlogin2.qq.com/",
            "qqCookie" to "qrsig=two")
        runCatching { api.call("login_qq_qr_check", args) }
        assertTrue(exchanged)
    }

    @Test
    fun wechatConfirmation() = runBlocking {
        var scanned = false
        val api = KuGou(bundle, "install", { error("unexpected account") }) { request ->
            assertTrue(request.text("url").endsWith("uuid=abc"))
            obj("data" to obj("wx_errcode" to if (scanned) 405 else 404, "wx_code" to "test"))
        }
        val user = api.waitForSocialScan(obj("uuid" to "abc"), "https://example.org", {}, { _, code ->
            assertEquals("test", code)
            obj("status" to 1, "data" to obj("userid" to 17, "token" to "mock"))
        }) { scanned = true }
        assertEquals(17, user.getInt("userid"))
    }
}
