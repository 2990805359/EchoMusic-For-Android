package com.hoowhoami.echomusic.mobile

import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.compose.ui.graphics.Brush
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlin.math.roundToInt

private val palette = listOf(0xff29d98c, 0xffe35e8a, 0xff42b4e0, 0xff8652e5, 0xffe5b24f, 0xffffffff, 0xff191919).map { Color(it) }

private fun pending(color: Color) = androidx.compose.ui.graphics.lerp(
    color, if (color == Color.White) Color.Gray else Color.White, .49f
)

internal data class BarStyle(
    val enabled: Boolean, val tap: Boolean, val paused: Boolean, val title: Boolean, val center: Boolean,
    val x: Int, val y: Int, val width: Int, val transparency: Int, val size: Int, val color: Int
)

internal class StatusLyrics(private val p: PlaybackService, private val scope: CoroutineScope) {
    private val prefs = p.getSharedPreferences("statusLyrics", 0)
    var style by mutableStateOf(with(prefs) {
        BarStyle(getBoolean("enabled", false), getBoolean("tap", false), getBoolean("paused", false),
            getBoolean("title", false), getBoolean("center", true), getInt("x", 50), getInt("y", 28),
            getInt("width", 54), getInt("transparency", 0), getInt("size", 13), getInt("color", 2))
    })
        private set
    var preview = false
    private val wm = p.getSystemService(WindowManager::class.java)
    private var wasPlaying = false
    private var hideAt = 0L
    private var label: KaraokeLabel? = null
    internal val displayedText get() = label?.text?.toString()
    private var loaded: String? = null
    private var job: Job? = null
    private var lines = emptyList<Line>()
    private var rendered: BarStyle? = null
    private var screen = 0
    private var checkAt = 0L

    fun save(s: BarStyle) {
        style = s
        prefs.edit().putBoolean("enabled", s.enabled).putBoolean("tap", s.tap).putBoolean("paused", s.paused)
            .putBoolean("title", s.title).putBoolean("center", s.center).putInt("x", s.x).putInt("y", s.y)
            .putInt("width", s.width).putInt("transparency", s.transparency).putInt("size", s.size)
            .putInt("color", s.color).apply()
        update()
    }

    fun hide() {
        label?.let { runCatching { wm.removeView(it) } }
        label = null
        rendered = null
        job?.cancel()
        job = null
        loaded = null
        lines = emptyList()
    }

    fun update() {
        val s = style
        val song = p.current
        val time = android.os.SystemClock.elapsedRealtime()
        if (p.playing || !s.enabled || s.paused) hideAt = 0
        else if (wasPlaying) hideAt = time + 3000
        wasPlaying = s.enabled && p.playing
        val pausing = time < hideAt
        if (!s.enabled || (!preview && (song == null || !p.playing && !s.paused && !pausing))) {
            if (label != null || job != null) hide()
            return
        }
        if (label == null || time >= checkAt) {
            checkAt = time + 2000
            if (!Settings.canDrawOverlays(p)) {
                save(s.copy(enabled = false))
                return
            }
        }
        if (loaded != song?.id) {
            job?.cancel()
            lines = emptyList()
            loaded = song?.id
            if (song != null) job = scope.launch {
                val result = try { p.library.loadLyrics(song) } catch (e: Exception) { ensureActive(); emptyList() }
                ensureActive()
                lines = result
            }
        }
        val offset = song?.let { p.library.prefs.getInt("offset:${it.id}", 0) } ?: 0
        val i = lines.binarySearchBy(p.position + offset) { it.at }.let { if (it < 0) -it - 2 else it }
        val row = lines.getOrNull(i)?.takeIf { !s.title && it.text.isNotBlank() && (p.playing || s.paused) }
        val text = when {
            pausing -> "歌曲已暂停，即将隐藏歌词"
            song == null || (!p.playing && !s.paused) -> "将在歌曲播放时展示歌词"
            else -> row?.text ?: song.title
        }
        try {
            val metrics = p.resources.displayMetrics
            val v = label ?: KaraokeLabel(p, true).apply {
                setSingleLine()
                ellipsize = null
                setTypeface(null, android.graphics.Typeface.BOLD)
                setShadowLayer(1.4f, 0f, 0.5f, 0x30000000)
                setOnClickListener { if (style.tap && p.current != null) p.toggle() }
            }
            if (rendered != s || screen != metrics.widthPixels) {
                screen = metrics.widthPixels
                val width = screen * s.width / 100
                val flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    (if (s.tap) 0 else LayoutParams.FLAG_NOT_TOUCHABLE)
                val params = LayoutParams(width, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_APPLICATION_OVERLAY,
                    flags, PixelFormat.TRANSLUCENT).apply {
                    gravity = Gravity.TOP or Gravity.LEFT
                    x = (screen - width) * s.x / 100
                    y = (metrics.density * s.y).roundToInt()
                    alpha = (1f - s.transparency / 100f).coerceAtMost(if (s.tap) 1f else .8f)
                }
                v.textSize = s.size.toFloat()
                v.gravity = if (s.center) Gravity.CENTER else Gravity.START
                v.setTextColor(palette[s.color].toArgb())
                v.pendingColor = pending(palette[s.color]).toArgb()
                if (label == null) wm.addView(v, params) else wm.updateViewLayout(v, params)
                label = v
                rendered = s
            }
            // Timed lyrics use their own scroll position. Keep untimed titles readable too.
            val marquee = row == null && !pausing && song != null && (p.playing || s.paused)
            if (marquee != v.isSelected) {
                v.ellipsize = if (marquee) android.text.TextUtils.TruncateAt.MARQUEE else null
                v.marqueeRepeatLimit = -1
                v.isSelected = marquee
            }
            v.line = row
            v.next = lines.getOrNull(i + 1)?.at
            v.offset = offset
            if (v.text.toString() != text) v.text = text
            v.invalidate()
        } catch (e: RuntimeException) {
            hide()
            save(s.copy(enabled = false))
            p.message = "无法显示状态栏歌词，请检查悬浮窗权限"
        }
    }
}

@Composable
internal fun StatusLyricSettings(p: PlaybackService) {
    val bar = p.statusLyrics
    val s = bar.style
    DisposableEffect(bar) {
        bar.preview = true
        bar.update()
        onDispose { bar.preview = false; bar.update() }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val allowed = Settings.canDrawOverlays(p)
        bar.save(bar.style.copy(enabled = allowed))
        if (!allowed) p.message = "请允许 EchoMusic 显示在其他应用上层"
    }
    fun authorize() {
        runCatching { permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${p.packageName}"))) }
            .onFailure { p.message = "请在系统设置中开启悬浮窗权限" }
    }
    @Composable fun toggle(name: String, on: Boolean, change: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(name, 16, modifier = Modifier.weight(1f))
            Switch(on, change)
        }
    }
    @Composable fun slider(name: String, value: Int, range: IntRange, change: (Int) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(name, 14, modifier = Modifier.width(58.dp))
            Slider(value.toFloat(), { change(it.roundToInt()) }, Modifier.weight(1f),
                valueRange = range.first.toFloat()..range.last.toFloat())
            Label(value.toString(), 12, muted, modifier = Modifier.width(28.dp))
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        toggle("开启状态栏歌词", s.enabled) {
            if (it && !Settings.canDrawOverlays(p)) authorize() else bar.save(s.copy(enabled = it))
        }
        if (!s.enabled) {
            Label("在屏幕顶部显示歌词，可调节歌词区域和样式", 14, muted, lines = 2)
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp).widthIn(max = 260.dp)
                .fillMaxWidth(.8f).clip(RoundedCornerShape(18.dp))) {
                Image(painterResource(R.drawable.status_preview), null, Modifier.fillMaxWidth())
                Column(Modifier.padding(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Label("20:16", 10, Color.White)
                        Label("风把星光吹进夜里", 11, palette[2], true)
                        Label("5G  87%", 10, Color.White)
                    }
                    Spacer(Modifier.height(20.dp))
                    coil.compose.AsyncImage(R.mipmap.ic_launcher, null, Modifier.size(44.dp))
                    Label("EchoMusic", 10, Color.White)
                }
            }
        } else {
            toggle("点击播放暂停", s.tap) { bar.save(s.copy(tap = it)) }
            toggle("暂停时显示歌词 / 歌名", s.paused) { bar.save(s.copy(paused = it)) }
            @Composable fun choice(name: String, a: String, b: String, first: Boolean, change: (Boolean) -> Unit) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label(name, 16, modifier = Modifier.weight(1f))
                    Pill(a, active = first) { change(true) }
                    Pill(b, active = !first) { change(false) }
                }
            }
            choice("显示内容", "歌名", "歌词", s.title) { bar.save(s.copy(title = it)) }
            choice("对齐方式", "居左", "居中", !s.center) { bar.save(s.copy(center = !it)) }
            Column(Modifier.background(tile, RoundedCornerShape(16.dp)).padding(14.dp)) {
                slider("左右", s.x, 0..100) { bar.save(s.copy(x = it)) }
                slider("上下", s.y, 0..140) { bar.save(s.copy(y = it)) }
                slider("宽度", s.width, 20..100) { bar.save(s.copy(width = it)) }
                slider("透明度", s.transparency, 0..90) { bar.save(s.copy(transparency = it)) }
                slider("字号", s.size, 10..24) { bar.save(s.copy(size = it)) }
            }
            Horizontal {
                Label("颜色", 15)
                palette.forEachIndexed { i, color ->
                    val shape = RoundedCornerShape(10.dp)
                    Box(Modifier.size(40.dp).border(2.dp, if (s.color == i) tint else tile, shape)
                        .padding(5.dp).background(Brush.linearGradient(
                            0f to color, .5f to color, .5f to pending(color), 1f to pending(color)
                        ), shape).clickable { bar.save(s.copy(color = i)) })
                }
            }
            TextButton(modifier = Modifier.align(Alignment.CenterHorizontally), onClick = {
                bar.save(BarStyle(true, false, false, false, true, 50, 28, 54, 0, 13, 2))
            }) { Text("重置所有参数", color = tint) }
            Label("深色表示已唱部分，浅色表示待唱部分。长句会跟随进度移动。关闭暂停显示后，暂停约 3 秒隐藏。", 13, muted, lines = 5)
            Label("若看不到歌词，请检查悬浮窗权限，或向下调整位置避开系统状态栏。开启点击播放暂停后，歌词区域会接收触摸。", 13, muted, lines = 5)
            TextButton(onClick = ::authorize) { Text("检查悬浮窗权限") }
        }
    }
}
