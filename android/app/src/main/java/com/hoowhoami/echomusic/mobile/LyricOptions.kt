package com.hoowhoami.echomusic.mobile

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.style.TextAlign
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import org.json.JSONObject

internal enum class LyricAlignment(val title: String, val align: TextAlign) {
    LEFT("居左", TextAlign.Left), CENTER("居中", TextAlign.Center), RIGHT("居右", TextAlign.Right)
}

@Composable
internal fun LyricLayoutOptions(lib: Library) {
    Label("歌词排版", 15)
    Horizontal {
        LyricAlignment.entries.forEach { option ->
            Pill(option.title, active = lib.lyricAlignment == option) {
                lib.lyricAlignment = option
                lib.saveSettings()
            }
        }
    }
    Label("原文字体大小  ${lib.lyricSize}", 15)
    Slider(lib.lyricSize.toFloat(), { lib.lyricSize = it.roundToInt() },
        valueRange = 16f..34f, onValueChangeFinished = lib::saveSettings)
    Label("译文字体大小  ${lib.translationSize}", 15)
    Slider(lib.translationSize.toFloat(), { lib.translationSize = it.roundToInt() },
        valueRange = 12f..30f, onValueChangeFinished = lib::saveSettings)
}

@Composable
fun LyricOptions(nav: Navigation) {
    val lib = nav.library
    FontPicker(nav)
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf(lib.prefs.getString("lyricFilter", "").orEmpty()) }
    var invalid by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    Option("filter", "过滤歌词行", if (filter.isBlank()) "关闭" else "已设置") { edit = true }
    if (edit) AlertDialog(
        onDismissRequest = { filter = lib.prefs.getString("lyricFilter", "").orEmpty(); invalid = false; edit = false },
        title = { Text("隐藏匹配的歌词行") },
        text = {
            OutlinedTextField(filter, { filter = it.take(256); invalid = false },
                isError = invalid, singleLine = true,
                label = { Text("正则表达式 · 留空关闭") },
                supportingText = { Text(if (invalid) "格式不支持，请检查表达式" else "例如 ^(作词|作曲|编曲) 可隐藏署名行") })
        },
        dismissButton = { TextButton(onClick = {
            filter = lib.prefs.getString("lyricFilter", "").orEmpty()
            invalid = false
            edit = false
        }) { Text("取消") } },
        confirmButton = { TextButton(onClick = {
            invalid = runCatching { com.google.re2j.Pattern.compile(filter) }.isFailure
            if (!invalid) {
                lib.prefs.edit().putString("lyricFilter", filter).apply()
                nav.lyricRevision++
                nav.p.desktop.invalidateLyrics()
                nav.p.statusLyrics.hide()
                edit = false
            }
        }) { Text("保存") } })
    val song = nav.p.current ?: return
    key(song.id) {
        var choices by remember { mutableStateOf(emptyList<JSONObject>()) }
        var loading by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf("") }
        var target by remember(song.id) { mutableStateOf(song) }
        val key = "lyricsMode:" + song.id
        fun select(mode: String) {
            lib.prefs.edit().putString(key, mode).remove("restoreRef:" + song.id).apply()
            nav.lyricRevision++
            nav.p.desktop.invalidateLyrics()
            nav.p.statusLyrics.hide()
            nav.sheet = ""
        }
        if (song.cloud || song.local.isNotBlank()) LyricSearch(nav, song)
        if (song.cloud || song.hash.isNotEmpty() || song.local.isNotEmpty()) {
            Option("search", "选择在线歌词版本", if (loading) "读取中…" else "") {
                if (!loading) scope.launch {
                    loading = true
                    try {
                        target = lib.metadata.match(song) ?: song
                        choices = lib.api.lyricChoices(target)
                        status = if (choices.isEmpty()) "暂无其他版本" else ""
                    } catch (e: Exception) { status = e.readable() }
                    finally { loading = false }
                }
            }
            Horizontal {
                Pill("自动匹配") { if (!loading) select("auto") }
                if (lib.lyricsFile(song).exists()) Pill("已导入歌词") { if (!loading) select("local") }
            }
            if (status.isNotBlank()) Label(status, 13, muted, lines = 2)
            choices.take(20).forEachIndexed { index, candidate ->
                val title = candidate.text("song", "songname").ifBlank { song.title }
                val singer = candidate.text("singer", "author")
                Option("music", "${index+1} · $title", "$singer " + time(candidate.optLong("duration"))) {
                    if (!loading) scope.launch {
                        loading = true
                        try {
                            val data = lib.api.fetchLyric(candidate)
                            withContext(Dispatchers.IO) {
                                if (Lyrics.parse(data).isEmpty()) throw MusicError("此版本没有可用时间轴")
                                lib.chosenLyrics(song).writeText(data)
                                lib.saveLyricRef(song, candidate, target, chosen = true)
                            }
                            if (nav.p.current == song) select("selected")
                        } catch (e: Exception) { status = e.readable() }
                        finally { loading = false }
                    }
                }
            }
        }
    }
}
