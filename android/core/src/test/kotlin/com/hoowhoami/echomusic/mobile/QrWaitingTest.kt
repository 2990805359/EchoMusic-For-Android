package com.hoowhoami.echomusic.mobile

import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class QrWaitingTest {
    // Opt in separately. Never render the QR, sign in, or print the key or response.
    @Test
    fun unscannedQr() {
        assumeTrue(System.getProperty("qrLive") == "true")
        val api =
            KuGou(
                { File("../app/src/main/assets/music-api.js").readText() },
                UUID.randomUUID().toString().replace("-", ""),
                { JSONObject() },
            ) { options ->
                val result = KuGou.request(options)
                val res = result.child("data")
                println(
                    "QR status=${res.optInt("status",-1)} error=${res.optInt("error_code",-1)} scan=${res.child("data").optInt("status",-1)}"
                )
                result
            }
        runBlocking {
            val key = api.call("login_qr_key").child("data").text("qrcode", "key")
            assertTrue(key.isNotBlank())
            repeat(2) {
                delay(2200)
                val reply = api.call("login_qr_check", obj("key" to key))
                assertEquals(1, reply.child("data").optInt("status", -1))
            }
        }
    }
}
