package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun LyricSearch(nav: Navigation, song: Song, compact: Boolean = false) {
    var open by remember(song.id) { mutableStateOf(false) }
    if (compact) TextButton(onClick = { open = true }) { Text("搜索歌词") }
    else Option("search", "搜索歌词", "按歌名或歌手查找") { open = true }
    if (!open) return
    val lib = nav.library
    val scope = rememberCoroutineScope()
    var term by remember { mutableStateOf(song.lookupTitle) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf("") }
    var previewChoice by remember { mutableStateOf<JSONObject?>(null) }
    var previewName by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf(emptyList<JSONObject>()) }
    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try { action() }
            catch (e: Exception) { ensureActive(); status = e.readable() }
            finally { busy = false }
        }
    }
    if (preview.isNotEmpty()) {
        AlertDialog(onDismissRequest = { preview = "" }, title = { Text(previewName) },
            text = { Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                if (status.isNotEmpty()) Text(status)
                LyricPreview(preview)
            } },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                run {
                    val data = preview
                    withContext(Dispatchers.IO) { lib.chosenLyrics(song).writeText(data) }
                    previewChoice?.let { lib.saveLyricRef(song, it, song, term, chosen = true) }
                    lib.prefs.edit().putString("lyricsMode:" + song.id, "selected").apply()
                    nav.lyricRevision++
                    nav.p.desktop.invalidateLyrics()
                    nav.p.statusLyrics.hide()
                    nav.p.message = "已设置歌词 · $previewName"
                    open = false
                    if (!compact) nav.sheet = ""
                }
            }) { Text("确认使用") } },
            dismissButton = { TextButton(onClick = { preview = "" }) { Text("返回") } })
        return
    }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("搜索歌词") },
        text = {
            Column {
                OutlinedTextField(term, { term = it; choices = emptyList() }, enabled = !busy,
                    singleLine = true, label = { Text("歌名或歌手") })
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotEmpty()) Text(status)
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    choices.forEachIndexed { index, candidate ->
                        val name = candidate.text("song", "songname").ifBlank { term }
                        val singer = candidate.text("singer", "author")
                        Option("music", "${index + 1} · $name", "$singer  " + time(candidate.optLong("duration"))) {
                            run {
                                val data = lib.api.fetchLyric(candidate)
                                withContext(Dispatchers.IO) {
                                    if (Lyrics.parse(data).isEmpty()) throw MusicError("此版本没有可用时间轴")
                                }
                                preview = data
                                previewName = name
                                previewChoice = candidate
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy && term.isNotBlank(), onClick = {
            run {
                choices = lib.api.lyricChoices(song, term)
                if (choices.isEmpty()) {
                    val results = lib.api.call("search", obj("keywords" to term.trim(), "type" to "song",
                        "page" to 1, "pagesize" to 5)).tracks()
                    choices = results.take(3).flatMap { lib.api.lyricChoices(it) }.distinctBy { it.text("id") }
                }
                if (choices.isEmpty()) status = "未找到歌词，请换个关键词"
            }
        }) { Text("搜索") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } })
}
