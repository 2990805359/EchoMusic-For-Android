package com.hoowhoami.echomusic.mobile

import androidx.compose.runtime.saveable.rememberSaveable
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

internal val builtins =
    linkedMapOf(
        VINYL to ("黑胶唱片" to "封面变成随音乐旋转的黑胶唱片，可调整转速。"),
        STATIC to ("静态主题" to "使用「恋空」或「哈尼粉」的主题色和渐变背景。"),
        COVER_COLOR to ("取色歌词" to "从封面提取色调，生成播放页和歌词页的渐变背景。"),
        SPECTRUM to ("频谱可视化" to "显示当前播放会话的实时频谱。需在播放页授权录音权限。"),
        ORDER to ("界面与播放控件" to "互换播放页两侧的播放模式和队列按钮。"),
    )
internal const val TOOLKIT = "listening-tools"
@Composable
fun Plugins(nav: Navigation) {
    val host = nav.p.plugins
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Extension?>(null) }
    var removing by remember { mutableStateOf("") }
    val prefs = nav.library.prefs
    var repositories by remember { mutableStateOf(
        listOf(OFFICIAL_INDEX) + prefs.getStringSet("pluginSources", emptySet()).orEmpty().sorted()
    ) }
    var source by rememberSaveable { mutableStateOf(prefs.getString("selectedSource", OFFICIAL_INDEX) ?: OFFICIAL_INDEX) }
    var adding by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf("") }
    var detail by nav::pluginDetail
    val snapshot = remember { parseIndex(ctx.assets.open("echo-plugins.json").bufferedReader().use { it.readText() }) }
    fun cached(url: String) = java.io.File(ctx.cacheDir, "plugin-index-" + java.util.UUID.nameUUIDFromBytes(url.toByteArray()))
    var index by remember(source) { mutableStateOf(
        runCatching { parseIndex(cached(source).readText()) }.getOrNull()
            ?: if (source == OFFICIAL_INDEX) snapshot else emptyList()
    ) }
    fun select(url: String) {
        source = url
        status = ""
        prefs.edit().putString("selectedSource", url)
            .putStringSet("pluginSources", repositories.drop(1).toSet()).apply()
    }
    fun refresh(url: String, add: Boolean = false) {
        if (refreshing) return
        refreshing = true
        issue = ""
        scope.launch {
            try {
                val raw = Marketplace.index(url, host.mirror)
                val items = withContext(Dispatchers.IO) {
                    val parsed = parseIndex(raw)
                    cached(url).writeText(raw)
                    parsed
                }
                if (add) {
                    repositories = repositories + url
                    select(url)
                    adding = false
                    input = ""
                } else index = items
                status = "已更新 · ${items.size} 个项目"
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val text = (e as? MusicError)?.message ?: "读取失败，请检查网络及 echo-plugins.json 格式"
                if (add) issue = text else status = "$text，已保留原目录"
            } finally { refreshing = false }
        }
    }
    detail?.let { record ->
        PluginDetail(host, source, record) { tab = 1; detail = null; status = "" }
        return
    }
    fun importPackage(uri: Uri?) {
        scope.launch {
            status = "正在读取插件…"
            try {
                val pkg =
                    withContext(Dispatchers.IO) {
                        val stream =
                            if (uri == null) ctx.assets.open("listening-tools.zip")
                            else ctx.contentResolver.openInputStream(uri)!!
                        stream.use { Extension.readZip(it) }
                    }
                if (
                    pkg.id == ACCELERATOR && pkg.code != host.acceleratorPackage.code
                ) status = "请选择与此应用配套的 GitHub 加速源安卓 ZIP"
                else if (
                    pkg.id in adapters ||
                        pkg.id in host.installed ||
                        pkg.id == TOOLKIT && uri != null
                )
                    status = "该插件已安装或有内置版本，请在可用插件中查看。"
                else {
                    pending = pkg
                    status = ""
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                status = "无法导入。请检查 ZIP 内的 manifest.json 和单文件 JS 入口。"
            }
        }
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importPackage(uri)
        }
    val sorted = remember(index, source) {
        index.sortedByDescending { source == OFFICIAL_INDEX && it.text("id") in adapters }
    }
    key(tab, source) {
        Refreshable(refreshing && !adding, { refresh(source) }, enabled = tab == 2 && !adding) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Horizontal {
                        listOf("可用插件", "已安装", "官方插件源").forEachIndexed { i, name ->
                            Pill(name, active = i == tab) {
                                tab = i
                                status = ""
                                removing = ""
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("安全模式", 15, bold = true, modifier = Modifier.weight(1f))
                        Switch(host.safe, { host.safety(it) })
                    }
                    if (host.safe) Label("已暂停全部插件，关闭后恢复之前启用的插件。", 13, muted, lines = 2)
                    if (tab != 2)
                        Option("folder-plus", "导入本地插件", "ZIP") {
                            picker.launch(
                                arrayOf(
                                    "application/zip",
                                    "application/x-zip-compressed",
                                    "application/octet-stream",
                                )
                            )
                        }
                    if (pending != null) {
                        val pkg = pending!!
                        Heading("安装 ${pkg.name}？")
                        Label("版本 ${pkg.version} · ${pkg.id}", 13, muted, lines = 2)
                        Label("启用后可读取曲名、歌手、专辑与播放状态，注册菜单、控制播放并保存插件数据。仅安装信任的插件。", 14, lines = 5)
                        Horizontal {
                            Pill("取消") { pending = null }
                            Pill("安装但暂不启用", active = true) {
                                if (host.installed.size >= 20) status = "最多可安装 20 个插件"
                                else {
                                    host.install(pkg.id, pkg)
                                    tab = 1
                                    status = "已安装，请手动启用"
                                }
                                pending = null
                            }
                        }
                    }
                    if (status.isNotEmpty()) Label(status, 14, tint, lines = 4)
                }
                if (tab == 2) {
                    item {
                        Heading(if (source == OFFICIAL_INDEX) "EchoMusic 官方插件源" else "自定义插件源",
                            if (refreshing) "刷新中" else "在线刷新") { refresh(source) }
                        Horizontal {
                            Pill("添加自定义仓库源", "plus") { if (!refreshing) { issue = ""; adding = true } }
                            if (source != OFFICIAL_INDEX) Pill("移除此源", "trash") {
                                if (!refreshing) {
                                    repositories = repositories - source
                                    cached(source).delete()
                                    select(OFFICIAL_INDEX)
                                }
                            }
                        }
                        if (host.active(ACCELERATOR)) {
                            val selected = host.mirror?.base?.removePrefix("https://") ?: "直连"
                            Label("GitHub · $selected", 13, muted)
                        }
                        if (adding) {
                            Label("输入 GitHub 仓库地址、作者/仓库名，或 HTTPS 格式的 echo-plugins.json 地址。", 14, muted, lines = 5)
                            OutlinedTextField(input, { input = it.take(1024); issue = "" }, enabled = !refreshing,
                                label = { Text("仓库地址") }, maxLines = 4)
                            if (issue.isNotBlank()) Label(issue, 13, MaterialTheme.colorScheme.error, lines = 4)
                            if (refreshing) LinearProgressIndicator()
                            Horizontal {
                                TextButton(enabled = !refreshing, onClick = { adding = false }) { Text("取消") }
                                Button(enabled = input.isNotBlank() && !refreshing, onClick = {
                                    try {
                                        val url = sourceIndex(input)
                                        when {
                                            url in repositories -> issue = "已添加这个源"
                                            repositories.size > 20 -> issue = "最多添加 20 个自定义源"
                                            else -> refresh(url, true)
                                        }
                                    } catch (e: Exception) { issue = (e as? MusicError)?.message ?: "仓库格式错误" }
                                }) { Text(if (refreshing) "验证中…" else "添加") }
                            }
                        }
                        if (repositories.size > 1) Horizontal {
                            repositories.forEach { url ->
                                val label = if (url == OFFICIAL_INDEX) "官方" else if (url.contains("raw.githubusercontent.com/"))
                                    url.substringAfter("raw.githubusercontent.com/").split('/').take(2).joinToString("/")
                                else Uri.parse(url).host.orEmpty()
                                Pill(label, active = url == source) { if (!refreshing) select(url) }
                            }
                        }
                        if (source != OFFICIAL_INDEX) Label(source.substringBefore('?'), 12, muted, lines = 3)
                        Label("共 ${index.size} 个插件 · 点开查看详情和安装方式", 13, muted, lines = 2)
                    }
                    items(sorted, key = { it.text("id") }) { record ->
                        val id = record.text("id")
                        val cached = if (source == OFFICIAL_INDEX) snapshot.find { it.text("id") == id } else null
                        val title = record.text("name").ifBlank { cached?.text("name").orEmpty().ifBlank { id } }
                        val compatible = source == OFFICIAL_INDEX && (id in adapters || id == ACCELERATOR)
                        Option("puzzle", title, when {
                            id in host.installed -> "已安装"
                            compatible -> "安卓适配"
                            else -> record.text("version").ifBlank { "详情" }
                        }) {
                            detail = JSONObject(record.toString()).apply {
                                if (cached != null) for (k in listOf("name","description","author","version"))
                                    if (text(k).isBlank()) put(k, cached.text(k))
                            }
                        }
                    }
                } else {
                    val ids = if (tab == 0) builtins.keys.toList() + TOOLKIT else host.installed.toList()
                    if (ids.isEmpty()) item { Label("尚未安装插件", 15, muted) }
                    items(ids, key = { it }) { id ->
                        val installed = id in host.installed
                        val native = id in adapters
                        val pkg = remember(id, installed) { host.read(id) }
                        val title = builtins[id]?.first ?: pkg?.name ?: "随听工具"
                        val sub = builtins[id]?.second ?: pkg?.description ?: "示例插件 · 快进、后退、曲目信息和切歌次数。"
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(tile)
                                .padding(14.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Glyph(
                                    if (id == VINYL) "disc" else if (id == STATIC) "palette" else "puzzle",
                                    22,
                                    tint,
                                )
                                Label(
                                    title,
                                    16,
                                    bold = true,
                                    modifier = Modifier.weight(1f).padding(horizontal = 9.dp),
                                )
                                if (!installed)
                                    Pill("安装", active = true) {
                                        if (host.installed.size >= 20) status = "最多可安装 20 个插件"
                                        else if (native) host.install(id) else importPackage(null)
                                    }
                                else
                                    Switch(
                                        id in host.enabled,
                                        { host.switch(id, it) },
                                        enabled = !host.safe,
                                    )
                            }
                            Label(sub, 13, muted, lines = 4)
                            if (id in host.problems)
                                Label(
                                    "未能启动，请检查插件是否依赖不支持的桌面功能。",
                                    13,
                                    MaterialTheme.colorScheme.error,
                                    lines = 3,
                                )
                            if (host.active(id)) {
                                when (id) {
                                    STATIC ->
                                        Horizontal {
                                            listOf("恋空", "哈尼粉").forEachIndexed { i, label ->
                                                Pill(label, active = host.theme == i) {
                                                    host.settings(swatch = i)
                                                }
                                            }
                                        }
                                    VINYL ->
                                        Horizontal {
                                            listOf(12, 24, 36).forEach { sec ->
                                                Pill("${sec}秒/圈", active = host.period == sec) {
                                                    host.settings(seconds = sec)
                                                }
                                            }
                                        }
                                    ORDER ->
                                        Horizontal {
                                            Pill("队列在左", active = host.reverse) {
                                                host.settings(swap = true)
                                            }
                                            Pill("模式在左", active = !host.reverse) {
                                                host.settings(swap = false)
                                            }
                                        }
                                    else -> {
                                        if (id in host.running)
                                            Label(
                                                "正在运行 · ${host.actions.count{it.owner==id}} 个操作",
                                                12,
                                                tint,
                                            )
                                        host.actions
                                            .filter {
                                                it.owner == id && it.kind in setOf("command", "title")
                                            }
                                            .forEach { action ->
                                                Option("puzzle", action.label) { host.invoke(action) }
                                            }
                                    }
                                }
                            }
                            if (installed)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Label(
                                        if (native) "安卓适配" else "JS · ${pkg?.version}",
                                        12,
                                        muted,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (removing == id)
                                        TextButton(onClick = { removing = "" }) { Text("取消") }
                                    TextButton(
                                        onClick = {
                                            if (removing == id) {
                                                host.uninstall(id)
                                                removing = ""
                                            } else removing = id
                                        }
                                    ) {
                                        Text(if (removing == id) "确认卸载并清除数据" else "卸载")
                                    }
                                }
                        }
                    }
                    item { Label("支持桌面插件接口的一部分。Vue、Electron 窗口、独立网络及音源扩展暂不支持。", 13, muted, lines = 4) }
                }
            }
        }
    }
}
