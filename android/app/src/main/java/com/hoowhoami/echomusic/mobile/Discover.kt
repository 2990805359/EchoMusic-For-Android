package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*
import java.time.LocalDateTime
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

fun Throwable.readable(): String =
    when (this) {
        is MusicError -> message.orEmpty()
        is TimeoutCancellationException -> "请求超时，请重试"
        else -> "暂时无法加载，请检查网络后重试"
    }

@Composable
fun remote(vararg keys: Any?, cache: Boolean = true, revision: Int = 0, block: suspend () -> JSONObject): Remote<JSONObject> =
    key(keys.toList()) {
        val scope = rememberCoroutineScope()
        val pages = LocalPages.current
        val state = remember(pages) {
            if (cache) pages.json(keys.toList(), block) else Remote(scope, JSONObject()) { block() }
        }
        val initialRevision = remember { revision }
        LaunchedEffect(revision) { if (revision != initialRevision) state.refresh() }
        state
    }

@Composable
fun Status(r: Remote<*>, empty: String = "暂时没有内容", retry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (r.loading)
            CircularProgressIndicator(Modifier.size(26.dp), color = tint, strokeWidth = 2.dp)
        else {
            Label(r.error.ifEmpty { empty }, 14, muted, lines = 3)
            Pill("重新加载", "refresh", onClick = retry)
        }
    }
}

@Composable
fun Track(nav: Navigation, original: Song, card: Boolean = false,
    drag: PlaylistDrag? = null, rows: List<Song> = emptyList(), placement: Modifier = Modifier, onClick: () -> Unit) {
    val s = nav.library.displaySong(original)
    val active = nav.p.current?.id == s.id
    val selecting = nav.selection.isNotEmpty()
    val moving = drag != null && drag.moving == s.id
    @Composable fun check() {
        Box(Modifier.width(34.dp), Alignment.CenterStart) {
            Checkbox(checked = nav.selection.any { it.id == s.id }, onCheckedChange = null,
                modifier = Modifier.scale(.86f))
        }
    }
    Row(
        placement.fillMaxWidth().zIndex(if (moving) 1f else 0f)
            .then(if (moving) Modifier.graphicsLayer {
                translationY = drag.offset(s.id)
                shadowElevation = 8.dp.toPx()
                shape = RoundedCornerShape(12.dp)
            }.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)) else Modifier)
            .alpha(if (s.missing && !selecting) .34f else 1f)
            .clip(RoundedCornerShape(12.dp))
            .background(if (nav.flashing == s.id) tint.copy(alpha = .24f) else if (card) tile else Color.Transparent)
            .combinedClickable(
                onLongClick = if (drag == null) ({ nav.toggleSelection(s) }) else null,
                onClick = {
                    if (selecting) nav.toggleSelection(s)
                    else if (s.missing) nav.p.message = if (s.missingRef.isNotEmpty()) "本地没有此歌曲音源" else "此歌曲暂无可用音源"
                    else onClick()
                },
            )
            .padding(start = if (card) 10.dp else 2.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting && drag != null) check()
        Cover(s.cover, 46, 8)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) { Glyph("wave-sine", 18, tint); Spacer(Modifier.width(5.dp)) }
                Label(
                    s.title,
                    15,
                    if (active) tint else ink,
                    true,
                    Modifier.weight(1f, fill = false),
                )
                @Composable
                fun badge(text: String, color: Color) {
                    Label(
                        text,
                        9,
                        color,
                        true,
                        Modifier.padding(start = 5.dp)
                            .border(.6.dp, color.copy(.45f), RoundedCornerShape(3.dp))
                            .padding(horizontal = 3.dp),
                    )
                }
                if (s.missing) badge("无音源", muted)
                else if (s.local.isNotEmpty()) badge("本地", tint)
                else if (s.cloud) { Spacer(Modifier.width(7.dp)); Glyph("cloud", 17, tint) }
                else if (s.vip) badge("VIP", Color(0xffdc7433))
                if (s.quality.isNotEmpty()) badge(s.quality, Color(0xff2597ad))
            }
            Spacer(Modifier.height(3.dp))
            Label(s.artist + if (!card && s.album.isNotEmpty()) " · ${s.album}" else "", 12, muted)
        }
        if (!card && LocalPages.current.liked(s)) Glyph("heart-filled", 15, Color(0xffee5253))
        if (selecting) {
            if (drag != null) DragHandle(drag, s, rows) else check()
        } else if (s.missing) {
            Action("dots", "${s.title} 的更多操作", muted, 21) { nav.toggleSelection(s) }
        } else {
            if (s.local.isNotBlank() || s.cloud) PendingMatch(nav, s)
            Action("dots", "${s.title} 的更多操作", muted, 21) { nav.more(s) }
        }
    }
}

fun LazyListScope.tracks(
    nav: Navigation, songs: List<Song>, cards: Boolean = false, limit: Int = songs.size,
    drag: PlaylistDrag? = null, playList: ((Int, Long) -> Unit)? = null,
) {
    val source = nav.page?.resumeKey(nav.library.shelf.owner)
    if (source != null && songs.isNotEmpty())
        item {
            val saved =
                remember(source, songs, nav.full, nav.p.current?.id, nav.p.playing) {
                    resumePoint(nav.library.prefs.getString(source, null), songs)
                }
            if (saved != null) {
                val (pos, ms) = saved
                Option("history", "接着听 · " + songs[pos].title, time(ms)) {
                    val p = nav.p
                    if (p.collection == source && p.current?.id == songs[pos].id && p.queue == songs) {
                        nav.full = true
                        p.resume()
                    } else if (playList != null) playList(pos, ms) else nav.play(songs, pos, ms)
                }
            }
        }
    items(minOf(limit, songs.size), key = if (drag == null) null else { i -> songs[i].id }) { i ->
        val placement = if (drag == null || drag.moving == songs[i].id || nav.reduced) Modifier
            else Modifier.animateItem(fadeInSpec = null, placementSpec = androidx.compose.animation.core.spring(
                dampingRatio = 1f, stiffness = 420f), fadeOutSpec = null)
        Track(nav, songs[i], cards, drag, songs, placement) {
            if (!nav.library.insertSingle && playList != null) playList(i, 0L)
            else nav.playTrack(songs, i)
        }
        if (cards) Spacer(Modifier.height(7.dp))
    }
}

@Composable
fun PlaylistCover(nav: Navigation, e: Entry, size: Int) {
    Box {
        Cover(e.cover, size, if (e.kind == "artist") size / 2 else 10)
        if (e.kind in setOf("mine", "playlist", "playlistLocal")) {
            val current = nav.isSource(e)
            Box(Modifier.align(Alignment.BottomEnd).padding(3.dp)
                .background(Color.Black.copy(.48f), CircleShape)
                .padding(3.dp), Alignment.Center) {
                if (current) Row(Modifier.size(15.dp), Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    repeat(2) { Spacer(Modifier.size(3.dp, 11.dp).background(Color.White, RoundedCornerShape(1.dp))) }
                } else Glyph("player-play-filled", 15, Color.White)
            }
        }
    }
}

internal fun Navigation.isSource(e: Entry) = p.current != null && p.collection != null &&
    p.collection == e.resumeKey(library.shelf.owner)

@Composable
fun EntryRow(nav: Navigation, e: Entry, longPress: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onLongClick = longPress, onClick = { nav.open(e) })
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaylistCover(nav, e, 53)
        Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
            Label(e.title, 15, bold = true)
            if (e.sub.isNotBlank()) Label(e.sub, 12, muted)
        }
        Glyph("chevron-right", 18, muted)
    }
}

@Composable
fun SearchBar(nav: Navigation) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .clip(RoundedCornerShape(13.dp))
                .background(tile)
                .clickable { nav.go("搜索", "search") }
                .height(45.dp)
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph("search", 19, muted)
            Label("搜索音乐、歌手、专辑", 14, muted, modifier = Modifier.padding(start = 8.dp))
        }
        Action("microphone", "听歌识曲") { nav.go("听歌识曲", "recognize") }
        RewardButton(nav)
        Action("settings", "设置") { nav.go("设置", "settings") }
    }
}

@Composable
fun Shortcut(
    title: String,
    subtitle: String,
    text: String,
    color: Color,
    modifier: Modifier,
    click: () -> Unit,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tile)
            .clickable(onClick = click)
            .padding(horizontal = 11.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(43.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Brush.linearGradient(listOf(color, lerp(color, Color.White, .28f)))),
            Alignment.Center,
        ) {
            Label(text, if (text == "TOP") 15 else 20, Color.White, true)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Label(title, 15, bold = true)
            Label(subtitle, 11, muted)
        }
    }
}

@Composable
fun Horizontal(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

internal const val HI_RES_CATEGORY = "11292"
private val homePlaylists = listOf(Entry("推荐歌单", "playlists", "0"), Entry("Hi-Res 歌单", "playlists", HI_RES_CATEGORY))

@Composable
private fun PlaylistHeading(selected: Entry, select: (Entry) -> Unit, more: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Row(Modifier.clickable { open = true }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Label(selected.title, 18, bold = true)
                Glyph("chevron-down", 18, muted, "切换歌单")
            }
            DropdownMenu(open, { open = false }) {
                homePlaylists.forEach { entry ->
                    DropdownMenuItem({ Label(entry.title, color = if (entry == selected) tint else ink) },
                        { open = false; select(entry) })
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Pill("更多", active = true, onClick = more)
    }
}

@Composable
fun Home(nav: Navigation) {
    val lib = nav.library
    val now = LocalDateTime.now()
    val greeting =
        when (now.hour) {
            in 0..5 -> "凌晨好"
            in 6..8 -> "早上好"
            in 9..11 -> "上午好"
            in 12..13 -> "中午好"
            in 14..17 -> "下午好"
            else -> "晚上好"
        }
    val pages = LocalPages.current
    var tag by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableIntStateOf(0) }
    val initial = remember(pages) { pages.initial }
    val groups =
        remember(initial.data) { initial.data.child("data").optJSONArray("tag_info").objects() }
    val tags = groups.getOrNull(group)?.optJSONArray("child").objects()
    val picks = remember(pages, tag) { pages.style(tag) }
    LaunchedEffect(tag) { Diagnostics.record("风格推荐 group=$group tag=$tag") }
    val songs = remember(picks.data) { picks.data.tracks() }
    var category by rememberSaveable { mutableStateOf("0") }
    val selected = homePlaylists.first { it.id == category }
    val playlists = rememberResults(nav, selected)
    val requests = listOf(initial, picks, playlists).distinct()
    LaunchedEffect(lib.shelf) {
        withFrameNanos { }
        nav.homeReady = lib.shelf
    }
    fun refresh() = requests.forEach { it.refresh() }

    val state = rememberLazyListState()
    Reselect(nav, state) { refresh() }
    val lists = playlists.data.entries
    Refreshable(*requests.toTypedArray()) {
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 20.dp)) {
            item { SearchBar(nav) }
            item {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(if (lib.signedIn) "Hi, ${lib.username.trim()}" else greeting, 26, bold = true, modifier = Modifier.weight(1f))
                    if (lib.signedIn) VipBadge(lib)
                }
                Label(if (lib.signedIn) "$greeting，愿你有个好心情 ~" else "由此开启好心情 ~", 14, muted, modifier = Modifier.padding(top = 5.dp, bottom = 22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Shortcut("每日推荐", "为你量身定制", now.dayOfMonth.toString(), tint, Modifier.weight(1f)) {
                        nav.go("每日推荐", "daily")
                    }
                    Shortcut("排行榜", "实时热门趋势", "TOP", Color(0xff44baf2), Modifier.weight(1f)) {
                        nav.go("音乐排行榜", "ranks")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            if (lib.history.isNotEmpty()) {
                item { Heading("最近播放", "全部") { nav.go("播放历史", "history") } }
                tracks(nav, lib.history, limit = 3)
            }
            item {
                if (lib.displayedLists.isNotEmpty()) {
                    Heading("我的歌单", "全部") { nav.tab = 2 }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(lib.displayedLists) { list ->
                            val entry = list.entry
                            Column(
                                Modifier.width(90.dp).clip(RoundedCornerShape(10.dp)).clickable {
                                    nav.open(entry)
                                }
                            ) {
                                PlaylistCover(nav, entry, 90)
                                Label(
                                    entry.title,
                                    13,
                                    bold = true,
                                    modifier = Modifier.padding(top = 5.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                PlaylistHeading(selected, { category = it.id }) { nav.open(selected) }
                if (lists.isEmpty()) Status(playlists) { playlists.refresh() }
                else key(category) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(lists.take(12)) { entry ->
                            Column(Modifier.width(132.dp).clickable { nav.open(entry) }) {
                                Cover(entry.cover, 132, 12)
                                Label(
                                    entry.title,
                                    13,
                                    modifier = Modifier.padding(top = 7.dp),
                                    lines = 2,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Heading("风格推荐", if (songs.isEmpty()) "" else "播放全部") { nav.play(songs) }
                if (groups.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(tile)
                            .padding(4.dp)
                    ) {
                        groups.forEachIndexed { i, g ->
                            Box(
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (group == i) tint.copy(.12f) else Color.Transparent)
                                    .clickable {
                                        group = i
                                        tag = g.optJSONArray("child").objects().firstOrNull()?.text("id").orEmpty()
                                    }
                                    .padding(vertical = 9.dp),
                                Alignment.Center,
                            ) {
                                Label(g.text("name"), 13, if (group == i) tint else muted, group == i)
                            }
                        }
                    }
                    key(group) {
                        Horizontal {
                            tags.forEach { item ->
                                val id = item.text("id")
                                Pill(
                                    item.text("name"),
                                    active = if (tag == "") item.optInt("default") == 1 else id == tag,
                                ) {
                                    tag = id
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (songs.isEmpty() && picks.loading) {
                items(10) {
                    Box(Modifier.fillMaxWidth().height(69.dp).padding(bottom = 7.dp)
                        .background(tile, RoundedCornerShape(12.dp)))
                }
            } else if (songs.isEmpty()) item { Status(picks, "暂时没有推荐歌曲", ::refresh) }
            tracks(nav, songs, cards = true)
            item {
                if (songs.isEmpty() && !picks.loading)
                    Option("folder", "本地音乐", "${lib.local.size} 首") { nav.go("本地音乐", "local") }
            }
        }
    }
}

@Composable
fun Search(nav: Navigation) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val presses = remember { MutableInteractionSource() }
    LaunchedEffect(presses) {
        presses.interactions.collect {
            if (it is PressInteraction.Release && nav.searchFor.isNotEmpty()) nav.editSearch(nav.searchText)
        }
    }
    val query = nav.searchFor
    var lastTerm by remember { mutableStateOf("") }
    var lastType by remember { mutableStateOf("song") }
    val resultsState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    LaunchedEffect(query, nav.searchType) {
        if (query.isNotBlank()) {
            lastTerm = query
            lastType = nav.searchType
        }
    }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val editingResults = query.isEmpty() && lastTerm.isNotEmpty() && !nav.full && nav.sheet.isEmpty()
    fun restoreResults() {
        keyboard?.hide()
        focusManager.clearFocus()
        nav.searchType = lastType
        nav.searchText = lastTerm
        nav.searchFor = lastTerm
    }
    androidx.activity.compose.BackHandler(editingResults) { restoreResults() }
    val type = nav.searchType
    val lib = nav.library
    val searchScope = rememberCoroutineScope()
    var resolving by remember { mutableStateOf<Job?>(null) }
    fun submit() {
        keyboard?.hide()
        resolving?.cancel()
        val input = nav.searchText
        val url = shareUrl(input)
        if (url == null) {
            nav.search(input)
            return
        }
        focusManager.clearFocus()
        resolving = searchScope.launch {
            nav.p.message = "正在解析酷狗分享…"
            try {
                val target = resolveShare(url)
                val song = if (target.kind == "song") lib.api.sharedSong(target) else null
                ensureActive()
                if (nav.searchText != input) return@launch
                nav.p.message = ""
                when (target.kind) {
                    "song" -> {
                        nav.p.play(listOf(checkNotNull(song)), autoplay = lib.prefs.getBoolean("shareAuto", false))
                        nav.lyrics = false
                        nav.full = true
                    }
                    "artist" -> nav.go("歌手", "artist", target.id)
                    "playlist" -> {
                        val entry = runCatching {
                            lib.api.call("playlist_detail", obj("ids" to target.id))
                                .optJSONArray("data")?.optJSONObject(0)?.entry("playlist")
                        }.getOrNull()
                        ensureActive()
                        if (nav.searchText == input) nav.open(entry?.copy(id = target.id) ?: Entry("酷狗歌单", "playlist", target.id))
                    }
                }
            } catch (e: Exception) {
                ensureActive()
                nav.p.message = "无法解析此酷狗链接，请检查链接或网络"
            }
        }
    }
    LaunchedEffect(Unit) { if (query.isBlank()) focus.requestFocus() }
    Row(Modifier.fillMaxWidth().height(63.dp), verticalAlignment = Alignment.CenterVertically) {
        Action("arrow-left", "返回") { nav.back() }
        Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(tile).padding(12.dp)) {
            if (nav.searchText.isEmpty()) Label("搜索歌曲、歌手或歌单", 14, muted)
            BasicTextField(
                nav.searchText,
                nav::editSearch,
                Modifier.fillMaxWidth().focusRequester(focus),
                interactionSource = presses,
                singleLine = true,
                textStyle = TextStyle(color = ink, fontSize = 16.sp),
                cursorBrush = SolidColor(tint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
            )
        }
        if (nav.searchText.isNotEmpty())
            Action("x", "清空搜索") {
                nav.editSearch("")
                focus.requestFocus()
            }
        Action("search", "搜索", tint) { submit() }
    }
    val types =
        linkedMapOf(
            "song" to "单曲",
            "author" to "歌手",
            "album" to "专辑",
            "special" to "歌单",
            "book" to "有声",
            "mv" to "MV",
            "local" to "本地",
        )
    Horizontal {
        types.forEach { (key, name) ->
            Pill(name, active = type == key) {
                nav.selection.clear()
                nav.searchType = key
            }
        }
    }
    val draft = nav.searchText.trim()
    if (draft.isNotEmpty() && query.isEmpty()) {
        val local = type == "local"
        key(draft, local) {
            val hints by produceState(emptyList<String>(), draft, local) {
                if (local || shareUrl(draft) != null) return@produceState
                delay(220)
                try {
                    val matches = lib.api.call("search_suggest", obj("keywords" to draft)).suggestions()
                    ensureActive()
                    if (nav.searchText.trim() == draft) value = matches
                } catch (e: Exception) {
                    ensureActive() // Keep history and direct search usable when offline.
                }
            }
            val fallback = if (local) lib.local.map { it.title } else lib.searches
            val words = (listOf(draft) + hints.filter { it.contains(draft, true) } +
                fallback.filter { it.contains(draft, true) } + hints).distinctBy { it.lowercase() }.take(12)
            LazyColumn(Modifier.fillMaxSize()) {
                items(words) { word ->
                    Row(Modifier.fillMaxWidth().clickable {
                        if (word == draft) submit() else nav.search(word)
                        keyboard?.hide()
                    }.heightIn(min = 54.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Glyph("search", 18, muted)
                        Label(word, 16, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                        Box(Modifier.rotate(-45f)) {
                            Action("arrow-up", "填入$word", muted, 19) {
                                nav.editSearch(word)
                                focus.requestFocus()
                                keyboard?.show()
                            }
                        }
                    }
                    HorizontalDivider(color = tile)
                }
            }
        }
    } else if (draft.isBlank()) {
        val hot = remote("hot") { lib.api.call("search_hot") }
        Refreshable(hot) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (lib.searches.isNotEmpty()) {
                    Heading("搜索历史", "清空") { lib.search("") }
                    Horizontal {
                        lib.searches.forEach { s ->
                            Pill(s) {
                                nav.search(s)
                                keyboard?.hide()
                            }
                        }
                    }
                }
                val words =
                    hot.data
                        .rows()
                        .flatMap { it.optJSONArray("keywords").objects() }
                        .map { it.text("keyword") }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(15)
                if (words.isNotEmpty()) {
                    Heading("热门搜索")
                    Horizontal {
                        words.forEach { w ->
                            Pill(w) {
                                nav.search(w)
                                keyboard?.hide()
                            }
                        }
                    }
                }
                Heading("本地音乐")
                Option("folder", "浏览本地音乐", "${lib.local.size} 首") { nav.go("本地音乐", "local") }
            }
        }
    } else resultsState.SaveableStateProvider("$type/$query") {
        if (type == "local") {
            val songs = (lib.local + lib.history).distinctBy { it.id }.filter {
                "${it.title} ${it.artist} ${it.album}".contains(query, ignoreCase = true)
            }
            LazyColumn {
                tracks(nav, songs)
                if (songs.isEmpty()) item { Label("没有匹配的本地记录", 14, muted) }
            }
        } else Catalogue(nav, Entry(query, "result", type))
    }
}

@Composable
internal fun rememberResults(nav: Navigation, e: Entry): Remote<PagedResults> {
    val pages = LocalPages.current
    val result = remember(pages, e) { pages.results(e) }
    val revision = remember(result) { nav.retry }
    LaunchedEffect(result, nav.retry) {
        if (revision != nav.retry) result.refresh(restart = true)
    }
    return result
}

@Composable
internal fun BoxScope.LocateButton(state: LazyListState, queue: Boolean = false, click: () -> Unit) {
    var visible by remember(state) { mutableStateOf(true) }
    LaunchedEffect(state, state.isScrollInProgress) {
        visible = true
        if (!state.isScrollInProgress) {
            delay(2500)
            visible = false
        }
    }
    if (!visible) return
    Surface(Modifier.align(Alignment.BottomEnd).padding(end = if (queue) 69.dp else 53.dp, bottom = if (queue) 50.dp else 32.dp),
        shape = CircleShape, shadowElevation = 5.dp, tonalElevation = 3.dp) {
        Action("disc", "定位当前", tint, 21, touch = 34, onClick = click)
    }
}

internal fun List<Song>.playingIndex(current: Song?): Int {
    if (current == null) return -1
    val exact = indexOfFirst { it.id == current.id }
    return if (exact >= 0) exact else indexOfFirst { it.matchesLiked(current) }
}

@Composable
internal fun PagedList(
    nav: Navigation,
    e: Entry,
    result: Remote<PagedResults>,
    state: LazyListState = rememberLazyListState(),
    columns: Int = 1,
    allowRefresh: Boolean = true,
    content: LazyListScope.() -> Unit,
) {
    val data = result.data
    if (nav.page == null) Reselect(nav, state) { result.refresh() }
    val feed = nav.p.feed?.takeIf { it.entry == e && it.shelf === nav.library.shelf }
    fun next() = result.append { nav.p.loadNext(e, data) }
    LaunchedEffect(feed, data) {
        if (feed != null && data.offset > feed.data.offset) withContext(Dispatchers.Main.immediate) {
            nav.p.acceptPage(feed, data)
        }
    }
    LaunchedEffect(result, data, result.loading, result.error) {
        if (data.more && !result.loading && result.error.isEmpty()) {
            snapshotFlow {
                val layout = state.layoutInfo
                val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
                layout.totalItemsCount >= (data.count + columns - 1) / columns && last >= 0 && last >= layout.totalItemsCount - 7
            }.first { it }
            next()
        }
    }
    Refreshable(result, enabled = allowRefresh) {
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 16.dp)) {
            content()
            if (data.more) item(key = "pageFooter") {
                if (result.appending) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (result.error.isNotEmpty())
                    Option("refresh", "加载失败，点击重试", action = ::next)
                else Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
fun Catalogue(nav: Navigation, e: Entry) {
    if (e.kind == "artist") {
        ArtistPage(nav, e)
        return
    }
    val result = rememberResults(nav, e)
    if (e.kind == "mine" || e.kind == "playlist") {
        PlaylistTracks(nav, e, result)
        return
    }
    val data = result.data
    Column(Modifier.fillMaxSize()) {
        if (e.kind == "cloud" && nav.library.signedIn) {
            if (nav.importing) Label(nav.scanProgress.ifBlank { "处理中…" }, 13, muted, lines = 2)
            data.space?.let { space ->
                val context = LocalContext.current
                fun size(n: Long) = android.text.format.Formatter.formatFileSize(context, n)
                val used = space.used?.let { "已用 ${size(it)} · " }.orEmpty()
                Label("${used}总容量 ${size(space.capacity)}", 13, muted, modifier = Modifier.padding(vertical = 6.dp))
                space.used?.let { bytes ->
                    LinearProgressIndicator(progress = { bytes.toFloat() / space.capacity }, modifier = Modifier.fillMaxWidth(), color = tint)
                }
            }
        }
        PagedList(nav, e, result) {
            if (e.kind == "album") item { AccountActions(nav, e) }
            if (e.cover.isNotBlank()) item {
                Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(e.cover, 92, 14)
                    Column(Modifier.padding(start = 16.dp)) {
                        Label(e.title, 18, bold = true, lines = 2)
                        Label(e.sub, 13, muted, lines = 2)
                    }
                }
            }
            if (data.songs.isNotEmpty())
                item { Heading("单曲", "播放全部") { nav.play(data.songs, source = e, data = data) } }
            if (data.count == 0) item {
                Status(result, if (e.kind == "result") "没有匹配的结果" else "暂无内容") { result.refresh() }
                if (!nav.library.signedIn && e.kind in listOf("fm", "daily", "cloud"))
                    Option("login", "登录酷狗") { nav.go("登录酷狗", "login") }
            }
            if (e.kind == "rank") itemsIndexed(data.songs) { index, song ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label((index + 1).toString(), 16, if (index < 3) tint else muted, true, Modifier.width(36.dp))
                    Track(nav, song) {
                        if (nav.library.insertSingle) nav.playTrack(data.songs, index)
                        else nav.play(data.songs, index, 0L, e, data)
                    }
                }
            } else tracks(nav, data.songs) { i, ms -> nav.play(data.songs, i, ms, e, data) }
            items(data.entries) { EntryRow(nav, it) }
        }
    }
}

@Composable
internal fun PlaylistTracks(nav: Navigation, e: Entry, status: Remote<PagedResults>? = null) {
    val lib = nav.library
    val pages = LocalPages.current
    val local = status == null
    val account = lib.shelf.lists.find { it.entry.kind == e.kind && it.entry.id == e.id }
    val own = account?.group == ShelfGroup.OWN
    val order = remember(e, lib.shelf, own) { PlaylistOrder(lib, e, own) }
    val scope = rememberCoroutineScope()
    val state = rememberLazyListState()
    val raw = status?.data?.songs ?: remember(e, lib.revision) { lib.localPlaylist(e.id) }
    val songs by remember(raw, order) { derivedStateOf { order.apply(pages.visibleTracks(e, raw)) } }
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    fun updateQuery(value: String) {
        if (query != value) nav.selection.clear()
        query = value
    }
    fun closeSearch() { updateQuery(""); search = false }
    androidx.activity.compose.BackHandler(search && nav.selection.isEmpty() && !nav.full) { closeSearch() }
    val partial = status != null && (status.data.more || (status.data.total ?: 0) > status.data.offset)
    val selecting = nav.selection.isNotEmpty()
    val manual = order.mode == PlaylistSort.MANUAL && selecting && query.isBlank()
    val drag = remember(order, state) { PlaylistDrag(state, order) }
    val density = LocalDensity.current.density
    LaunchedEffect(drag, drag.moving) { if (drag.moving != null) drag.scroll(density) }
    DisposableEffect(raw, manual) { onDispose { drag.finish(false) } }
    fun filteredRows(rows: List<Song>): List<Song> {
        val q = query.trim()
        return if (q.isEmpty()) rows else rows.filter {
            it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
        }
    }
    val filtered = remember(songs, query) { filteredRows(songs) }

    val visible = drag.preview ?: filtered

    // Search, sort and batch actions share one expansion of the paged response.
    suspend fun complete(): List<Song>? {
        if (status == null) return order.apply(lib.localPlaylist(e.id))
        fun incomplete() = status.data.more || (status.data.total ?: 0) > status.data.offset
        snapshotFlow { status.loading }.first { !it }
        if (incomplete()) {
            status.append {
                val expected = data.total
                withContext(Dispatchers.Default) {
                    val all = lib.api.playlist(e.id, e.kind == "mine", expected) { loaded = it }
                    PagedResults(songs = all, total = all.size, offset = all.size,
                        bytes = all.encode().toByteArray().size.toLong())
                }
            }
            snapshotFlow { status.loading }.first { !it }
        }
        if (incomplete() || status.error.isNotEmpty() && status.data.songs.isEmpty()) {
            nav.p.message = "未能读取完整歌单，请重试"
            return null
        }
        return order.apply(pages.visibleTracks(e, status.data.songs))
    }

    SideEffect {
        drag.ready = !partial
        drag.onBlocked = {
            nav.p.message = if (status?.loading == true) "歌单加载中，稍后即可拖动" else "正在重新加载完整歌单"
            if (status != null && !status.loading) scope.launch { complete() }
        }
    }

    // If the server begins with the oldest page, include the newest page before finalising the order.
    val oldestFirst = own && raw.size > 1 && (raw.first().addedAt < raw.last().addedAt ||
        raw.first().addedAt == 0L && (raw.first().file.toLongOrNull() ?: 0) < (raw.last().file.toLongOrNull() ?: 0))
    val expand = search || order.needsAll || order.mode == PlaylistSort.MANUAL || oldestFirst
    LaunchedEffect(status, partial, expand, status?.refreshing) {
        if (partial && expand && !status.refreshing) complete()
    }
    DisposableEffect(status, order) {
        if (status != null) pages.activePlaylist = e to status
        nav.selectPlaylist = {
            scope.launch {
                nav.selectingAll = true
                try {
                    val originalQuery = query
                    val all = complete() ?: return@launch
                    if (query == originalQuery) nav.selectAll(filteredRows(all))
                } finally { nav.selectingAll = false }
            }
        }
        onDispose {
            if (pages.activePlaylist?.second === status) pages.activePlaylist = null
            nav.selectPlaylist = null
        }
    }
    SortSheet(nav, order, state)
    var downloads by remember { mutableStateOf(emptyList<Song>()) }
    LaunchedEffect(nav.clearDownloads) {
        if (nav.clearDownloads) {
            try {
                val all = complete() ?: return@LaunchedEffect
                downloads = playlistDownloads(lib.local, all)
                if (downloads.isEmpty()) nav.p.message = "此歌单没有已下载的文件"
            } finally { nav.clearDownloads = false }
        }
    }
    if (downloads.isNotEmpty()) {
        val files = downloads
        ConfirmAction("清空下载文件", "永久删除本应用下载的 ${files.size} 个文件？歌单中的歌曲会保留，其他歌单共用的下载也会失效。",
            { downloads = emptyList() }) { nav.libraryScope.launch { nav.deleteDownloads(files) } }
    }
    fun play(rows: List<Song>, selected: Song? = null, ms: Long = 0L) {
        val playable = rows.filterNot { it.missing }
        val index = if (selected == null) 0 else playable.indexOfFirst { it.id == selected.id }
        when {
            playable.isEmpty() -> nav.p.message = if (local) "本地没有此歌曲音源" else "暂无可播放的歌曲"
            index < 0 -> nav.p.message = "该歌曲已不在歌单中"
            else -> nav.play(playable, index, ms)
        }
    }
    val count = if (partial) status.data.total else songs.size
    val cover = if (local) lib.playlistCover(e.id) else account?.entry?.cover ?: e.cover
    val intro = if (local) lib.playlistIntro(e.id) else account?.intro.orEmpty()
    val content: LazyListScope.() -> Unit = {
        item {
            Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(cover, 86, 12)
                Column(Modifier.padding(horizontal = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Label(account?.entry?.title ?: e.title, 18, bold = true, lines = 2)
                    val sub = if (local || own) count?.let { "$it 首" }.orEmpty() else e.sub
                    if (sub.isNotBlank()) Label(sub, 13, muted)
                    val editable = local || own && !account.pinned && account.accountId > 0
                    if (editable || intro.isNotBlank() || own) Row(Modifier.clickable(enabled = editable) {
                        nav.editingPlaylist = true
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Label(intro.ifBlank { "来说说创建歌单的理由吧～" }, 12, muted,
                            modifier = Modifier.weight(1f, fill = false), lines = 2)
                        if (editable) Glyph("chevron-right", 15, muted)
                    }
                }
                if (songs.isNotEmpty() && !search)
                    Action("search", "在歌单里搜索") { search = true }
            }
            if (!local) AccountActions(nav, e)
            if (search) PlaylistSearch(query, ::updateQuery, ::closeSearch)
            if (partial && status.loading && expand && !manual) LinearProgressIndicator(Modifier.fillMaxWidth())
            when {
                songs.isEmpty() && status != null -> Status(status, "歌单暂无歌曲") { status.refresh() }
                songs.isEmpty() -> Label("从歌曲菜单选择「添加到歌单」。", 14, muted)
                visible.isEmpty() && status?.loading != true -> Label(if (partial) "仍有歌曲未加载" else "没有匹配的歌曲",
                    14, muted, modifier = Modifier.padding(vertical = 16.dp))
                visible.isNotEmpty() -> Heading(if (query.isNotBlank()) "搜索结果 · ${visible.size}"
                    else count?.let { "单曲 · $it" } ?: "单曲", "播放全部") {
                    scope.launch {
                        val all = complete() ?: return@launch
                        play(filteredRows(all))
                    }
                }
            }
        }
        tracks(nav, visible, drag = drag.takeIf { manual }) { i, ms ->
            val selected = visible[i]
            scope.launch { complete()?.let { play(it, selected, ms) } }
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (status != null) PagedList(nav, e, status, state, allowRefresh = !selecting, content = content)
        else LazyColumn(Modifier.fillMaxSize(), state = state, content = content)
        if (!selecting && nav.isSource(e) && (partial || songs.playingIndex(nav.p.current) >= 0)) LocateButton(state) {
            scope.launch {
                val rows = if (visible.playingIndex(nav.p.current) >= 0) visible else complete() ?: return@launch
                val index = rows.playingIndex(nav.p.current)
                if (index < 0) nav.p.message = "当前歌曲不在此歌单中"
                else {
                    if (rows !== visible) closeSearch()
                    withFrameNanos { }
                    state.animateScrollToItem(index + 2, -state.layoutInfo.viewportSize.height / 3)
                    nav.flash(rows[index])
                }
            }
        }
    }
}

@Composable
internal fun Reselect(nav: Navigation, state: LazyListState, refresh: () -> Unit) {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(refresh)
    DisposableEffect(state) {
        nav.reselect = {
            if (!state.canScrollBackward) latest()
            else scope.launch {
                if (nav.reduced) state.scrollToItem(0) else state.animateScrollToItem(0)
            }
        }
        onDispose { nav.reselect = null }
    }
}
