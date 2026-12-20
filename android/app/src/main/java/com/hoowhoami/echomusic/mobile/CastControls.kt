package com.hoowhoami.echomusic.mobile

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
fun CastControls(p: PlaybackService) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf(emptyList<Renderer>()) }
    var chosen by remember { mutableStateOf<Renderer?>(null) }
    val song = p.current

    fun launchAction(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try { block() }
            catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                message = if (e is MusicError) e.readable() else "无法连接设备，请检查同一 Wi-Fi 下的投放权限"
            } finally { busy = false }
        }
    }
    Heading("DLNA 投放", "搜索设备") {
        launchAction {
            devices = Dlna.discover()
            if (devices.isEmpty()) message = "未发现设备，请在同一 Wi-Fi 下开启电视或音箱的 DLNA 功能"
        }
    }
    if (busy) LinearProgressIndicator()
    if (message.isNotEmpty()) Label(message, 14, muted, lines = 4)
    val device = p.castDevice
    if (device != null) {
        Label("${device.name} · ${p.castTitle}", 15, bold = true, lines = 2)
        Horizontal {
            listOf("Play" to "继续", "Pause" to "暂停", "Stop" to "停止").forEach { (command, label) ->
                TextButton(enabled = !busy, onClick = {
                    launchAction {
                        Dlna.send(device, command)
                        if (command == "Stop") p.castDevice = null
                        message = "已发送「$label」"
                    }
                }) { Text(label) }
            }
            TextButton(enabled = !busy, onClick = { p.castDevice = null }) { Text("断开控制") }
        }
    }
    Label("仅投放当前在线歌曲，从头播放。手机播放队列不会同步到设备。", 14, muted, lines = 3)
    if (song == null || song.local.isNotBlank()) return
    (listOfNotNull(device) + devices).distinctBy { it.endpoint }.forEach { target ->
        Option("device-tv", target.name, target.endpoint.host) { if (!busy) chosen = target }
    }
    chosen?.let { target ->
        AlertDialog(onDismissRequest = { chosen = null },
            title = { Text("投放「${song.title}」？") },
            text = { Text("将通过局域网明文发送临时播放链接给 ${target.name}（${target.endpoint.host}）。仅在可信网络和设备上使用。") },
            dismissButton = { TextButton(onClick = { chosen = null }) { Text("取消") } },
            confirmButton = {
                Button(onClick = {
                    chosen = null
                    launchAction {
                        val url = p.library.api.playbackRoutes(song, p.library.quality, fallback = p.library.playbackFallback, terms = p.library.shelf.terms).secure.first()
                        if (p.current != song) throw MusicError("歌曲已变化，请重新选择")
                        Dlna.send(target, "SetAVTransportURI", url)
                        Dlna.send(target, "Play")
                        p.castDevice = target
                        p.castTitle = song.title
                        if (p.current == song) p.player.pause()
                        message = "设备已接受播放指令"
                    }
                }) { Text("投放") }
            })
    }
}
