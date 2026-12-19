package com.hoowhoami.echomusic.mobile

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@Composable
internal fun SelectionBar(nav: Navigation) {
    val songs = nav.selection.toList()
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        Action("x", "取消多选", touch = 38) { nav.selection.clear() }
        if (nav.selectingAll) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Label("正在读取完整歌单…", 14, modifier = Modifier.padding(start = 10.dp))
            return@Row
        }
        Label("已选 ${songs.size}", 14, modifier = Modifier.weight(1f))
        nav.selectPlaylist?.let { select ->
            TextButton(onClick = select, contentPadding = PaddingValues(2.dp)) { Text("全选") }
        }
        TextButton(contentPadding = PaddingValues(6.dp), onClick = {
            nav.addSongs = songs
            nav.actionSong = songs.firstOrNull()
            nav.sheet = "add"
        }) { Text("添加到歌单") }
        if (songs.any { it.local.isEmpty() && it.hash.isNotBlank() })
            TextButton(contentPadding = PaddingValues(6.dp), onClick = {
                nav.p.downloads.start(songs)
                nav.selection.clear()
            }) { Text("批量下载") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(nav: Navigation) {
    val p = nav.p
    val pages = LocalPages.current
    val lib = nav.library
    val ctx = LocalContext.current
    val s = nav.actionSong ?: p.current
    fun close() {
        nav.sheet = ""
    }
    ModalBottomSheet(
        onDismissRequest = ::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        if (nav.sheet == "queue") {
            Column(Modifier.fillMaxWidth().fillMaxHeight(.68f).padding(horizontal = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("播放队列 · ${p.queue.size}", 19, bold = true, modifier = Modifier.weight(1f))
                    Pill(modes[p.mode], modeIcons[p.mode], true) { p.changeMode((p.mode + 1) % 4) }
                }
                val state = rememberLazyListState(p.index.coerceAtLeast(0))
                val feed = p.feed?.takeIf { it.shelf === lib.shelf }
                LaunchedEffect(feed, p.queue.size, feed?.loading, feed?.error) {
                    if (feed != null && feed.more && !feed.loading && feed.error.isEmpty()) {
                        snapshotFlow {
                            val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                            last >= 0 && last >= p.queue.lastIndex - 5
                        }.first { it }
                        p.extendQueue()
                    }
                }
                val scope = rememberCoroutineScope()
                Horizontal {
                    Pill("定位当前", "disc") {
                        scope.launch { state.animateScrollToItem(p.index.coerceAtLeast(0)) }
                    }
                    Pill("清空队列", "trash") {
                        close()
                        nav.dialog = "queueClear"
                    }
                }
                LazyColumn(Modifier.padding(top = 12.dp), state = state) {
                    itemsIndexed(p.queue) { i, t ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier.weight(1f)
                                    .clickable {
                                        p.select(i)
                                        close()
                                    }
                                    .padding(vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Cover(t.cover, 40, 8)
                                Column(Modifier.padding(start = 10.dp)) {
                                    Label(t.title, 15, if (i == p.index) tint else ink, true)
                                    Label(t.artist, 12, muted)
                                }
                            }
                            if (i > 0)
                                Action("arrow-up", "上移", muted, 18, touch = 40) { p.move(i, i - 1) }
                            if (i < p.queue.lastIndex)
                                Action("arrow-down", "下移", muted, 18, touch = 40) {
                                    p.move(i, i + 1)
                                }
                            Action("x", "移出队列", muted, 18) {
                                p.remove(i)
                                if (p.queue.isEmpty()) {
                                    nav.full = false
                                    close()
                                }
                            }
                        }
                    }
                    if (feed != null && feed.more) item {
                        if (feed.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else if (feed.error.isNotEmpty())
                            Option("refresh", "重试加载更多歌曲") { p.extendQueue(retry = true) }
                    }
                }
            }
        } else
            key(nav.sheet) {
                SheetBody(nav, s) {
                    when (nav.sheet) {
                        "cast" -> CastControls(p)
                        "plugins" -> {
                            Heading("插件操作")
                            p.plugins.actions
                                .filter { it.kind in setOf("player", "command", "title") }
                                .forEach { item ->
                                    Option("puzzle", item.label) {
                                        p.plugins.invoke(item, p.current)
                                        close()
                                    }
                                }
                            Option("settings", "插件管理") { nav.go("插件管理", "extensions") }
                        }
                        "song" ->
                            if (s != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Cover(s.cover, 58)
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        Label(s.title, 18, bold = true)
                                        Label(s.artist, 14, muted)
                                    }
                                    val liked = pages.liked(s)
                                    Action(
                                        if (liked) "heart-filled" else "heart",
                                        if (liked) "取消喜欢" else "喜欢",
                                        tint,
                                        26,
                                    ) {
                                        pages.toggleLike(nav, s)
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                                p.plugins.actions
                                    .filter { it.kind == "song" }
                                    .forEach { action ->
                                        Option("puzzle", action.label) {
                                            p.plugins.invoke(action, s)
                                            close()
                                        }
                                    }
                                Option("player-skip-forward", "下一首播放") {
                                    p.enqueue(s, true)
                                    close()
                                }
                                Option("playlist-add", "添加到播放队列") {
                                    p.enqueue(s, false)
                                    close()
                                }
                                if (s.local.isEmpty() && s.hash.isNotBlank())
                                    Option("download", "下载歌曲", qualityNames[lib.downloadQuality].orEmpty()) {
                                        p.downloads.start(s)
                                        close()
                                    }
                                Option("playlist", "添加到歌单") {
                                    nav.addSongs = listOf(s)
                                    nav.sheet = "add"
                                }
                                if (s.mix.isNotEmpty() && !s.cloud)
                                    Option("message-circle", "歌曲评论") {
                                        nav.go("歌曲评论", "comments", s.mix)
                                    }
                                if (s.mv.isNotBlank())
                                    Option("video", "观看 MV") { nav.go(s.title, "mv", s.mv) }
                                if (s.singerId.isNotBlank())
                                    Option("user", "歌手", s.artist) {
                                        nav.go(s.artist, "artist", s.singerId)
                                    }
                                if (s.albumId.isNotBlank() && s.albumId != "0")
                                    Option("album", "专辑", s.album) {
                                        nav.open(
                                            Entry(
                                                s.album.ifEmpty { "专辑" },
                                                "album",
                                                s.albumId,
                                                s.artist,
                                                s.cover,
                                            )
                                        )
                                    }
                                Option("info-circle", "歌曲信息") { nav.sheet = "info" }
                                Option("share", "分享歌曲") {
                                    val url =
                                        if (s.hash.isBlank() || s.cloud) ""
                                        else
                                            "\nhttps://hoowhoami.github.io/EchoMusic/share/?type=song&id=${s.hash}"
                                    val send =
                                        Intent(Intent.ACTION_SEND)
                                            .setType("text/plain")
                                            .putExtra(
                                                Intent.EXTRA_TEXT,
                                                "${s.artist} - ${s.title}$url",
                                            )
                                    ctx.startActivity(Intent.createChooser(send, "分享歌曲"))
                                    close()
                                }
                                if (nav.page?.kind == "playlistLocal")
                                    Option("playlist-x", "从此歌单移除") {
                                        val name = nav.page!!.id
                                        lib.changePlaylist(
                                            name,
                                            lib.localPlaylist(name).filterNot { it.id == s.id },
                                        )
                                        close()
                                    }
                                if (nav.page?.kind == "local" && s.local.isNotEmpty())
                                    Option("playlist-x", "从本地列表移除", "保留原文件") {
                                        lib.local = lib.local.filterNot { it.id == s.id }
                                        lib.save("local", lib.local)
                                        close()
                                    }
                            }
                        "add" ->
                            if (s != null) {
                                val selected = nav.addSongs.ifEmpty { listOf(s) }
                                if (selected.size > 1) Heading("已选 ${selected.size} 首")
                                if (lib.signedIn && selected.all { it.hash.isNotEmpty() && !it.cloud && it.local.isEmpty() }) {
                                    val shelf = lib.shelf
                                    val entries =
                                        shelf.lists
                                            .filter {
                                                it.group == ShelfGroup.OWN &&
                                                    it.entry.kind == "mine"
                                            }
                                            .map { it.entry }
                                    val scope = rememberCoroutineScope()
                                    var saving by remember { mutableStateOf(false) }
                                    Heading("添加到酷狗歌单")
                                    if (shelf.loading) Label("读取中…", 14, muted)
                                    else if (shelf.error.isNotEmpty() || entries.isEmpty())
                                        Option(
                                            "refresh",
                                            "刷新歌单",
                                            shelf.error.ifBlank { "暂无可添加的自建歌单" },
                                        ) {
                                            shelf.refresh()
                                        }
                                    entries.forEach { entry ->
                                        Option("playlist", entry.title) {
                                            if (!saving)
                                                scope.launch {
                                                    saving = true
                                                    try {
                                                        lib.api.addTracks(entry, selected)
                                                        nav.selection.clear()
                                                        pages.playlistChanged(entry)
                                                        shelf.refresh()
                                                        p.message = "已添加到 ${entry.title}"
                                                        close()
                                                    } catch (ex: Exception) {
                                                        p.message = ex.readable()
                                                    } finally {
                                                        saving = false
                                                    }
                                                }
                                        }
                                    }
                                }
                                Heading("本机歌单")
                                Option("plus", "新建本机歌单") {
                                    close()
                                    nav.dialog = "new"
                                }
                                lib.playlists.forEach { name ->
                                    Option("playlist", name) {
                                        lib.changePlaylist(name, (lib.localPlaylist(name) + selected).distinctBy { it.id })
                                        nav.selection.clear()
                                        close()
                                        p.message = "已添加到 $name"
                                    }
                                }
                            }
                        "info" ->
                            if (s != null) {
                                Heading("歌曲信息")
                                listOf(
                                        "歌名" to s.title,
                                        "歌手" to s.artist,
                                        "专辑" to s.album,
                                        "时长" to time(s.ms),
                                        "来源" to
                                            when {
                                                s.local.isNotEmpty() -> "本地音乐"
                                                s.cloud -> "音乐云盘"
                                                else -> "酷狗音乐"
                                            },
                                        "歌曲 ID" to s.mix,
                                    )
                                    .filter { it.second.isNotBlank() }
                                    .forEach { (label, v) ->
                                        Label(
                                            label,
                                            12,
                                            muted,
                                            modifier = Modifier.padding(top = 12.dp),
                                        )
                                        Label(v, 16, lines = 4)
                                    }
                            }
                        "mode" -> {
                            Heading("播放模式")
                            modes.forEachIndexed { i, name ->
                                Option(modeIcons[i], name, if (p.mode == i) "当前" else "") {
                                    p.changeMode(i)
                                    close()
                                }
                            }
                        }
                        "sleep" -> {
                            Heading("定时停止")
                            listOf(0, -1, 15, 30, 45, 60, 90, 120).forEach { minutes ->
                                Option(
                                    "clock",
                                    when (minutes) {
                                        0 -> "关闭"
                                        -1 -> "本首结束后"
                                        else -> "$minutes 分钟"
                                    },
                                ) {
                                    p.sleep(minutes)
                                    close()
                                }
                            }
                        }
                        "speed" -> {
                            Heading("播放速度 · ${p.speed}×", "还原") { p.changeSpeed(1f) }
                            Slider(
                                p.speed,
                                { p.changeSpeed((it * 20).roundToInt() / 20f) },
                                valueRange = .5f..2f,
                            )
                            Horizontal {
                                listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                                    Pill("$speed×", active = p.speed == speed) {
                                        p.changeSpeed(speed)
                                    }
                                }
                            }
                        }
                        "lyrics" -> {
                            Heading("歌词设置")
                            LyricOptions(nav)
                            Option("language", "显示翻译", if (lib.translation) "开" else "关") {
                                lib.translation = !lib.translation
                                lib.saveSettings()
                            }
                            Option("language", "显示音译", if (lib.roma) "开" else "关") {
                                lib.roma = !lib.roma
                                lib.saveSettings()
                            }
                            Label("歌词大小  ${lib.lyricSize}", 15)
                            Slider(
                                lib.lyricSize.toFloat(),
                                { lib.lyricSize = it.roundToInt() },
                                valueRange = 16f..34f,
                                onValueChangeFinished = lib::saveSettings,
                            )
                            Label("封面页歌词大小调整  ${lib.coverLyricSize}", 15)
                            Slider(
                                lib.coverLyricSize.toFloat(),
                                { lib.coverLyricSize = it.roundToInt() },
                                valueRange = 12f..28f,
                                onValueChangeFinished = lib::saveSettings,
                            )
                            p.current?.let { track ->
                                val key = "offset:${track.id}"
                                var value by
                                    remember(key) { mutableIntStateOf(lib.prefs.getInt(key, 0)) }
                                fun adjust(to: Int) {
                                    value = to.coerceIn(-20000, 20000)
                                    lib.prefs.edit().putInt(key, value).apply()
                                    nav.lyricRevision++
                                }
                                Label("本首歌词偏移  $value ms", 15)
                                Horizontal {
                                    Pill("延后 0.2 秒") { adjust(value - 200) }
                                    Pill("还原") { adjust(0) }
                                    Pill("提前 0.2 秒") { adjust(value + 200) }
                                }
                                Option("folder", "导入歌词", "LRC / YRC / 已解码 KRC") {
                                    close()
                                    nav.pickLyric()
                                }
                            }
                        }
                        "eq" -> {
                            EnhancementControls(p)
                            p.eq?.let { effect -> key(effect) {
                                var enabled by remember { mutableStateOf(effect.enabled) }
                                Heading("系统均衡器", if (enabled) "关闭" else "开启") {
                                    effect.enabled = !enabled
                                    enabled = effect.enabled
                                    lib.prefs.edit().putBoolean("eq", enabled).apply()
                                }
                                val limits = effect.bandLevelRange
                                repeat(effect.numberOfBands.toInt()) { i ->
                                    val band = i.toShort()
                                    var value by remember {
                                        mutableFloatStateOf(effect.getBandLevel(band).toFloat())
                                    }
                                    Label(
                                        "${effect.getCenterFreq(band)/1000} Hz    ${value.roundToInt()/100f} dB",
                                        13,
                                        muted,
                                    )
                                    Slider(
                                        value,
                                        { v ->
                                            value = v
                                            effect.setBandLevel(band, v.toInt().toShort())
                                        },
                                        enabled = enabled,
                                        valueRange = limits[0].toFloat()..limits[1].toFloat(),
                                        onValueChangeFinished = {
                                            lib.prefs.edit().putInt("band$i", value.toInt()).apply()
                                        },
                                    )
                                }
                            } }
                        }
                    }
                }
            }
    }
}

@Composable
private fun SheetBody(nav: Navigation, song: Song?, content: @Composable ColumnScope.() -> Unit) {
    val shelf = nav.library.shelf
    val addOnline = nav.sheet == "add" && nav.library.signedIn && song != null &&
        song.hash.isNotEmpty() && !song.cloud && song.local.isEmpty()
    Refreshable(addOnline && shelf.loading, shelf::refresh, enabled = addOnline && !shelf.loading) {
        Column(
            Modifier.fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 30.dp),
            content = content,
        )
    }
}

@Composable
fun LibraryDialog(nav: Navigation) {
    val lib = nav.library
    val action = nav.dialog
    var name by remember { mutableStateOf("") }
    val title =
        when (action) {
            "new" -> "新建本机歌单"
            "queueClear" -> "清空播放队列并停止播放？"
            "logout" -> "退出酷狗账号？"
            "history" -> "清空本机播放历史？"
            else -> "删除「${nav.page?.title}」？"
        }
    val valid = name.trim().isNotEmpty() && !lib.playlists.contains(name.trim())
    AlertDialog(
        onDismissRequest = { nav.dialog = "" },
        title = { Text(title) },
        text = {
            if (action == "new")
                OutlinedTextField(
                    name,
                    { name = it.take(40) },
                    label = { Text("歌单名称") },
                    singleLine = true,
                    isError = name.isNotBlank() && !valid,
                )
            else Text(if (action == "logout") "此设备的登录信息会被清除。" else "此操作不会删除原始音乐文件。")
        },
        confirmButton = {
            TextButton(
                enabled = action != "new" || valid,
                onClick = {
                    when (action) {
                        "new" -> {
                            lib.changePlaylist(name.trim(), nav.addSongs.ifEmpty { listOfNotNull(nav.actionSong) })
                            nav.selection.clear()
                        }
                        "queueClear" -> {
                            nav.p.clearQueue()
                            nav.full = false
                        }
                        "logout" -> nav.p.logout()
                        "history" -> {
                            lib.history = emptyList()
                            lib.save("history", emptyList())
                        }
                        "delete" -> {
                            lib.changePlaylist(nav.page!!.id, null)
                            nav.back()
                        }
                    }
                    nav.dialog = ""
                },
            ) {
                Text("确定")
            }
        },
        dismissButton = { TextButton(onClick = { nav.dialog = "" }) { Text("取消") } },
    )
}
