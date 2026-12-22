package com.hoowhoami.echomusic.mobile

import org.json.JSONObject
import kotlin.math.*

val viperNames = linkedMapOf("viper_tape" to "蝰蛇母带", "viper_clear" to "蝰蛇超清", "viper_atmos" to "蝰蛇全景声")

suspend fun KuGou.qualitiesFor(song: Song): Map<String, JSONObject> {
    val response = call("privilege_lite", obj("hash" to song.hash, "album_id" to song.albumId))
    if (response.optInt("status") != 1) return emptyMap()
    val options = response.optJSONArray("quality_vip").objects()
        .firstOrNull { it.text("hash").equals(song.hash, true) }
        ?.optJSONArray("qualities").objects().associateBy { it.text("quality") }.toMutableMap()
    val resources = response.optJSONArray("data").objects()
    val resource = resources.firstOrNull { it.text("hash").equals(song.hash, true) }
        ?: resources.singleOrNull()?.takeIf { it.text("hash").isBlank() }
    val raw = resource?.optJSONArray("relate_goods").objects().firstOrNull {
        it.optInt("level") == 6 || it.text("quality").lowercase() in listOf("high", "res", "hires", "hi-res")
    }
    val high = options["high"] ?: options.values.firstOrNull { it.optInt("level") == 6 }
    val hash = high?.text("hash").orEmpty().ifBlank { raw?.text("hash").orEmpty() }.ifBlank { song.highHash }
    if (hash.isNotBlank()) {
        val info = high ?: obj("quality" to "high")
        val details = raw?.takeIf { it.text("hash").equals(hash, true) }
        val size = sequenceOf(info, details, details?.child("info")).filterNotNull()
            .map { it.text("size", "filesize", "file_size").toLongOrNull() ?: 0L }.firstOrNull { it > 0 }
            ?: song.highBytes.takeIf { hash.equals(song.highHash, true) } ?: 0L
        info.put("hash", hash).put("exists", true).put("size", size)
        if (size > 0 && info.text("size_text").isBlank())
            info.put("size_text", String.format(java.util.Locale.ROOT, "%.1fM", size / 1048576.0))
        options["high"] = info
    }
    return options
}

fun qualityRestriction(id: String, info: JSONObject?, terms: List<VipTerm>): String {
    if (info == null) return "音质权限信息缺失"
    fun flag(key: String) = info.optBoolean(key) || info.optInt(key) == 1
    if (!flag("exists")) return "歌曲不支持"
    if (flag("obtainable") || flag("free_listen")) return ""
    val required = when (info.text("require_vip_type")) {
        "suvip" -> Membership.SUPER
        "concept" -> Membership.CONCEPT
        else -> return info.text("msg", "message").ifBlank { "当前不可用" }
    }
    if (id in viperNames && required != Membership.SUPER) return "需超级 VIP"
    if (terms.any { it.type == required && it.active(System.currentTimeMillis()) }) return ""
    return if (required == Membership.SUPER) "需超级 VIP" else "需概念版 VIP"
}

data class Loudness(val lufs: Double, val peak: Double?) {
    fun gainDb(target: Int): Double = min(target.coerceIn(-20, -8) - lufs,
        peak?.let { -0.5 - it } ?: Double.POSITIVE_INFINITY).coerceIn(-40.0, 20 * log10(3.0))
}

fun JSONObject.loudness(): Loudness? {
    val source = if (opt("volume") is Number) this else optJSONObject("data") ?: return null
    fun number(key: String) = (source.opt(key) as? Number)?.toDouble()
    val volume = number("volume") ?: return null
    val peak = number("volume_peak") ?: number("volumePeak")
    val gain = number("volume_gain") ?: number("volumeGain") ?: 0.0
    if (volume !in -70.0..0.0 || volume == -70.0 || volume == 0.0 || gain !in -24.0..24.0 ||
        (peak != null && peak !in -120.0..24.0)) return null
    return Loudness(volume, peak)
}

suspend fun KuGou.mvRoutes(song: Song): AudioRoutes {
    val data = call("video_url", obj("hash" to song.mv)).child("data")
    val key = data.keys().asSequence().firstOrNull { it.equals(song.mv, true) }
    val routes = key?.let { data.optJSONObject(it)?.audioRoutes() }
    if (routes == null || routes.secure.isEmpty()) throw MusicError("MV 音轨不可用")
    return routes.copy(mv = true)
}
