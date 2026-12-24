package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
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
    AlertDialog(onDismissRequest = { open = false }, title = { Text("搜索歌词") },
        text = {
            Column {
                OutlinedTextField(term, { term = it; choices = emptyList() }, enabled = !busy,
                    singleLine = true, label = { Text("歌名或歌手") })
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotEmpty()) Text(status)
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    itemsIndexed(choices) { index, candidate ->
                        val name = candidate.text("song", "songname").ifBlank { term }
                        val singer = candidate.text("singer", "author")
                        Option("music", "${index + 1} · $name", "$singer  " + time(candidate.optLong("duration"))) {
                            run {
                                val data = lib.api.fetchLyric(candidate)
                                withContext(Dispatchers.IO) {
                                    if (Lyrics.parse(data).isEmpty()) throw MusicError("此版本没有可用时间轴")
                                    lib.chosenLyrics(song).writeText(data)
                                }
                                lib.prefs.edit().putString("lyricsMode:" + song.id, "selected").apply()
                                nav.lyricRevision++
                                nav.p.desktop.invalidateLyrics()
                                nav.p.statusLyrics.hide()
                                nav.p.message = "已设置歌词 · $name"
                                open = false
                                if (!compact) nav.sheet = ""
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
