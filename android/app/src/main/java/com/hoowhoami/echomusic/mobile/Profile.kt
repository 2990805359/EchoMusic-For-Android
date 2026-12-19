package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.*
import org.json.JSONObject

private fun accountAge(seconds: Long): String {
    if (seconds !in 1..Instant.now().epochSecond) return ""
    val start = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    var months = ChronoUnit.MONTHS.between(start.withDayOfMonth(1), today.withDayOfMonth(1))
    if (start.plusMonths(months) > today) months--
    val days = ChronoUnit.DAYS.between(start.plusMonths(months), today)
    return listOf(months / 12 to "年", months % 12 to "个月", days to "天")
        .filter { it.first > 0 }.joinToString(" ") { (n, unit) -> "$n $unit" }.ifEmpty { "不足 1 天" }
}

private fun listeningTime(seconds: Long) = when {
    seconds < 0 -> ""
    seconds < 60 -> "$seconds 秒"
    seconds < 3600 -> "${seconds / 60} 分钟"
    else -> "${seconds / 3600} 小时 ${seconds / 60 % 60} 分钟"
}

private suspend fun KuGou.profileData(module: String): JSONObject? =
    try {
        val response = call(module)
        if (response.optInt("status", 1) != 1) null else response.optJSONObject("data") ?: response
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

@Composable
fun Profile(nav: Navigation) {
    val lib = nav.library
    val shelf = lib.shelf
    var info by remember(shelf) { mutableStateOf(JSONObject()) }
    var grade by remember(shelf) { mutableStateOf(JSONObject()) }
    var loading by remember(shelf) { mutableStateOf(true) }
    var failed by remember(shelf) { mutableStateOf(false) }
    LaunchedEffect(shelf, nav.retry) {
        loading = true
        val stats = async { lib.api.profileData("user_grade_info") }
        val data = lib.api.profileData("user_detail")
        if (data != null) info = data
        val result = stats.await()
        if (result != null) grade = result
        failed = data == null || result == null
        loading = false
    }
    val detail = info.optJSONObject("detail") ?: info.child("extendsInfo").optJSONObject("detail") ?: info
    val avatar = info.text("pic", "avatar").ifBlank { detail.text("pic", "avatar") }.cover().ifBlank { lib.avatar }
    val name = info.text("nickname").ifBlank { detail.text("nickname") }.ifBlank { lib.username }
    val level = grade.text("p_grade").ifBlank { detail.text("p_grade") }
    val minutes = detail.optLong("duration", -1)
    val seconds = grade.optLong("d_sec", detail.optLong("d_sec", minutes * 60))
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (avatar.isBlank()) Glyph("user-circle", 96, tint) else Cover(avatar, 96, 48)
        Spacer(Modifier.height(12.dp))
        Label(name, 23, bold = true, lines = 2)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VipBadge(lib)
            if (level.isNotEmpty()) Label("Lv.$level", 14, tint, true)
        }
        detail.text("descri", "signature").takeIf { it.isNotEmpty() }?.let {
            Label(it, 14, muted, lines = 4, modifier = Modifier.padding(top = 8.dp))
        }
        Row(Modifier.padding(vertical = 22.dp).fillMaxWidth()) {
            listOf(
                "好友" to detail.text("friends", "friend_count"),
                "关注" to detail.text("follows", "follow_count"),
                "粉丝" to detail.text("fans", "fan_count"),
                "访客" to detail.text("hvisitors"),
            ).forEach { (label, count) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Label(count.ifBlank { "—" }, 18, bold = true)
                    Label(label, 13, muted)
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(tint.copy(.08f), RoundedCornerShape(18.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ProfileRow("headphones", "累计听歌", listeningTime(seconds))
            ProfileRow("calendar", "乐龄", accountAge(detail.optLong("rtime")))
        }
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ProfileRow("user-circle", "用户 ID", shelf.owner)
            ProfileRow("user", "性别", when (detail.text("gender")) {
                "1" -> "男"
                "0" -> "女"
                "" -> ""
                else -> "保密"
            })
            ProfileRow("world", "所在地区", listOf(detail.text("province"), detail.text("city"))
                .filter { it.isNotBlank() }.distinct().joinToString(" · "))
        }
        if (loading) LinearProgressIndicator(color = tint)
        else if (failed) Pill("部分资料加载失败，点击重试", "refresh") { nav.retry++ }
    }
}

@Composable
private fun ProfileRow(icon: String, title: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Glyph(icon, 19, tint)
        Label(title, 14, muted)
        Spacer(Modifier.weight(1f))
        Label(value.ifBlank { "—" }, 15, bold = true, lines = 2)
    }
}
