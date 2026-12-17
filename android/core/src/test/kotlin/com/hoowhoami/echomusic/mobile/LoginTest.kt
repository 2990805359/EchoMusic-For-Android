package com.hoowhoami.echomusic.mobile

import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LoginTest {
    // In-memory test transport only. No network or real authentication.
    private fun fake(reply: (JSONObject) -> JSONObject) =
        KuGou(
            { File("../app/src/main/assets/music-api.js").readText() },
            "abc1234567890abc1234567890abc123",
            { error("must not reuse account") },
        ) {
            obj("headers" to obj(), "data" to reply(it))
        }

    @Test
    fun smsRequestAndAccountSelection() {
        var count = 0
        val api = fake { opts ->
            assertEquals("POST", opts.text("method"))
            assertFalse(opts.child("params").text("mid") in listOf("", "undefined"))
            val post = JSONObject(opts.text("data"))
            when (++count) {
                1 -> {
                    assertEquals("/v7/send_mobile_code", opts.text("url"))
                    assertEquals("13900000000", post.text("mobile"))
                    obj("status" to 1)
                }
                2 -> {
                    assertEquals("/v7/login_by_verifycode", opts.text("url"))
                    assertFalse(post.has("code"))
                    assertTrue(post.text("dev").isNotBlank())
                    obj(
                        "status" to 0,
                        "error_code" to 34175,
                        "data" to
                            obj(
                                "info_list" to
                                    org.json
                                        .JSONArray()
                                        .put(obj("userid" to 123, "nickname" to "回声"))
                            ),
                    )
                }
                else -> {
                    assertEquals("123", post.text("userid"))
                    obj("status" to 1, "data" to obj("userid" to 123, "token" to "test-only"))
                }
            }
        }
        runBlocking {
            api.sendCode("13900000000")
            val choices = api.signInByCode("13900000000", "000123", null).loginChoices()
            assertEquals(LoginChoice("123", "回声"), choices.single())
            assertEquals(
                "123",
                api.signInByCode("13900000000", "000123", choices.single())
                    .child("data")
                    .text("userid"),
            )
        }
        assertEquals(3, count)
    }

    @Test
    fun invalidOrRejectedCode() {
        assertFalse(validMobile("123"))
        assertFalse(validOtp("0001a2"))
        val api = fake { obj("status" to 0, "error_code" to 123, "msg" to "sensitive") }
        val ex =
            assertThrows(MusicError::class.java) {
                runBlocking { api.signInByCode("13900000000", "000123", null) }
            }
        assertFalse(ex.message.orEmpty().contains("sensitive"))
        assertEquals(123, ex.code)
    }

    @Test
    fun qrKeepsKeyAcrossNetworkFailureAndMissingStatus() {
        var n = 0
        val api = fake { opts ->
            assertEquals("test", opts.child("params").text("qrcode"))
            assertTrue(opts.child("params").text("dev").isNotEmpty())
            val data =
                when (++n) {
                    1 -> throw IOException()
                    2 -> obj()
                    3 -> obj("status" to 1)
                    4 -> obj("status" to 2)
                    5 -> obj("status" to 4)
                    else -> error("no further polls")
                }
            obj("status" to 1, "data" to data)
        }
        val messages = mutableListOf<String>()
        val intervals = mutableListOf<Long>()
        runBlocking {
            withTimeout(5000) {
                assertEquals(
                    4,
                    api.waitForScan("test", { intervals.add(it) }) { messages.add(it) }
                        .optInt("status"),
                )
            }
        }
        assertEquals(listOf(2200L, 4400L, 8800L, 2200L, 2200L), intervals)
        assertEquals(listOf(SCAN_WAIT, SCAN_CONFIRM), messages.takeLast(2))
    }

    @Test
    fun qrExpiresAndRespectsChallenges() {
        val expired = fake { obj("status" to 1, "data" to obj("status" to 0)) }
        assertEquals(
            SCAN_EXPIRED,
            assertThrows(MusicError::class.java) {
                    runBlocking { expired.waitForScan("test", {}) {} }
                }
                .message,
        )
        val blocked = fake { throw MusicError("请在酷狗客户端完成安全验证") }
        assertTrue(
            assertThrows(MusicError::class.java) {
                    runBlocking { withTimeout(5000) { blocked.waitForScan("test", {}) {} } }
                }
                .challenge
        )
    }
}
