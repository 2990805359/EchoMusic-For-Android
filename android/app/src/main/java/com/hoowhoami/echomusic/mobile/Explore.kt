package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
private fun Choices(options: Collection<String>, selected: String, choose: (String) -> Unit) {
    Horizontal { options.forEach { name -> Pill(name, active = selected == name) { choose(name) } } }
}

@Composable
private fun Picker(title: String, current: String, values: Collection<String>, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Pill("$title · $current", "chevron-down") { open = true }
        DropdownMenu(open, { open = false }) {
            values.forEach { name ->
                DropdownMenuItem({ Label(name, color = if (name == current) tint else ink) },
                    { open = false; select(name) })
            }
        }
    }
}

@Composable
fun Explore(nav: Navigation) {
    var tab by rememberSaveable { mutableStateOf("新歌速递") }
    var region by rememberSaveable { mutableStateOf("全部") }
    var song by rememberSaveable { mutableStateOf("全部") }
    var gender by rememberSaveable { mutableStateOf("全部") }
    var type by rememberSaveable { mutableStateOf("全部") }
    var initial by rememberSaveable { mutableStateOf("热门") }
    var category by rememberSaveable { mutableStateOf("0") }
    var categoryName by rememberSaveable { mutableStateOf("推荐") }
    val api = nav.library.api
    Column(Modifier.fillMaxSize()) {
        SearchBar(nav)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(tile).padding(3.dp)) {
            listOf("歌单", "排行榜", "新碟上架", "新歌速递", "歌手").forEach { name ->
                val active = tab == name
                Box(Modifier.weight(name.length + 1.6f).clip(RoundedCornerShape(9.dp))
                    .background(if (active) tint.copy(.14f) else Color.Transparent)
                    .clickable { tab = name; nav.selection.clear() }.padding(vertical = 11.dp), Alignment.Center) {
                    Label(name, 13, if (active) tint else muted, active, lines = 2)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        key(tab) {
            when (tab) {
                "歌单" -> {
                    PlaylistCategories(nav, category, categoryName) { id, name -> category = id; categoryName = name }
                    key(category) {
                        val e = Entry(tab, "playlists", category)
                        val res = rememberResults(nav, e)
                        PagedList(nav, e, res, columns = 3) { cards(nav, res, res.data.entries) }
                    }
                }
                "排行榜" -> MusicCharts(nav)
                "新碟上架" -> {
                    Choices(albumRegions.keys, region) { region = it }
                    val res = remote("top_album") { api.call("top_album") }
                    val albums = remember(res.data, region) { res.data.newAlbums(region) }
                    key(region) {
                        val list = rememberLazyListState()
                        Reselect(nav, list) { res.refresh() }
                        Refreshable(res) { LazyColumn(state = list) { cards(nav, res, albums) } }
                    }
                }
                "歌手" -> {
                    Horizontal {
                        Picker("性别", gender, artistGenders) { gender = it }
                        Picker("类型", type, artistTypes.keys) { type = it }
                    }
                    val res = remote("artist_lists", gender, type) { api.call("artist_lists", artistQuery(gender, type)) }
                    val groups = remember(res.data) { res.data.artistGroups() }
                    val letters = listOf("全部") + groups.keys
                    val active = initial.takeIf { it in letters } ?: "全部"
                    Choices(letters, active) { initial = it }
                    val artists = remember(res.data, active) { groups.artists(active) }
                    key(gender, type, active) {
                        val list = rememberLazyListState()
                        Reselect(nav, list) { res.refresh() }
                        Refreshable(res) { LazyColumn(state = list) { cards(nav, res, artists) } }
                    }
                }
                else -> {
                    Choices(listOf("全部", "华语", "欧美", "韩国", "日本"), song) { nav.selection.clear(); song = it }
                    key(song) {
                        val e = Entry(tab, "releases", song)
                        val res = rememberResults(nav, e)
                        val songs = res.data.songs
                        PagedList(nav, e, res) {
                            item {
                                Horizontal {
                                    Pill("私人 FM", "radio") { nav.go("私人 FM", "fm") }
                                    Pill("精选歌单", "playlist") { nav.go("精选歌单", "playlists") }
                                }
                                Heading("单曲 · ${res.data.total ?: songs.size}", if (songs.isEmpty()) "" else "播放全部") {
                                    nav.play(songs, source = e, data = res.data)
                                }
                            }
                            if (songs.isEmpty()) item { Status(res) { res.refresh() } }
                            tracks(nav, songs) { i, ms -> nav.play(songs, i, ms, e, res.data) }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.cards(nav: Navigation, res: Remote<*>, entries: List<Entry>) {
    if (entries.isEmpty()) item { Status(res) { res.refresh() } }
    items(entries.chunked(3)) { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { entry ->
                val artist = entry.kind == "artist"
                Column(Modifier.weight(1f).clickable { nav.open(entry) },
                    horizontalAlignment = if (artist) Alignment.CenterHorizontally else Alignment.Start) {
                    Cover(entry.cover, 128, if (artist) 100 else 12, modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                    Label(entry.title, 13, bold = true, modifier = Modifier.padding(top = 6.dp), lines = if (artist) 1 else 2)
                    if (entry.sub.isNotBlank()) Label(entry.sub, 11, muted)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun PlaylistCategories(nav: Navigation, id: String, current: String, select: (String, String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    fun reset() {
        select("0", "推荐")
        open = false
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Pill("全部分类", "chevron-down", id != "0") { open = true }
        if (id != "0") Label(current, 13, tint, modifier = Modifier.weight(1f).clickable { open = true })
    }
    if (!open) return
    val res = remote("playlist_tags") { nav.library.api.call("playlist_tags") }
    LaunchedEffect(res) { res.ensureLoaded() }
    val groups = res.data.optJSONArray("data").objects()
    AlertDialog(onDismissRequest = { open = false }, title = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("歌单分类", Modifier.weight(1f))
            TextButton(onClick = ::reset) { Text("重置") }
        }
    },
        confirmButton = { TextButton({ open = false }) { Text("关闭") } },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (id == "0") tint.copy(.16f) else tile)
                        .clickable(onClick = ::reset), Alignment.Center) {
                        Label("推荐", 15, if (id == "0") tint else ink, bold = true)
                    }
                }
                if (groups.isEmpty()) item { Status(res) { res.refresh() } }
                groups.forEach { group ->
                    val title = group.text("tag_name")
                    val tags = group.optJSONArray("son").objects().filter {
                        val tag = it.text("tag_id")
                        tag.isNotBlank() && tag != "0" && tag != HI_RES_CATEGORY && it.text("tag_name").isNotBlank()
                    }.distinctBy { it.text("tag_id") }
                    if (tags.isEmpty()) return@forEach
                    item { Label(title, 15, bold = true, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) }
                    items(tags.chunked(3)) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { tag ->
                                val name = tag.text("tag_name")
                                val value = tag.text("tag_id")
                                val active = id == value
                                Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                                    .background(if (active) tint.copy(.16f) else tile)
                                    .clickable {
                                        select(value, "$title · $name")
                                        open = false
                                    }.padding(3.dp), Alignment.Center) {
                                    Label(name, 13, if (active) tint else ink, active, lines = 2)
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        })
}
