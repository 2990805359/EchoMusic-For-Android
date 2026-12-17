package com.hoowhoami.echomusic.mobile

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class ExtensionTest {
    @Test
    fun realModuleRegistersAndHandlesEvents() = runBlocking {
        val dir = File("../app/src/main/assets")
        val plugin = File(dir, "listening-tools.zip").inputStream().use { Extension.readZip(it) }
        ExtensionVm().use { vm ->
            vm.install(plugin.code, File(dir, "extension.mjs").readText())
            val input =
                obj(
                    "id" to plugin.id,
                    "event" to "activate",
                    "storage" to obj(),
                    "state" to
                        obj(
                            "position" to 12000,
                            "duration" to 30000,
                            "track" to obj("title" to "初夏", "artist" to "Echo"),
                        ),
                )
            val init = vm.dispatch(input)
            assertEquals(4, init.getJSONArray("actions").length())
            assertEquals(
                1,
                vm.dispatch(input.put("event", "trackchange")).child("storage").getInt("changes"),
            )
            fun data(action: String) = input.put("event", "action").put("action", action)
            assertEquals(
                22000,
                vm.dispatch(data("player/forward"))
                    .getJSONArray("result")
                    .getJSONObject(0)
                    .getInt("value"),
            )
            assertEquals(
                "初夏 · Echo",
                vm.dispatch(data("song/title"))
                    .getJSONArray("result")
                    .getJSONObject(0)
                    .text("value"),
            )
            assertEquals(
                "切换曲目 1 次",
                vm.dispatch(data("command/count"))
                    .getJSONArray("result")
                    .getJSONObject(0)
                    .text("value"),
            )
        }
    }

    @Test
    fun memberships() {
        val terms =
            obj(
                    "user_type" to 17,
                    "vip_type" to 6,
                    "su_vip_end_time" to "2030-10-11 10:00:00",
                    "busi_vip" to
                        JSONArray()
                            .put(obj("product_type" to "svip", "is_vip" to "1"))
                            .put(obj("product_type" to "tvip", "is_vip" to 0)),
                )
                .vipTerms()
        assertEquals(
            listOf(Membership.SUPER, Membership.DELUXE, Membership.CONCEPT),
            terms.map { it.type },
        )
        assertEquals("2030-10-11 10:00", terms.first().until)
        assertTrue(obj("user_type" to 0).vipTerms().isEmpty())
        assertThrows(MusicError::class.java) { obj("status" to 0).vipTerms() }
    }
}
