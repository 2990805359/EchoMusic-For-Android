package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.LocalTime

internal class Rewards(private val lib: Library, private val scope: CoroutineScope) {
    val account = lib.shelf
    val day = LocalDate.now()
    private val prefs = lib.prefs
    private val prefix = "reward.${account.owner}."
    var autoClaim by mutableStateOf(prefs.getBoolean(prefix + "autoClaim", false))
        private set
    var autoListen by mutableStateOf(prefs.getBoolean(prefix + "autoListen", false))
        private set
    var claimed by mutableStateOf(done("claim"))
        private set
    var reported by mutableStateOf(done("listen"))
        private set
    var finished by mutableStateOf<Song?>(null)
        private set
    val logs = mutableStateListOf<String>()
    val running = mutableStateMapOf<String, Job>()

    private fun done(key: String) = prefs.getString(prefix + key, "") == day.toString()
    fun configure(claim: Boolean = autoClaim, listen: Boolean = autoListen) {
        autoClaim = claim
        autoListen = listen
        prefs.edit().putBoolean(prefix + "autoClaim", claim).putBoolean(prefix + "autoListen", listen).apply()
    }

    fun start() {
        if (autoClaim && !claimed && !done("checked")) {
            prefs.edit().putString(prefix + "checked", day.toString()).apply()
            submit(false)
        }
    }

    fun completed(song: Song) {
        if ((song.mix.toLongOrNull() ?: 0) <= 0) return
        finished = song
        if (autoListen && !reported) submit(true)
    }

    private fun log(text: String) {
        logs.add(0, LocalTime.now().withNano(0).toString() + "  " + text)
        if (logs.size > 30) logs.removeAt(logs.lastIndex)
    }

    fun runPending() {
        if (running.isNotEmpty()) {
            running.values.toList().forEach { it.cancel() }
            log("已停止任务")
        } else {
            if (!reported && finished != null) submit(true)
            if (!claimed) submit(false)
        }
    }

    fun submit(listen: Boolean) {
        val key = if (listen) "listen" else "claim"
        val title = if (listen) "听歌上报" else "每日奖励"
        val mix = finished?.mix?.toLongOrNull()
        if (account.owner.isBlank() || lib.shelf !== account || key in running ||
            (if (listen) reported || mix == null else claimed)) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = try {
                    val response = if (listen) lib.api.call("youth_listen_song", obj("mixsongid" to mix))
                        else lib.api.call("youth_day_vip")
                    val code = response.optInt("error_code", response.optInt("errcode", 0))
                    if (code != 0 || response.optInt("status") !in listOf(1, 200))
                        throw MusicError("未确认成功", code)
                    "成功"
                } catch (e: MusicError) {
                    if (e.code != 130012) throw e
                    "今日已完成"
                }
                ensureActive()
                if (lib.shelf !== account) return@launch
                prefs.edit().putString(prefix + key, day.toString()).apply()
                if (listen) reported = true else claimed = true
                log("$title · $result")
                while (account.vipLoading) delay(100)
                if (lib.shelf === account) account.refreshVip(lib.api)
            } catch (e: Exception) {
                ensureActive()
                val code = (e as? MusicError)?.code?.takeIf { it != 0 }
                log("$title · 失败" + (code?.let { "（$it）" } ?: "，请检查登录状态和网络"))
            } finally {
                running.remove(key)
            }
        }
        running[key] = job
        job.start()
    }
}

@Composable
internal fun RewardButton(nav: Navigation) {
    var open by remember { mutableStateOf(false) }
    Action("clipboard-list", "酷狗奖励") { open = true }
    if (!open) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = nav.library
    val account = lib.shelf
    val rewards = nav.p.rewards
    val complete = listOf(rewards.claimed, rewards.reported).count { it }
    val active = rewards.running.isNotEmpty()
    val vip = account.terms.filter { it.type == Membership.CONCEPT }.maxByOrNull { it.expires ?: 0 }
    AlertDialog(
        onDismissRequest = { open = false },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(tint, RoundedCornerShape(12.dp)), Alignment.Center) {
                    Glyph("music", 23, MaterialTheme.colorScheme.onPrimary)
                }
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Label("ECHOMUSIC · REWARD", 10, muted, true)
                    Label("酷狗奖励助手", 19, bold = true)
                }
                if (account.owner.isNotBlank()) Label("$complete/2", 13, tint, true,
                    Modifier.background(tint.copy(.14f), RoundedCornerShape(20.dp)).padding(10.dp, 5.dp))
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (account.owner.isBlank()) {
                    Label("登录酷狗后可领取每日奖励、上报听歌记录并查询概念 VIP 有效期。", 15, lines = 4)
                    Button(onClick = { open = false; nav.go("登录酷狗", "login") }) { Text("登录酷狗") }
                } else {
                    Row(Modifier.fillMaxWidth().background(tint.copy(.12f), RoundedCornerShape(14.dp)).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Label("概念 VIP · ${lib.username}", 15, tint, true)
                            Label(when {
                                account.vipLoading -> "查询中…"
                                account.vipFailed -> "查询失败，请重试"
                                vip == null -> "暂无概念 VIP"
                                else -> (if (vip.active(account.now)) "有效至 " else "未生效或已过期 ") + vip.until
                            }, 13, lines = 3)
                        }
                        Action("refresh", "查询会员状态") { scope.launch { account.refreshVip(lib.api) } }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("今日任务", 16, bold = true, modifier = Modifier.weight(1f))
                        Label(rewards.day.toString(), 12, muted)
                    }
                    LinearProgressIndicator(progress = { complete / 2f }, modifier = Modifier.fillMaxWidth())
                    for (listen in listOf(false, true)) {
                        val key = if (listen) "listen" else "claim"
                        val done = if (listen) rewards.reported else rewards.claimed
                        val job = rewards.running[key]
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Label(if (listen) "听歌上报" else "每日奖励领取", 15)
                                Label(when {
                                    done -> "今日已完成"
                                    job != null -> "处理中…"
                                    listen -> rewards.finished?.title ?: "请先听完一首在线歌曲"
                                    else -> "以酷狗返回结果为准"
                                }, 12, if (done) tint else muted, lines = 2)
                            }
                            TextButton(enabled = !done && (!listen || rewards.finished != null), onClick = {
                                if (job != null) job.cancel() else rewards.submit(listen)
                            }) { Text(if (job != null) "停止" else if (done) "完成" else if (listen) "上报" else "领取") }
                        }
                    }
                    Option("video", "广告奖励", "前往酷狗概念版") {
                        val launch = ctx.packageManager.getLaunchIntentForPackage("com.kugou.android.lite")
                        if (launch == null || runCatching { ctx.startActivity(launch) }.isFailure)
                            android.widget.Toast.makeText(ctx, "请安装酷狗概念版后在客户端观看广告", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    Button(onClick = rewards::runPending, modifier = Modifier.fillMaxWidth(),
                        enabled = active || !rewards.claimed || !rewards.reported && rewards.finished != null) {
                        Text(if (active) "停止全部任务" else "补领今日未完成")
                    }
                    nav.p.current?.let { Label("当前歌曲 · ${it.title} · ${it.artist}", 13, muted, lines = 2) }
                    HorizontalDivider()
                    Label("自动化设置", 16, bold = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("启动时补领每日奖励", 14, modifier = Modifier.weight(1f))
                        Switch(rewards.autoClaim, { rewards.configure(claim = it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("听完歌曲自动上报", 14, modifier = Modifier.weight(1f))
                        Switch(rewards.autoListen, { rewards.configure(listen = it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("运行记录", 15, bold = true, modifier = Modifier.weight(1f))
                        if (rewards.logs.isNotEmpty()) TextButton(onClick = { rewards.logs.clear() }) { Text("清空") }
                    }
                    if (rewards.logs.isEmpty()) Label("暂无记录", 13, muted)
                    rewards.logs.forEach { Label(it, 13, muted, lines = 3) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } }
    )
}
