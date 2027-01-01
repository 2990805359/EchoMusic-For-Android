package com.hoowhoami.echomusic.mobile

import coil.imageLoader
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import kotlinx.coroutines.*

private val mist = Color.White.copy(.7f)
private val red = Color(0xfffa515d)

private val PlaybackService.fraction: Float
    get() = if (duration <= 0) 0f else (position.toFloat() / duration).coerceIn(0f, 1f)

@Composable
fun StartButton(p: PlaybackService, full: Boolean) {
    val active = p.requested || p.playing || p.waiting
    val color = if (full) Color.White else ink
    val ring = if (full) Color.White else tint
    val bg = if (full) Color.White.copy(.14f) else tile
    val diameter = if (full) 72.dp else 50.dp
    Box(
        Modifier.size(diameter).clip(CircleShape).pressFeedback(.91f) { p.toggle() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(diameter - 6.dp).background(bg, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(
                if (active) "player-pause-filled" else "player-play",
                if (full) 32 else 23,
                color,
                if (active) "暂停" else "播放",
            )
        }
        if (p.waiting)
            CircularProgressIndicator(
                Modifier.fillMaxSize(),
                color = ring,
                strokeWidth = 2.dp,
                trackColor = ring.copy(.13f),
            )
        else if (!full && p.duration > 0) {
            Canvas(Modifier.fillMaxSize().padding(1.dp)) {
                drawArc(
                    ring,
                    startAngle = -90f,
                    sweepAngle = 360f * p.fraction,
                    useCenter = false,
                    style =
                        androidx.compose.ui.graphics.drawscope.Stroke(
                            2.dp.toPx(),
                            cap = StrokeCap.Round,
                        ),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniPlayer(nav: Navigation) {
    val p = nav.p
    val s = nav.library.displaySong(p.current ?: return)
    Column(
        Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
            .shadow(
                14.dp,
                RoundedCornerShape(18.dp),
                ambientColor = Color.Black.copy(.28f),
                spotColor = Color.Black.copy(.3f),
            )
            .border(1.dp, ink.copy(.13f), RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
    ) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Progress(p, compact = true)
        }
        Row(
            Modifier.fillMaxWidth().pressFeedback(.984f) { nav.full = true }
                .padding(start = 10.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(s.cover, 46, 10)
            Column(Modifier.padding(horizontal = 9.dp).weight(1f)) {
                Label(s.title, 15, bold = true)
                Label(listOf(p.playbackLabel, s.artist).filter { it.isNotBlank() }.joinToString(" · "), 12, muted)
            }
            if (p.plugins.actions.any { it.kind == "player" })
                Action("puzzle", "插件操作", size = 20, touch = 38, softPress = true) { nav.sheet = "plugins" }
            StartButton(p, false)
            Action("player-skip-forward", "下一首", size = 21, touch = 42, softPress = true) { p.step(true) }
            Action("playlist", "播放队列", touch = 42, softPress = true) { nav.sheet = "queue" }
        }
    }
}

@Composable
internal fun PlaybackService.nextRecordCover(currentCover: String): String? {
    if (queue.size < 2) return null
    val next = player.nextMediaItemIndex.takeIf { it in queue.indices } ?: 0
    return library.displaySong(queue[next]).cover.takeIf { it.isNotBlank() && it != currentCover }
}

internal fun originalCover(url: String): String {
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return url
    val host = uri.host ?: return url
    if (!host.endsWith(".kugou.com") && !host.endsWith(".kgimg.com")) return url
    val path = uri.rawPath
    return url.replaceFirst(path, path.replaceFirst(Regex("/(100|120|150|200|240|300|400|480|500|600|800)/"), "/0/"))
}

@Composable
fun PlayerScreen(nav: Navigation) {
    val p = nav.p
    val s = nav.library.displaySong(p.current ?: return)
    val lib = nav.library
    val pages = LocalPages.current
    val liked = pages.liked(s)
    // Keep the decoded cover attached across both tabs, including the vinyl variant.
    val context = androidx.compose.ui.platform.LocalContext.current
    val artwork = if (s.cover.isBlank()) null else coil.compose.rememberAsyncImagePainter(
        remember(context, s.cover) {
            coil.request.ImageRequest.Builder(context).data(s.cover).size(1024).build()
        }
    )
    if (p.plugins.coverStyle == "record") {
        p.nextRecordCover(s.cover)?.let { url ->
            LaunchedEffect(context, url) {
                context.imageLoader.execute(coil.request.ImageRequest.Builder(context).data(url).size(1024).build())
            }
        }
    }
    var lyricPreview by remember(s.id) { mutableStateOf<Long?>(null) }
    val fullscreen = p.plugins.coverStyle == "full" && !nav.lyrics
    val original = remember(s.cover) { originalCover(s.cover) }
    val hd = if (p.plugins.coverStyle == "full" && original.isNotEmpty()) {
        coil.compose.rememberAsyncImagePainter(remember(context, original) {
            coil.request.ImageRequest.Builder(context).data(original).size(2048)
                .precision(coil.size.Precision.EXACT).build()
        })
    } else null
    val loaded = hd?.state as? coil.compose.AsyncImagePainter.State.Success
        ?: artwork?.state as? coil.compose.AsyncImagePainter.State.Success
    // Keep the previous artwork visible while Coil decodes the next track.
    var previousArt by remember(fullscreen) { mutableStateOf<androidx.compose.ui.graphics.painter.Painter?>(null) }
    val failedArt = artwork?.state is coil.compose.AsyncImagePainter.State.Error &&
        hd?.state is coil.compose.AsyncImagePainter.State.Error
    val fullArt = if (fullscreen && s.cover.isNotBlank() && !failedArt) loaded?.painter ?: previousArt else null
    SideEffect { previousArt = fullArt }
    val fullCover = fullArt != null
    val coverColor = if (p.plugins.coverStyle in setOf("full", "record") || p.plugins.active(COVER_COLOR)) artworkColor(s.cover) else null
    val lyrics = remember(pages, s.id, nav.lyricRevision) { pages.lyrics(s, nav.lyricRevision, lib) }
    var previous by remember(pages, s.id) { mutableStateOf<List<Line>?>(null) }
    val loading = lyrics.loading
    val failed = lyrics.error.isNotEmpty()
    val rows = lyrics.data ?: previous ?: if (failed) emptyList() else null
    // Keep preparation alive while the cover tab replaces the native view.
    val readyLyrics = if (lib.appleMusicLyrics && !rows.isNullOrEmpty()) {
        rememberAppleLyrics(nav, s, rows)
    } else null
    LaunchedEffect(lyrics) { lyrics.ensureLoaded() }
    val next = p.player.nextMediaItemIndex
    LaunchedEffect(s.id, next, nav.lyricRevision, p.queue.getOrNull(next)?.id) {
        kotlinx.coroutines.delay(650)
        p.queue.getOrNull(next)?.takeIf { it.id != s.id && !it.missing }?.let {
            pages.lyrics(it, nav.lyricRevision, lib).ensureLoaded()
        }
    }
    LaunchedEffect(lyrics.data, failed) {
        lyrics.data?.let { previous = it }
        if (failed && !previous.isNullOrEmpty()) p.message = "刷新失败，已保留原歌词"
    }
    val backdrop by animateColorAsState(coverColor ?: Color(0xff405b75), tween(550), label = "封面背景")
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .background(Brush.verticalGradient(listOf(backdrop, if (coverColor != null) Color(0xff10141d) else Color(0xff1e344b))))
    ) {
        if (fullArt != null) {
            val base by animateColorAsState(coverColor ?: Color(0xff243950), tween(650), label = "封面底色")
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(base, lerp(base, Color.Black, .56f)))))
            Box(Modifier.fillMaxWidth().fillMaxHeight(.76f)) {
                Crossfade(fullArt, Modifier.fillMaxSize(), tween(650), label = "全屏切歌") { painter ->
                    Image(painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(.5f), .24f to Color.Transparent,
                    .58f to Color.Black.copy(.08f), .84f to base.copy(.85f),
                    1f to lerp(base, Color.Black, .42f)
                )))
            }
        } else if (s.cover.isNotBlank() && android.os.Build.VERSION.SDK_INT >= 31) {
            // Upscale a thumbnail with bilinear filtering instead of blurring a full-screen layer.
            val backdrop = remember(context, s.cover) {
                coil.request.ImageRequest.Builder(context).data(s.cover)
                    .size(12, 24).precision(coil.size.Precision.EXACT).build()
            }
            AsyncImage(
                backdrop,
                null,
                Modifier.fillMaxSize().alpha(.33f),
                contentScale = ContentScale.Crop,
            )
            Box(Modifier.fillMaxSize().background(Color(0xff0b1e2e).copy(.34f)))
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Action("chevron-down", "收起播放页", Color.White, 26) { nav.full = false }
                Spacer(Modifier.weight(1f))
                listOf("封面", "歌词").forEachIndexed { i, t ->
                    val selected = (i == 1) == nav.lyrics
                    Label(
                        t,
                        15,
                        if (selected) Color.White else mist,
                        selected,
                        Modifier.clip(RoundedCornerShape(9.dp))
                            .background(if (selected) Color.White.copy(.12f) else Color.Transparent)
                            .clickable { nav.lyrics = i == 1 }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (p.plugins.actions.any { it.kind in setOf("player", "command", "title") })
                    Action("puzzle", "插件操作", Color.White, 23) { nav.sheet = "plugins" }
                Action("dots", "歌曲选项", Color.White, 25) { nav.more(s) }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val split = maxWidth >= 520.dp && maxHeight < 480.dp
                val media: @Composable (Modifier) -> Unit = { area ->
                    BoxWithConstraints(
                        area,
                        contentAlignment = Alignment.Center,
                    ) artworkArea@ {
                        val wide = maxWidth > 540.dp && !split
                        val swipe = if (wide) Modifier else Modifier.pointerInput(nav) {
                            val threshold = 42.dp.toPx()
                            var distance = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { distance = 0f },
                                onHorizontalDrag = { _, delta -> distance += delta },
                                onDragEnd = {
                                    if (distance > threshold) nav.lyrics = false
                                    else if (distance < -threshold) nav.lyrics = true
                                },
                            )
                        }
                        Row(Modifier.fillMaxSize().then(swipe), verticalAlignment = Alignment.CenterVertically) {
                            if (!nav.lyrics || wide) {
                                val h = this@artworkArea.maxHeight.value
                                val captions = lib.coverLyrics && !wide && !rows.isNullOrEmpty() && h > 103
                                val line = with(LocalDensity.current) { (lib.coverLyricSize * 1.4f).sp.toDp() }
                                val compact = h < maxOf(240f, line.value * 3 + 144f)
                                val captionHeight = if (compact) maxOf(38.dp, line + 10.dp)
                                    else maxOf(92.dp, line * 3 + 24.dp)
                                val reserveCaptions = lib.coverLyrics && !wide && h > 103 &&
                                    (rows == null || captions || p.plugins.coverStyle == "record")
                                val reserve = if (reserveCaptions) captionHeight.value + 8 else 8f
                                val size =
                                    minOf(
                                            (h - reserve) * .94f,
                                                this@artworkArea.maxWidth.value *
                                                (if (wide) .37f else if (p.plugins.coverStyle == "record") .89f else .82f),
                                            400f,
                                        )
                                        .toInt()
                                        .coerceAtLeast(1)
                                Column(
                                    Modifier.weight(1f),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    if (fullCover) {
                                        Spacer(Modifier.fillMaxWidth().weight(1f)
                                            .semantics { contentDescription = "专辑封面" }
                                            .clickable { nav.lyrics = true })
                                    } else AlbumArtwork(nav, s, size, artwork)
                                    if (captions) CoverLyrics(nav, s, rows.orEmpty(), compact, captionHeight)
                                    else if (reserve > 8f) Spacer(Modifier.height(captionHeight))
                                }
                            }
                            if (nav.lyrics || wide)
                                Refreshable(
                                    loading && rows != null,
                                    { nav.lyricRevision++ },
                                    Modifier.weight(if (wide) 1.3f else 1f),
                                    enabled = !loading && (s.hash.isNotEmpty() || s.local.isNotEmpty()),
                                ) {
                                    LyricView(nav, s, rows, failed, lyricPreview, backdrop.luminance(),
                                        (loaded?.result?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap, readyLyrics)
                                }
                        }
                    }
                }
                val controls: @Composable () -> Unit = {
                    if (p.plugins.active(SPECTRUM)) Spectrum(p)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (s.local.isEmpty() && s.hash.isNotBlank()) DownloadAction(nav, s)
                        Action("playlist-add", "添加到歌单", Color.White, 23) {
                            nav.actionSong = s
                            nav.addSongs = listOf(s)
                            nav.sheet = "add"
                        }
                        if (s.local.isEmpty() && !s.cloud && s.mix.isNotEmpty())
                            Action("message-circle", "评论", Color.White, 23) {
                                nav.go("歌曲评论", "comments", s.mix)
                            }
                        Action(
                            if (liked) "heart-filled" else "heart",
                            if (liked) "取消喜欢" else "我喜欢",
                            if (liked) red else Color.White,
                            26,
                        ) {
                            pages.toggleLike(nav, s)
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clickable { nav.more(s) }) {
                        key(s.title) {
                            Label(s.title, 21, Color.White, true, Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                        }
                        Label(listOf(p.playbackLabel, s.artist).filter { it.isNotBlank() }.joinToString(" · "), 14, mist)
                    }
                    if (p.failedSong == s.id) {
                        val login = !lib.signedIn && s.local.isEmpty()
                        TextButton(
                            onClick = {
                                when {
                                    login -> nav.go("登录酷狗", "login")
                                    else -> p.resume()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Label(
                                p.failureText + if (login) " · 登录" else " · 重试",
                                13,
                                Color.White,
                                lines = 3,
                            )
                        }
                    }
                    Progress(p, onPreview = { lyricPreview = it })
                    Row(
                        Modifier.fillMaxWidth().height(74.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        val swapped = p.plugins.active(ORDER) && p.plugins.reverse
                        SideControl(nav, swapped)
                        Action("player-skip-back", "上一首", Color.White, 28) { p.step(false) }
                        StartButton(p, true)
                        Action("player-skip-forward", "下一首", Color.White, 28) { p.step(true) }
                        SideControl(nav, !swapped)
                    }
                    Row(
                        Modifier.fillMaxWidth().height(52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceAround,
                    ) {
                        Label(
                            "${p.speed}×",
                            14,
                            mist,
                            true,
                            Modifier.clickable { nav.sheet = "speed" }.padding(12.dp),
                        )
                        Action("wave-sine", "播放音质", mist) { nav.sheet = "quality" }
                        Action("adjustments", "歌曲音效", mist) { nav.sheet = "effects" }
                        Action("language", "歌词设置", mist) { nav.sheet = "lyrics" }
                        if (p.timer > 0 || p.endAfterSong)
                            Label(
                                if (p.endAfterSong) "本首结束" else time(p.timer * 1000L),
                                13,
                                Color.White,
                                modifier = Modifier.clickable { nav.sheet = "sleep" }.padding(8.dp),
                            )
                        else Action("moon", "定时停止", mist) { nav.sheet = "sleep" }
                    }
                }
                if (split) {
                    Row(Modifier.fillMaxSize()) {
                        media(Modifier.weight(1f).fillMaxHeight())
                        Column(Modifier.weight(1.35f).verticalScroll(rememberScrollState())) {
                            controls()
                        }
                    }
                } else {
                    val short = maxHeight < 440.dp
                    val layout = if (short) Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        else Modifier.fillMaxSize()
                    Column(layout) {
                        media(if (short) Modifier.fillMaxWidth().height(144.dp) else Modifier.weight(1f).fillMaxWidth())
                        controls()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Progress(p: PlaybackService, compact: Boolean = false, onPreview: (Long?) -> Unit = {}) {
    val color = if (compact) tint else Color.White
    var dragging by remember(p.current?.id) { mutableStateOf<Float?>(null) }
    val duration = p.duration.coerceAtLeast(1)
    val value = dragging ?: (p.position.toFloat() / duration).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value,
            { dragging = it; onPreview((it * duration).toLong()) },
            enabled = p.duration > 0,
            onValueChangeFinished = {
                dragging?.let { p.seek((it * duration).toLong()) }
                dragging = null
                onPreview(null)
            },
            thumb = {
                if (compact) Spacer(Modifier.size(10.dp))
                else Box(Modifier.size(14.dp).background(Color.White, CircleShape))
            },
            track = {
                if (compact) {
                    val background = tile
                    // Keep the knob and fill endpoint on the same pixel at every density.
                    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                        val rtl = layoutDirection == LayoutDirection.Rtl
                        val start = Offset(if (rtl) size.width else 0f, center.y)
                        val end = Offset(size.width - start.x, center.y)
                        val knob = start + (end - start) * value
                        val width = 4.dp.toPx()
                        drawLine(background, start, end, width, StrokeCap.Round)
                        drawLine(color, start, knob, width, StrokeCap.Round)
                        drawCircle(color, 5.dp.toPx(), knob)
                    }
                } else Box(
                    Modifier.fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(.28f))
                ) {
                    Box(Modifier.fillMaxWidth(value).fillMaxHeight().background(color))
                }
            },
            modifier = if (compact) Modifier.fillMaxWidth().padding(horizontal = 9.dp).height(24.dp)
                else Modifier.fillMaxWidth(),
        )
        Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            val size = if (compact) 10 else 12
            val textColor = if (compact) muted else mist
            Label(time(dragging?.let { (it * duration).toLong() } ?: p.position), size, textColor,
                modifier = Modifier.align(Alignment.CenterStart))
            if (!compact && p.playingQualityLabel.isNotEmpty())
                Label(p.playingQualityLabel, size, textColor, modifier = Modifier.align(Alignment.Center).offset(y = (-7).dp))
            Label(time(p.duration.coerceAtLeast(0)), size, textColor, modifier = Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
fun LyricView(nav: Navigation, s: Song, rows: List<Line>?, failed: Boolean, previewMs: Long? = null, backdropLight: Float = 0f,
              cover: android.graphics.Bitmap? = null, readyLyrics: State<io.github.zennmn.lyrickt.NativeLyricsView.PreparedSong?>? = null) {
    val lib = nav.library
    val p = nav.p
    val lines = rows
    if (lines == null) return
    if (lines.isEmpty()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Label(
                when {
                    failed -> "歌词加载失败"
                    else -> "暂无歌词"
                },
                18,
                mist,
            )
            if (failed)
                TextButton(onClick = { nav.lyricRevision++ }) { Label("重试", 15, Color.White) }
            if (s.cloud || s.local.isNotBlank()) LyricSearch(nav, s, compact = true)
            TextButton(onClick = nav.pickLyric) { Label("导入本地歌词", 15, Color.White) }
        }
        return
    }
    val offset = remember(s.id, nav.lyricRevision) { lib.prefs.getInt("offset:${s.id}", 0) }
    if (lib.appleMusicLyrics) {
        val prepared = readyLyrics ?: rememberAppleLyrics(nav, s, lines)
        prepared.value?.let { AppleLyrics(nav, it, offset, previewMs, backdropLight, cover) }
        return
    }
    val alignment = lib.lyricAlignment.align
    val active by
        remember(lines, offset) {
            derivedStateOf {
                lines
                    .binarySearchBy(p.position + offset) { it.at }
                    .let { if (it < 0) -it - 2 else it }
            }
        }
    // Content padding already positions the first visible row at the lyric focus line.
    val target = active.coerceAtLeast(0)
    val state = remember(s.id, lines, offset) { LazyListState(target) }
    var previous by remember(state) { mutableIntStateOf(target) }
    LaunchedEffect(state, target) {
        if (previous == target) return@LaunchedEffect
        val adjacent = target == previous + 1 && kotlin.math.abs(state.firstVisibleItemIndex - target) <= 2
        previous = target
        val row = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
        if (adjacent && row != null) {
            // Item offsets already exclude the leading content padding.
            val remaining = lines.getOrNull(target + 1)?.let { it.at - p.position - offset }
            val duration = remaining?.let { (it * .65f / p.speed).toInt().coerceIn(100, 900) } ?: 900
            state.animateScrollBy(row.offset.toFloat(), tween(duration, easing = CubicBezierEasing(.3f, .1f, .4f, 1f)))
        } else state.scrollToItem(target)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pad = maxHeight * .39f
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 16.dp)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val fade = minOf(86.dp.toPx() / size.height.coerceAtLeast(1f), .28f)
                    val mask = Brush.verticalGradient(
                        0f to Color.Transparent, .08f to Color.White,
                        (1f - fade) to Color.White, (1f - fade * .45f) to Color.White.copy(.55f),
                        1f to Color.Transparent,
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(mask, blendMode = BlendMode.DstIn)
                    }
                },
            state = state,
            contentPadding = PaddingValues(top = pad, bottom = pad),
        ) {
            itemsIndexed(lines) { i, line ->
                val selected = i == active
                val focus = animateFloatAsState(
                    if (selected) 1f else 0f,
                    tween(if (nav.reduced) 0 else 420),
                    label = "歌词渐变",
                )
                Column(
                    Modifier.fillMaxWidth()
                        .clickable { p.seek(line.at - offset) }
                        .padding(vertical = 13.dp)
                        .graphicsLayer {
                            alpha = .43f + .57f * focus.value
                        }
                ) {
                    var layout by remember(line) { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
                    Text(
                        line.text,
                        textAlign = alignment,
                        modifier = Modifier.fillMaxWidth().then(
                            if (selected)
                                Modifier.karaoke(p, line, lines.getOrNull(i + 1)?.at, offset) { layout }
                            else Modifier
                        ),
                        onTextLayout = { layout = it },
                        fontFamily = lib.fonts.current.family,
                        fontSize = lib.lyricSize.sp,
                        lineHeight = (lib.lyricSize * 1.4f).sp,
                        fontWeight = when {
                            lib.fonts.current.name == "细黑体" -> FontWeight.Normal
                            else -> FontWeight.SemiBold
                        },
                        color = Color.White,
                    )
                    if (lib.translation && line.translation.isNotBlank())
                        Text(line.translation, Modifier.fillMaxWidth().padding(top = 3.dp),
                            textAlign = alignment, fontFamily = lib.fonts.current.family,
                            fontSize = lib.translationSize.sp, lineHeight = (lib.translationSize * 1.4f).sp,
                            color = Color.White.copy(.9f))
                    if (lib.roma && line.roma.isNotBlank())
                        Text(line.roma, Modifier.fillMaxWidth().padding(top = 3.dp), textAlign = alignment,
                            fontFamily = lib.fonts.current.family, fontSize = 15.sp, lineHeight = 21.sp, color = mist)
                }
            }
        }
    }
}

@Composable
private fun RecordSleeve(artwork: coil.compose.AsyncImagePainter?, size: Int, playing: Boolean, reduced: Boolean) {
    // Hold decoded painters, not the live Coil request that changes on each skip.
    val latest by rememberUpdatedState(artwork?.state)
    var current by remember { mutableStateOf<Painter?>(null) }
    var outgoing by remember { mutableStateOf<Painter?>(null) }
    val slide = remember { Animatable(1f) }
    LaunchedEffect(reduced) {
        outgoing = null
        slide.snapTo(1f)
        // Finish one slide before sampling the latest request again. Intermediate skips coalesce.
        snapshotFlow { latest }.collect { state ->
            val next = when (state) {
                is coil.compose.AsyncImagePainter.State.Success -> state.painter
                is coil.compose.AsyncImagePainter.State.Loading, coil.compose.AsyncImagePainter.State.Empty -> return@collect
                else -> null
            }
            if (next == current) return@collect
            if (!reduced && current != null && next != null) {
                slide.snapTo(0f)
                outgoing = current
                current = next
                slide.animateTo(1f, tween(465, easing = CubicBezierEasing(.42f, .04f, .36f, 1f)))
                outgoing = null
            } else current = next
        }
    }
    val sleeve by animateFloatAsState(if (playing) 1f else .755f,
        tween(if (reduced) 0 else 310, if (playing && !reduced) 125 else 0, easing = CubicBezierEasing(.28f, .1f, .35f, 1f)), label = "唱片封套")
    val reveal by animateFloatAsState(if (playing) 0f else 1f,
        tween(if (reduced) 0 else 265, if (playing || reduced) 0 else 190, easing = FastOutSlowInEasing), label = "唱片收放")
    @Composable fun sleeveLayer(painter: Painter?, outgoingLayer: Boolean) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            val step = if (outgoingLayer) -slide.value else 1f - slide.value
            translationX = this.size.width * 1.22f * step
            scaleX = sleeve
            scaleY = sleeve
        }, Alignment.Center) {
            Box(Modifier.fillMaxSize(.965f).graphicsLayer {
                translationX = this.size.width * .185f * reveal
            }.shadow(6.dp, CircleShape).drawWithCache {
                val black = Color(0xff101012)
                val glint = Color(0xff979697)
                val sheen = Brush.sweepGradient(0f to glint, .025f to Color(0xff464649),
                    .075f to black, .22f to Color(0xff242426), .43f to black,
                    .5f to glint, .58f to black, .88f to black, .975f to Color(0xff464649), 1f to glint)
                val radius = this.size.minDimension / 2
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke((radius / 370f).coerceAtLeast(.65f))
                onDrawBehind {
                    drawCircle(sheen)
                    for (i in 0..84) {
                        val tone = if (i % 3 == 0) Color.White.copy(.12f) else Color.Black.copy(.3f)
                        drawCircle(tone, radius * (.99f - i * .0045f), style = stroke)
                    }
                    drawCircle(Color.Black.copy(.6f), radius * .966f, style = stroke)
                    drawCircle(Color.White.copy(.35f), radius - 1, style = stroke)
                }
            })
            val shape = RoundedCornerShape(3.dp)
            Box(Modifier.fillMaxSize().shadow(12.dp, shape).clip(shape).background(Color(0xff30333b))
                .border(.6.dp, Color.White.copy(.18f), shape), Alignment.Center) {
                if (painter != null) Image(painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Glyph("disc", (size * .53f).toInt(), Color.White)
            }
        }
    }
    outgoing?.let { sleeveLayer(it, true) }
    sleeveLayer(current, false)
}

@Composable
fun AlbumArtwork(nav: Navigation, s: Song, size: Int, artwork: coil.compose.AsyncImagePainter?) {
    val p = nav.p
    val cover = Modifier.semantics { contentDescription = "专辑封面" }
    if (p.plugins.coverStyle == "record") {
        Box(cover.size(size.dp).clickable { nav.lyrics = true }, contentAlignment = Alignment.Center) {
            RecordSleeve(artwork, size, p.requested || p.playing || p.waiting, nav.reduced)
        }
        return
    }
    if (!p.plugins.vinyl) {
        Cover(
            s.cover,
            size,
            16,
            Color.White,
            cover.shadow(25.dp, RoundedCornerShape(16.dp)).clickable { nav.lyrics = true },
            artwork,
        )
        return
    }
    var angle by remember(s.id) { mutableFloatStateOf(0f) }
    val period = p.plugins.period
    LaunchedEffect(s.id, p.playing, period, nav.reduced) {
        if (p.playing && !nav.reduced) {
            var last = withFrameMillis { it }
            while (isActive) withFrameMillis { now ->
                angle = (angle + (now - last) * .36f / period) % 360f
                last = now
            }
        }
    }
    val arm by animateFloatAsState(if (p.playing) 23f else -6f, tween(430), label = "唱针")
    Box(
        cover.size(size.dp).clickable { nav.lyrics = true },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().shadow(20.dp, CircleShape)) {
            val r = this.size.minDimension / 2
            drawCircle(
                Brush.sweepGradient(
                    listOf(
                        Color(0xff101012),
                        Color(0xff353537),
                        Color(0xff090909),
                        Color(0xff29292a),
                        Color(0xff101012),
                    )
                )
            )
            for (i in 1..20) drawCircle(
                Color.White.copy(.11f),
                r * (.56f + i * .021f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(.65f),
            )
        }
        Cover(
            s.cover,
            (size * .59f).toInt(),
            size,
            Color.White,
            Modifier.graphicsLayer { rotationZ = angle },
            artwork,
        )
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = TransformOrigin(.86f, .07f)
                rotationZ = arm
            }
        ) {
            val w = this.size.width
            val joint = androidx.compose.ui.geometry.Offset(w * .86f, w * .07f)
            val tip = androidx.compose.ui.geometry.Offset(w * .83f, w * .39f)
            drawLine(Color(0xffd9d9dd), joint, tip, w * .019f, StrokeCap.Round)
            drawLine(
                Color(0xffaaaab0),
                tip,
                tip + androidx.compose.ui.geometry.Offset(-w * .045f, w * .06f),
                w * .046f,
                StrokeCap.Round,
            )
            drawCircle(Color(0xffd0d0d4), w * .043f, joint)
            drawCircle(Color(0xff43434a), w * .024f, joint)
        }
    }
}

@Composable
private fun CoverLyrics(nav: Navigation, s: Song, lines: List<Line>, compact: Boolean, height: Dp) {
    val offset = remember(s.id, nav.lyricRevision) { nav.library.prefs.getInt("offset:${s.id}", 0) }
    val active by
        remember(lines, offset) {
            derivedStateOf {
                lines
                    .binarySearchBy(nav.p.position + offset) { it.at }
                    .let { if (it < 0) -it - 2 else it }
            }
        }
    val size = nav.library.coverLyricSize
    Box(
        Modifier.fillMaxWidth()
            .height(height)
            .clickable { nav.lyrics = true }
            .padding(top = if (compact) 4.dp else 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        key(s.id) {
            AnimatedContent(
                targetState = active,
                transitionSpec = {
                    val direction = if (targetState >= initialState) 1 else -1
                    (slideInVertically(tween(310)) { it * direction / 3 } +
                        fadeIn(tween(290))) togetherWith
                        (slideOutVertically(tween(290)) { -it * direction / 3 } +
                            fadeOut(tween(240)))
                },
                label = "封面歌词",
            ) { current ->
                Column(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            if (!compact)
                                drawRect(
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        .25f to Color.White,
                                        .75f to Color.White,
                                        1f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val center = if (compact) current.coerceAtLeast(0) else current
                    for (i in (if (compact) 0..0 else -1..1)) {
                        val focused = i == 0
                        Text(
                            lines.getOrNull(center + i)?.text.orEmpty(),
                            color = if (focused) Color.White else Color.White.copy(.63f),
                            fontFamily = nav.library.fonts.current.family,
                            fontSize = if (focused) size.sp else (size * .8125f).sp,
                            lineHeight = (size * 1.4f).sp,
                            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SideControl(nav: Navigation, queue: Boolean) {
    val p = nav.p
    if (queue) Action("playlist", "播放队列", Color.White, 25) { nav.sheet = "queue" }
    else
        Action(modeIcons[p.mode], modes[p.mode], Color.White, 24) {
            p.changeMode((p.mode + 1) % 4)
            p.message = modes[p.mode]
        }
}
