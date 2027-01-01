package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal fun followedArtist(node: Any?, id: String, depth: Int = 0): Boolean {
    if (depth > 8) return false
    return when (node) {
        is JSONArray -> (0 until node.length()).any { followedArtist(node.opt(it), id, depth + 1) }
        is JSONObject -> node.text("singerid", "singer_id", "author_id", "authorid") == id ||
            node.keys().asSequence().any { followedArtist(node.opt(it), id, depth + 1) }
        else -> false
    }
}

@Composable
internal fun ArtistPage(nav: Navigation, entry: Entry) {
    val lib = nav.library
    val scope = rememberCoroutineScope()
    val info = remote("artist_detail", entry.id, revision = nav.retry) {
        lib.api.call("artist_detail", obj("id" to entry.id))
    }
    val shelf = lib.shelf
    val follows = if (lib.signedIn) remote("user_follow", shelf.owner, cache = false, revision = nav.retry) {
        lib.api.call("user_follow")
    } else null
    LaunchedEffect(info, follows) {
        info.ensureLoaded()
        follows?.ensureLoaded()
    }
    val detail = info.data.child("data")
    val name = detail.text("author_name").ifBlank { entry.title }
    val cover = detail.text("sizable_avatar").cover().ifBlank { entry.cover }
    val intro = detail.text("intro")
    val biography = remember(detail) {
        detail.optJSONArray("long_intro").objects().joinToString("\n\n") {
            it.text("title") + "\n" + it.text("content")
        }.ifBlank { intro }
    }
    val fans = detail.text("fansnums").toLongOrNull()?.let {
        if (it >= 10000) "%.1f万 粉丝".format(it / 10000.0) else "$it 粉丝"
    } ?: entry.sub
    val metadata = listOf(fans, detail.text("birthday")).filter { it.isNotBlank() }.joinToString(" · ")
    val counts = listOf("song_count" to "歌曲", "album_count" to "专辑", "mv_count" to "MV")
        .mapNotNull { (key, label) -> detail.text(key).takeIf(String::isNotEmpty)?.let { "$it $label" } }
        .joinToString(" · ")
    var expanded by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var hot by rememberSaveable(entry.id) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var changed by remember(follows?.data, entry.id) { mutableStateOf<Boolean?>(null) }
    val upstream = remember(follows?.data, entry.id) { followedArtist(follows?.data?.opt("data"), entry.id) }
    val following = changed ?: upstream
    val source = entry.copy(artistSort = if (hot) "hot" else "new")
    val result = rememberResults(nav, source)
    val data = result.data
    fun follow() {
        if (busy || follows?.loading == true) return
        if (follows == null) { nav.go("登录酷狗", "login"); return }
        if (follows.error.isNotBlank()) { follows.refresh(); return }
        busy = true
        scope.launch {
            try {
                val response = lib.api.call(if (following) "artist_unfollow" else "artist_follow", obj("id" to entry.id.toLong()))
                ensureActive()
                check(response.optInt("status") == 1 && response.optInt("error_code") == 0 && lib.shelf === shelf)
                changed = !following
                nav.p.message = if (following) "已取消关注" else "已关注"
            } catch (e: Exception) {
                ensureActive()
                nav.p.message = "关注同步失败，请刷新后重试"
            } finally { busy = false }
        }
    }
    key(hot) {
        PagedList(nav, source, result) {
            item {
                Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(cover, 88, 16)
                    Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Label(name, 20, bold = true, lines = 2)
                        if (counts.isNotBlank()) Label(counts, 12, tint, true, lines = 2)
                        if (metadata.isNotBlank()) Label(metadata, 12, muted, lines = 2)
                    }
                }
                if (intro.isNotBlank()) Label(intro, 13, muted, lines = 3)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (biography.isNotBlank()) TextButton(onClick = { expanded = true }) { Text("查看详情") }
                    if (info.error.isNotBlank()) TextButton(onClick = { info.refresh() }) { Text("重试资料") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = ::follow, enabled = !busy && follows?.loading != true) {
                        Glyph(if (following) "heart-filled" else "heart", 17, tint)
                        Text(when {
                            busy || follows?.loading == true -> " 同步中"
                            follows?.error?.isNotBlank() == true -> " 重试关注状态"
                            following -> " 已关注"
                            else -> " 关注"
                        })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("单曲", 17, bold = true, modifier = Modifier.weight(1f))
                    Box {
                        Pill(if (hot) "最热" else "最新", "chevron-down", true) { sorting = true }
                        DropdownMenu(sorting, { sorting = false }) {
                            listOf(false, true).forEach { value ->
                                DropdownMenuItem(text = { Text(if (value) "最热" else "最新") },
                                    trailingIcon = { if (hot == value) Glyph("check", 18, tint) },
                                    onClick = {
                                        sorting = false
                                        hot = value
                                        nav.selection.clear()
                                        Diagnostics.record("歌手排序 hot=$value")
                                    })
                            }
                        }
                    }
                    TextButton(enabled = data.songs.isNotEmpty(), onClick = {
                        nav.play(data.songs, source = source, data = data)
                    }) { Text("播放全部") }
                }
            }
            if (data.songs.isEmpty()) item { Status(result) { result.refresh() } }
            tracks(nav, data.songs) { i, ms -> nav.play(data.songs, i, ms, source, data) }
        }
    }
    if (expanded) AlertDialog(onDismissRequest = { expanded = false }, title = { Text(name) },
        text = { Text(biography, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text("关闭") } })
}
