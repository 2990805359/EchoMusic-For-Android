package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.core.widget.doAfterTextChanged
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.json.JSONArray

private val rewardZone = ZoneId.of("Asia/Shanghai")
internal fun rewardDay(): LocalDate = LocalDate.now(rewardZone)

internal class Rewards(private val lib: Library, private val scope: CoroutineScope) {
    val account = lib.shelf
    val day = rewardDay()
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
    var manualId by mutableStateOf(prefs.getString(prefix + "mix", "").orEmpty())
        private set
    var timeout by mutableIntStateOf(prefs.getInt(prefix + "timeout", 20))
        private set
    var target by mutableIntStateOf(prefs.getInt(prefix + "target", 8))
        private set
    var interval by mutableIntStateOf(prefs.getInt(prefix + "interval", 30))
        private set
    var watched by mutableIntStateOf(if (done("watchDay")) prefs.getInt(prefix + "watched", 0) else 0)
        private set
    var nextWatch by mutableLongStateOf(prefs.getLong(prefix + "nextWatch", 0))
        private set
    var waitingForAd by mutableStateOf(done("adOpened"))
        private set
    var claimError by mutableStateOf("")
        private set
    val logs = mutableStateListOf<String>().apply {
        val entries = runCatching { JSONArray(prefs.getString(prefix + "logs", "[]")) }.getOrNull()
        if (entries != null) repeat(minOf(entries.length(), 80)) { add(entries.optString(it)) }
    }
    val running = mutableStateMapOf<String, Job>()

    private fun done(key: String) = prefs.getString(prefix + key, "") == day.toString()
    private fun valid() = account.owner.isNotBlank() && lib.shelf === account && day == rewardDay()
    fun configure(claim: Boolean = autoClaim, listen: Boolean = autoListen) {
        autoClaim = claim
        autoListen = listen
        prefs.edit().putBoolean(prefix + "autoClaim", claim).putBoolean(prefix + "autoListen", listen).apply()
    }

    fun advanced(id: String, count: Int, seconds: Int, limit: Int) {
        manualId = id
        target = count.coerceIn(1, 8)
        interval = seconds.coerceIn(5, 120)
        timeout = limit.coerceIn(5, 60)
        prefs.edit().putString(prefix + "mix", manualId).putInt(prefix + "target", target)
            .putInt(prefix + "interval", interval).putInt(prefix + "timeout", timeout).apply()
        log("高级设置已保存 · 广告 $target 次 · 间隔 $interval 秒 · 超时 $timeout 秒")
    }

    fun start() {
        monitorAd()
        if (autoClaim && !claimed) {
            submit(false)
        }
    }

    fun completed(song: Song) {
        if ((song.mix.toLongOrNull() ?: 0) <= 0) return
        finished = song
        log("自然播放结束 · ${song.title} · ${song.mix}")
        if (autoListen && !reported) submit(true, song)
    }

    private fun saveLogs() = prefs.edit().putString(prefix + "logs", JSONArray(logs.toList()).toString()).apply()
    fun clearLogs() {
        logs.clear()
        saveLogs()
    }

    fun log(text: String, level: String = "信息") {
        if (!valid()) return
        val time = ZonedDateTime.now(rewardZone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"))
        logs.add(0, "[$time] [$level] $text")
        if (logs.size > 80) logs.removeAt(logs.lastIndex)
        saveLogs()
    }

    private var monitor: Job? = null
    private fun conceptEnd() = account.terms.filter { it.type == Membership.CONCEPT && it.active(System.currentTimeMillis()) }
        .mapNotNull { it.expires }.maxOrNull() ?: 0L

    fun stop() {
        monitor?.cancel()
        running.values.toList().forEach { it.cancel() }
    }

    private fun monitorAd() {
        if (!valid() || !waitingForAd || monitor?.isActive == true) return
        val baseline = prefs.getLong(prefix + "adBaseline", -1)
        val deadline = prefs.getLong(prefix + "adDeadline", 0)
        if (System.currentTimeMillis() >= deadline) return
        monitor = scope.launch {
            while (valid() && waitingForAd && System.currentTimeMillis() < deadline) {
                delay(interval.coerceAtLeast(15) * 1000L)
                if (System.currentTimeMillis() >= deadline) break
                if (!valid() || !waitingForAd || account.vipLoading) continue
                refresh()
                if (!valid() || account.vipFailed) continue
                // An extension cannot identify its source. Never infer an ad count from it.
                if (baseline >= 0 && conceptEnd() > baseline) {
                    log("检测到概念 VIP 有效期延长，请核对观看次数", "成功")
                    break
                }
            }
        }
    }

    fun openedAd() {
        waitingForAd = true
        prefs.edit().putString(prefix + "adOpened", day.toString())
            .putLong(prefix + "adBaseline", if (account.vipFailed || account.vipLoading) -1L else conceptEnd())
            .putLong(prefix + "adDeadline", System.currentTimeMillis() + 300_000L).apply()
        monitorAd()
        log("已打开酷狗概念版 · 等待观看确认")
    }

    fun confirmWatch(completed: Boolean) {
        if (!valid() || !waitingForAd) return
        monitor?.cancel()
        waitingForAd = false
        val edit = prefs.edit().remove(prefix + "adOpened")
        if (completed) {
            watched++
            nextWatch = System.currentTimeMillis() + interval * 1000L
            edit.putString(prefix + "watchDay", day.toString()).putInt(prefix + "watched", watched)
                .putLong(prefix + "nextWatch", nextWatch)
            log("手动确认观看 $watched/$target · 奖励以酷狗记录为准")
        } else log("已取消本次观看")
        edit.apply()
    }

    suspend fun refresh() {
        if (!valid() || account.vipLoading) return
        account.refreshVip(lib.api, concept = true)
        val vip = account.terms.filter { it.type == Membership.CONCEPT }.maxByOrNull { it.expires ?: 0 }
        when {
            account.vipFailed -> log("会员状态查询失败", "错误")
            vip == null -> log("暂无概念 VIP")
            else -> log("概念 VIP 到期时间 · ${vip.until}")
        }
    }

    fun mix(song: Song?): Long? = song?.takeIf { it.local.isBlank() && !it.cloud }?.mix?.toLongOrNull()
        ?.takeIf { it > 0 } ?: manualId.toLongOrNull()?.takeIf { it > 0 } ?: finished?.mix?.toLongOrNull()

    fun runPending(song: Song?) {
        if (running.isNotEmpty()) {
            running.values.toList().forEach { it.cancel() }
        } else {
            if (!reported && mix(song) != null) submit(true, song)
            if (!claimed) submit(false)
        }
    }

    fun submit(listen: Boolean, song: Song? = null) {
        val key = if (listen) "listen" else "claim"
        val title = if (listen) "听歌上报" else "每日概念 VIP"
        val mix = mix(song)
        if (!valid() || key in running || (if (listen) reported || mix == null else claimed)) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (!listen) claimError = ""
            log(if (listen) "$title · MixSongID $mix" else "$title · $day")
            try {
                val result = try {
                    val args = obj("rewardTimeout" to timeout)
                    val response = if (listen) lib.api.call("youth_listen_song", args.put("mixsongid", mix))
                        else lib.api.call("youth_day_vip", args.put("receive_day", day.toString()))
                    val code = response.optInt("error_code", response.optInt("errcode", 0))
                    val status = response.optInt("status", -1)
                    if (code != 0 || status !in listOf(1, 200)) throw MusicError("接口状态 $status", code)
                    "接口确认成功"
                } catch (e: MusicError) {
                    if (e.code != (if (listen) 130012 else 131001)) throw e
                    "今日已领取"
                }
                ensureActive()
                if (!valid()) return@launch
                prefs.edit().putString(prefix + key, day.toString()).apply()
                if (listen) reported = true else claimed = true
                log("$title · $result", "成功")
                while (account.vipLoading) delay(100)
                if (!valid()) return@launch
                refresh()
                if (!listen && valid() && (account.vipFailed || conceptEnd() == 0L)) {
                    log("已提交领取，暂未确认概念 VIP 生效，请稍后刷新", "提示")
                }
            } catch (e: Exception) {
                if (!isActive) {
                    log("$title · 已停止")
                    throw e
                }
                if (!valid()) return@launch
                val code = (e as? MusicError)?.code ?: 0
                val message = when {
                    code in listOf(20017, 20018) -> "登录已失效，请重新登录"
                    code == 20028 || (e as? MusicError)?.challenge == true -> "请在酷狗客户端完成验证"
                    e is TimeoutCancellationException || e.message?.contains("超时") == true -> "请求超时"
                    e.message?.matches(Regex("接口状态 -?[0-9]+")) == true -> "酷狗未确认领取（${e.message}）"
                    else -> "请求失败，请检查网络或在概念版核对任务"
                } + if (code != 0) " · 错误码 $code" else ""
                if (!listen) claimError = message
                log("$title · $message", "错误")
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

    Action("clipboard-list", "酷狗奖励") { nav.rewardOpen = true }
    if (!nav.rewardOpen) return
    val song = nav.p.current
    val scope = rememberCoroutineScope()
    val lib = nav.library
    val account = lib.shelf
    var date by remember { mutableStateOf(rewardDay()) }
    LaunchedEffect(date) {
        val midnight = date.plusDays(1).atStartOfDay(rewardZone).toInstant().toEpochMilli()
        delay((midnight - System.currentTimeMillis()).coerceAtLeast(1))
        date = rewardDay()
    }
    val rewards = remember(account, date) { nav.p.rewards }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (rewards.waitingForAd) scope.launch { rewards.refresh() }
    }
    LaunchedEffect(rewards, song?.id) {
        if (song != null) rewards.log("当前歌曲 · ${song.title} · ${song.artist}（${song.mix.ifBlank { "无 MixSongID" }}）")
    }
    var advanced by remember(rewards) { mutableStateOf(false) }
    if (advanced) {
        RewardSettings(rewards, song) { advanced = false }
        return
    }
    val active = rewards.running.isNotEmpty()
    val vip = account.terms.filter { it.type == Membership.CONCEPT }.maxByOrNull { it.expires ?: 0 }
    val pendingVip = rewards.claimed && (account.vipFailed || vip?.active(account.now) != true)
    val complete = listOf(rewards.claimed && !pendingVip, rewards.reported).count { it }
    AlertDialog(
        onDismissRequest = { nav.rewardOpen = false },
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
                    Button(onClick = { nav.rewardOpen = false; nav.go("登录酷狗", "login") }) { Text("登录酷狗") }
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
                        Action("refresh", "查询会员状态") { scope.launch { rewards.refresh() } }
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
                                    !listen && pendingVip ->
                                        "已提交，概念 VIP 待确认"
                                    done -> "今日已完成"
                                    job != null -> "处理中…"
                                    listen -> rewards.mix(song)?.let { "MixSongID $it" } ?: "请播放在线歌曲或填写 MixSongID"
                                    rewards.claimError.isNotEmpty() -> rewards.claimError
                                    else -> "以酷狗返回结果为准"
                                }, 12, if (done) tint else muted, lines = 2)
                            }
                            TextButton(enabled = (!listen && pendingVip && !account.vipLoading) || !done && (!listen || rewards.mix(song) != null), onClick = {
                                if (job != null) job.cancel()
                                else if (!listen && pendingVip) scope.launch { rewards.refresh() }
                                else rewards.submit(listen, song)
                            }) { Text(if (job != null) "停止" else if (!listen && pendingVip) "核对" else if (done) "完成" else if (listen) "上报" else "领取") }
                        }
                    }
                    AdProgress(rewards)
                    Button(onClick = { rewards.runPending(song) }, modifier = Modifier.fillMaxWidth(),
                        enabled = active || !rewards.claimed || !rewards.reported && rewards.mix(song) != null) {
                        Text(if (active) "停止全部任务" else "领取每日奖励")
                    }
                    nav.p.current?.let { Label("当前歌曲 · ${it.title} · ${it.artist}", 13, muted, lines = 2) }
                    HorizontalDivider()
                    Label("自动化设置", 16, bold = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("启动时领取每日奖励", 14, modifier = Modifier.weight(1f))
                        Switch(rewards.autoClaim, { rewards.configure(claim = it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("听完歌曲自动上报", 14, modifier = Modifier.weight(1f))
                        Switch(rewards.autoListen, { rewards.configure(listen = it) })
                    }
                    key(rewards) {
                        Option("adjustments", "高级设置与诊断") { advanced = true }
                        RewardLogs(rewards)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { nav.rewardOpen = false }) { Text("关闭") } }
    )
}

@Composable
private fun AdProgress(rewards: Rewards) {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(rewards.nextWatch) {
        now = System.currentTimeMillis()
        while (now < rewards.nextWatch) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    val seconds = ((rewards.nextWatch - now + 999) / 1000).coerceAtLeast(0)
    Column(Modifier.fillMaxWidth().background(tile, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("广告奖励", 15, bold = true, modifier = Modifier.weight(1f))
            Label("已观看 ${rewards.watched}/${rewards.target}", 12, tint)
        }
        Label("打开概念版观看后，后台自动核对 VIP 有效期，最多 5 分钟。观看次数需手动确认。", 12, muted, lines = 5)
        if (rewards.waitingForAd) {
            Row {
                TextButton(onClick = { rewards.confirmWatch(true) }) { Text("已看完") }
                TextButton(onClick = { rewards.confirmWatch(false) }) { Text("取消") }
            }
        } else if (rewards.watched < rewards.target) {
            TextButton(enabled = seconds == 0L, onClick = {
                val launch = ctx.packageManager.getLaunchIntentForPackage("com.kugou.android.lite")
                if (launch == null || runCatching { ctx.startActivity(launch) }.isFailure) {
                    rewards.log("未能打开酷狗概念版，请检查是否已安装", "错误")
                    android.widget.Toast.makeText(ctx, "请先安装酷狗概念版", android.widget.Toast.LENGTH_SHORT).show()
                } else rewards.openedAd()
            }) { Text(if (seconds == 0L) "去概念版观看" else "${seconds} 秒后继续") }
        }
    }
}

@Composable
private fun RewardSettings(rewards: Rewards, song: Song?, close: () -> Unit) {
    var id by remember { mutableStateOf(rewards.manualId) }
    var count by remember { mutableIntStateOf(rewards.target) }
    var interval by remember { mutableIntStateOf(rewards.interval) }
    var timeout by remember { mutableIntStateOf(rewards.timeout) }
    val valid = id.isBlank() || (id.toLongOrNull() ?: 0) > 0
    androidx.compose.ui.window.Dialog(onDismissRequest = close) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Label("高级设置与诊断", 19, bold = true)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RewardField("手动 MixSongID（选填）", id, 19) { id = it }
                    Label("优先使用当前在线歌曲，自动上报仅使用自然播完的歌曲。", 12, muted, lines = 4)
                    RewardNumber("每日广告次数", count, 1..8) { count = it }
                    RewardNumber("广告间隔（秒）", interval, 5..120) { interval = it }
                    RewardNumber("请求超时（秒）", timeout, 5..60) { timeout = it }
                    Label("登录状态 · 已登录酷狗\n当前 MixSongID · ${song?.mix?.ifBlank { null } ?: "未识别"}\n" +
                        "最近自然播完 · ${rewards.finished?.title ?: "暂无"}\n领取日期 · ${rewards.day}（北京时间）",
                        13, muted, lines = Int.MAX_VALUE)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = close) { Text("取消") }
                    Button(enabled = valid, onClick = {
                        rewards.advanced(id, count, interval, timeout)
                        close()
                    }) { Text("保存设置") }
                }
            }
        }
    }
}

@Composable
private fun RewardNumber(title: String, value: Int, range: IntRange, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(title, 14, modifier = Modifier.weight(1f), lines = 2)
        IconButton(onClick = { change(value - 1) }, enabled = value > range.first,
            modifier = Modifier.semantics { contentDescription = "减少$title" }) { Text("−") }
        Label(value.toString(), 16, tint, true)
        IconButton(onClick = { change(value + 1) }, enabled = value < range.last,
            modifier = Modifier.semantics { contentDescription = "增加$title" }) { Text("+") }
    }
}

@Composable
private fun RewardField(title: String, value: String, limit: Int, update: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(title, 13, muted, lines = 2)
        val foreground = ink
        AndroidView(
            modifier = Modifier.fillMaxWidth().background(tile, RoundedCornerShape(10.dp)),
            factory = { context ->
                android.widget.EditText(context).apply {
                    contentDescription = title
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    filters = arrayOf(android.text.InputFilter.LengthFilter(limit))
                    setSingleLine()
                    setText(value)
                    doAfterTextChanged { update(it.toString()) }
                }
            },
            update = { it.setTextColor(foreground.toArgb()) }
        )
    }
}

@Composable
private fun RewardLogs(rewards: Rewards) {
    var expanded by remember { mutableStateOf(true) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label("运行日志（${rewards.logs.size}/80）", 15, bold = true,
            modifier = Modifier.weight(1f).clickable { expanded = !expanded }.padding(vertical = 10.dp))
        if (rewards.logs.isNotEmpty()) TextButton(onClick = rewards::clearLogs) { Text("清空") }
    }
    if (!expanded) return
    if (rewards.logs.isEmpty()) Label("暂无记录", 13, muted)
    else SelectionContainer {
        Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).background(tile, RoundedCornerShape(12.dp))
            .verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rewards.logs.forEach {
                Label(it, 12, if ("[错误]" in it) MaterialTheme.colorScheme.error else ink, lines = Int.MAX_VALUE)
            }
        }
    }
}
