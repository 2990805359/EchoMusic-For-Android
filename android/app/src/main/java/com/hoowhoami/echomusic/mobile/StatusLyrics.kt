package com.hoowhoami.echomusic.mobile

import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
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

private val palette = listOf(0xff55eca8, 0xffff86aa, 0xff74caff, 0xffb694ff, 0xffffca71, 0xffffffff, 0xff191919).map { Color(it) }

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
    private var label: TextView? = null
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
        if (!s.enabled || (!preview && (song == null || !p.playing && !s.paused))) {
            if (label != null || job != null) hide()
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (label == null || now >= checkAt) {
            checkAt = now + 2000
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
        val text = when {
            song == null || (!p.playing && !s.paused) -> "将在歌曲播放时展示歌词"
            s.title -> song.title
            else -> {
                val pos = p.position + p.library.prefs.getInt("offset:${song.id}", 0)
                val i = lines.binarySearchBy(pos) { it.at }.let { if (it < 0) -it - 2 else it }
                lines.getOrNull(i)?.text?.takeIf { it.isNotBlank() } ?: song.title
            }
        }
        try {
            val metrics = p.resources.displayMetrics
            val v = label ?: TextView(p).apply {
                setSingleLine()
                ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
                isSelected = true
                marqueeRepeatLimit = -1
                setShadowLayer(3f, 0f, 1f, android.graphics.Color.BLACK)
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
                if (label == null) wm.addView(v, params) else wm.updateViewLayout(v, params)
                label = v
                rendered = s
            }
            if (v.text.toString() != text) v.text = text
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
                        .padding(5.dp).background(color, shape).clickable { bar.save(s.copy(color = i)) })
                }
            }
            Label("部分系统会遮挡状态栏区域，可向下调整歌词位置。开启点击播放暂停后，歌词区域会接收触摸。", 13, muted, lines = 4)
            TextButton(onClick = ::authorize) { Text("检查悬浮窗权限") }
        }
    }
}
