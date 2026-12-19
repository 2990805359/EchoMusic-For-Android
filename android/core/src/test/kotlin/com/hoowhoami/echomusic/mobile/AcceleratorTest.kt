package com.hoowhoami.echomusic.mobile

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class AcceleratorTest {
    private val assets = File("../app/src/main/assets")
    private val mirror = Mirror("https://fast.example.org", "test")

    @Test fun packagedCommands() = runBlocking {
        val zip = File(assets, "github-accelerator.zip")
        val plugin = zip.inputStream().use { Extension.readZip(it) }
        assertEquals(ACCELERATOR, plugin.id)
        ExtensionVm().use { vm ->
            vm.install(plugin.code, File(assets, "extension.mjs").readText())
            val input = obj("id" to plugin.id, "event" to "activate", "storage" to obj(), "state" to obj())
            assertEquals(3, vm.dispatch(input).getJSONArray("actions").length())
            suspend fun invoke(key: String) = vm.dispatch(input.put("event","action").put("action", key))
                .getJSONArray("result").getJSONObject(0)
            val list = invoke("command/mirrors")
            assertEquals("githubMirrors", list.text("type"))
            assertEquals(21, mirrorList(list.optJSONArray("value")).size)
            assertEquals("githubDirect", invoke("command/direct").text("type"))
            assertEquals("githubMirrors", invoke("sidebar/mirrors").text("type"))
        }
    }

    @Test fun scope() {
        assertEquals(mirror.base + "/" + OFFICIAL_INDEX, githubRoute(OFFICIAL_INDEX, mirror))
        assertEquals(OFFICIAL_INDEX, githubRoute(OFFICIAL_INDEX, null))
        listOf("https://gateway.kugou.com/song","https://github.com.example.org/test",
            "https://github.com/x?a=1","http://github.com/test", "https://example.org/index.json")
            .forEach { assertEquals(it, githubRoute(it, mirror)) }
        val list = JSONArray()
        listOf("http://a.example.org","https://host.invalid:80","https://127.0.0.1",
            "https://a.example.org/path", mirror.base, mirror.base + "/").forEach { list.put(obj("base" to it)) }
        assertEquals(listOf(mirror.base), mirrorList(list).map { it.base })
    }

    @Test fun invalidMirrorRetriesOriginalPackage() = runBlocking {
        val seen = mutableListOf<String>()
        val url = "https://github.com/test/demo/releases/download/1/tool.zip"
        val item = obj("id" to "listening-tools", "downloadUrl" to url)
        val pkg = Marketplace.download(OFFICIAL_INDEX, item, null, { route, _, _ ->
            seen += route
            if (route == url) File(assets, "listening-tools.zip").readBytes() else "bad response".toByteArray()
        }, mirror) { _,_ -> }
        assertEquals(listOf(mirror.base + "/" + url, url), seen)
        assertEquals("listening-tools", pkg.id)
    }
}
