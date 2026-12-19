package com.hoowhoami.echomusic.mobile

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONObject

// Keep badges in the same priority order as renderer/utils/accountVip.ts.
enum class Membership(val label: String, val tone: Long) {
    SUPER("超级VIP", 0xfff97316),
    DELUXE("豪华VIP", 0xffe8a317),
    CONCEPT("概念VIP", 0xff8b5cf6),
    MUSIC("畅听VIP", 0xff07c160),
}

data class VipTerm(val type: Membership, val from: String, val until: String)

private fun vipDate(value: String): String {
    if (value.isBlank() || value == "0" || value.startsWith("0000")) return ""
    val timestamp = value.toLongOrNull()
    return runCatching {
            if (timestamp != null) {
                val time =
                    if (timestamp > 9999999999L) Instant.ofEpochMilli(timestamp)
                    else Instant.ofEpochSecond(timestamp)
                time
                    .atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            } else if (value.endsWith("Z")) {
                Instant.parse(value)
                    .atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            } else value.replace('T', ' ').take(16)
        }
        .getOrDefault("")
}

fun JSONObject.vipTerms(): List<VipTerm> {
    if (optInt("status", 1) != 1) throw MusicError("会员信息暂不可用")
    val d = optJSONObject("data") ?: this
    val v = d.optJSONObject("vip") ?: d.optJSONObject("extendsInfo")?.optJSONObject("vip") ?: d
    if (listOf("user_type", "vip_type", "busi_vip").none { v.has(it) }) throw MusicError("未收到会员状态")
    val products = v.optJSONArray("busi_vip").objects()
    val result = mutableListOf<VipTerm>()
    fun add(type: Membership, source: JSONObject = v, prefix: String = "") {
        result +=
            VipTerm(
                type,
                vipDate(source.text(prefix + "vip_begin_time")),
                vipDate(source.text(prefix + "vip_end_time")),
            )
    }
    val flags = v.optInt("user_type", 0)
    if (flags >= 0 && (flags and 16) != 0) add(Membership.SUPER, prefix = "su_")
    if (v.optInt("vip_type") == 6) add(Membership.DELUXE)
    for ((key, type) in listOf("svip" to Membership.CONCEPT, "tvip" to Membership.MUSIC)) {
        products
            .firstOrNull {
                it.text("product_type") == key &&
                    (it.optInt("is_vip") == 1 || it.optBoolean("is_vip"))
            }
            ?.let { add(type, it) }
    }
    return result
}
