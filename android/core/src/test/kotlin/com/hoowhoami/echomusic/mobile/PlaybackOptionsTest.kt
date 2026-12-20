package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class PlaybackOptionsTest {
    @Test fun beatEstimatePreservesAudio() {
        val samples = java.nio.ByteBuffer.allocate(16000 * 5)
        repeat(40000) { samples.putShort(if (it % 4000 < 80) 10000 else 0) }
        samples.flip()
        val meter = BeatMeter()
        meter.accept(samples, 8000, 1)
        assertEquals(0, samples.position())
        assertEquals(500L, meter.beatMs)
        meter.reset()
        assertEquals(0L, meter.beatMs)
    }

    @Test fun compatibilityOrder() {
        assertEquals(listOf("high"), qualityOrder("high", "off"))
        assertEquals(listOf("viper_atmos", "viper_tape", "viper_clear", "high", "flac", "320", "128"),
            qualityOrder("viper_atmos", "auto"))
        assertEquals(listOf("viper_clear"), qualityOrder("viper_clear", "off"))
    }

    @Test fun viperChecksRightsAndTrack() {
        val info = obj("exists" to true, "require_vip_type" to "suvip")
        val expired = VipTerm(Membership.SUPER, "", "", 1)
        val valid = listOf(expired.copy(expires = null))
        for (q in viperNames.keys) {
            assertTrue(qualityRestriction(q, null, valid).isNotEmpty())
            assertEquals("需超级 VIP", qualityRestriction(q, info, listOf(expired)))
            assertEquals("需超级 VIP", qualityRestriction(q, info, listOf(VipTerm(Membership.CONCEPT, "", ""))))
            assertEquals("", qualityRestriction(q, info, valid))
            assertEquals("歌曲不支持", qualityRestriction(q, obj("exists" to 0), valid))
            assertEquals("", qualityRestriction(q, obj("exists" to 1, "free_listen" to "1"), emptyList()))
        }
    }

    @Test fun loudnessLimits() {
        assertNull(obj("volume" to 0).loudness())
        assertNull(obj("volume" to -15, "volume_gain" to 30).loudness())
        val track = obj("data" to obj("volume" to -8.4)).audioRoutes().loudness!!
        assertEquals(-5.6, track.gainDb(-14), 0.001)
        assertEquals(0.5, Loudness(-25.0, -1.0).gainDb(-14), 0.001)
        assertEquals(9.542, Loudness(-60.0, null).gainDb(-14), 0.001)
    }

    @Test fun matchingRightsAndMvOnly() = runBlocking {
        val song = Song("track", "artist", hash = "AbC", mv = "Mv1")
        val calls = mutableListOf<String>()
        val api = object : KuGou({ "" }, "", { obj() }) {
            override suspend fun call(module: String, args: JSONObject): JSONObject {
                val info = obj("quality" to "viper_clear", "exists" to 1, "require_vip_type" to "suvip", "hash" to "clearhash")
                return when (module) {
                    "privilege_lite" -> obj("status" to 1, "quality_vip" to JSONArray()
                        .put(obj("hash" to "other")).put(obj("hash" to "abc", "qualities" to JSONArray().put(info))))
                    "video_url" -> obj("data" to obj("mv1" to obj("url" to "https://test.example/video")))
                    "user_verify", "song_auth" -> obj("status" to 1, "data" to obj("auth" to "ok", "open_time" to 1))
                    "song_url_auth" -> {
                        calls += args.text("quality") + "/" + args.text("hash")
                        obj("status" to 1, "url" to "https://test.example/song")
                    }
                    else -> error(module)
                }
            }
        }
        assertEquals("high", api.playbackRoutes(song, "viper_clear").fallbackQuality)
        assertEquals("viper_clear", api.playbackRoutes(song, "viper_clear", terms = listOf(VipTerm(Membership.SUPER, "", ""))).quality)
        assertEquals(listOf("high/AbC", "viper_clear/clearhash"), calls)
        assertTrue(api.mvRoutes(song).mv)
    }
}
