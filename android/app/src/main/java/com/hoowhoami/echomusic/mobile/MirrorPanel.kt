package com.hoowhoami.echomusic.mobile

import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

internal val defaultMirrors = listOf("ghfast.top", "gh-proxy.com", "ghproxy.net", "gh.llkk.cc")
    .map { Mirror("https://" + it, "公共镜像") }

class MirrorSettings(private val prefs: SharedPreferences) {
    var auto by mutableStateOf(prefs.getBoolean("auto", false))
        private set
    var configured by mutableStateOf(prefs.getBoolean("configured", false))
        private set
    fun automatic(enabled: Boolean) {
        auto = enabled
        prefs.edit().putBoolean("auto", enabled).apply()
    }
    val stale get() = System.currentTimeMillis() - measuredAt > 1800000L

    suspend fun measure(probe: suspend (Mirror) -> Long = MirrorNetwork::measure) {
        if (choices.isEmpty()) load(defaultMirrors)
        val results = latency
        results.clear()
        val slots = Semaphore(4)
        coroutineScope {
            choices.forEach { candidate ->
                launch {
                    slots.withPermit {
                        val ms = try { probe(candidate) }
                        catch (e: Exception) { ensureActive(); -1L }
                        ensureActive()
                        results[candidate.base] = ms
                    }
                }
            }
        }
        measuredAt = System.currentTimeMillis()
        if (auto) choose(choices.filter { (results[it.base] ?: 0L) > 0 }.minByOrNull { results.getValue(it.base) })
    }

    var open by mutableStateOf(false)
    var current by mutableStateOf(
        prefs.getString("githubSelected", null)?.let { base ->
            mirrorList(org.json.JSONArray().put(obj("base" to base))).firstOrNull()
        }
    )
        private set
    var choices by mutableStateOf(emptyList<Mirror>())
        private set
    val latency = mutableStateMapOf<String,Long>()
    var measuredAt = 0L
    val syncDue get() = System.currentTimeMillis() - prefs.getLong("githubSynced", 0) > 86400000L

    fun show(bundled: List<Mirror>) {
        load(bundled)
        open = true
    }

    private fun load(bundled: List<Mirror>) {
        val stored = runCatching {
            mirrorList(JSONObject(prefs.getString("githubList", "{}")!!).optJSONArray("mirrors"))
        }.getOrDefault(emptyList())
        choices = (stored + bundled).distinctBy { it.base }.take(52)
        if (System.currentTimeMillis() - measuredAt > 1800000L) latency.clear()
    }

    suspend fun sync() {
        val raw = MirrorNetwork.refresh()
        val latest = mirrorList(JSONObject(raw).optJSONArray("mirrors"))
        require(latest.isNotEmpty())
        choices = (latest + defaultMirrors).distinctBy { it.base }
        prefs.edit().putString("githubList", raw).putLong("githubSynced", System.currentTimeMillis()).apply()
        if (current != null && choices.none { it.base == current?.base }) choose(null)
        latency.keys.retainAll(choices.map { it.base }.toSet())
    }

    fun choose(value: Mirror?) {
        require(value == null || value in choices)
        configured = true
        prefs.edit().putBoolean("configured", true).apply()
        current = value
        prefs.edit().putString("githubSelected", value?.base).apply()
    }

    fun reset() {
        open = false
        automatic(false)
        choose(null)
        choices = emptyList()
        latency.clear()
        prefs.edit().remove("githubList").remove("githubSynced").apply()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MirrorPanel(settings: MirrorSettings) {
    var syncing by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf<Job?>(null) }
    var note by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val results = settings.latency
    val sorted = settings.choices.sortedBy { results[it.base]?.takeIf { n -> n > 0 } ?: Long.MAX_VALUE }
    val fastest = sorted.firstOrNull { (results[it.base] ?: 0) > 0 }
    val testing = checking != null
    val current = settings.current
    fun sync() {
        if (syncing || checking != null) return
        syncing = true
        scope.launch {
            try {
                settings.sync()
                note = "已同步 ${settings.choices.size} 个镜像"
            } catch (e: Exception) {
                ensureActive()
                note = "同步失败，继续使用已有列表"
            } finally { syncing = false }
        }
    }
    fun apply(mirror: Mirror?) {
        settings.automatic(false)
        settings.choose(mirror)
        note = if (mirror == null) "已恢复直连" else "已应用，下次请求生效"
    }
    fun test() {
        if (checking != null || syncing) return
        results.clear()
        note = ""
        checking = scope.launch(start = CoroutineStart.LAZY) {
            try {
                settings.measure()
                val ok = results.values.count { it > 0 }
                note = if (ok == 0) "没有可用镜像，建议使用直连" else "$ok 个可用，按响应时间排序"
            } finally { checking = null }
        }
        checking?.start()
    }
    LaunchedEffect(Unit) { if (settings.syncDue) sync() }
    LaunchedEffect(syncing, settings.auto) {
        if (!syncing && settings.auto && settings.stale) test()
    }
    ModalBottomSheet(
        onDismissRequest = { settings.open = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Refreshable(syncing, ::sync, enabled = !testing, modifier = Modifier.fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 640.dp).padding(horizontal = 20.dp),
                contentPadding = PaddingValues(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Heading("GitHub 加速源", if (syncing) "同步中…" else "同步列表") { sync() }
                    Label("当前 · " + (current?.base?.removePrefix("https://") ?: "GitHub 直连"), 15, tint, true)
                    Label("测速会通过各镜像读取公开插件目录。镜像可看到下载链接并影响内容，请只应用可信线路。", 13, muted,
                        modifier = Modifier.padding(vertical = 8.dp), lines = 4)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("自动选择最快线路", Modifier.weight(1f))
                        Switch(settings.auto, { enabled ->
                            settings.automatic(enabled)
                            if (enabled) test()
                        }, enabled = !testing && !syncing)
                    }
                    Horizontal {
                        Pill(if (testing) "停止测速" else "一键测速", "wave-sine", !testing && !syncing) {
                            if (testing) checking?.cancel()
                            else if (!syncing) {
                                test()
                            }
                        }
                        Pill("应用最快", active = fastest != null && !testing) {
                            if (fastest != null && !testing && !syncing) apply(fastest)
                            else note = "请先完成测速"
                        }
                        Pill("恢复直连") { apply(null) }
                    }
                    if (testing) {
                        LinearProgressIndicator(progress = { results.size.toFloat() / settings.choices.size.coerceAtLeast(1) },
                            modifier = Modifier.fillMaxWidth())
                        Label("已测 ${results.size} / ${settings.choices.size}", 13, muted)
                    }
                    if (note.isNotEmpty()) Label(note, 13, muted, lines = 2)
                }
                items(if (testing) settings.choices else sorted, key = { it.base }) { candidate ->
                    val selected = candidate.base == current?.base
                    val ms = results[candidate.base]
                    Row(Modifier.fillMaxWidth()
                        .background(if (selected) tint.copy(.12f) else tile, RoundedCornerShape(12.dp))
                        .clickable(enabled = !testing && !syncing && ms != -1L) { apply(candidate) }
                        .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Label(candidate.base.removePrefix("https://"), 14, bold = true)
                            Label(candidate.region.ifBlank { "公益镜像" } + if (selected) " · 使用中" else "", 12, if (selected) tint else muted)
                        }
                        Label(when (ms) { null -> "未测速"; -1L -> "不可用"; else -> "$ms ms" }, 13, if (selected) tint else muted)
                        if (selected) Glyph("check", 16, tint)
                    }
                }
            }
        }
    }
}
