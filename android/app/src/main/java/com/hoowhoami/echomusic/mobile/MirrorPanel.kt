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

class MirrorSettings(private val prefs: SharedPreferences) {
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
        val stored = runCatching {
            mirrorList(JSONObject(prefs.getString("githubList", "{}")!!).optJSONArray("mirrors"))
        }.getOrDefault(emptyList())
        choices = stored.ifEmpty { bundled }
        if (System.currentTimeMillis() - measuredAt > 1800000L) latency.clear()
        open = true
    }

    suspend fun sync() {
        val raw = MirrorNetwork.refresh()
        val latest = mirrorList(JSONObject(raw).optJSONArray("mirrors"))
        require(latest.isNotEmpty())
        choices = latest
        prefs.edit().putString("githubList", raw).putLong("githubSynced", System.currentTimeMillis()).apply()
        if (current != null && latest.none { it.base == current?.base }) choose(null)
        latency.keys.retainAll(latest.map { it.base }.toSet())
    }

    fun choose(value: Mirror?) {
        require(value == null || value in choices)
        current = value
        prefs.edit().putString("githubSelected", value?.base).apply()
    }

    fun reset() {
        open = false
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
        settings.choose(mirror)
        note = if (mirror == null) "已恢复直连" else "已应用，下次请求生效"
    }
    LaunchedEffect(Unit) { if (settings.syncDue) sync() }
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
                    Horizontal {
                        Pill(if (testing) "停止测速" else "一键测速", "wave-sine", !testing && !syncing) {
                            if (testing) checking?.cancel()
                            else if (!syncing) {
                                results.clear()
                                note = ""
                                checking = scope.launch(start = CoroutineStart.LAZY) {
                                    try {
                                        val slots = Semaphore(4)
                                        coroutineScope {
                                            settings.choices.forEach { candidate ->
                                                launch {
                                                    slots.withPermit {
                                                        val ms = try { MirrorNetwork.measure(candidate) }
                                                        catch (e: Exception) { ensureActive(); -1L }
                                                        ensureActive()
                                                        results[candidate.base] = ms
                                                    }
                                                }
                                            }
                                        }
                                        val ok = results.values.count { it > 0 }
                                        settings.measuredAt = System.currentTimeMillis()
                                        note = if (ok == 0) "没有可用镜像，建议使用直连" else "$ok 个可用，按响应时间排序"
                                    } finally { checking = null }
                                }
                                checking?.start()
                            }
                        }
                        Pill("应用最快", active = fastest != null && !testing) {
                            if (fastest != null && !testing) apply(fastest)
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
