package com.hoowhoami.echomusic.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.drawable.BitmapDrawable
import android.media.audiofx.Visualizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.*
import kotlin.math.*

@Composable
fun artworkColor(cover: String): Color? {
    val context = LocalContext.current
    var color by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(cover) {
        if (cover.isBlank()) {
            color = null
            return@LaunchedEffect
        }
        val request = ImageRequest.Builder(context).data(cover).allowHardware(false).size(64).build()
        val bitmap = (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
        if (bitmap == null) {
            color = null
            return@LaunchedEffect
        }
        val hsv = FloatArray(3)
        var best = 0f
        var hue = 0f
        for (x in 0 until bitmap.width step 3) for (y in 0 until bitmap.height step 3) {
            android.graphics.Color.colorToHSV(bitmap.getPixel(x,y), hsv)
            val score = hsv[1] * hsv[2]
            if (score > best) { best = score; hue = hsv[0] }
        }
        color = if (best > .08f) Color.hsv(hue, .56f, .48f) else null
    }
    return color
}

@Composable
fun Spectrum(p: PlaybackService) {
    val ctx = LocalContext.current
    val permission = Manifest.permission.RECORD_AUDIO
    var granted by remember { mutableStateOf(ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    if (!granted) {
        Label("点此授权录音权限，仅分析本应用播放频谱", 13, Color.White,
            modifier = Modifier.clickable { request.launch(permission) }.padding(8.dp))
        return
    }
    val session = p.sessionNumber
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        granted = ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    var unavailable by remember(session) { mutableStateOf(false) }
    var bars by remember(session) { mutableStateOf(FloatArray(36)) }
    LaunchedEffect(session, resumed, p.playing, granted) {
        if (session <= 0 || !resumed || !p.playing || !granted) return@LaunchedEffect
        unavailable = false
        withContext(Dispatchers.IO) {
            var effect: Visualizer? = null
            try {
                val fft = Visualizer(session)
                effect = fft
                fft.enabled = false
                val size = Visualizer.getCaptureSizeRange().last().coerceAtMost(1024)
                fft.captureSize = size
                fft.enabled = true
                val samples = ByteArray(size)
                val bins = IntArray(37) { ((size / 2.0).pow(it / 36.0)).toInt() }
                while (isActive) {
                    check(fft.getFft(samples) == Visualizer.SUCCESS)
                    val old = bars
                    bars = FloatArray(36) { i ->
                        var peak = 0f
                        for (f in bins[i] until max(bins[i]+1, bins[i+1])) {
                            peak = max(peak, hypot(samples[f*2].toFloat(), samples[f*2+1].toFloat()))
                        }
                        max(old[i] * .82f, (ln(1f + peak) / 4.86f).coerceAtMost(1f))
                    }
                    delay(50)
                }
            } catch (e: Exception) {
                ensureActive()
                unavailable = true
            } finally { runCatching { effect?.release() } }
        }
    }
    if (unavailable) Label("此设备不支持播放频谱", 13, Color.White)
    else Canvas(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(32.dp)) {
        val width = size.width / bars.size
        bars.forEachIndexed { i, level ->
            val x = (i + .5f) * width
            val y = size.height * (.04f + level * .37f)
            drawLine(Color.White.copy(.72f), Offset(x, center.y - y), Offset(x, center.y + y),
                width * .46f, StrokeCap.Round)
        }
    }
}
