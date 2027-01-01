package com.hoowhoami.echomusic.mobile

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType

class Version42Test {
    @Test fun continuationRequiresExactOffsetAndSize() {
        assertTrue(validRange("bytes 100-299/300", 100, 300))
        assertFalse(validRange("bytes 0-299/300", 100, 300))
        assertFalse(validRange("bytes 100-300/300", 100, 300))
        assertFalse(validRange("bytes 100-299/400", 100, 300))
        assertFalse(validRange(null, 100, 300))
    }

    @Test fun interruptedMirrorAndFullResponse() = runBlocking {
        val part = File.createTempFile("update", ".part")
        val count = AtomicLong()
        val active = AtomicReference<Call?>()
        val ranges = mutableListOf<String?>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            ranges.add(request.header("Range"))
            val builder = Response.Builder().protocol(Protocol.HTTP_1_1).message("OK").request(request)
            when (request.url.host) {
                "start.invalid" -> builder.code(200).body(object : ResponseBody() {
                    override fun contentType(): MediaType? = null
                    override fun contentLength() = 6L
                    override fun source() = okio.Buffer().writeUtf8("abc")
                })
                "html.invalid" -> builder.code(200).body("error!".toResponseBody("text/html".toMediaType()))
                "short.invalid" -> builder.code(206).header("Content-Range", "bytes 3-4/6").body("def".toResponseBody())
                "wrong.invalid" -> builder.code(206).header("Content-Range", "bytes 2-5/6").body("cdef".toResponseBody())
                "next.invalid" -> builder.code(206).header("Content-Range", "bytes 3-5/6").body("def".toResponseBody())
                else -> builder.code(200).body("abcdef".toResponseBody())
            }.build()
        }.build()
        suspend fun load(host: String) = fetchUpdatePart(client, "https://$host.invalid/", part, 6, count, active)
        try {
            assertTrue(runCatching { load("html") }.isFailure)
            assertEquals(0L, part.length())
            assertTrue(runCatching { load("start") }.isFailure)
            assertTrue(runCatching { load("short") }.isFailure)
            assertEquals(3L, count.get())
            assertTrue(runCatching { load("wrong") }.isFailure)
            assertEquals("abc", part.readText())
            load("next")
            assertEquals("abcdef", part.readText())
            part.writeText("ab")
            load("full")
            assertEquals("abcdef", part.readText())
            assertEquals(listOf(null, null, "bytes=3-", "bytes=3-", "bytes=3-", "bytes=2-"), ranges)
        } finally { part.delete() }
    }
}
