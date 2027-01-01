package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun ScrapeButton(nav: Navigation, songs: List<Song>, cloud: Entry? = null, dismiss: () -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    val lib = nav.library
    fun scrape() {
        if (nav.importing) return
        dismiss()
        nav.importing = true
        val owner = lib.shelf
        nav.libraryScope.launch {
            try {
                val all = if (cloud == null) songs else {
                    var page = PagedResults()
                    do {
                        nav.scanProgress = "读取云盘 · ${page.songs.size} 首"
                        val previous = page.offset
                        page = lib.api.nextBatch(cloud, page, fillCollection = true)
                        if (owner !== lib.shelf) throw MusicError("账号已切换")
                        if (page.offset <= previous) break
                    } while (page.more)
                    if (page.offset < (page.total ?: 0)) throw MusicError("云盘列表不完整，请刷新重试")
                    page.songs
                }
                if (all.isEmpty()) throw MusicError("暂无可匹配的歌曲")
                val results = nav.matchFiles(context, all) {
                    if (cloud != null && owner !== lib.shelf) throw MusicError("账号已切换")
                    nav.scanProgress = "刮削中 $it/${all.size}"
                }
                nav.scanReport = scanReport(all.size, 0, results)
            } catch (e: Exception) {
                ensureActive()
                nav.p.message = e.readable()
            } finally {
                nav.importing = false
                nav.scanProgress = ""
            }
        }
    }
    if (cloud != null) CloudAction("brush", "一键刮削", ::scrape)
    else DropdownMenuItem({ Text("一键刮削封面和歌词") }, ::scrape,
        enabled = !nav.importing, leadingIcon = { Glyph("brush") })
}

@Composable
internal fun PendingMatch(nav: Navigation, song: Song) {
    val lib = nav.library
    val pending = remember(song.id, lib.matchChanges[song.id]) { lib.prefs.contains("pending:" + song.id) }
    if (!pending) return
    var open by remember(song.id) { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "选择匹配版本" }) {
        Box(Modifier.size(21.dp).border(1.7.dp, tint, CircleShape), contentAlignment = Alignment.Center) {
            Text("!", color = tint, style = MaterialTheme.typography.labelLarge)
        }
    }
    if (open) MatchDialog(nav, song, false, lib.load("pending:" + song.id)) { open = false }
}

internal fun Library.deleteMatch(song: Song): Song {
    // Older scans saved enriched fields directly in the local list.
    val original = load("original:" + song.id).firstOrNull() ?: song
    val scanned = song.local.isNotBlank() && song.downloadedLevel.isBlank()
    val tags = if (scanned) runCatching { readAudioTags(android.net.Uri.parse(song.local)) }.getOrNull() else null
    val base = tags?.takeUnless { it.title == "本地音乐" && it.artist == "未知歌手" && it.ms == 0L } ?: original
    val restored = song.copy(
        cover = if (scanned && base.cover.startsWith("http")) "" else base.cover,
        artist = base.artist, album = base.album, year = base.year,
    )
    matchedLyrics(song).delete()
    chosenLyrics(song).delete()
    prefs.edit().remove("matchRef:" + song.id).remove("chosenRef:" + song.id)
        .remove("restoreRef:" + song.id).remove("preferMatched:" + song.id).remove("lyricsMode:" + song.id)
        .remove("pending:" + song.id).remove("matched:" + song.id).remove("original:" + song.id)
        .putBoolean("unmatched:" + song.id, true).apply()
    matchChanged(song)
    return restored
}

@Composable
internal fun MatchActions(nav: Navigation, song: Song) {
    val lib = nav.library
    var mode by remember(song.id) { mutableStateOf("") }
    if (song.cloud) Option("search", "搜索歌曲封面") { mode = "cover" }
    Option("refresh", "重新匹配", "选择歌曲版本，预览封面与歌词") { mode = "both" }
    Option("trash", "删除匹配信息") { mode = "remove" }
    if (mode == "remove") ConfirmAction("删除匹配信息？", "移除应用匹配的封面和歌词，保留原文件及手动导入的歌词。",
        { mode = "" }) {
        if (nav.importing) {
            nav.p.message = "请等待批量匹配完成"
            return@ConfirmAction
        }
        nav.sheet = ""
        nav.libraryScope.launch {
            val restored = withContext(Dispatchers.IO) { lib.deleteMatch(song) }
            nav.updateLocal(mapOf(song.id to restored))
            nav.p.message = "已删除匹配信息"
        }
    }
    if (mode == "both" || mode == "cover") MatchDialog(nav, song, mode == "cover", emptyList()) { mode = "" }
}

@Composable
private fun MatchDialog(nav: Navigation, song: Song, coverOnly: Boolean, initial: List<Song>, close: () -> Unit) {
    val lib = nav.library
    val scope = rememberCoroutineScope()
    var term by remember { mutableStateOf(song.lookupTitle) }
    var rows by remember { mutableStateOf(initial) }
    var editing by remember { mutableStateOf(initial.isEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Song?>(null) }
    var versions by remember { mutableStateOf(emptyList<JSONObject>()) }
    var lyrics by remember { mutableStateOf("") }
    var lyricVersion by remember { mutableStateOf<JSONObject?>(null) }
    var lookupFailed by remember { mutableStateOf(false) }
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try { block() } catch (e: Exception) { ensureActive(); message = e.readable() }
            finally { busy = false }
        }
    }
    fun search() = run {
        rows = lib.metadata.search(term).filter { !coverOnly || it.cover.isNotBlank() }
        if (rows.isEmpty()) message = "未找到匹配项，请换个关键词"
    }
    suspend fun preview(version: JSONObject) {
        lyrics = ""
        val data = lib.api.fetchLyric(version)
        if (Lyrics.parse(data).isEmpty()) throw MusicError("此版本没有可用时间轴")
        lyricVersion = version
        lyrics = data
    }
    LaunchedEffect(Unit) { if (initial.isEmpty()) search() }
    val hit = selected
    fun back() {
        if (hit == null) close() else if (!busy) {
            selected = null
            message = ""
        }
    }
    AlertDialog(onDismissRequest = ::back,
        title = { Text(if (hit != null) "预览匹配结果" else if (coverOnly) "搜索歌曲封面" else "选择匹配版本") },
        text = {
            Column {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotEmpty()) Text(message)
                if (hit == null) {
                    if (editing) OutlinedTextField(term, { term = it }, enabled = !busy, singleLine = true, label = { Text("歌名或歌手") })
                    Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState())) {
                        rows.forEach { row ->
                            Row(Modifier.fillMaxWidth().clickable(enabled = !busy) {
                                selected = row
                                lyrics = ""
                                versions = emptyList()
                                lookupFailed = !coverOnly
                                if (!coverOnly) run {
                                    versions = lib.api.lyricChoices(row)
                                    lookupFailed = false
                                    if (versions.size == 1) preview(versions.single())
                                    if (versions.isEmpty()) message = "暂无歌词，仅更新歌曲信息与封面"
                                }
                            }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Cover(row.cover, 46)
                                Column(Modifier.padding(start = 10.dp)) {
                                    Text(row.title, maxLines = 2)
                                    Text(listOf(row.artist, row.album, time(row.ms)).filter { it.isNotBlank() }.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                } else Column(Modifier.heightIn(max = 390.dp).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (hit.cover.isNotBlank()) Cover(hit.cover, if (coverOnly) 230 else 140)
                    Text(hit.title)
                    Text(hit.artist + " · " + hit.album)
                    if (versions.size > 1) {
                        Text("请选择歌词版本")
                        versions.forEachIndexed { i, v ->
                            TextButton(enabled = !busy, onClick = { run { preview(v) } }) {
                                Text("${i+1} · " + v.text("song", "songname") + " " + v.text("singer", "author") + " " + time(v.optLong("duration")))
                            }
                        }
                    }
                    LyricPreview(lyrics)
                }
            }
        }, confirmButton = {
            if (hit == null && !editing) TextButton(onClick = { editing = true }) { Text("重新搜索") }
            else if (hit == null) TextButton(enabled = !busy && term.isNotBlank(), onClick = { search() }) { Text("搜索") }
            else TextButton(enabled = !busy && !lookupFailed && !nav.importing && (versions.isEmpty() || lyrics.isNotBlank()), onClick = {
                run {
                    val result = if (coverOnly) song.copy(cover = hit.cover) else song.replaceTags(hit)
                    if (lyrics.isNotBlank()) {
                        withContext(Dispatchers.IO) { lib.matchedLyrics(song).writeText(lyrics) }
                        lyricVersion?.let { lib.saveLyricRef(song, it, hit) }
                        lib.prefs.edit().putBoolean("preferMatched:" + song.id, true)
                            .putString("lyricsMode:" + song.id, "auto").apply()
                    }
                    val pending = lib.prefs.getString("pending:" + song.id, null)
                    lib.rememberMatch(song, result)
                    if (coverOnly && pending != null) {
                        lib.prefs.edit().putString("pending:" + song.id, pending).apply()
                        lib.matchChanged(song)
                    }
                    nav.updateLocal(mapOf(song.id to result))
                    nav.p.message = "已应用匹配结果"
                    close()
                    nav.sheet = ""
                }
            }) { Text("确认应用") }
        }, dismissButton = { TextButton(onClick = ::back) { Text(if (hit == null) "取消" else "返回") } })
}

@Composable
internal fun LyricPreview(data: String) {
    if (data.isNotEmpty()) Text(remember(data) { Lyrics.parse(data).joinToString("\n") { it.text } },
        Modifier.padding(vertical = 12.dp))
}
