package com.hoowhoami.echomusic.mobile

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.util.Base64
import kotlinx.coroutines.*

private suspend fun recordSample(context: Context): ByteArray =
    withContext(Dispatchers.IO) {
        if (
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
        )
            throw MusicError("请允许访问麦克风")
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val size = AudioRecord.getMinBufferSize(8_000, mono, pcm)
        if (size <= 0) throw MusicError("当前设备不支持所需录音格式")
        val mic =
            AudioRecord(MediaRecorder.AudioSource.MIC, 8_000, mono, pcm, maxOf(4096, size * 2))
        try {
            mic.startRecording()
            val sample = ByteArray(8 * 8_000 * 2)
            var pos = 0
            while (pos < sample.size) {
                ensureActive()
                val n = mic.read(sample, pos, minOf(1600, sample.size - pos))
                if (n <= 0) throw MusicError("未读到麦克风音频")
                pos += n
            }
            sample
        } finally {
            if (mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { mic.stop() }
            mic.release()
        }
    }

@Composable
fun Recognize(nav: Navigation) {
    val ctx = LocalContext.current
    var active by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("点击开始，录制 8 秒声音并发送至酷狗识别。录音不会保存到设备。") }
    var songs by remember { mutableStateOf(emptyList<Song>()) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) active = true else status = "未获得麦克风权限，无法识别"
        }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (active) {
            active = false
            status = "已停止识别"
        }
    }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        nav.p.player.pause()
        songs = emptyList()
        try {
            status = "正在听，点击可停止…"
            val data = recordSample(ctx)
            ensureActive()
            status = "正在识别…"
            val result =
                nav.library.api.call(
                    "audio_match",
                    obj("data" to Base64.getEncoder().encodeToString(data)),
                )
            songs =
                result.rows().sortedBy { it.optDouble("dist", 1.0) }.mapNotNull { Song.parse(it) }
            status = if (songs.isEmpty()) "没有匹配的歌曲，再试一次" else "找到 ${songs.size} 首可能的歌曲"
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            status = e.readable()
        } finally {
            active = false
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (active) CircularProgressIndicator(Modifier.size(120.dp), color = tint)
                    Action(
                        if (active) "player-stop" else "microphone",
                        if (active) "停止" else "开始识别",
                        Color.White,
                        45,
                        tint,
                        108,
                    ) {
                        if (active) {
                            active = false
                            status = "已停止识别"
                        } else permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
                Label(status, 14, muted, modifier = Modifier.padding(horizontal = 24.dp), lines = 4)
            }
        }
        tracks(nav, songs)
    }
}
