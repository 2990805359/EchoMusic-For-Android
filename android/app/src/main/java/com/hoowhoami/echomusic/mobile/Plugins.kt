package com.hoowhoami.echomusic.mobile

import android.content.Intent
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
import okhttp3.*
import org.json.JSONObject

private val builtins =
    linkedMapOf(
        VINYL to ("黑胶唱片" to "封面变成随音乐旋转的黑胶唱片，可调整转速。"),
        STATIC to ("静态主题" to "使用「恋空」或「哈尼粉」的主题色和渐变背景。"),
        COVER_COLOR to ("取色歌词" to "从封面提取色调，生成播放页和歌词页的渐变背景。"),
        SPECTRUM to ("频谱可视化" to "显示当前播放会话的实时频谱。需在播放页授权录音权限。"),
        ORDER to ("界面与播放控件" to "互换播放页两侧的播放模式和队列按钮。"),
    )
private const val TOOLKIT = "listening-tools"
private const val INDEX =
    "https://raw.githubusercontent.com/hoowhoami/EchoMusicPlugins/main/echo-plugins.json"

private suspend fun officialIndex() =
    withContext(Dispatchers.IO) {
        OkHttpClient.Builder()
            .followRedirects(false)
            .build()
            .newCall(Request.Builder().url(INDEX).build())
            .execute()
            .use { r ->
                val body = r.body ?: error("empty")
                require(r.isSuccessful && !body.source().request(1024L * 1024))
                JSONObject(body.string()).getJSONArray("plugins").objects().take(500)
            }
    }

@Composable
fun Plugins(nav: Navigation) {
    val host = nav.p.plugins
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Extension?>(null) }
    var removing by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    val snapshot = remember {
        JSONObject(ctx.assets.open("echo-plugins.json").bufferedReader().use { it.readText() })
            .getJSONArray("plugins")
            .objects()
    }
    var index by remember { mutableStateOf(snapshot) }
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
                Heading("EchoMusic 官方插件源", if (refreshing) "刷新中" else "在线刷新") {
                    if (!refreshing)
                        scope.launch {
                            refreshing = true
                            try {
                                index = officialIndex()
                                status = "已更新 · ${index.size} 个项目"
                            } catch (e: Exception) {
                                currentCoroutineContext().ensureActive()
                                status = "暂时无法刷新，保留已有目录。"
                            } finally {
                                refreshing = false
                            }
                        }
                }
                Label("随包附带官方目录快照。带安卓适配的项目可直接使用，其余项目仅查看 GitHub 详情。", 13, muted, lines = 4)
            }
            items(index.sortedByDescending { it.text("id") in adapters }) { record ->
                val id = record.text("id")
                val cached = snapshot.find { it.text("id") == id }
                val title =
                    record.text("name").ifBlank { cached?.text("name").orEmpty().ifBlank { id } }
                val compatible = id in adapters
                Option(
                    if (compatible) "puzzle" else "external-link",
                    title,
                    if (compatible) "安卓适配" else "桌面版",
                ) {
                    if (compatible) tab = 0
                    else {
                        val url = Uri.parse(record.text("homepage", "repo"))
                        if (url.scheme == "https" && url.host == "github.com")
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, url)) }
                                .onFailure { status = "无法打开浏览器" }
                        else status = "该插件没有可用的 GitHub 详情页"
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
