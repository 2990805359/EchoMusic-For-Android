package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import java.io.File

class MarketplaceTest {
    @Test fun sourceFormatsAndPaths() {
        assertEquals("https://raw.githubusercontent.com/team/repo/HEAD/echo-plugins.json", sourceIndex("team/repo"))
        assertEquals("https://raw.githubusercontent.com/team/repo/dev/sub/echo-plugins.json",
            sourceIndex("https://github.com/team/repo/tree/dev/sub"))
        assertEquals("https://raw.githubusercontent.com/org/plugin/HEAD/manifest.json",
            pluginManifest(OFFICIAL_INDEX, obj("repo" to "https://github.com/org/plugin")))
        assertThrows(MusicError::class.java) { sourceIndex("http://example.org/index.json") }
        assertThrows(IllegalArgumentException::class.java) { pluginManifest(OFFICIAL_INDEX, obj("path" to "../escape")) }
        assertTrue(parseIndex(File("../app/src/main/assets/echo-plugins.json").readText()).size > 20)
    }

    @Test fun zipDownload() = runBlocking {
        val bytes = File("../app/src/main/assets/listening-tools.zip").readBytes()
        var received = 0
        val pkg = Marketplace.download("https://example.org/repo/index.json",
            obj("id" to "listening-tools", "downloadUrl" to "file.zip"), null,
            { url, _, report ->
                assertEquals("https://example.org/repo/file.zip", url)
                report(bytes.size, bytes.size.toLong())
                bytes
            }) { n,_ -> received = n }
        assertEquals("listening-tools", pkg.id)
        assertEquals(bytes.size, received)
    }

    @Test fun singleFile() = runBlocking {
        val item = obj("id" to "demo","path" to "demo")
        val manifest = obj("id" to "demo", "name" to "Sample", "main" to "./index.js","version" to "1.0")
        val pkg = Marketplace.download(OFFICIAL_INDEX,item,manifest, { url,_,_ ->
            assertTrue(url.endsWith("/main/demo/index.js"))
            "export function activate(ctx) {}".toByteArray()
        }) { _,_ -> }
        assertEquals("Sample", pkg.name)
    }

    @Test fun refuseWrongId() {
        assertThrows(MusicError::class.java) {
            runBlocking {
                Marketplace.download(OFFICIAL_INDEX, obj("id" to "other", "downloadUrl" to "test.zip"), null,
                    { _,_,_ -> File("../app/src/main/assets/listening-tools.zip").readBytes() }) { _,_ -> }
            }
        }
    }

    @Test fun expiration() {
        val terms = obj("user_type" to 16, "su_vip_end_time" to "2026-01-01 08:00:00").vipTerms()
        val end = java.time.Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        assertFalse(terms.vipExpired(end - 1))
        assertTrue(terms.vipExpired(end))
        assertTrue(obj("vip_type" to 0, "vip_end_time" to 1700000000L).vipTerms().vipExpired())
        assertFalse(obj("vip_type" to 0).vipTerms().vipExpired())
        val mix = obj("user_type" to 16, "su_vip_end_time" to 1700000000000L,
            "busi_vip" to JSONArray().put(obj("product_type" to "svip","is_vip" to 1))).vipTerms()
        assertFalse(mix.vipExpired())
        assertEquals(Membership.CONCEPT, mix.first { it.active(end) }.type)
    }
}
