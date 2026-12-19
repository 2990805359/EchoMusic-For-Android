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
    var source by rememberSaveable { mutableStateOf("") }
    var github by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var detail by nav::pluginDetail
    var index by remember { mutableStateOf(emptyList<JSONObject>()) }
    fun lookup() {
        refreshing = true
        status = ""
        index = emptyList()
        scope.launch {
            try {
                source = sourceIndex(input)
                index = Marketplace.repository(source, host.mirror)
            } catch (e: Exception) {
                ensureActive()
                status = (e as? MusicError)?.message ?: "读取失败，请检查仓库地址和插件清单"
            } finally { refreshing = false }
        }
    }
    detail?.let { record ->
        PluginDetail(host, source, record) { tab = 0; detail = null; status = "" }
        return
    }
    fun importPackage(uri: Uri) {
        scope.launch {
            status = "正在读取插件…"
            try {
                val pkg =
                    withContext(Dispatchers.IO) {
                        val stream =
                            ctx.contentResolver.openInputStream(uri)!!
                        stream.use { Extension.readZip(it) }
                    }
                if (
                    pkg.id == ACCELERATOR && pkg.code != host.acceleratorPackage.code
                ) status = "请选择与此应用配套的 GitHub 加速源安卓 ZIP"
                else if (
                    pkg.id in adapters ||
                        pkg.id in host.installed ||
                        pkg.id == TOOLKIT
                )
                    status = "该插件已安装或有内置版本，请检查已安装列表。"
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
    key(tab) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Horizontal {
                    listOf("已安装", "导入").forEachIndexed { i, name ->
                        Pill(name, active = i == tab) {
                            tab = i
                            pending = null
                            status = ""
                            removing = ""
                        }
                    }
                }
                if (tab == 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("安全模式", 15, bold = true, modifier = Modifier.weight(1f))
                    Switch(host.safe, { host.safety(it) })
                }
                if (tab == 0 && host.safe) Label("已暂停全部插件，关闭后恢复之前启用的插件。", 13, muted, lines = 2)
                if (tab == 1)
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
                                tab = 0
                                status = "已安装，请手动启用"
                            }
                            pending = null
                        }
                    }
                }
                if (status.isNotEmpty()) Label(status, 14, tint, lines = 4)
            }
            if (tab == 1) {
                item {
                    Option("world", "从 GitHub 导入") { github = !github }
                    if (github) {
                        OutlinedTextField(input, { input = it.take(1024); index = emptyList(); status = "" },
                            Modifier.fillMaxWidth(), enabled = !refreshing, label = { Text("仓库地址") },
                            placeholder = { Text("作者/仓库名 或 GitHub 链接") }, maxLines = 4)
                        Button(enabled = input.isNotBlank() && !refreshing, onClick = ::lookup) {
                            Text(if (refreshing) "读取中…" else "读取插件")
                        }
                    }
                }
                if (github) items(index, key = { it.text("id") }) { record ->
                    val id = record.text("id")
                    Option("puzzle", record.text("name").ifBlank { id },
                        if (id in host.installed) "已安装" else "详情") { detail = record }
                }
            } else {
                val ids = host.installed.toList()
                if (ids.isEmpty()) item { Label("尚未安装插件", 15, muted) }
                items(ids, key = { it }) { id ->
                    val native = id in adapters
                    val pkg = remember(id) { host.read(id) }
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
                                if (id == STATIC) "palette" else "puzzle",
                                22,
                                tint,
                            )
                            Label(
                                title,
                                16,
                                bold = true,
                                modifier = Modifier.weight(1f).padding(horizontal = 9.dp),
                            )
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
