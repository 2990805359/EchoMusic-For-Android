package com.hoowhoami.echomusic.mobile

import android.content.Intent
import android.content.res.Configuration
import androidx.compose.ui.graphics.toArgb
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
import android.widget.LinearLayout
import android.widget.Toast
import android.view.View
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.PathParser
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

private val colors = listOf("#31CFA1", "#FFFFFF", "#90C4FF", "#FFD480", "#FF953D", "#36BAFF", "#BC70FF", "#FF4587")
private val colorNames = listOf("薄荷绿", "白色", "浅蓝", "暖黄", "橙色", "天蓝", "紫色", "粉色")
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
        val lockChanged = style.locked != s.locked
        if (lockChanged) {
            root?.removeCallbacks(collapse)
            setCollapsed(false)
        }
        style = s
        prefs.edit().putBoolean("enabled", s.enabled).putBoolean("locked", s.locked)
            .putBoolean("translation", s.translation).putBoolean("roma", s.roma)
            .putBoolean("next", s.next).putBoolean("bold", s.bold)
            .putInt("size", s.size).putInt("opacity", s.opacity)
            .putInt("color", s.color).putInt("align", s.align).apply()
        rendered = null
        update()
        if (lockChanged && !s.locked) scheduleCollapse()
    }

    private val manager by lazy { p.getSystemService(WindowManager::class.java)!! }
    private var view: KaraokeLabel? = null
    private var root: LinearLayout? = null
    private var palette = false
    private var controlsKey: List<Any>? = null
    fun setLocked(locked: Boolean) {
        palette = false
        configure(style.copy(locked = locked))
        if (!style.enabled) return
        runCatching {
            p.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        toast(if (locked) "桌面歌词已锁定，可下拉通知栏解锁" else "桌面歌词已解锁")
    }
    private val paths by lazy {
        org.json.JSONObject(p.assets.open("icons.json").bufferedReader().use { it.readText() })
            .put("lock", "M6 10h12a2 2 0 0 1 2 2v8a2 2 0 0 1 -2 2h-12a2 2 0 0 1 -2 -2v-8a2 2 0 0 1 2 -2 M7 10v-3a5 5 0 0 1 10 0v3")
    }
    private fun dp(n: Int) = (n * p.resources.displayMetrics.density).roundToInt()
    private fun toast(text: String) = Toast.makeText(p, text, Toast.LENGTH_SHORT).show()

    private val emptySong = Song("EchoMusic · 等待播放", "")

    private var collapsed = false
    private val collapse = Runnable { setCollapsed(true) }

    private fun scheduleCollapse() {
        val panel = root ?: return
        panel.removeCallbacks(collapse)
        if (!style.locked && !collapsed) panel.postDelayed(collapse, 3000L)
    }

    private fun setCollapsed(value: Boolean) {
        val panel = root ?: return
        if (collapsed == value || style.locked) return
        collapsed = value
        palette = false
        // Compensate for the toolbar so the lyric stays at the same screen position.
        val params = panel.layoutParams as LayoutParams
        params.y = (params.y + if (value) dp(44) else -dp(44)).coerceAtLeast(0)
        runCatching { manager.updateViewLayout(panel, params) }
        controls(p.current ?: emptySong)
    }

    private fun controls(song: Song) {
        val panel = root ?: return
        val liked = song !== emptySong && p.pages().liked(song)
        val dark = (p.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val accent = themePalette(p.library.theme, dark, p.library.accent,
            p.plugins.active(STATIC), p.plugins.theme == 1).primary.toArgb()
        val hidden = style.locked || collapsed
        val key = listOf(style, palette, liked, p.playing, hidden, accent)
        if (key == controlsKey) return
        view?.invalidate()
        controlsKey = key
        val label = view ?: return
        panel.removeAllViews()
        panel.background = if (hidden) null else GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(0x80000000.toInt())
        }
        fun row() = LinearLayout(p).apply {
            gravity = Gravity.CENTER_VERTICAL
            panel.addView(this, -1, dp(44))
        }
        fun LinearLayout.button(icon: String, title: String, color: Int = Color.WHITE, click: () -> Unit) {
            val path = PathParser.createPathFromPathData(paths.getString(icon))
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = if (icon.endsWith("-filled")) Paint.Style.FILL else Paint.Style.STROKE
                strokeWidth = 1.7f
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            val control = object : View(p) {
                override fun onDraw(canvas: Canvas) {
                    val size = minOf(width, height) * .60f
                    canvas.translate((width - size) / 2, (height - size) / 2)
                    canvas.scale(size / 24, size / 24)
                    canvas.drawPath(path, paint)
                }
            }
            control.contentDescription = title
            control.setOnClickListener { click() }
            addView(control, LinearLayout.LayoutParams(0, -1, 1f))
        }
        if (!hidden) row().apply {
            button("music", "打开 EchoMusic", accent) {
                p.startActivity(Intent(p, MainActivity::class.java).setAction(OPEN_PLAYER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            addView(View(p), LinearLayout.LayoutParams(0, 1, 4f))
            button("lock", "锁定桌面歌词") {
                setLocked(true)
            }
            button("x", "关闭桌面歌词") { configure(style.copy(enabled = false)) }
        }
        panel.addView(label, -1, -2)
        if (hidden) return
        row().apply {
            button("settings", "桌面歌词设置", if (palette) Color.parseColor(colors[style.color]) else Color.WHITE) {
                palette = !palette
                update()
            }
            button("player-skip-back", "上一首") { p.step(false) }
            button(if (p.playing) "player-pause" else "player-play", if (p.playing) "暂停" else "播放") {
                p.toggle()
                update()
            }
            button("player-skip-forward", "下一首") { p.step(true) }
            button(if (liked) "heart-filled" else "heart", if (liked) "取消喜欢" else "我喜欢",
                if (liked) Color.parseColor("#FF6585") else Color.WHITE) {
                p.current?.let { p.pages().toggleLike(p, it, { toast("请先在 EchoMusic 登录酷狗") }, ::toast) }
            }
        }
        if (palette) row().apply {
            fun tile(title: String, caption: String, shade: Int? = null, click: () -> Unit) {
                val cell = android.widget.FrameLayout(p)
                val text = TextView(p).apply {
                    text = caption
                    gravity = Gravity.CENTER
                    textSize = 17f
                    setTextColor(if (shade == Color.WHITE) Color.BLACK else Color.WHITE)
                    if (shade != null) background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(shade)
                    }
                }
                cell.addView(text, android.widget.FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER))
                cell.contentDescription = title
                cell.setOnClickListener { click() }
                addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
            }
            listOf(0, 4, 5, 6, 7).forEach { i ->
                tile("歌词颜色 ${colorNames[i]}", if (style.color == i) "✓" else "", Color.parseColor(colors[i])) {
                    configure(style.copy(color = i))
                }
            }
            tile("增大字号", "T+") { configure(style.copy(size = minOf(36, style.size + 2))) }
            tile("减小字号", "T−") { configure(style.copy(size = maxOf(12, style.size - 2))) }
        }
    }
    internal val displayedText get() = view?.text?.toString()
    private var loaded: String? = null
    private var lines = emptyList<Line>()
    private var job: Job? = null
    private var lastPosition = -1L
    private var rendered: Int? = null
    private var permissionCheck = 0L

    fun invalidateLyrics() {
        job?.cancel()
        loaded = null
        lines = emptyList()
        rendered = null
    }

    fun hide() {
        root?.removeCallbacks(collapse)
        collapsed = false
        root?.let { runCatching { manager.removeViewImmediate(it) } }
        root = null
        controlsKey = null
        palette = false
        view = null
        invalidateLyrics()
    }

    private fun window(): KaraokeLabel {
        val density = p.resources.displayMetrics.density
        val params = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP
            y = prefs.getInt("top", (110 * density).toInt())
        }
        val panel = object : LinearLayout(p) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    removeCallbacks(collapse)
                    setCollapsed(false)
                }
                val handled = super.dispatchTouchEvent(event)
                if (!handled || event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL) scheduleCollapse()
                return handled
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        val label = KaraokeLabel(p, false).apply {
            val pad = (8 * density).toInt()
            setPadding(pad, pad, pad, pad)
            maxLines = 6
            setShadowLayer(4f, 0f, 2f, Color.BLACK)
            var start = 0f
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> start = event.rawY - params.y
                    MotionEvent.ACTION_MOVE -> {
                        val limit = (resources.displayMetrics.heightPixels - panel.height).coerceAtLeast(0)
                        params.y = (event.rawY - start).toInt().coerceIn(0, limit)
                        runCatching { manager.updateViewLayout(panel, params) }
                    }
                    MotionEvent.ACTION_UP -> prefs.edit().putInt("top", params.y).apply()
                }
                true
            }
        }
        params.width = (p.resources.displayMetrics.widthPixels - dp(18)).coerceAtLeast(1)
        panel.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val limit = (p.resources.displayMetrics.heightPixels - (bottom - top)).coerceAtLeast(0)
            if (params.y > limit && root === panel) {
                params.y = limit
                runCatching { manager.updateViewLayout(panel, params) }
            }
        }
        manager.addView(panel, params)
        root = panel
        view = label
        scheduleCollapse()
        return label
    }

    fun update() {
        val song = p.current ?: emptySong
        if (!style.enabled) {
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
            if (song !== emptySong) job = scope.launch {
                val result = try { p.library.loadLyrics(song) }
                    catch (e: Exception) { ensureActive(); emptyList() }
                ensureActive()
                lines = result
                rendered = null
            }
        }
        val offset = p.library.prefs.getInt("offset:${song.id}", 0)
        val position = p.position + offset
        if (view?.offset != offset || !p.playing && lastPosition != position) view?.invalidate()
        lastPosition = position
        view?.offset = offset
        val index = lines.binarySearchBy(position) { it.at }.let { if (it < 0) -it - 2 else it }
        if (index == rendered) {
            controls(song)
            return
        }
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
            controls(song)
            val panel = requireNotNull(root)
            val params = panel.layoutParams as LayoutParams
            val flags = LayoutParams.FLAG_NOT_FOCUSABLE or
                (if (style.locked) LayoutParams.FLAG_NOT_TOUCHABLE else 0)
            // Keep locked overlays below the Android touch passthrough opacity limit.
            val alpha = (style.opacity / 100f).coerceAtMost(if (style.locked) .8f else 1f)
            if (params.flags != flags || params.alpha != alpha) {
                params.flags = flags
                params.alpha = alpha
                manager.updateViewLayout(panel, params)
            }
            label.setTextColor(Color.parseColor(colors[style.color]))
            label.textSize = style.size.toFloat()
            label.setTypeface(p.library.fonts.current.face, if (style.bold) Typeface.BOLD else Typeface.NORMAL)
            label.gravity = listOf(Gravity.START, Gravity.CENTER, Gravity.END)[style.align]
            label.line = line?.takeIf { it.text.isNotBlank() }
            label.next = lines.getOrNull(index + 1)?.at
            label.offset = offset
            label.pendingColor = if (style.color == 1) 0x88FFFFFF.toInt() else Color.WHITE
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
    Label("拖动歌词调整位置，点音符返回播放页，点齿轮调颜色和字号。锁定后触摸穿透，可在通知栏点锁或回到这里解锁。", 13, muted, lines = 3)
    Horizontal {
        Pill(if (s.locked) "解锁" else "锁定", active = s.locked) { desktop.setLocked(!s.locked) }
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
        colorNames.forEachIndexed { i, title ->
            Pill(title, active = s.color == i) { desktop.configure(s.copy(color = i)) }
        }
    }
    Label("桌面歌词大小  ${s.size}", 15)
    Slider(s.size.toFloat(), { desktop.configure(s.copy(size = it.roundToInt())) }, valueRange = 12f..36f)
    Label("不透明度  ${s.opacity}%" + if (s.locked) "（锁定时最高 80%）" else "", 15)
    Slider(s.opacity.toFloat(), { desktop.configure(s.copy(opacity = it.roundToInt())) }, valueRange = 25f..100f)
}
