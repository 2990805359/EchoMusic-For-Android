package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
fun PluginDetail(host: ExtensionHost, source: String, item: JSONObject,
                 manage: () -> Unit) {
    val id = item.text("id")
    val accelerator = id == ACCELERATOR && source == OFFICIAL_INDEX
    val builtin = if (accelerator) host.acceleratorPackage.let { it.name to it.description }
        else if (source == OFFICIAL_INDEX) builtins[id] else null
    val scope = rememberCoroutineScope()
    val installed = id in host.installed
    var manifest by remember { mutableStateOf<JSONObject?>(null) }
    var fetching by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var received by remember { mutableIntStateOf(0) }
    var total by remember { mutableLongStateOf(-1L) }
    val direct = item.text("downloadUrl").isNotBlank()
    LaunchedEffect(attempt) {
        if (builtin == null && !direct && !installed) {
            fetching = true
            problem = ""
            try {
                manifest = Marketplace.metadata(source, item, host.mirror)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                problem = "未能读取插件清单，请检查网络和仓库配置"
            } finally { fetching = false }
        }
    }
    fun field(key: String) = manifest?.text(key).orEmpty().ifBlank { item.text(key) }
    val title = field("name").ifBlank { builtin?.first ?: id }
    val version = field("version").ifBlank { if (builtin != null) "内置版" else "未提供" }
    val author = field("author").ifBlank { manifest?.child("author")?.text("name").orEmpty().ifBlank { "未提供" } }
    val reserved = builtin == null && (id in adapters || id == TOOLKIT || id == ACCELERATOR)
    Refreshable(fetching && attempt > 0, { attempt++ },
        enabled = builtin == null && !direct && !installed && !fetching && job == null) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth().background(tile, RoundedCornerShape(18.dp)).padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Glyph("puzzle", 36, tint)
                    Column(Modifier.padding(start = 14.dp)) {
                        Label(title, 19, bold = true, lines = 3)
                        Label("$author · $version", 13, muted, lines = 3)
                    }
                }
                Label("插件介绍", 16, bold = true)
                Label(field("description").ifBlank { builtin?.second ?: "作者暂未提供说明" }, 15, lines = 20)
                val tags = item.optJSONArray("tags")
                if (tags != null && tags.length() > 0)
                    Label((0 until minOf(tags.length(), 10)).joinToString("  ·  ") { tags.optString(it) }, 13, tint, lines = 3)
                HorizontalDivider()
                Label("插件 ID　$id", 13, muted, lines = 3)
                Label("来源　" + item.text("repo").ifBlank { source }.substringBefore('?'), 13, muted, lines = 4)
                Label(if (builtin != null) "安卓适配版随应用提供，可离线安装。\n" + builtin.second
                    else "仅支持独立 JS 插件。安装后默认停用，启用后可读取曲目信息和播放状态、注册菜单、控制播放。桌面窗口及部分接口暂不支持。请仅安装可信来源。",
                    14, muted, lines = 8)
                if (reserved) Label("该 ID 已被内置插件保留，请从可用插件安装。", 14, muted, lines = 3)
                if (installed) Label(if (host.active(id)) "已安装 · 已启用" else "已安装 · 未启用", 15, tint)
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (problem.isNotEmpty()) Label(problem, 14, MaterialTheme.colorScheme.error, lines = 4)
                if (job != null) {
                    if (total > 0) LinearProgressIndicator(progress = { (received.toFloat()/total).coerceIn(0f,1f) }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    Label("已下载 ${received / 1024} KB" + if (total > 0) " · ${received * 100L / total}%" else "", 13, muted)
                }
                Button(modifier = Modifier.fillMaxWidth().height(50.dp),
                    enabled = !fetching && (installed || !reserved),
                    onClick = {
                        when {
                            installed -> manage()
                            job != null -> job?.cancel()
                            host.installed.size >= 20 -> problem = "最多安装 20 个插件，请先卸载部分插件"
                            accelerator -> host.install(id, host.acceleratorPackage)
                            builtin != null -> host.install(id)
                            manifest == null && !direct -> attempt++
                            else -> {
                                received = 0
                                total = -1
                                problem = ""
                                job = scope.launch(start = CoroutineStart.LAZY) {
                                    try {
                                        val pkg = Marketplace.download(source, item, manifest, mirror = host.mirror) { n, size ->
                                            received = n
                                            total = size
                                        }
                                        ensureActive()
                                        host.install(id, pkg)
                                    } catch (e: Exception) {
                                        ensureActive()
                                        problem = (e as? MusicError)?.message ?: "下载或安装失败，请检查网络、安装包格式及安卓兼容性"
                                    } finally { job = null }
                                }
                                job?.start()
                            }
                        }
                    }) {
                    Text(when {
                        installed -> "管理已安装插件"
                        reserved -> "无法安装"
                        fetching -> "读取插件信息…"
                        job != null -> "取消下载"
                        builtin != null -> "安装安卓适配版"
                        manifest == null && !direct -> "重新读取插件信息"
                        else -> "下载并安装"
                    })
                }
            }
        }
    }
}
