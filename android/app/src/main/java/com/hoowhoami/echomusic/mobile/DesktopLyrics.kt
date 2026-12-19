package com.hoowhoami.echomusic.mobile

import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

private val colors = listOf("#31CFA1", "#FFFFFF", "#90C4FF", "#FFD480")
private val alignments = listOf("居左", "居中", "居右")

internal data class DesktopStyle(
    val enabled: Boolean = false,
    val locked: Boolean = false,
    val translation: Boolean = false,
    val roma: Boolean = false,
    val next: Boolean = true,
    val bold: Boolean = false,
    val size: Int = 20,
    val opacity: Int = 92,
    val color: Int = 0,
    val align: Int = 1
)

internal class DesktopLyrics(private val p: PlaybackService, private val scope: CoroutineScope) {
    private val prefs = p.getSharedPreferences("desktopLyrics", 0)
    var style by mutableStateOf(DesktopStyle(
        enabled = prefs.getBoolean("enabled", false),
        locked = prefs.getBoolean("locked", false),
        translation = prefs.getBoolean("translation", false),
        roma = prefs.getBoolean("roma", false),
        next = prefs.getBoolean("next", true),
        bold = prefs.getBoolean("bold", false),
        size = prefs.getInt("size", 20),
        opacity = prefs.getInt("opacity", 92),
        color = prefs.getInt("color", 0),
        align = prefs.getInt("align", 1)
    ))
        private set

    fun configure(s: DesktopStyle) {
        style = s
        prefs.edit().putBoolean("enabled", s.enabled).putBoolean("locked", s.locked)
            .putBoolean("translation", s.translation).putBoolean("roma", s.roma)
            .putBoolean("next", s.next).putBoolean("bold", s.bold)
            .putInt("size", s.size).putInt("opacity", s.opacity)
            .putInt("color", s.color).putInt("align", s.align).apply()
        rendered = null
        update()
    }

    private val manager by lazy { p.getSystemService(WindowManager::class.java)!! }
    private var view: TextView? = null
    internal val displayedText get() = view?.text?.toString()
    private var loaded: String? = null
    private var lines = emptyList<Line>()
    private var job: Job? = null
    private var rendered: Int? = null
    private var permissionCheck = 0L

    fun invalidateLyrics() {
        job?.cancel()
        loaded = null
        lines = emptyList()
        rendered = null
    }

    fun hide() {
        view?.let { runCatching { manager.removeViewImmediate(it) } }
        view = null
        invalidateLyrics()
    }

    private fun window(): TextView {
        val density = p.resources.displayMetrics.density
        val params = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP
            y = prefs.getInt("top", (110 * density).toInt())
        }
        val label = TextView(p).apply {
            val pad = (8 * density).toInt()
            setPadding(pad, pad, pad, pad)
            maxLines = 6
            background = GradientDrawable().apply {
                cornerRadius = 12 * density
                setColor(0x66000000)
            }
            setShadowLayer(4f, 0f, 2f, Color.BLACK)
            var start = 0f
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> start = event.rawY - params.y
                    MotionEvent.ACTION_MOVE -> {
                        val limit = (resources.displayMetrics.heightPixels - v.height).coerceAtLeast(0)
                        params.y = (event.rawY - start).toInt().coerceIn(0, limit)
                        runCatching { manager.updateViewLayout(v, params) }
                    }
                    MotionEvent.ACTION_UP -> prefs.edit().putInt("top", params.y).apply()
                }
                true
            }
        }
        manager.addView(label, params)
        view = label
        return label
    }

    fun update() {
        val song = p.current
        if (!style.enabled || !p.playing || song == null) {
            if (view != null) hide()
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (view == null || now >= permissionCheck) {
            permissionCheck = now + 2000
            if (!Settings.canDrawOverlays(p)) {
                configure(style.copy(enabled = false))
                return
            }
        }
        if (loaded != song.id) {
            invalidateLyrics()
            loaded = song.id
            job = scope.launch {
                val result = try { p.library.loadLyrics(song) }
                    catch (e: Exception) { ensureActive(); emptyList() }
                ensureActive()
                lines = result
                rendered = null
            }
        }
        val position = p.position + p.library.prefs.getInt("offset:${song.id}", 0)
        val index = lines.binarySearchBy(position) { it.at }.let { if (it < 0) -it - 2 else it }
        if (index == rendered) return
        val line = lines.getOrNull(index)
        val text = SpannableStringBuilder(line?.text?.ifBlank { song.title } ?: song.title)
        fun secondary(value: String?, color: Int) {
            if (value.isNullOrBlank()) return
            val from = text.length
            text.append("\n").append(value)
            text.setSpan(RelativeSizeSpan(.76f), from, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(ForegroundColorSpan(color), from, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (style.roma) secondary(line?.roma, Color.WHITE)
        if (style.translation) secondary(line?.translation, Color.WHITE)
        if (style.next) secondary(lines.getOrNull(index + 1)?.text, 0xCCFFFFFF.toInt())
        try {
            val label = view ?: window()
            val params = label.layoutParams as LayoutParams
            val flags = LayoutParams.FLAG_NOT_FOCUSABLE or
                (if (style.locked) LayoutParams.FLAG_NOT_TOUCHABLE else 0)
            // Keep locked overlays below the Android touch passthrough opacity limit.
            val alpha = (style.opacity / 100f).coerceAtMost(if (style.locked) .8f else 1f)
            if (params.flags != flags || params.alpha != alpha) {
                params.flags = flags
                params.alpha = alpha
                manager.updateViewLayout(label, params)
            }
            label.setTextColor(Color.parseColor(colors[style.color]))
            label.textSize = style.size.toFloat()
            label.typeface = if (style.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            label.gravity = listOf(Gravity.START, Gravity.CENTER, Gravity.END)[style.align]
            label.text = text
            rendered = index
        } catch (e: RuntimeException) {
            hide()
            configure(style.copy(enabled = false))
            p.message = "无法显示桌面歌词，请检查悬浮窗权限"
        }
    }
}

@Composable
internal fun DesktopLyricOptions(p: PlaybackService) {
    val desktop = p.desktop
    val s = desktop.style
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val allowed = Settings.canDrawOverlays(p)
        desktop.configure(desktop.style.copy(enabled = allowed))
        if (!allowed) p.message = "未授予悬浮窗权限，桌面歌词未开启"
    }
    Option("language", "桌面歌词", if (s.enabled) "开" else "关") {
        if (s.enabled || Settings.canDrawOverlays(p)) desktop.configure(s.copy(enabled = !s.enabled))
        else runCatching {
            permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${p.packageName}")))
        }.onFailure { p.message = "请在系统设置中允许 EchoMusic 显示在其他应用上层" }
    }
    if (!s.enabled) return
    Label("播放时显示，暂停时隐藏。上下拖动调整位置，锁定后可点按下方应用。", 13, muted, lines = 3)
    Horizontal {
        Pill("锁定", active = s.locked) { desktop.configure(s.copy(locked = !s.locked)) }
        Pill("下一句", active = s.next) { desktop.configure(s.copy(next = !s.next)) }
        Pill("翻译", active = s.translation) { desktop.configure(s.copy(translation = !s.translation)) }
        Pill("音译", active = s.roma) { desktop.configure(s.copy(roma = !s.roma)) }
    }
    Horizontal {
        alignments.forEachIndexed { i, title ->
            Pill(title, active = s.align == i) { desktop.configure(s.copy(align = i)) }
        }
        Pill("加粗", active = s.bold) { desktop.configure(s.copy(bold = !s.bold)) }
    }
    Horizontal {
        listOf("薄荷绿", "白色", "浅蓝", "暖黄").forEachIndexed { i, title ->
            Pill(title, active = s.color == i) { desktop.configure(s.copy(color = i)) }
        }
    }
    Label("桌面歌词大小  ${s.size}", 15)
    Slider(s.size.toFloat(), { desktop.configure(s.copy(size = it.roundToInt())) }, valueRange = 12f..36f)
    Label("不透明度  ${s.opacity}%" + if (s.locked) "（锁定时最高 80%）" else "", 15)
    Slider(s.opacity.toFloat(), { desktop.configure(s.copy(opacity = it.roundToInt())) }, valueRange = 25f..100f)
}
