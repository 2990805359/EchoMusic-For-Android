package com.hoowhoami.echomusic.mobile

import android.content.*
import android.os.*
import android.widget.Toast
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.*
import org.json.JSONObject

internal const val OPEN_PLAYER = "com.hoowhoami.echomusic.mobile.OPEN_PLAYER"

class MainActivity : ComponentActivity(), ServiceConnection {
    private var service by mutableStateOf<PlaybackService?>(null)
    private var bound = false
    private var openPlayer by mutableStateOf(false)

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (Diagnostics.enabled && ev.actionMasked in listOf(0, 1, 3))
            Diagnostics.record("触控 action=${ev.actionMasked} 持续=${ev.eventTime - ev.downTime}ms")
        return super.dispatchTouchEvent(ev)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == OPEN_PLAYER) openPlayer = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openPlayer = savedInstanceState == null && intent.action == OPEN_PLAYER &&
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        enableEdgeToEdge()
        val launchPrefs = getSharedPreferences("echo", MODE_PRIVATE)
        val extensions = getSharedPreferences("extensions", MODE_PRIVATE)
        // Keep the current resolution. The display policy can still reduce the requested rate.
        @Suppress("DEPRECATION")
        val screen = windowManager.defaultDisplay
        val mode = screen.mode
        val peak = screen.supportedModes.filter {
            it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight
        }.maxOfOrNull { it.refreshRate } ?: mode.refreshRate
        if (peak > 60f) {
            window.attributes = window.attributes.apply { preferredRefreshRate = peak }
            if (Build.VERSION.SDK_INT >= 35)
                window.decorView.requestedFrameRate = android.view.View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        }
        setContent {
            var icons by remember { mutableStateOf<JSONObject?>(null) }
            var reveal by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                val data = async(Dispatchers.IO) {
                    JSONObject(assets.open("icons.json").bufferedReader().use { it.readText() })
                }
                // Draw the launch screen before starting the service on the main thread.
                withFrameNanos { }
                bound = bindService(
                    Intent(this@MainActivity, PlaybackService::class.java).setAction("echo.local"),
                    this@MainActivity,
                    BIND_AUTO_CREATE,
                )
                icons = data.await()
            }
            val player = service
            val loaded = icons
            if (player != null && loaded != null) CompositionLocalProvider(LocalIcons provides loaded) {
                LaunchedEffect(player) {
                    withFrameNanos { }
                    player.refreshPlaybackCard()
                    reveal = true
                }
                EchoMusic(player, openPlayer) { openPlayer = false }
                if (Build.VERSION.SDK_INT >= 33) {
                    val permission = android.Manifest.permission.POST_NOTIFICATIONS
                    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
                        if (allowed) player.refreshPlaybackCard()
                    }
                    var resumed by remember { mutableStateOf(false) }
                    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                        resumed = true
                        onPauseOrDispose { resumed = false }
                    }
                    LaunchedEffect(player, resumed) {
                        if (resumed && !player.library.prefs.getBoolean("notificationAsked", false) &&
                            checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            player.library.prefs.edit().putBoolean("notificationAsked", true).apply()
                            launcher.launch(permission)
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = !reveal || player == null,
                enter = EnterTransition.None,
                exit = fadeOut(tween(240)),
            ) {
                val systemDark = isSystemInDarkTheme()
                val palette = remember(systemDark) { launchPalette(launchPrefs, extensions, systemDark) }
                if (player == null || loaded == null) SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !palette.dark
                        isAppearanceLightNavigationBars = !palette.dark
                    }
                }
                LaunchCover(palette)
            }
        }
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        service = (binder as PlaybackService.Connection).service
    }

    override fun onServiceDisconnected(name: ComponentName) {
        service = null
    }

    override fun onDestroy() {
        if (bound) unbindService(this)
        super.onDestroy()
    }
}

@Composable
private fun LaunchCover(palette: ThemePalette) {
    val pulse = rememberInfiniteTransition(label = "launch")
    val phase by pulse.animateFloat(
        0f, 6.283185f, infiniteRepeatable(tween(940, easing = LinearEasing)), label = "wave",
    )
    Column(
        Modifier.fillMaxSize().background(palette.wash),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            androidx.compose.ui.res.painterResource(R.mipmap.ic_launcher), "EchoMusic",
            Modifier.size(96.dp).clip(RoundedCornerShape(22.dp)),
        )
        Spacer(Modifier.height(24.dp))
        Canvas(Modifier.size(48.dp, 28.dp)) {
            for (i in -2..2) {
                val x = center.x + i * 8.dp.toPx()
                val h = (6f + 4f * kotlin.math.sin(phase + i * 1.2f)).dp.toPx()
                drawLine(palette.primary, androidx.compose.ui.geometry.Offset(x, center.y - h),
                    androidx.compose.ui.geometry.Offset(x, center.y + h), 4.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

val LocalIcons = staticCompositionLocalOf { JSONObject() }
private val glyphs = java.util.WeakHashMap<JSONObject, MutableMap<String, ImageVector>>()
val ink: Color
    @Composable get() = MaterialTheme.colorScheme.onBackground
val muted: Color
    @Composable get() = ink.copy(alpha = .61f)
val tint: Color
    @Composable get() = MaterialTheme.colorScheme.primary
val tile: Color
    @Composable get() = MaterialTheme.colorScheme.surfaceVariant
val accents = listOf(0xffb65b1e, 0xff0071e3, 0xff15815e, 0xffa94766, 0xff7452bd).map { Color(it) }

internal data class ThemePalette(val dark: Boolean, val primary: Color, val background: Color, val wash: Color)

internal fun launchPalette(prefs: SharedPreferences, plugins: SharedPreferences, systemDark: Boolean): ThemePalette {
    val skin = !plugins.getBoolean("safe", false) &&
        STATIC in plugins.getStringSet("enabled", null).orEmpty() &&
        STATIC in plugins.getStringSet("installed", null).orEmpty()
    return themePalette(prefs.getInt("theme", 0), systemDark, prefs.getInt("accent", 1),
        skin, plugins.getInt("theme", 0) == 1)
}

internal fun themePalette(mode: Int, systemDark: Boolean, index: Int, skin: Boolean, pink: Boolean): ThemePalette {
    val dark = when (mode) {
        1 -> false
        2 -> true
        else -> systemDark
    }
    val accent = if (skin) (if (pink) Color(0xffe10b65) else Color(0xff0165ab))
        else accents.getOrElse(index) { accents[1] }
    val primary = if (dark) lerp(accent, Color.White, .43f) else accent
    val bg = if (dark) Color(0xff19191b) else Color(0xfffafafa)
    val wash = lerp(
        bg,
        if (skin) (if (pink) Color(0xffeb8fa2) else Color(0xff80e3e5))
        else if (index == 0) Color(0xffff9955) else accent,
        if (skin) (if (dark) .23f else .52f) else if (dark) .12f else .18f,
    )
    return ThemePalette(dark, primary, bg, wash)
}
val modes = listOf("列表循环", "单曲循环", "随机播放", "顺序播放")
val modeIcons = listOf("repeat", "repeat-once", "arrows-shuffle", "sort-ascending")

@Composable
fun Glyph(name: String, size: Int = 22, color: Color = ink, label: String? = null) {
    val icons = LocalIcons.current
    val vector =
        remember(name, icons) {
            val cache = glyphs.getOrPut(icons) { mutableMapOf() }
            cache[name]?.let { return@remember it }
            val filled = name.endsWith("-filled")
            ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
                .apply {
                    addPath(
                        PathParser()
                            .parsePathString(icons.optString(name, icons.optString("music")))
                            .toNodes(),
                        fill = if (filled) SolidColor(Color.Black) else null,
                        stroke = if (!filled) SolidColor(Color.Black) else null,
                        strokeLineWidth = 1.75f,
                        strokeLineCap = StrokeCap.Round,
                        strokeLineJoin = StrokeJoin.Round,
                    )
                }
                .build().also { cache[name] = it }
        }
    Icon(vector, label, Modifier.size(size.dp), tint = color)
}

@Composable
internal fun Modifier.pressFeedback(scale: Float, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val factor = animateFloatAsState(if (pressed) scale else 1f, tween(if (pressed) 85 else 155))
    return clickable(source, indication = null, onClick = onClick)
        .graphicsLayer {
            scaleX = factor.value
            scaleY = factor.value
            alpha = 1f - .22f * (1f - factor.value) / (1f - scale)
        }.then(if (focused) Modifier.background(tint.copy(.1f), RoundedCornerShape(16.dp)) else Modifier)
}

@Composable
fun Action(
    name: String,
    label: String,
    color: Color = ink,
    size: Int = 22,
    bg: Color = Color.Transparent,
    touch: Int = 46,
    softPress: Boolean = false,
    onClick: () -> Unit,
) {
    val runAction = { Diagnostics.record("操作 $name"); onClick() }
    Box(
        Modifier.size(touch.dp).clip(CircleShape).background(bg).let {
            if (softPress) it.pressFeedback(.88f, runAction) else it.clickable(onClick = runAction)
        },
        contentAlignment = Alignment.Center,
    ) {
        Glyph(name, size, color, label)
    }
}

@Composable
fun Label(
    s: String,
    size: Int = 14,
    color: Color = ink,
    bold: Boolean = false,
    modifier: Modifier = Modifier,
    lines: Int = 1,
) {
    Text(
        s,
        modifier = modifier,
        fontSize = size.sp,
        lineHeight = (size * 1.38).sp,
        color = color,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Cover(
    url: String,
    size: Int,
    radius: Int = 10,
    color: Color = tint,
    modifier: Modifier = Modifier,
    artwork: coil.compose.AsyncImagePainter? = null,
) {
    Box(
        modifier
            .size(size.dp)
            .clip(RoundedCornerShape(radius.dp))
            .background(
                Brush.linearGradient(listOf(color.copy(alpha = .12f), color.copy(alpha = .3f)))
            ),
        Alignment.Center,
    ) {
        if (artwork != null) {
            if (artwork.state !is coil.compose.AsyncImagePainter.State.Success)
                Glyph("disc", (size * .53f).toInt(), color)
            Image(artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (url.isNotEmpty()) {
            AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else Glyph("disc", (size * .53f).toInt(), color)
    }
}

@Composable
fun Pill(title: String, icon: String = "", active: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp))
            .background(if (active) tint.copy(alpha = .13f) else tile)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon.isNotEmpty()) Glyph(icon, 16, if (active) tint else muted)
        Label(title, 13, if (active) tint else ink, active)
    }
}

@Composable
fun Heading(title: String, more: String = "", click: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(title, 18, bold = true, modifier = Modifier.weight(1f))
        if (more.isNotEmpty()) Pill(more, if (more == "播放全部") "player-play" else "", true, click)
    }
}

@Composable
fun Choice(icon: String, title: String, checked: Boolean, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(12.dp))
        .selectable(checked, role = Role.RadioButton, onClick = action).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, 21, tint)
        Spacer(Modifier.width(13.dp))
        Label(title, 15, if (checked) tint else ink, modifier = Modifier.weight(1f))
        if (checked) Glyph("check", 20, tint, "已选中")
    }
}

@Composable
fun Option(icon: String, title: String, sub: String = "", onLongClick: (() -> Unit)? = null, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onLongClick = onLongClick, onClick = { Diagnostics.record("菜单 $icon"); action() })
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, 21, tint)
        Spacer(Modifier.width(13.dp))
        Label(title, 15, modifier = Modifier.weight(1f))
        if (sub.isNotEmpty()) Label(sub, 13, muted, modifier = Modifier.widthIn(max = 170.dp))
        Glyph("chevron-right", 17, muted)
    }
}

class Navigation(val p: PlaybackService) {
    val library
        get() = p.library

    var pluginDetail by mutableStateOf<org.json.JSONObject?>(null)
    var reselect: (() -> Unit)? = null
    var reduced by mutableStateOf(library.prefs.getBoolean("reduceMotion", false))
    var tab by mutableIntStateOf(0)
    val stack = mutableStateListOf<Entry>()
    internal val expandedSettings = mutableStateListOf<String>()
    val page
        get() = stack.lastOrNull()

    var full by mutableStateOf(false)
    var rewardOpen by mutableStateOf(false)
    var lyrics by mutableStateOf(false)
    var sheet by mutableStateOf("")
    var editingPlaylist by mutableStateOf(false)
    var sortOpen by mutableStateOf(false)
    var clearDownloads by mutableStateOf(false)
    var selectingAll by mutableStateOf(false)
    var selectPlaylist by mutableStateOf<(() -> Unit)?>(null)
    fun selectAll(songs: List<Song>) {
        if (selection.isEmpty()) return
        selection.clear()
        selection.addAll(songs.distinctBy { it.id })
    }
    val selection = mutableStateListOf<Song>()
    var addSongs by mutableStateOf(emptyList<Song>())
    fun toggleSelection(song: Song) {
        if (!selection.removeAll { it.id == song.id }) selection.add(song)
    }

    var actionSong by mutableStateOf<Song?>(null)
    var dialog by mutableStateOf("")
    var homeReady by mutableStateOf<AccountShelf?>(null)
    var updateVisible by mutableStateOf(false)
    var updateCheck by mutableIntStateOf(0)
    var searchText by mutableStateOf("")
    var searchFor by mutableStateOf("")
    var searchType by mutableStateOf("song")
    var retry by mutableIntStateOf(0)
    var scanProgress by mutableStateOf("")
    var scanReport by mutableStateOf("")
    lateinit var libraryScope: kotlinx.coroutines.CoroutineScope
    var importing by mutableStateOf(false)
    var lyricRevision by mutableIntStateOf(0)
    var pickMusic: () -> Unit = {}
    var pickLyric: () -> Unit = {}

    private val playerReturns = mutableSetOf<Int>()

    fun open(e: Entry) {
        Diagnostics.record("打开 ${e.kind}")
        selection.clear()
        if (e.kind == "settings") expandedSettings.clear()
        if (e.kind == "search") editSearch("")
        if (full && e.kind == "comments") playerReturns.add(stack.size)
        full = false
        sheet = ""
        stack.add(e)
    }

    fun go(title: String, kind: String, id: String = "") = open(Entry(title, kind, id))

    fun logout() {
        dialog = ""
        sheet = ""
        full = false
        rewardOpen = false
        selection.clear()
        playerReturns.clear()
        stack.clear()
        tab = 2
        p.logout()
    }

    fun back() {
        Diagnostics.record("返回")
        sortOpen = false
        clearDownloads = false
        editingPlaylist = false
        when {
            sheet.isNotEmpty() -> sheet = ""
            full -> full = false
            selection.isNotEmpty() -> selection.clear()
            page?.kind == "extensions" && pluginDetail != null -> pluginDetail = null
            stack.isNotEmpty() -> {
                stack.removeAt(stack.lastIndex)
                if (playerReturns.remove(stack.size) && p.current != null) full = true
            }
            else -> tab = 0
        }
    }

    fun editSearch(text: String) {
        selection.clear()
        searchText = text
        searchFor = ""
        if (text.isBlank()) searchType = "song"
    }

    fun search(term: String) {
        Diagnostics.record("搜索 type=$searchType length=${term.length}")
        selection.clear()
        searchText = term.trim()
        searchFor = searchText
        if (searchFor.isNotEmpty()) library.search(searchFor)
        else searchType = "song"
    }

    var flashing by mutableStateOf<String?>(null)
    private var flashRequest = 0
    suspend fun flash(song: Song) {
        val request = ++flashRequest
        try {
            repeat(2) {
                if (flashRequest != request) return
                flashing = song.id
                kotlinx.coroutines.delay(250)
                if (flashRequest != request) return
                flashing = null
                kotlinx.coroutines.delay(170)
            }
        } finally {
            if (request == flashRequest) flashing = null
        }
    }

    fun more(s: Song) {
        actionSong = s
        addSongs = listOf(s)
        sheet = "song"
    }

    fun playTrack(songs: List<Song>, i: Int) {
        if (!library.insertSingle) return play(songs, i)
        val song = songs[i]
        val origin = page?.resumeKey(library.shelf.owner)
        when {
            p.queue.isEmpty() -> p.play(listOf(song), origin = origin)
            p.current?.id == song.id -> { p.setOrigin(p.index, origin); p.select(p.index) }
            else -> {
                if (p.queue.getOrNull(p.index + 1)?.id != song.id) p.enqueue(song, true, announce = false, origin = origin)
                else p.setOrigin(p.index + 1, origin)
                p.select(p.index + 1)
            }
        }
        full = true
        lyrics = false
    }

    fun play(songs: List<Song>, i: Int = 0, ms: Long = 0, source: Entry? = null, data: PagedResults? = null) {
        selection.clear()
        p.play(songs, i, ms, origin = page?.resumeKey(library.shelf.owner), source = source, page = data)
        if (songs.isNotEmpty()) {
            full = true
            lyrics = false
        }
    }
}

@Composable
fun EchoMusic(p: PlaybackService, openPlayer: Boolean = false, consumed: () -> Unit = {}) {
    val nav = remember(p) { Navigation(p) }
    LaunchedEffect(openPlayer, p) {
        if (openPlayer) {
            if (p.current != null) {
                nav.sheet = ""
                nav.dialog = ""
                nav.rewardOpen = false
                p.plugins.mirrors.open = false
                nav.selection.clear()
                nav.lyrics = false
                nav.full = true
            }
            consumed()
        }
    }
    val pages = p.pages()
    CompositionLocalProvider(LocalPages provides pages) { EchoContent(nav) }
}

@Composable
private fun EchoContent(nav: Navigation) {
    val p = nav.p
    val pages = LocalPages.current
    val lib = p.library
    val scope = rememberCoroutineScope()
    ObserveDiagnostics(nav)
    nav.libraryScope = scope
    val shelf = lib.shelf
    if (shelf.owner.isNotEmpty()) {
        if (nav.homeReady === shelf) androidx.lifecycle.compose.LifecycleResumeEffect(shelf) {
            val entry = scope.launch {
                delay(1000)
                if (lib.shelf === shelf) p.rewards.enter()
            }
            onPauseOrDispose { entry.cancel() }
        }
        androidx.lifecycle.compose.LifecycleResumeEffect(shelf) {
            val task = scope.launch {
                while (isActive) {
                    shelf.refreshVip(lib.api)
                    repeat(30) {
                        val now = System.currentTimeMillis()
                        val next = shelf.terms.mapNotNull { it.expires }.filter { it > now }.minOrNull()
                        delay(if (next == null) 10000L else minOf(10000L, next - now))
                        shelf.now = System.currentTimeMillis()
                    }
                }
            }
            onPauseOrDispose { task.cancel() }
        }
    }
    LaunchedEffect(shelf, shelf.revision) {
        shelf.load(lib.api)
        if (shelf.error.isEmpty()) pages.syncLikes(shelf.lists.likedEntry())
    }
    val context = LocalContext.current
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty())
                scope.launch {
                    nav.importing = true
                    try {
                        val songs = lib.import(uris)
                        val results = nav.matchFiles(context, songs) { nav.scanProgress = "匹配中 $it/${songs.size}" }
                        nav.scanReport = scanReport(uris.size, songs.size, results)
                        if (songs.isNotEmpty() && nav.page?.kind != "local") nav.go("本地音乐", "local")
                    } finally {
                        nav.scanProgress = ""
                        nav.importing = false
                    }
                }
        }
    var target by remember { mutableStateOf<Song?>(null) }
    val textPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val s = target
            if (uri != null && s != null)
                scope.launch {
                    p.message =
                        runCatching {
                                withContext(Dispatchers.IO) {
                                    val data =
                                        context.contentResolver
                                            .openInputStream(uri)!!
                                            .bufferedReader()
                                            .use {
                                                val buf = CharArray(512 * 1024)
                                                val count = it.read(buf)
                                                buildString {
                                                    if (count > 0) append(buf, 0, count)
                                                    while (length < buf.size) {
                                                        val n = it.read(buf)
                                                        if (n < 0) break
                                                        append(buf, 0, n)
                                                    }
                                                }
                                            }
                                    require(
                                        data.length < 512 * 1024 && parsePlaybackLyrics(data).isNotEmpty()
                                    )
                                    lib.lyricsFile(s).writeText(data)
                                    lib.prefs.edit().remove("lyricsMode:" + s.id).remove("restoreRef:" + s.id).apply()
                                }
                                nav.lyricRevision++
                                nav.p.desktop.invalidateLyrics()
                                nav.p.statusLyrics.hide()
                                "已导入歌词"
                            }
                            .getOrDefault("请选择带时间轴的 UTF-8 歌词文件")
                }
        }
    nav.pickMusic = { if (!nav.importing) picker.launch(arrayOf("audio/*", "application/ogg")) }
    nav.pickLyric = {
        target = p.current
        textPicker.launch(arrayOf("*/*"))
    }
    val (dark, primary, bg, wash) = themePalette(lib.theme, isSystemInDarkTheme(), lib.accent,
        p.plugins.active(STATIC), p.plugins.theme == 1)
    val colors =
        if (dark)
            darkColorScheme(
                primary = primary,
                background = bg,
                surface = Color(0xff242428),
                surfaceVariant = Color.White.copy(.073f),
                onBackground = Color(0xfff8f5f3),
            )
        else
            lightColorScheme(
                primary = primary,
                background = bg,
                surface = Color(0xfffdfbf9),
                surfaceVariant = Color.Black.copy(.052f),
                onBackground = Color(0xff201e1d),
            )
    val view = LocalView.current
    SideEffect {
        val window = (context as? ComponentActivity)?.window
        if (window != null)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark && !nav.full
                isAppearanceLightNavigationBars = !dark && !nav.full
            }
    }
    LaunchedEffect(p.message) {
        if (p.message.isNotEmpty()) {
            Toast.makeText(context, p.message, Toast.LENGTH_SHORT).show()
            p.message = ""
        }
    }
    BackHandler(nav.selection.isNotEmpty() || nav.full || nav.page != null || nav.tab != 0) { nav.back() }
    MaterialTheme(colorScheme = colors) {
        UpdatePrompt(nav)
        if (nav.scanReport.isNotEmpty()) androidx.compose.material3.AlertDialog(
            onDismissRequest = { nav.scanReport = "" },
            title = { Text("扫描与匹配完成") },
            text = { Text(nav.scanReport) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { nav.scanReport = "" }) { Text("知道了") } }
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to wash, .54f to bg))) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().widthIn(max = 940.dp)) {
                val page = nav.page
                val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                val route = "${nav.tab}/${nav.stack.size}/${page?.kind}/${page?.id}"
                val enter = remember(route) { Animatable(if (nav.reduced) 1f else .0f) }
                LaunchedEffect(route, nav.reduced) {
                    if (nav.reduced) enter.snapTo(1f) else enter.animateTo(1f, tween(205, easing = LinearOutSlowInEasing))
                }
                Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer {
                    translationY = (1f - enter.value) * 14.dp.toPx()
                    alpha = .56f + .44f * enter.value
                }) {
                    holder.SaveableStateProvider(
                        "${shelf.owner}:${nav.tab}:${nav.stack.size}:${page?.kind}:${page?.id}"
                    ) {
                        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
                            if (page != null && page.kind != "search") {
                                Row(
                                    Modifier.height(57.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Action("arrow-left", "返回") { nav.back() }
                                    Label(
                                        if (page.kind == "extensions" && nav.pluginDetail != null) "插件详情" else page.title,
                                        19,
                                        bold = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    val accountPlaylist = page.kind in setOf("playlist", "mine") &&
                                        shelf.lists.any { it.entry.kind == page.kind && it.entry.id == page.id }
                                    if (!accountPlaylist) page.shareLink()?.let { link ->
                                        Action("share", "分享") {
                                            val send =
                                                Intent(Intent.ACTION_SEND)
                                                    .setType("text/plain")
                                                    .putExtra(
                                                        Intent.EXTRA_TEXT,
                                                        page.title + "\n" + link,
                                                    )
                                            context.startActivity(Intent.createChooser(send, "分享"))
                                        }
                                    }
                                    if (page.kind == "logs") LogActions(nav)
                                    if (page.kind == "local") LocalTools(nav)
                                    if (page.kind == "cloud" && nav.library.signedIn) {
                                        CloudUpload(nav)
                                        ScrapeButton(nav, emptyList(), page)
                                    }
                                    if (page.kind == "playlistLocal") {
                                        LocalPlaylistMenu(nav, page)
                                    } else if (
                                        page.kind !in
                                            setOf(
                                                "logs",
                                                "settings",
                                                "statusLyrics",
                                                "extensions",
                                                "login",
                                                "recognize",
                                                "import",
                                                "about",
                                                "local",
                                                "history",
                                                "licenses",
                                            )
                                    )
                                        Action("refresh", "刷新") {
                                            nav.retry++
                                        }
                                    if (accountPlaylist) AccountActions(nav, page, toolbar = true)
                                }
                            }
                            if (page == null)
                                when (nav.tab) {
                                    0 -> Home(nav)
                                    1 -> Explore(nav)
                                    else -> Mine(nav)
                                }
                            else {
                                Page(nav, page)
                                if (nav.editingPlaylist) PlaylistEditor(nav, page)
                            }
                        }
                    }
                }
                if (nav.selection.isNotEmpty()) SelectionBar(nav)
                else if (page?.kind != "mv" && nav.stack.none { it.kind == "settings" }) {
                    if (page?.kind != "login" && p.current != null) MiniPlayer(nav)
                    if (page == null)
                        Row(Modifier.fillMaxWidth().height(65.dp)) {
                            listOf("首页" to "home", "发现" to "compass", "我的" to "music")
                                .forEachIndexed { i, (title, icon) ->
                                    val active = nav.tab == i
                                    Column(
                                        Modifier.weight(1f).fillMaxHeight().semantics { selected = active; role = Role.Tab }.pressFeedback(.91f) {
                                            if (active && i < 2) nav.reselect?.invoke() else nav.tab = i
                                        },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Glyph(icon, 23, if (active) tint else muted)
                                        Label(title, 11, if (active) tint else muted, active)
                                    }
                                }
                        }
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                nav.full && p.current != null,
                enter = androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(if (nav.reduced) 0 else 290)) { it },
                exit = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(if (nav.reduced) 0 else 230)) { it },
            ) {
                PlayerScreen(nav)
            }
            val github = p.plugins.github
            LaunchedEffect(github, github.auto, github.open) {
                if (github.auto && !github.open && github.stale) github.measure()
            }
            if (github.open) MirrorPanel(github)
            else if (p.plugins.mirrors.open) MirrorPanel(p.plugins.mirrors)
            else if (nav.sheet.isNotEmpty()) Sheet(nav)
            if (nav.dialog.isNotEmpty()) LibraryDialog(nav)
            if (shelf.owner.isNotBlank()) {
                val rewards = p.rewards
                val notice = rewards.notice
                if (notice.isNotEmpty() && !nav.updateVisible && !nav.rewardOpen &&
                    nav.dialog.isEmpty() && nav.sheet.isEmpty()) {
                    androidx.lifecycle.compose.LifecycleResumeEffect(rewards, notice) {
                        val dismiss = scope.launch {
                            delay(5000)
                            rewards.notice = ""
                        }
                        onPauseOrDispose { dismiss.cancel() }
                    }
                    Row(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(18.dp)
                        .widthIn(max = 520.dp).fillMaxWidth()
                        .background(Color(0xea343e4a), RoundedCornerShape(18.dp))
                        .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Glyph("music", 24, Color.White)
                        Spacer(Modifier.width(12.dp))
                        Text(notice, color = Color.White, fontSize = 14.sp)
                    }
                }
            }

        }
    }
}
