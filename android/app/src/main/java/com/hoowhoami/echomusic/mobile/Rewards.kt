package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.*
import androidx.core.widget.doAfterTextChanged
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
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
    var autoClaim by mutableStateOf(prefs.getBoolean(prefix + "claimOnEntry", true))
        private set
    var autoListen by mutableStateOf(prefs.getBoolean(prefix + "autoListen", false))
        private set
    var claimed by mutableStateOf(done("verified"))
        private set
    var reported by mutableStateOf(done("listenAccepted"))
        private set
    var finished by mutableStateOf<Song?>(null)
        private set
    var manualId by mutableStateOf(prefs.getString(prefix + "mix", "").orEmpty())
        private set
    var timeout by mutableIntStateOf(prefs.getInt(prefix + "timeout", 20))
        private set
    // Old builds saved HTTP acceptance as "claim", even without an entitlement.
    var pending by mutableStateOf(!claimed && (done("submitted") || done("claim")))
        private set
    var dailyClosed by mutableStateOf(done("dailyClosed"))
        private set
    var upgradeRequested by mutableStateOf(done("upgradeRequested"))
        private set
    var upgradeStatus by mutableStateOf("")
        private set
    private var musicBaseline = if (done("submitted")) prefs.getLong(prefix + "musicBaseline", -1) else -1L
    var musicExtended by mutableStateOf(done("musicExtended"))
        private set
    var listenClosed by mutableStateOf(done("listenClosed"))
        private set
    private var baseline = if (done("submitted")) prefs.getLong(prefix + "baseline", -1) else -1L
    private var checkedLater: Job? = null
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
        prefs.edit().putBoolean(prefix + "claimOnEntry", claim).putBoolean(prefix + "autoListen", listen).apply()
    }

    fun advanced(id: String, limit: Int) {
        manualId = id
        timeout = limit.coerceIn(5, 60)
        prefs.edit().putString(prefix + "mix", manualId).putInt(prefix + "timeout", timeout).apply()
        log("高级设置已保存 · 超时 $timeout 秒")
    }

    var notice by mutableStateOf("")
    fun enter() {
        if (!valid() || !autoClaim || claimed || done("entered")) return
        prefs.edit().putString(prefix + "entered", day.toString()).apply()
        scope.launch {
            running.values.toList().joinAll()
            if (!valid() || !autoClaim || claimed) return@launch
            if (pending || dailyClosed) checkPending() else submit(false)
            running["claim"]?.join()
            checkedLater?.join()
            running["upgrade"]?.join()
            if (!valid()) return@launch
            val until = conceptEnd()
            notice = if (claimed && until > 0) {
                "今日领取概念VIP成功，概念VIP有效期至" + vipDate(until.toString())
            } else "今日领取概念VIP失败，" + claimError.ifBlank {
                upgradeStatus.ifBlank { "未确认概念VIP有效期延长，请在奖励助手中核对" }
            }
        }
    }

    fun start() {
        if (!valid() || claimed || running.isNotEmpty()) return
        if (pending || dailyClosed) {
            scope.launch { checkPending() }
        } else if (autoClaim) {
            log("进入 EchoMusic · 申请今日会员奖励")
            submit(false)
        }
    }

    fun completed(song: Song) {
        if (!valid() || song.cloud || song.local.isNotBlank() || (song.mix.toLongOrNull() ?: 0) <= 0) return
        finished = song
        log("自然播放结束 · ${song.title} · ${song.mix}")
        if (autoListen && !reported && !listenClosed) scope.launch {
            // A daily claim can still be checking the account when the track ends.
            while (running.isNotEmpty()) running.values.toList().joinAll()
            if (autoListen && valid() && !reported) submit(true, song)
        }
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

    private fun conceptEnd() = account.terms.filter { it.type == Membership.CONCEPT && it.active(System.currentTimeMillis()) }
        .mapNotNull { it.expires }.maxOrNull() ?: 0L

    private fun musicEnd() = account.terms.filter { it.type == Membership.MUSIC && it.active(System.currentTimeMillis()) }
        .mapNotNull { it.expires }.maxOrNull() ?: 0L

    val canUpgrade get() = valid() && pending && done("submitted") && !claimed && !upgradeRequested &&
        !account.vipFailed && musicEnd() > 0 && account.terms.none { it.type == Membership.CONCEPT && it.active(account.now) }

    private suspend fun checkPending() {
        while (account.vipLoading) delay(100)
        if (!valid() || claimed || running.isNotEmpty()) return
        refresh()
        if (autoClaim && canUpgrade) upgrade()
    }

    fun upgrade() {
        if (!canUpgrade || running.isNotEmpty() || account.vipLoading) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                refresh()
                ensureActive()
                if (!canUpgrade || account.vipLoading) return@launch
                // A previous day's concept term may have expired since the initial claim.
                baseline = 0L
                upgradeRequested = true
                prefs.edit().putString(prefix + "upgradeRequested", day.toString()).putLong(prefix + "baseline", baseline).apply()
                val code = try {
                    val response = lib.api.call("youth_day_vip_upgrade", obj("rewardTimeout" to timeout))
                    val error = response.optInt("error_code", response.optInt("errcode", 0))
                    if (error != 0) error else if (response.optInt("status") in listOf(1, 200)) 0 else -1
                } catch (e: MusicError) {
                    if (e.code == 0) throw e
                    e.code
                }
                ensureActive()
                if (!valid()) return@launch
                upgradeStatus = if (code == 0) "升级请求已受理，正在核对" else "升级返回 $code，正在核对"
                log(upgradeStatus)
                for (wait in listOf(0L, 2500L, 6000L)) {
                    delay(wait)
                    if (!valid()) return@launch
                    while (account.vipLoading) delay(100)
                    refresh()
                    if (!valid()) return@launch
                    verifyExtension(0L)
                    if (claimed) break
                }
                upgradeStatus = if (claimed) "升级后已确认概念 VIP 生效"
                    else "升级后未确认概念 VIP 生效" + if (code == 0) "" else "（$code）"
                log(upgradeStatus, if (claimed) "成功" else "提示")
            } catch (e: Exception) {
                ensureActive()
                if (valid()) {
                    upgradeStatus = "升级响应未确认，请刷新会员状态"
                    log(upgradeStatus, "提示")
                }
            } finally {
                running.remove("upgrade")
            }
        }
        running["upgrade"] = job
        job.start()
    }

    fun stop() {
        checkedLater?.cancel()
        running.values.toList().forEach { it.cancel() }
    }

    private fun verifyExtension(before: Long) {
        if (!valid() || claimed || account.vipFailed || before < 0 || conceptEnd() <= before) return
        prefs.edit().putString(prefix + "verified", day.toString()).apply()
        claimed = true
        pending = false
        claimError = ""
        log("已确认概念 VIP 有效期延长", "成功")
    }

    suspend fun refresh() {
        if (!valid() || account.vipLoading) return
        account.refreshVip(lib.api, concept = true)
        if (!valid()) return
        if (!account.vipFailed && conceptEnd() == 0L) {
            // The unfiltered account view can include products missing from the reward view.
            account.refreshVip(lib.api, concept = false)
            if (!valid()) return
            log(when {
                account.vipFailed -> "账户会员复核失败"
                conceptEnd() > 0L -> "账户会员复核 · 概念 VIP 有效"
                account.terms.any { it.type == Membership.MUSIC && it.active(account.now) } ->
                    "账户会员复核 · 畅听 VIP 有效，未发现有效概念 VIP"
                else -> "账户会员复核 · 未发现有效概念 VIP"
            })
        }
        if (pending) verifyExtension(baseline)
        if (!account.vipFailed && pending && !musicExtended && musicBaseline >= 0 && musicEnd() > musicBaseline) {
            musicExtended = true
            prefs.edit().putString(prefix + "musicExtended", day.toString()).apply()
            log("已确认畅听 VIP 延长，概念 VIP 未延长", "提示")
        }
        val vip = account.terms.filter { it.type == Membership.CONCEPT }.maxByOrNull { it.expires ?: 0 }
        when {
            account.vipFailed -> log("会员状态查询失败", "错误")
            vip == null -> log("暂无概念 VIP")
            else -> log("概念 VIP 到期时间 · ${vip.until}")
        }
    }

    fun mix(song: Song?): Long? = song?.takeIf { it.local.isBlank() && !it.cloud }?.mix?.toLongOrNull()
        ?.takeIf { it > 0 } ?: manualId.toLongOrNull()?.takeIf { it > 0 } ?: finished?.mix?.toLongOrNull()

    fun runPending() {
        if (running.isNotEmpty()) {
            running.values.toList().forEach { it.cancel() }
        } else if (!reported && !listenClosed && finished != null) {
            submit(true, finished, thenClaim = !claimed)
        } else if (dailyClosed && !claimed) scope.launch { refresh() }
        else if (!claimed) submit(false)
    }

    fun submit(listen: Boolean, song: Song? = null, thenClaim: Boolean = false) {
        val key = if (listen) "listen" else "claim"
        val title = if (listen) "听歌上报" else "每日会员奖励"
        val mix = mix(song)
        if (!valid() || running.isNotEmpty() || (if (listen) reported || listenClosed || mix == null else claimed || dailyClosed)) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (!listen) claimError = ""
            log(if (listen) "$title · MixSongID $mix" else "$title · $day")
            try {
                while (account.vipLoading) delay(100)
                refresh()
                ensureActive()
                if (!valid() || (!listen && claimed)) return@launch
                val before = if (account.vipFailed) -1L else conceptEnd()
                val beforeMusic = if (account.vipFailed) -1L else musicEnd()
                val args = obj("rewardTimeout" to timeout)
                val result = try {
                    val response = if (listen) lib.api.call("youth_listen_song", args.put("mixsongid", mix))
                        else lib.api.call("youth_day_vip", args.put("receive_day", day.toString()))
                    val code = response.optInt("error_code", response.optInt("errcode", 0))
                    val status = response.optInt("status", -1)
                    if (code != 0 || status !in listOf(1, 200)) throw MusicError("接口状态 $status", code)
                    "请求已受理（状态 $status）"
                } catch (e: MusicError) {
                    ensureActive()
                    if (!valid()) return@launch
                    if (!listen && e.code == 131001) {
                        dailyClosed = true
                        prefs.edit().putString(prefix + "dailyClosed", day.toString()).apply()
                        "酷狗返回今日已领取（131001）"
                    } else if (listen && e.code in listOf(130012, 130022)) {
                        listenClosed = true
                        prefs.edit().putString(prefix + "listenClosed", day.toString()).apply()
                        "返回 ${e.code}，停止今日重复上报"
                    } else throw e
                }
                ensureActive()
                if (!valid()) return@launch
                if (listen) {
                    if (!listenClosed) {
                        prefs.edit().putString(prefix + "listenAccepted", day.toString()).apply()
                        reported = true
                    }
                } else {
                    if (!pending || baseline < 0) baseline = before
                    if (!pending || musicBaseline < 0) musicBaseline = beforeMusic
                    prefs.edit().putString(prefix + "submitted", day.toString())
                        .putLong(prefix + "baseline", baseline).putLong(prefix + "musicBaseline", musicBaseline).apply()
                    pending = true
                }
                log("$title · $result")
                while (account.vipLoading) delay(100)
                if (!valid()) return@launch
                refresh()
                ensureActive()
                if (!valid()) return@launch
                if (listen) verifyExtension(before)
                if (!listen && !claimed && !(autoClaim && canUpgrade)) {
                    log("未检测到概念 VIP 延长，稍后自动核对", "提示")
                    checkedLater?.cancel()
                    checkedLater = scope.launch {
                        delay(8000)
                        if (valid() && pending && running.isEmpty()) checkPending()
                    }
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
                    else -> "酷狗未确认请求，请检查网络和活动资格"
                } + if (code != 0) " · 错误码 $code" else ""
                if (!listen) claimError = message
                log("$title · $message", "错误")
            } finally {
                running.remove(key)
            }
            if (!listen && autoClaim && isActive && canUpgrade) upgrade()
            if (listen && thenClaim && (reported || listenClosed) && !done("submitted") && !dailyClosed && !claimed && isActive && valid()) submit(false)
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
    LaunchedEffect(rewards) {
        if (account.owner.isNotBlank()) {
            if (rewards.running.isEmpty()) rewards.refresh()
        }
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
    val music = account.terms.filter { it.type == Membership.MUSIC && it.active(account.now) }.maxByOrNull { it.expires ?: 0 }
    val pendingVip = rewards.pending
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
                            if (!account.vipFailed && music != null)
                                Label("畅听 VIP · ${music.until.ifBlank { "有效" }}", 12, muted, lines = 2)
                        }
                        Action("refresh", "查询会员状态") { scope.launch {
                            rewards.refresh()
                        } }
                    }
                    if (rewards.canUpgrade || "upgrade" in rewards.running) {
                        Label("当前只有畅听 VIP。升级可能改变现有权益，结果以酷狗实际发放为准。", 12, muted, lines = 4)
                        OutlinedButton(onClick = rewards::upgrade, enabled = !active && !account.vipLoading,
                            modifier = Modifier.fillMaxWidth()) {
                            Text(if ("upgrade" in rewards.running) "正在核对升级结果…" else "尝试升级今日奖励")
                        }
                    }
                    if (rewards.upgradeStatus.isNotBlank() && !rewards.claimed)
                        Label(rewards.upgradeStatus, 13, muted, lines = 3)
                    Label(rewards.day.toString(), 12, muted, modifier = Modifier.align(Alignment.End))
                    for (listen in listOf(false, true)) {
                        val key = if (listen) "listen" else "claim"
                        val done = if (listen) rewards.reported else rewards.claimed
                        val job = rewards.running[key].takeUnless { done }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Label(if (listen) "听歌上报" else "每日奖励领取", 15)
                                Label(when {
                                    job != null -> "处理中…"
                                    done -> "今日已完成"
                                    listen && rewards.listenClosed -> "酷狗已停止今日上报，未确认奖励"
                                    !listen && rewards.musicExtended -> "已获畅听 VIP，概念 VIP 未延长"
                                    !listen && pendingVip && music != null && vip?.active(account.now) != true ->
                                        "仅检测到畅听 VIP，概念 VIP 未生效"
                                    !listen && rewards.dailyClosed -> "酷狗显示今日已领，未确认到账"
                                    listen -> rewards.mix(song)?.let { "MixSongID $it" } ?: "请播放在线歌曲或填写 MixSongID"
                                    rewards.claimError.isNotEmpty() -> rewards.claimError
                                    pendingVip -> "已提交，未确认有效期延长"
                                    else -> "以酷狗返回结果为准"
                                }, 12, if (done) tint else muted, lines = 2)
                            }
                            TextButton(enabled = job != null || !active && (!done && (!listen || !rewards.listenClosed && rewards.mix(song) != null)), onClick = {
                                if (job != null) job.cancel()
                                else if (!listen && rewards.dailyClosed) scope.launch { rewards.refresh() }
                                else rewards.submit(listen, song)
                            }) { Text(if (job != null) "停止" else if (done) "完成" else if (!listen && rewards.dailyClosed) "核对" else if (listen && rewards.listenClosed) "已停止" else if (!listen && pendingVip) "重试" else if (listen) "上报" else "领取") }
                        }
                    }
                    Button(onClick = { rewards.runPending() }, modifier = Modifier.fillMaxWidth(),
                        enabled = active || !rewards.claimed || !rewards.reported && !rewards.listenClosed && rewards.finished != null) {
                        Text(if (active) "停止全部任务" else if (rewards.dailyClosed && !rewards.claimed && (rewards.finished == null || rewards.reported || rewards.listenClosed)) "核对到账" else "领取每日奖励")
                    }
                    nav.p.current?.let { Label("当前歌曲 · ${it.title} · ${it.artist}", 13, muted, lines = 2) }
                    HorizontalDivider()
                    Label("自动化设置", 16, bold = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("进入应用自动领取概念 VIP", 14, modifier = Modifier.weight(1f))
                        Switch(rewards.autoClaim, { enabled ->
                            rewards.configure(claim = enabled)
                            if (enabled) rewards.start()
                        })
                    }
                    Label("每天先申请会员奖励。若只有畅听 VIP，会再尝试一次升级并核对概念 VIP 有效期。", 12, muted, lines = 4)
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
private fun RewardSettings(rewards: Rewards, song: Song?, close: () -> Unit) {
    var id by remember { mutableStateOf(rewards.manualId) }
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
                    RewardNumber("请求超时（秒）", timeout, 5..60) { timeout = it }
                    Label("登录状态 · 已登录酷狗\n当前 MixSongID · ${song?.mix?.ifBlank { null } ?: "未识别"}\n" +
                        "最近自然播完 · ${rewards.finished?.title ?: "暂无"}\n领取日期 · ${rewards.day}（北京时间）",
                        13, muted, lines = Int.MAX_VALUE)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = close) { Text("取消") }
                    Button(enabled = valid, onClick = {
                        rewards.advanced(id, timeout)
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
