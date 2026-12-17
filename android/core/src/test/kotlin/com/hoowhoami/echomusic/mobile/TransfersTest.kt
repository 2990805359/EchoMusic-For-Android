package com.hoowhoami.echomusic.mobile

import java.io.File
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TransfersTest {
    private val bundle = { File("../app/src/main/assets/music-api.js").readText() }
    private val profile = { obj("userid" to "12345", "token" to "test-only") }
    private val install = "0123456789abcdef0123456789abcdef"

    @Test fun knownPlatformsOnly() {
        listOf("music.163.com","y.qq.com","www.kuwo.cn","qishui.douyin.com","open.spotify.com","music.apple.com")
            .forEach { assertNotNull(platformName("https://$it/playlist/1")) }
        assertNull(platformName("https://music.163.com.fake.example/"))
        assertNull(platformName("https://user@music.apple.com/"))
    }

    @Test fun importTask() = runBlocking {
        val api = KuGou(bundle, install, profile) {
            val adding = it.text("url").endsWith("/add_task")
            val data = obj("id" to 77, "status" to 3)
            obj("data" to obj("status" to 1, "data" to if (adding) data else org.json.JSONArray().put(data)), "headers" to obj())
        }
        val id = api.startImport("https://y.qq.com/n/ryqq/playlist/123")
        assertEquals(77L, id)
        assertEquals(3, api.importStatus(id).optInt("status"))
    }

    @Test fun multipart() = runBlocking {
        val api = KuGou(bundle, install, profile)
        val folder = kotlin.io.path.createTempDirectory().toFile()
        val bytes = ByteArray(1048579) { it.toByte() }
        var offset = 0
        val progress = mutableListOf<Int>()
        try {
            api.uploadAudio(folder, "夜曲.mp3", { bytes.inputStream() }, { progress.add(it) }) { req, part ->
                val path = req.text("url")
                assertTrue(req.text("baseURL").startsWith("https://"))
                val data = when (path) {
                    "/bsstrackercdngz/v1/upload/auth" -> obj("authorization" to "mock")
                    "/v2/multipart/initiate/music" -> obj("upload_id" to "1", "external_host" to "test.kugou.com")
                    "/v3/multipart/upload" -> {
                        val chunk = requireNotNull(part)
                        assertArrayEquals(bytes.copyOfRange(offset, offset + chunk.size), chunk)
                        offset += chunk.size
                        obj()
                    }
                    "/v3/multipart/complete" -> obj()
                    "/v1/add_files" -> return@uploadAudio obj("binary" to Base64.getEncoder().encodeToString(obj("status" to 1).toString().toByteArray()), "headers" to obj())
                    else -> throw AssertionError(path)
                }
                obj("data" to obj("status" to 1, "data" to data), "headers" to obj())
            }
            assertEquals(bytes.size, offset)
            assertEquals(listOf(98,99,100), progress)
            assertTrue(folder.listFiles()!!.isEmpty())
        } finally { folder.delete() }
        Unit
    }
}
