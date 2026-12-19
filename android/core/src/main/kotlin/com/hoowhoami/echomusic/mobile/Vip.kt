package com.hoowhoami.echomusic.mobile

import java.time.*
import java.time.format.DateTimeFormatter
import org.json.JSONObject

// Keep badges in the same priority order as renderer/utils/accountVip.ts.
enum class Membership(val label: String, val tone: Long) {
    SUPER("超级VIP", 0xfff97316),
    DELUXE("豪华VIP", 0xffe8a317),
    CONCEPT("概念VIP", 0xff8b5cf6),
    MUSIC("畅听VIP", 0xff07c160),
}

data class VipTerm(
    val type: Membership, val from: String, val until: String,
    val expires: Long? = null, val enabled: Boolean = true,
) {
    fun expired(now: Long) = expires?.let { it <= now } == true
    fun active(now: Long) = enabled && !expired(now)
}

fun List<VipTerm>.vipExpired(now: Long = System.currentTimeMillis()) =
    none { it.active(now) } && any { it.expired(now) }

private fun vipEnd(value: String): Long? {
    if (value.isBlank() || value.startsWith("0000")) return null
    val n = value.toLongOrNull()
    if (n != null) return when {
        n <= 0 -> null
        n < 10000000000L -> n * 1000L
        else -> n
    }
    val iso = value.replace(' ', 'T').replace('/', '-')
    val zone = ZoneId.of("Asia/Shanghai")
    return runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
        .recoverCatching {
            if (iso.length == 10) LocalDate.parse(iso).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            else LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()
}

internal fun vipDate(value: String): String {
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
    fun add(type: Membership, enabled: Boolean, source: JSONObject = v, prefix: String = "") {
        val end = vipEnd(source.text(prefix + "vip_end_time"))
        if (!enabled && (end == null || end > System.currentTimeMillis())) return
        result +=
            VipTerm(
                type,
                vipDate(source.text(prefix + "vip_begin_time")),
                vipDate(source.text(prefix + "vip_end_time")), end, enabled,
            )
    }
    val flags = v.optInt("user_type", 0)
    add(Membership.SUPER, flags >= 0 && (flags and 16) != 0, prefix = "su_")
    add(Membership.DELUXE, v.optInt("vip_type") == 6)
    for ((key, type) in listOf("svip" to Membership.CONCEPT, "tvip" to Membership.MUSIC)) {
        products.filter { it.text("product_type") == key }
            .forEach { add(type, it.optInt("is_vip") == 1 || it.optBoolean("is_vip"), it) }
    }
    return result
}
