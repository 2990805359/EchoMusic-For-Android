package com.hoowhoami.echomusic.mobile

import android.content.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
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
                        if (lib.avatar.isBlank()) Glyph("user-circle", 42, tint)
                        else Cover(lib.avatar, 42, 21)
                        Spacer(Modifier.width(10.dp))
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
                        if (shelf.loading)
                            CircularProgressIndicator(
                                Modifier.padding(12.dp).size(21.dp),
                                color = tint,
                                strokeWidth = 2.dp,
                            )
                        else Action("refresh", "刷新歌单") { shelf.refresh() }
                    }
                    Action("settings", "设置") { nav.go("设置", "settings") }
                }
                if (!loggedIn) {
                    Option("user-circle", "登录酷狗", "手机号或扫码登录") { nav.go("登录酷狗", "login") }
                    Option("history", "播放历史", "${lib.history.size} 首") { nav.go("播放历史", "history") }
                    Option("folder", "本地音乐", "${lib.local.size} 首") { nav.go("本地音乐", "local") }
                    Option("cloud", "音乐云盘") { nav.go("登录酷狗", "login") }
                    Option("download", "导入歌单", "本机 / 跨平台") { nav.go("导入歌单", "import") }
                } else {
                    if (creating) NewAccountPlaylist(nav) { creating = false }
                    Horizontal {
                        Pill("播放历史", "history") { nav.go("播放历史", "history") }
                        Pill("音乐云盘", "cloud") { nav.go("音乐云盘", "cloud") }
                        Pill("本地音乐", "folder") { nav.go("本地音乐", "local") }
                        Pill("导入歌单", "download") { nav.go("导入歌单", "import") }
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
                    if (rows.isNotEmpty() && (filter == "全部" || filter == name)) {
                        item { Heading("${group.label} · ${rows.size}") }
                        items(rows, key = { "${it.entry.kind}:${it.entry.id}" }) {
                            EntryRow(nav, it.entry)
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
                    Heading("本机歌单", "新建") {
                        nav.actionSong = null
                        nav.dialog = "new"
                    }
                }
                items(lib.playlists) { name ->
                    val songs = remember(name, lib.revision) { lib.localPlaylist(name) }
                    EntryRow(
                        nav,
                        Entry(
                            name,
                            "playlistLocal",
                            name,
                            "${songs.size} 首",
                            songs.firstOrNull()?.cover.orEmpty(),
                        ),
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
        "search" -> Search(nav)
        "login" -> Login(nav)
        "recognize" -> Recognize(nav)
        "import" -> ImportList(nav)
        "settings" -> Settings(nav)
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
        "history",
        "local",
        "playlistLocal" -> {
            val songs =
                when (e.kind) {
                    "history" -> lib.history
                    "local" -> lib.local
                    else -> remember(e, lib.revision) { lib.localPlaylist(e.id) }
                }
            LazyColumn(Modifier.fillMaxSize()) {
                if (e.kind == "local")
                    item {
                        Option(
                            "music-plus",
                            if (nav.importing) "正在导入…" else "从设备导入音乐",
                            "可多选",
                            nav.pickMusic,
                        )
                    }
                if (songs.isEmpty())
                    item {
                        Label(
                            when (e.kind) {
                                "local" -> "选择音频文件后，音乐会保留在原位置。"
                                "playlistLocal" -> "从歌曲菜单选择「添加到歌单」。"
                                else -> "还没有听过的歌曲"
                            },
                            14,
                            muted,
                            modifier = Modifier.padding(vertical = 22.dp),
                            lines = 3,
                        )
                    }
                else {
                    item { Heading("共 ${songs.size} 首", "播放全部") { nav.play(songs) } }
                    tracks(nav, songs)
                    if (e.kind == "history")
                        item { Option("trash", "清空播放历史") { nav.dialog = "history" } }
                }
            }
        }
        else -> Catalogue(nav, e)
    }
}

@Composable
fun Settings(nav: Navigation) {
    val lib = nav.library
    val p = nav.p
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Option(
            "puzzle",
            "插件管理",
            if (p.plugins.safe) "安全模式" else "已安装 ${p.plugins.installed.size}",
        ) {
            nav.go("插件管理", "extensions")
        }
        val pages = LocalPages.current
        Heading("缓存管理")
        Label("页面缓存上限 · 当前账号，按数据大小计算", 13, muted)
        Horizontal {
            listOf(4, 8, 16, 32, 64).forEach { mb ->
                Pill("$mb MB", active = pages.limitMb == mb) { pages.resize(mb) }
            }
        }
        Option("trash", "清除页面缓存", "%.2f MB".format(pages.used / 1048576.0)) {
            pages.clear()
            p.message = "已清除页面缓存"
        }
        Label("退出应用后释放，不影响下载、歌单和搜索历史", 12, muted)
        Heading("外观")
        Option("playlist", "隐藏默认歌单", if (lib.hideDefault) "开" else "关") {
            lib.hideDefault = !lib.hideDefault
            lib.saveSettings()
        }
        Horizontal {
            listOf("跟随系统", "浅色", "深色").forEachIndexed { i, title ->
                Pill(title, active = lib.theme == i) {
                    lib.theme = i
                    lib.saveSettings()
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            accents.forEachIndexed { i, c ->
                Box(
                    Modifier.size(43.dp).clip(CircleShape).background(c).clickable {
                        lib.accent = i
                        lib.saveSettings()
                    },
                    Alignment.Center,
                ) {
                    if (lib.accent == i) Glyph("check", 22, Color.White, "已选中")
                }
            }
        }
        Heading("播放设置")
        Label("点击歌曲时", 15)
        Horizontal {
            listOf("切换到所在列表", "只插入这一首").forEachIndexed { i, title ->
                Pill(title, active = lib.insertSingle == (i == 1)) {
                    lib.insertSingle = i == 1
                    lib.saveSettings()
                }
            }
        }
        Label(if (lib.insertSingle) "立即播放所选歌曲，结束后继续原队列。" else "用歌曲所在的完整列表替换临时队列。", 12, muted, lines = 2)
        Option("headphones", "原始音频线路", if (p.compatibility) "兼容 HTTP" else "仅 HTTPS") {
            if (p.compatibility) p.enableCompatibility(false) else p.offerCompatibility = true
        }
        Option("wave-sine", "曲首曲尾淡入淡出", if (p.fade) "开启" else "关闭") { p.useFade(!p.fade) }
        Label("在线音质", 15)
        Horizontal {
            listOf("128" to "标准", "320" to "高品", "flac" to "无损", "high" to "Hi-Res").forEach {
                (q, t) ->
                Pill(t, active = lib.quality == q) {
                    lib.quality = q
                    lib.saveSettings()
                }
            }
        }
        Label("下次加载歌曲时生效，可用音质取决于账号权限。", 12, muted, lines = 2)
        Option("player-play", "播放速度", "${p.speed}×") { nav.sheet = "speed" }
        Option("repeat", "播放模式", modes[p.mode]) { nav.sheet = "mode" }
        Option("wave-sine", "播放音效", "低音 / 响度 / 均衡器") {
            p.equalizer()
            if (p.eq != null || p.enhancements.available) nav.sheet = "eq"
        }
        Option("language", "歌词设置") { nav.sheet = "lyrics" }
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
        Heading("关于")
        Label("EchoMusic · Android 0.1.11", 15, bold = true)
        Label(
            "基于 hoowhoami/EchoMusic 的非官方原生移植。在线服务来自酷狗，内容和权限以平台为准。",
            13,
            muted,
            lines = 4,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        Option("info-circle", "开源协议", "GPL v3") { nav.go("GNU GPL v3", "about") }
        Option("list-details", "第三方声明") { nav.go("第三方声明", "licenses") }
        if (lib.signedIn) Option("logout", "退出登录", lib.username) { nav.dialog = "logout" }
    }
}

@Composable
fun Comments(nav: Navigation, e: Entry) {
    var page by androidx.compose.runtime.saveable.rememberSaveable(e) { mutableIntStateOf(1) }
    val requestedPage = page
    val result =
        remote(e, requestedPage, revision = nav.retry) {
            val args = obj("mixsongid" to e.id, "page" to requestedPage, "pagesize" to 30)
            if (e.kind == "comments") nav.library.api.call("comment_music", args)
            else
                nav.library.api.call(
                    "comment_floor",
                    args.put("tid", e.sub).put("special_id", e.cover),
                )
        }
    val root = result.data
    val comments =
        remember(root) {
            listOf(root, root.child("data"))
                .flatMap { d ->
                    listOf("list", "hot_list", "comments", "comment_list", "reply_list").flatMap {
                        d.optJSONArray(it).objects()
                    }
                }
                .ifEmpty { root.rows() }
                .distinctBy { it.text("id", "tid", "content") }
        }
    Refreshable(result) {
        key(page) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (comments.isEmpty()) item { Status(result, "暂无评论") { nav.retry++ } }
                items(comments) { r ->
                    val id = r.text("tid", "id", "comment_id")
                    val replies = r.text("reply_count", "reply_num", "replycount")
                    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                        Label(
                            r.text("user_name", "nickname", "username")
                                .ifEmpty { r.child("user_info").text("nickname", "name") }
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
                                            e.id,
                                            id,
                                            r.text("special_id", "childrenid"),
                                        )
                                    )
                                }
                        }
                    }
                    HorizontalDivider(color = tile)
                }
                item {
                    Horizontal {
                        if (page > 1) Pill("上一页") { page-- }
                        if (comments.size >= 30) Pill("下一页") { page++ }
                    }
                }
            }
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
fun ImportList(nav: Navigation) {
    var input by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val lib = nav.library
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Label(
            "酷狗、EchoMusic 链接或全局 ID 可导入本机。网易云、QQ 音乐、酷我、汽水、Spotify 和 Apple Music 请粘贴完整歌单链接，由酷狗匹配。",
            14,
            muted,
            lines = 5,
        )
        OutlinedTextField(
            input,
            { input = it.take(2048) },
            label = { Text("歌单链接或全局 ID") },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 3,
        )
        val platform = platformName(input)
        ExternalImport(nav, platform, input)
        if (platform == null) {
        OutlinedTextField(
            title,
            { title = it.take(40) },
            label = { Text("新歌单名称") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(
            enabled = !loading && title.isNotBlank() && input.isNotBlank(),
            onClick = {
                val name = title.trim()
                val id = playlistId(input)
                when {
                    name in lib.playlists -> result = "已有同名歌单，请更换名称"
                    id == null -> result = "无法识别歌单，请检查链接或输入全局 ID"
                    else ->
                        scope.launch {
                            loading = true
                            try {
                                val songs =
                                    lib.api.playlist(id) { count -> result = "正在读取，已找到 $count 首" }
                                ensureActive()
                                if (songs.isEmpty()) result = "歌单为空或暂不可访问"
                                else {
                                    lib.changePlaylist(name, songs)
                                    nav.back()
                                    nav.go(name, "playlistLocal", name)
                                }
                            } catch (e: Exception) {
                                result = e.readable()
                            } finally {
                                loading = false
                            }
                        }
                }
            },
        ) {
            Text(if (loading) "导入中…" else "导入到本机")
        }
        Label(result, 14, muted, lines = 3)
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
