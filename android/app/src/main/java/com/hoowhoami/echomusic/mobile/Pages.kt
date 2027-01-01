package com.hoowhoami.echomusic.mobile

import android.content.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.*

@Composable
fun Mine(nav: Navigation) {
    val shelf = nav.library.shelf
    val lib = nav.library
    val loggedIn = shelf.owner.isNotBlank()
    var creating by remember(shelf) { mutableStateOf(false) }
    fun ShelfGroup.filterName() = if (this == ShelfGroup.ALBUM) "专辑" else label.take(2)
    val groups = remember(shelf.lists, lib.hideDefault) { lib.displayedLists.groupBy { it.group } }
    var filter by androidx.compose.runtime.saveable.rememberSaveable(shelf) { mutableStateOf("全部") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Refreshable(shelf.loading && shelf.revision > 0, shelf::refresh, enabled = loggedIn && filter != "本机") {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(bottom = 18.dp),
        ) {
            item {
                Row(
                    Modifier.padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (loggedIn) {
                        Box(
                            Modifier.size(48.dp).clip(CircleShape)
                                .clickable { nav.go("个人主页", "profile") }
                                .semantics { contentDescription = "查看个人主页" },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (lib.avatar.isBlank()) Glyph("user-circle", 42, tint)
                            else Cover(lib.avatar, 42, 21)
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Label(
                            if (loggedIn) lib.username.ifBlank { "我的音乐" } else "我的音乐",
                            if (loggedIn) 20 else 22,
                            bold = true,
                        )
                        if (loggedIn) VipBadge(lib)
                    }
                    if (loggedIn) {
                        if (!creating) Action("playlist-add", "新建酷狗歌单") { creating = true }
                    }
                    RewardButton(nav)
                    Action("settings", "设置") { nav.go("设置", "settings") }
                }
                if (!loggedIn) {
                    Option("user-circle", "登录酷狗", "手机号或扫码登录") { nav.go("登录酷狗", "login") }
                    Option("history", "播放历史", "${lib.history.size} 首") { nav.go("播放历史", "history") }
                    Option("folder", "本地音乐", "${lib.local.size} 首") { nav.go("本地音乐", "local") }
                    Option("cloud", "音乐云盘") { nav.go("登录酷狗", "login") }
                    Option("download", "导入歌单", "链接 / 截图 / 歌名") { nav.go("导入歌单", "import") }
                } else {
                    if (creating) NewAccountPlaylist(nav) { creating = false }
                    Horizontal {
                        Pill("播放历史", "history") { nav.go("播放历史", "history") }
                        Pill("音乐云盘", "cloud") { nav.go("音乐云盘", "cloud") }
                        Pill("本地音乐", "folder") { nav.go("本地音乐", "local") }
                    }
                    Horizontal {
                        listOf("全部", "自建", "收藏", "专辑", "本机").forEach { label ->
                            Pill(label, active = filter == label) {
                                filter = label
                                scope.launch { listState.scrollToItem(0) }
                            }
                        }
                    }
                    if (filter != "本机") {
                        if (shelf.error.isNotEmpty())
                            Option("refresh", "重新加载歌单", shelf.error) { shelf.refresh() }
                        else if (shelf.loading && shelf.lists.isEmpty())
                            Label("正在读取账号歌单…", 14, muted, modifier = Modifier.padding(vertical = 18.dp))
                        else if (
                            !shelf.loading &&
                                groups.none { (g, _) -> filter == "全部" || filter == g.filterName() }
                        )
                            Label("暂无相关歌单或专辑", 14, muted, modifier = Modifier.padding(vertical = 18.dp))
                    }
                }
            }
            items(nav.p.plugins.actions.filter { it.kind == "sidebar" }) { action ->
                Option("puzzle", action.label) { nav.p.plugins.invoke(action) }
            }
            if (loggedIn) {
                for (group in ShelfGroup.entries) {
                    val rows = groups[group].orEmpty()
                    val name = group.filterName()
                    if ((rows.isNotEmpty() || group == ShelfGroup.OWN) && (filter == "全部" || filter == name)) {
                        item {
                            Heading("${group.label} · ${rows.size}", if (group == ShelfGroup.OWN) "导入歌单" else "") {
                                nav.go("导入歌单", "import")
                            }
                        }
                        items(rows, key = { "${it.entry.kind}:${it.entry.id}" }) {
                            val row = it
                            var confirm by remember(row) { mutableStateOf(false) }
                            val editable = !row.pinned && row.accountId > 0 && !shelf.loading && shelf.error.isEmpty()
                            EntryRow(nav, row.entry, if (editable) ({ confirm = true }) else null)
                            if (confirm && editable) AccountActions(nav, row.entry) { confirm = false }
                        }
                    }
                }
            }
            if (
                !loggedIn ||
                    filter == "本机" ||
                    filter == "全部" && (!shelf.loading || shelf.lists.isNotEmpty())
            ) {
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label("本机歌单", 18, bold = true, modifier = Modifier.weight(1f))
                        ImportPlaylistButton(nav)
                        Spacer(Modifier.width(8.dp))
                        Pill("新建", active = true) {
                            nav.actionSong = null
                            nav.addSongs = emptyList()
                            nav.dialog = "new"
                        }
                    }
                }
                items(lib.playlists) { name ->
                    val songs = remember(name, lib.revision) { lib.localPlaylist(name) }
                    var confirm by remember(name) { mutableStateOf(false) }
                    if (confirm) ConfirmAction("删除歌单", "删除本机歌单「$name」？原文件会保留。", { confirm = false }) {
                        lib.changePlaylist(name, null)
                    }
                    EntryRow(
                        nav,
                        Entry(
                            name,
                            "playlistLocal",
                            name,
                            "${songs.size} 首",
                            lib.playlistCover(name),
                        ), { confirm = true },
                    )
                }
            }
        }
    }
}

@Composable
fun Page(nav: Navigation, e: Entry) {
    val lib = nav.library
    when (e.kind) {
        "logs" -> LogPage(nav)
        "search" -> Search(nav)
        "ranks" -> MusicCharts(nav)
        "login" -> Login(nav)
        "recognize" -> Recognize(nav)
        "import" -> ImportList(nav)
        "profile" -> Profile(nav)
        "settings" -> Settings(nav)
        "statusLyrics" -> StatusLyricSettings(nav.p)
        "extensions" -> Plugins(nav)
        "about",
        "licenses" -> {
            val c = LocalContext.current
            val content =
                remember(e.kind) {
                    c.assets
                        .open(if (e.kind == "about") "LICENSE.txt" else "notices.txt")
                        .bufferedReader()
                        .use { it.readText() } +
                        if (e.kind == "licenses")
                            "\n\n" +
                                c.assets.open("plugin-license.txt").bufferedReader().use {
                                    it.readText()
                                }
                        else ""
                }
            LazyColumn {
                items(content.split("\n\n")) {
                    Label(
                        it,
                        13,
                        lines = Int.MAX_VALUE,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
            }
        }
        "mv" -> Video(nav, e.id)
        "comments",
        "replies" -> Comments(nav, e)
        "playlistLocal" -> PlaylistTracks(nav, e)
        "history", "local" -> {
            val songs = if (e.kind == "history") lib.history else lib.local
            val state = rememberLazyListState()
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    LazyColumn(Modifier.fillMaxSize(), state = state) {
                        if (e.kind == "local") {
                            if (nav.importing) item { Label(nav.scanProgress.ifBlank { "处理中…" }, 13, muted, lines = 2) }
                            items(nav.p.downloads.active.values.toList(), key = { it.song.id }) { task ->
                                DownloadRow(nav, task)
                            }
                        }
                        if (songs.isEmpty() && (e.kind != "local" || nav.p.downloads.active.isEmpty()))
                            item {
                                Label(
                                    when (e.kind) {
                                        "local" -> "点击右上角 ⋮ 扫描歌曲或从设备导入音乐。"
                                        else -> "还没有听过的歌曲"
                                    },
                                    14,
                                    muted,
                                    modifier = Modifier.padding(vertical = 22.dp),
                                    lines = 3,
                                )
                            }
                        else if (songs.isNotEmpty()) {
                            item { Heading("共 ${songs.size} 首", "播放全部") { nav.play(songs) } }
                            tracks(nav, songs)
                            if (e.kind == "history")
                                item { Option("trash", "清空播放历史") { nav.dialog = "history" } }
                        }
                    }
                }
            }
        }
        else -> Catalogue(nav, e)
    }
}

@Composable
private fun Navigation.SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    val expanded = title in expandedSettings
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(18.dp)).background(tile)) {
        Row(Modifier.fillMaxWidth().clickable {
            if (!expandedSettings.remove(title)) expandedSettings.add(title)
        }
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Label(title, 18, if (expanded) tint else ink, bold = true, modifier = Modifier.weight(1f))
            Glyph(if (expanded) "chevron-down" else "chevron-right", 20, if (expanded) tint else muted,
                if (expanded) "收起$title" else "展开$title")
        }
        if (expanded) Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp), content = content)
    }
}

@Composable
internal fun SettingChoice(
    icon: String, title: String, choices: Map<String, String>, current: String,
    hint: String = "", inlineHint: Boolean = false, choose: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    if (inlineHint) ExperienceRow(icon, title, hint, { open = true }) {
        Label(choices[current].orEmpty(), 13, muted, modifier = Modifier.widthIn(max = 118.dp), lines = 2)
        Glyph("chevron-right", 17, muted)
    } else Option(icon, title, if (current == "auto") "自动降档" else choices[current].orEmpty()) { open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Label(title, 19, bold = true) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (hint.isNotEmpty()) Label(hint, 13, muted, lines = 5, modifier = Modifier.padding(bottom = 8.dp))
                choices.forEach { (value, name) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { choose(value); open = false }
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Label(name, 15, if (value == current) tint else ink, modifier = Modifier.weight(1f), lines = 3)
                        if (value == current) Glyph("check", 20, tint, "已选中")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("取消") } },
    )
}

@Composable
internal fun QualitySettings(lib: Library, download: Boolean) {
    if (!download) {
        val names = linkedMapOf("128" to "标准", "320" to "HQ高品质", "flac" to "SQ无损品质", "high" to "Hi-Res品质")
        if (lib.viper) names.putAll(viperNames)
        SettingChoice("wave-sine", "默认音质", names, lib.quality,
            "新歌曲使用此音质，当前歌曲可在播放页单独调整。", true) {
            lib.quality = it
            lib.saveSettings()
        }
        ExperienceSwitch("headphones", "开启蝰蛇音质", "显示蝰蛇母带、超清和全景声，需歌曲支持和相应权益。", lib.viper) {
            lib.viper = it
            if (!it && lib.quality in viperNames) lib.quality = "high"
            lib.saveSettings()
        }
        ExperienceSwitch("repeat", "智能兼容模式", "首选音质不可用时，自动逐档尝试较低音质。", lib.playbackFallback == "auto") {
            lib.playbackFallback = if (it) "auto" else "off"
            lib.saveSettings()
        }
        return
    }
    SettingChoice("download", "批量下载音质", qualityNames, lib.downloadQuality, "单曲下载时可单独选择音质。") {
        lib.downloadQuality = it
        lib.saveSettings()
    }
    SettingChoice("repeat", "下载备用音质", mapOf("auto" to "所选音质以下的最高可用音质") + qualityNames,
        lib.downloadFallback, "所选音质不可用时按此设置下载，指定的备用音质不可用时继续逐档降低。") {
        lib.downloadFallback = it
        lib.saveSettings()
    }
}

@Composable
private fun ExperienceRow(icon: String, title: String, hint: String, click: () -> Unit, checked: Boolean? = null, end: @Composable () -> Unit) {
    val action = if (checked == null) Modifier.clickable(onClick = click)
        else Modifier.toggleable(checked, role = Role.Switch) { click() }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(action).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Glyph(icon, 21, tint)
            Spacer(Modifier.width(12.dp))
            Label(title, 15, modifier = Modifier.weight(1f), lines = 2)
            end()
        }
        if (hint.isNotEmpty()) Label(hint, 12, muted, modifier = Modifier.padding(start = 33.dp, top = 3.dp), lines = 4)
    }
}

@Composable
internal fun ExperienceSwitch(icon: String, title: String, hint: String, checked: Boolean, change: (Boolean) -> Unit) {
    ExperienceRow(icon, title, hint, { change(!checked) }, checked) {
        Switch(checked, null, colors = SwitchDefaults.colors(checkedTrackColor = tint))
    }
}

@Composable
internal fun LyricHdrOption(lib: Library, supported: Boolean, unavailable: (String) -> Unit) {
    val title = "歌词 HDR 增强"
    if (supported) {
        ExperienceSwitch("music", title, "增强逐字歌词的长音辉光。减少动画时暂停增强。", lib.lyricHdr) {
            lib.lyricHdr = it
            lib.saveSettings()
        }
    } else {
        val reason = lyricHdrUnavailableReason(android.os.Build.VERSION.SDK_INT)
        Box(Modifier.alpha(.5f)) {
            ExperienceRow("music", title, reason, { unavailable(reason) }) {
                Switch(checked = false, onCheckedChange = null, enabled = false)
            }
        }
    }
}

@Composable
private fun ExperienceSlider(title: String, hint: String, value: Int, range: IntRange, unit: String,
                             step: Int = 1, change: (Int) -> Unit) {
    Column(Modifier.padding(start = 43.dp, end = 12.dp, top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(title, 14, modifier = Modifier.weight(1f))
            Label("$value $unit", 13, tint, true)
        }
        Label(hint, 12, muted, lines = 4)
        Slider(value.toFloat(), { change((range.first + kotlin.math.round((it - range.first) / step).toInt() * step).coerceIn(range)) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            colors = SliderDefaults.colors(thumbColor = tint, activeTrackColor = tint))
    }
}

@Composable
private fun ExperienceSettings(p: PlaybackService) {
    val lib = p.library
    val x = p.experience
    SettingChoice("list-details", "播放时载入队列", mapOf("list" to "当前歌曲所在列表", "one" to "仅当前歌曲"),
        if (lib.insertSingle) "one" else "list", "点歌时载入所在列表，或只插入当前歌曲，播完继续原队列。", true) {
        lib.insertSingle = it == "one"
        lib.saveSettings()
    }
    ExperienceSwitch("player-play", "启动时自动播放", "启动后从上次保存的播放位置继续。", x.autoPlay) { x.autoPlay = it }
    QualitySettings(lib, false)
    val transitions = mapOf("rhythm" to "节奏融合", "none" to "关闭", "gapless" to "无缝播放", "fade" to "淡入淡出", "natural" to "自然衔接")
    val hint = when (x.transition) {
        "fade" -> "两首歌交叠播放，前一首渐弱，下一首渐强。"
        "rhythm" -> "按当前歌曲的节拍估算过渡时长，节拍不明显时使用自然衔接。"
        "natural" -> "根据两首歌的时长自动调整交叠时间，保持原速。"
        "gapless" -> "跳过静音片段，让歌曲紧密衔接。"
        else -> "保留完整首尾，播放结束后切换下一首。"
    }
    SettingChoice("repeat", "歌曲过渡", transitions, x.transition, hint, true) { x.transition = it }
    if (x.transition == "fade") ExperienceSlider("过渡时长", "调整两首歌交叠播放的时间。", x.crossSeconds, 0..15, "秒") { x.crossSeconds = it }
    ExperienceSwitch("headphones", "开始播放时淡入", "新歌曲从静音渐强，交叠播放时跟随过渡时长。", x.fadeIn) { x.fadeIn = it }
    if (x.fadeIn) ExperienceSlider("淡入时长", "调整开始播放时的音量渐起时长。", x.fadeMs, 500..3000, "ms", 100) { x.fadeMs = it }
    ExperienceSwitch("adjustments", "音量均衡", "自动平衡不同歌曲的播放响度。", x.normalize) { x.normalize = it }
    if (x.normalize) {
        val detail = p.loudness?.let {
            "当前歌曲 %.1f LUFS，调整 %+.1f dB".format(it.lufs, it.gainDb(x.reference))
        } ?: "当前音源暂无响度信息"
        ExperienceSlider("参考响度", "仅对带有响度信息的音源生效。\n$detail", x.reference, -20..-8, "LUFS") { x.reference = it }
    }
    ExperienceSwitch("device-tv", "音频播放失败时尝试 MV 音频", "获取或解码失败时从头播放关联 MV 的音轨，版本可能不同。", x.mv) { x.mv = it }
    ExperienceSwitch("player-play", "自动跳过错误", "播放失败后等待一段时间，再尝试下一首。", x.skip) { x.skip = it }
    if (x.skip) {
        ExperienceSlider("失败后切换延迟", "等待期间可手动重试。", x.delaySeconds, 0..600, "秒") { x.delaySeconds = it }
        ExperienceSlider("连续跳过上限", "连续失败达到上限后停止尝试。", x.limit, 1..999, "首") { x.limit = it }
    }
}

@Composable
fun Settings(nav: Navigation) {
    val lib = nav.library
    val p = nav.p
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        nav.SettingsGroup("播放体验") {
            ExperienceSwitch("volume", "允许与其他应用同时播放", "开启后不主动申请音频焦点，其他应用仍可能暂停播放。", lib.simultaneous) {
                lib.simultaneous = it
                lib.saveSettings()
                p.player.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, !it)
            }
            PreferenceSwitch(nav, "shareAuto", "跳转歌曲分享链接后自动播放", "关闭时仅打开歌曲播放页并暂停。")
            ExperienceSettings(p)
            Option("player-play", "播放速度", "${p.speed}×") { nav.sheet = "speed" }
            Option("repeat", "播放模式", modes[p.mode]) { nav.sheet = "mode" }
            Option("adjustments", "歌曲音效", "均衡器与音效") { nav.sheet = "effects" }
            Option("device-tv", "DLNA 投放") { nav.sheet = "cast" }
            Option(
                "moon",
                "定时停止",
                when {
                    p.endAfterSong -> "本首结束"
                    p.timer > 0 -> time(p.timer * 1000L)
                    else -> "关闭"
                },
            ) {
                nav.sheet = "sleep"
            }
        }
        nav.SettingsGroup("歌词") {
            Option("language", "歌词设置") { nav.sheet = "lyrics" }
            Option("language", "状态栏歌词", if (p.statusLyrics.style.enabled) "已开启" else "未开启") {
                nav.go("状态栏歌词", "statusLyrics")
            }
            ExperienceSwitch("music", "仿 Apple Music 歌词样式", "逐字扫光、上浮和长音辉光，换行时错落滚动。", lib.appleMusicLyrics) {
                lib.appleMusicLyrics = it
                lib.saveSettings()
            }
            if (lib.appleMusicLyrics) {
                val view = androidx.compose.ui.platform.LocalView.current
                LyricHdrOption(lib, view.isHardwareAccelerated && supportsLyricHdr(view.display)) {
                    p.message = it
                }
            }
        }
        nav.SettingsGroup("外观") {
            PreferenceSwitch(nav, "reduceMotion", "减少动画", "减少页面切换、列表和播放动画，降低设备负担。")
            ExperienceSwitch("playlist", "隐藏默认收藏", "在首页、我的和添加到歌单列表中隐藏，不影响我喜欢。", lib.hideDefault) {
                lib.hideDefault = it
                lib.saveSettings()
            }
            SettingChoice("moon", "显示模式", mapOf("0" to "跟随系统", "1" to "浅色", "2" to "深色"), lib.theme.toString()) {
                lib.theme = it.toInt()
                lib.saveSettings()
            }
            // Keep persisted color IDs stable across upgrades.
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf(1 to "蓝色", 0 to "橙色", 2 to "绿色", 3 to "粉色", 4 to "紫色").forEach { (i, name) ->
                    Box(
                        Modifier.size(43.dp).clip(CircleShape).background(accents[i])
                            .semantics { contentDescription = name; selected = lib.accent == i }
                            .clickable { lib.accent = i; lib.saveSettings() },
                        Alignment.Center,
                    ) {
                        if (lib.accent == i) Glyph("check", 22, Color.White, "已选中")
                    }
                }
            }
            val expanded = p.plugins.coverStyle != "default"
            val covers = mapOf("full" to "全屏封面", "record" to "唱片封面", "vinyl" to "黑胶封面")
            ExperienceSwitch("disc", "歌曲封面设置", "", expanded, p.plugins::enableCover)
            if (expanded) covers.forEach { (style, title) ->
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(title, 15, modifier = Modifier.weight(1f))
                    Switch(p.plugins.coverStyle == style, {
                        p.plugins.chooseCover(if (it) style else "default")
                    }, Modifier.semantics { contentDescription = "${title}开关" })
                }
            }
            if (expanded && p.plugins.vinyl) SettingChoice(
                "repeat", "唱片转速", listOf(12, 24, 36).associate { it.toString() to "${it}秒/圈" },
                p.plugins.period.toString(),
            ) { p.plugins.settings(seconds = it.toInt()) }
        }
        nav.SettingsGroup("缓存管理") {
            val pages = LocalPages.current
            SettingChoice("list-details", "页面缓存上限", listOf(4, 8, 16, 32, 64).associate { it.toString() to "$it MB" } + ("0" to "不限"),
                pages.limitMb.toString(), "仅限当前账号，退出应用后释放。") { pages.resize(it.toInt()) }
            Option("trash", "清除页面缓存", "%.2f MB".format(pages.used / 1048576.0)) {
                pages.clear()
                p.message = "已清除页面缓存"
            }
        }
        nav.SettingsGroup("下载设置") {
            DownloadSettings(nav)
            var threshold by remember { mutableIntStateOf(lib.prefs.getInt("updateSpeed", 100)) }
            SettingChoice("world", "更新下载低速自动换源",
                listOf(0, 50, 100, 200, 500, 1024).associate { it.toString() to if (it == 0) "关闭" else "$it KB/s" },
                threshold.toString(), "连续 8 秒平均速度低于阈值时切换到其他源，保留下载进度。") {
                threshold = it.toInt()
                lib.prefs.edit().putInt("updateSpeed", threshold).apply()
            }
            val mirrors = p.plugins.github
            Option("world", "GitHub 加速源", (if (mirrors.auto) "自动 · " else "") +
                (mirrors.current?.base?.removePrefix("https://") ?: "GitHub 直连")) {
                mirrors.show(defaultMirrors)
            }
        }
        nav.SettingsGroup("其他") {
            LogSettings(nav)
            Option(
                "puzzle",
                "插件管理",
                if (p.plugins.safe) "安全模式" else "已安装 ${p.plugins.installed.size}",
            ) {
                nav.go("插件管理", "extensions")
            }
            val context = LocalContext.current
            val notifications = remember(context) { context.getSystemService(android.app.NotificationManager::class.java)!! }
            var enabled by remember { mutableStateOf(notifications.areNotificationsEnabled()) }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { enabled = notifications.areNotificationsEnabled() }
            Option("bell", "通知权限", if (enabled) "已开启" else "未开启") {
                val settings = android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
                val intent = Intent(settings).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                runCatching { context.startActivity(intent) }.onFailure { p.message = "请在系统应用设置中开启通知" }
            }
        }
        nav.SettingsGroup("关于") {
            Label("EchoMusic · Android ${BuildConfig.VERSION_NAME}", 15, bold = true, modifier = Modifier.padding(8.dp))
            Label(
                "基于 hoowhoami/EchoMusic 的非官方原生移植。在线服务来自酷狗，内容和权限以平台为准。",
                13,
                muted,
                lines = 4,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Option("refresh", "检查更新", "GitHub Releases") { nav.updateCheck++ }
            PreferenceSwitch(nav, "updatesOff", "关闭更新", "关闭后不再自动检查或弹出更新提醒，仍可手动检查。")
            Option("info-circle", "开源协议", "GPL v3") { nav.go("GNU GPL v3", "about") }
            Option("list-details", "第三方声明") { nav.go("第三方声明", "licenses") }
            if (lib.signedIn) Option("logout", "退出登录", lib.username) { nav.dialog = "logout" }
        }
    }
}

@Composable
fun Comments(nav: Navigation, e: Entry) {
    val result = rememberResults(nav, e)
    val comments = result.data.comments
    PagedList(nav, e, result) {
        if (comments.isEmpty()) item { Status(result, if (e.kind == "replies") "暂无回复" else "暂无评论") { nav.retry++ } }
        items(comments) { r ->
            val id = r.text("tid", "id", "comment_id")
            val replies = r.text("reply_num", "reply_count", "replycount")
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Label(
                    r.text("user_name", "nickname", "username")
                        .ifEmpty { r.child("user_info").text("nickname", "name") }
                        .ifEmpty { r.child("user").text("nickname", "name") }
                        .ifBlank { "酷狗用户" },
                    14,
                    tint,
                    true,
                )
                Label(
                    r.text("content", "text", "message").clean(),
                    15,
                    lines = 40,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(
                        r.text("addtime", "time", "create_time"),
                        12,
                        muted,
                        modifier = Modifier.weight(1f),
                    )
                    if (e.kind == "comments" && id.isNotEmpty() && replies != "0")
                        Pill(replies.ifEmpty { "查看" } + " 回复") {
                            nav.open(
                                Entry(
                                    "评论回复",
                                    "replies",
                                    r.text("mixsongid", "audio_id", "album_audio_id").ifBlank { e.id },
                                    id,
                                    r.text("special_child_id", "special_id", "specialId", "specialid", "childrenid"),
                                    commentCode = r.text("code"),
                                )
                            )
                        }
                }
            }
            HorizontalDivider(color = tile)
        }
    }
}

@Composable
fun Video(nav: Navigation, hash: String) {
    val ctx = LocalContext.current
    val result = remote(hash, cache = false, revision = nav.retry) { nav.library.api.call("video_url", obj("hash" to hash)) }
    val data = result.data.child("data")
    val url =
        (data.optJSONObject(hash.lowercase())
                ?: data.keys().asSequence().firstOrNull()?.let { data.optJSONObject(it) })
            ?.audioUrl()
            .orEmpty()
    Refreshable(result) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val height = maxHeight
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).height(height)) {
                if (url.isEmpty()) {
                    Status(result, "视频暂时无法播放") { nav.retry++ }
                    return@Column
                }
                val video = remember(url) { ExoPlayer.Builder(ctx).build() }
                DisposableEffect(video) {
                    nav.p.player.pause()
                    video.setMediaItem(MediaItem.fromUri(url))
                    video.prepare()
                    video.play()
                    onDispose { video.release() }
                }
                LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { video.pause() }
                AndroidView(
                    factory = { PlayerView(it).apply { player = video } },
                    update = { it.player = video },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun NewAccountPlaylist(nav: Navigation, close: () -> Unit) {
    val lib = nav.library
    val shelf = lib.shelf
    var name by remember(shelf) { mutableStateOf("") }
    var privateList by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val duplicate = shelf.lists.any { it.group == ShelfGroup.OWN && it.entry.title == name.trim() }
    androidx.activity.compose.BackHandler { if (!saving) close() }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tile).padding(16.dp)
    ) {
        Label("保存到 ${lib.username} 的酷狗账号", 14, muted, lines = 2)
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            name,
            {
                name = it.take(40)
                error = ""
            },
            enabled = !saving,
            label = { Text("歌单名称") },
            singleLine = true,
            isError = duplicate,
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label(if (privateList) "私密歌单" else "公开歌单", 15, modifier = Modifier.weight(1f))
            Switch(privateList, { privateList = it }, enabled = !saving)
        }
        if (duplicate || error.isNotEmpty())
            Label(
                if (duplicate) "已有同名歌单" else error,
                14,
                MaterialTheme.colorScheme.error,
                lines = 3,
            )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(enabled = !saving, onClick = close) { Text("取消") }
            Spacer(Modifier.width(12.dp))
            Button(
                enabled = !saving && name.isNotBlank() && !duplicate && shelf.owner.isNotBlank(),
                onClick = {
                    saving = true
                    scope.launch {
                        try {
                            lib.api.createAccountPlaylist(shelf.owner, name, privateList)
                            if (lib.shelf === shelf) {
                                shelf.refresh()
                                nav.p.message = "已创建 ${name.trim()}"
                                close()
                            }
                        } catch (e: Exception) {
                            currentCoroutineContext().ensureActive()
                            error = e.readable()
                        } finally {
                            saving = false
                        }
                    }
                },
            ) {
                Text(if (saving) "正在创建…" else "创建")
            }
        }
    }
}

