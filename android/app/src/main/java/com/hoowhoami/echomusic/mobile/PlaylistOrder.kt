package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*
import java.text.Collator
import java.util.Locale
import org.json.JSONArray

internal enum class PlaylistSort(val title: String) {
    DEFAULT("默认排序"), MANUAL("手动排序"), NEW("按收藏时间从新到旧"), OLD("按收藏时间从旧到新"),
    TITLE("按歌曲名排序"), ALBUM("按专辑名排序"), ARTIST("按歌手名排序"), MISSING("无音源歌曲置底")
}

internal fun sortOptions(own: Boolean, local: Boolean) = PlaylistSort.entries.filter {
    when (it) {
        PlaylistSort.DEFAULT -> !own && !local
        PlaylistSort.MANUAL, PlaylistSort.MISSING -> own || local
        PlaylistSort.NEW, PlaylistSort.OLD -> own
        else -> true
    }
}

internal val Song.orderKey get() = if (local.isEmpty() && (file.toLongOrNull() ?: 0L) > 0L) "file:$file" else id
internal val Song.missing get() = missingRef.isNotEmpty() || (local.isEmpty() && hash.isBlank() && !cloud)

internal fun List<Song>.ordered(mode: PlaylistSort, manual: List<String>, local: Boolean): List<Song> {
    if (size < 2 || mode == PlaylistSort.DEFAULT) return this
    if (mode == PlaylistSort.TITLE || mode == PlaylistSort.ALBUM || mode == PlaylistSort.ARTIST) {
        val collator = Collator.getInstance(Locale.CHINA).apply { strength = Collator.PRIMARY }
        fun key(s: Song) = when (mode) {
            PlaylistSort.ALBUM -> s.album
            PlaylistSort.ARTIST -> s.artist
            else -> s.title
        }.ifBlank { "\uffff" }
        return sortedWith(compareBy(collator, ::key))
    }
    val newest = when {
        local -> this
        all { it.addedAt > 0 } -> sortedByDescending { it.addedAt }
        all { (it.file.toLongOrNull() ?: 0) > 0 } -> sortedByDescending { it.file.toLong() }
        else -> this
    }
    if (mode == PlaylistSort.NEW) return newest
    if (mode == PlaylistSort.OLD) return newest.asReversed()
    val custom = if (manual.isEmpty() || local) newest else {
        val rank = manual.withIndex().associate { it.value to it.index }
        newest.sortedBy { rank[it.orderKey] ?: -1 }
    }
    return if (mode == PlaylistSort.MISSING) custom.sortedBy { it.missing } else custom
}

internal class PlaylistOrder(private val lib: Library, entry: Entry, own: Boolean) {
    private val local = entry.kind == "playlistLocal"
    private val key = if (local) "playlistLocal:${entry.id}" else "${lib.shelf.owner}:${entry.kind}:${entry.id}"
    val options = sortOptions(own, local)
    var mode by mutableStateOf(options.find { it.name == lib.prefs.getString("sort:$key", null) } ?: options.first())
        private set
    private var manual by mutableStateOf(if (own) runCatching {
        val rows = JSONArray(lib.prefs.getString("order:$key", "[]"))
        List(rows.length()) { rows.getString(it) }
    }.getOrDefault(emptyList()) else emptyList())
    val needsAll get() = mode != PlaylistSort.DEFAULT && (mode != PlaylistSort.MANUAL || manual.isNotEmpty())
    fun apply(rows: List<Song>) = rows.ordered(mode, manual, local)
    fun choose(value: PlaylistSort) {
        mode = value
        lib.prefs.edit().putString("sort:$key", value.name).apply()
    }
    fun move(rows: List<Song>) {
        if (local) lib.changePlaylist(key.substringAfter(':'), rows)
        else {
            manual = rows.map { it.orderKey }
            lib.prefs.edit().putString("order:$key", JSONArray(manual).toString()).apply()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SortSheet(nav: Navigation, order: PlaylistOrder, state: LazyListState) {
    if (!nav.sortOpen) return
    ModalBottomSheet(onDismissRequest = { nav.sortOpen = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 14.dp)) {
            for (option in order.options) {
                val active = option == order.mode
                Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable {
                    order.choose(option)
                    nav.sortOpen = false
                    state.requestScrollToItem(0)
                }.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(option.title, 16, if (active) tint else ink, active, Modifier.weight(1f))
                    if (active) Box(Modifier.size(21.dp).background(tint, CircleShape), Alignment.Center) {
                        Glyph("check", 15, Color.White, "已选中")
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlaylistSearch(query: String, change: (String) -> Unit, cancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).height(44.dp).background(tile, CircleShape).padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Glyph("search", 19, muted)
            BasicTextField(query, change, Modifier.weight(1f).padding(horizontal = 8.dp).focusRequester(focus),
                textStyle = TextStyle(color = ink, fontSize = 15.sp), singleLine = true, cursorBrush = SolidColor(tint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Label("搜索歌曲、歌手或专辑", 14, muted)
                        field()
                    }
                })
            if (query.isNotEmpty()) Action("x", "清空搜索", muted, 17, touch = 36) { change(""); focus.requestFocus() }
        }
        TextButton(onClick = cancel) { Text("取消") }
    }
}

internal fun edgeSpeed(y: Float, top: Int, bottom: Int, band: Float): Float {
    val edge = minOf(band, (bottom - top) / 3f).coerceAtLeast(1f)
    val depth = ((y - bottom + edge).coerceAtLeast(0f) - (top + edge - y).coerceAtLeast(0f)) / edge
    val amount = depth.coerceIn(-1f, 1f)
    return amount * kotlin.math.abs(amount) * 420f
}

class PlaylistDrag internal constructor(private val list: LazyListState, private val order: PlaylistOrder) {
    internal var ready = true
    internal var onBlocked: () -> Unit = {}
    internal var moving by mutableStateOf<String?>(null)
    internal var preview by mutableStateOf<List<Song>?>(null)
    private var center by mutableFloatStateOf(0f)
    private fun row(id: String?) = list.layoutInfo.visibleItemsInfo.find { it.key == id }
    internal fun offset(id: String): Float = row(id)?.let { center - it.offset - it.size / 2f } ?: 0f

    internal fun start(song: Song, rows: List<Song>) {
        if (!ready) return onBlocked()
        val item = row(song.id) ?: return
        center = item.offset + item.size / 2f
        moving = song.id
        preview = rows
    }
    internal fun drag(dy: Float) {
        center += dy
        val rows = preview ?: return
        val current = row(moving) ?: return
        val target = list.layoutInfo.visibleItemsInfo.filter {
            it.key is String && it.key != "pageFooter" &&
                (it.index > current.index && center >= it.offset + it.size / 2f ||
                    it.index < current.index && center <= it.offset + it.size / 2f)
        }.minByOrNull { kotlin.math.abs(center - it.offset - it.size / 2f) } ?: return
        val from = rows.indexOfFirst { it.id == moving }
        val to = rows.indexOfFirst { it.id == target.key }
        if (from >= 0 && to >= 0 && to - from == target.index - current.index) {
            if (current.index == list.firstVisibleItemIndex || target.index == list.firstVisibleItemIndex)
                list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            preview = rows.toMutableList().apply { add(to, removeAt(from)) }
        }
    }
    internal suspend fun scroll(density: Float) {
        var last = withFrameNanos { it }
        while (moving != null) {
            val now = withFrameNanos { it }
            val layout = list.layoutInfo
            val speed = edgeSpeed(center, layout.viewportStartOffset, layout.viewportEndOffset, density * 76f)
            if (speed != 0f) {
                list.scrollBy(speed * density * ((now - last) / 1e9f).coerceIn(0f, .04f))
                drag(0f)
            }
            last = now
        }
    }
    internal fun finish(save: Boolean) {
        if (save) preview?.let(order::move)
        moving = null
        preview = null
    }
}

@Composable
internal fun DragHandle(drag: PlaylistDrag, song: Song, songs: List<Song>) {
    val current by rememberUpdatedState(songs)
    Box(Modifier.size(46.dp).semantics(mergeDescendants = true) { contentDescription = "长按拖动${song.title}" }
        .pointerInput(drag, song.id) {
            detectDragGesturesAfterLongPress(onDragStart = { drag.start(song, current) },
                onDragEnd = { drag.finish(true) }, onDragCancel = { drag.finish(false) }) { change, delta ->
                change.consume()
                drag.drag(delta.y)
            }
        }, Alignment.Center) {
        Glyph("menu-2", 21, muted)
    }
}
