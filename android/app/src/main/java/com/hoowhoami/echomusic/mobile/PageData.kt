package com.hoowhoami.echomusic.mobile

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

class Remote<T>(
    private val scope: CoroutineScope,
    initial: T,
    private val onResult: (suspend (T) -> Unit)? = null,
    private val fetch: suspend Remote<T>.() -> T,
) {
    var data by mutableStateOf(initial)
        internal set
    var error by mutableStateOf("")
        private set
    var loaded by mutableIntStateOf(0)
    var loading by mutableStateOf(true)
        private set
    var refreshing by mutableStateOf(false)
        private set
    internal var notifyFailure by mutableStateOf(false)
    private var hasResult = false
    private var started = false
    private var job: Job? = null

    var appending by mutableStateOf(false)
        private set

    fun replaceData(value: T) {
        job?.cancel()
        job = null
        data = value
        hasResult = true
        started = true
        loading = false
        refreshing = false
        appending = false
        error = ""
        notifyFailure = false
    }

    fun ensureLoaded() {
        if (!started || (!hasResult && !loading)) refresh()
    }

    fun refresh(restart: Boolean = false) = load(restart || appending, false, fetch)

    fun append(next: suspend Remote<T>.() -> T) = load(false, true, next)

    private fun load(restart: Boolean, more: Boolean, request: suspend Remote<T>.() -> T) {
        if (job?.isActive == true && !restart) return
        job?.cancel()
        refreshing = started && !more
        appending = more
        started = true
        loading = true
        loaded = 0
        error = ""
        notifyFailure = false
        job = scope.launch {
            try {
                val result = request()
                ensureActive()
                onResult?.invoke(result)
                ensureActive()
                data = result
                hasResult = true
            } catch (ex: Exception) {
                ensureActive()
                error = ex.readable()
                notifyFailure = hasResult && !more
            } finally {
                if (isActive) {
                    loading = false
                    appending = false
                    refreshing = false
                }
            }
        }
    }
}

// Each account (including guest mode) gets a fresh cache. A tab switch keeps jobs alive.
internal class PageCache(
    private val scope: CoroutineScope,
    private val api: KuGou,
    private val prefs: android.content.SharedPreferences? = null,
) {
    private class Slot(val request: Remote<*>, var bytes: Long = 0)
    private val entries = LinkedHashMap<List<Any?>, Slot>(16, .75f, true)
    var limitMb by mutableIntStateOf(prefs?.getInt("pageCacheMb", 16) ?: 16)
        private set
    var used by mutableLongStateOf(0L)
        private set

    fun resize(mb: Int) {
        limitMb = mb
        prefs?.edit()?.putInt("pageCacheMb", mb)?.apply()
        trim()
    }

    fun clear() {
        entries.clear()
        used = 0
    }

    private fun trim() {
        if (limitMb == 0) return
        while (entries.size > 128 || used > limitMb * 1048576L) {
            used -= entries.remove(entries.keys.first())!!.bytes
        }
    }

    // Each namespace has one result type. Late responses cannot refill a cleared cache.
    @Suppress("UNCHECKED_CAST")
    private fun <T> cached(key: List<Any?>, initial: T, bytes: (T) -> Long, fetch: suspend Remote<T>.() -> T): Remote<T> {
        entries[key]?.let { return it.request as Remote<T> }
        lateinit var slot: Slot
        val request = Remote(scope, initial, { result ->
            val size = withContext(Dispatchers.Default) { bytes(result) }
            if (entries[key] === slot) {
                used += size - slot.bytes
                slot.bytes = size
                trim()
            }
        }, fetch)
        slot = Slot(request)
        entries[key] = slot
        trim()
        return request
    }

    fun json(keys: List<Any?>, fetch: suspend () -> JSONObject) =
        cached(listOf("json") + keys, JSONObject(), { it.toString().toByteArray().size.toLong() }) { fetch() }

    private fun listKey(entry: Entry): List<Any?> =
        if (entry.kind == "mine" || entry.kind == "playlist") listOf("tracks", entry.kind, entry.id)
        else listOf("paged", entry)

    fun results(entry: Entry) = cached(listKey(entry), PagedResults(), { it.bytes }) {
        val first = api.nextBatch(entry, PagedResults())
        if (entry.kind !in listOf("playlist", "mine") || first.offset == 0 ||
            (first.total ?: 0) > first.offset) return@cached first
        // Public list metadata has a song_count even when the track response only has a page.
        val detail = if (entry.kind == "playlist" && (first.total == null || first.offset == 50)) {
            try {
                val info = api.call("playlist_detail", obj("ids" to entry.id))
                    .optJSONArray("data")?.optJSONObject(0)
                info?.text("song_count", "songcount")?.toIntOrNull()
                    ?: info?.child("extra")?.optInt("song_count")?.takeIf { it > 0 }
                    ?: info?.text("count")?.toIntOrNull()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                null
            }
        } else null
        val count = detail ?: entry.trackCount?.takeIf { entry.kind == "playlist" && first.offset >= 50 } ?: first.total
        if (count != null && count >= first.offset) first.copy(total = count, more = first.offset < count)
        else first
    }

    fun lyrics(song: Song, revision: Int, lib: Library) =
        cached<List<Line>?>(listOf("lyrics", song.id, revision), null, { lines ->
            lines.orEmpty().sumOf { it.toString().toByteArray().size.toLong() }
        }) { lib.loadLyrics(song) }

    private var likedEntry: Entry? = null
    private var likedSongs by mutableStateOf<Remote<List<Song>>?>(null)
    private var savingLike = false

    fun syncLikes(entry: Entry?) {
        if (entry?.id != likedEntry?.id || entry?.kind != likedEntry?.kind) {
            likedSongs = entry?.let {
                Remote(scope, emptyList()) { api.playlist(it.id, it.kind == "mine") { loaded = it } }
            }
        }
        if (entry != null) playlistChanged(entry)
        likedEntry = entry
        likedSongs?.refresh()
    }

    private val likedIndex by derivedStateOf {
        val songs = likedSongs?.data.orEmpty()
        val mixes = songs.mapNotNull { it.mix.takeIf { id -> id.isNotBlank() && id != "0" } }.toHashSet()
        val hashes = songs.filter { it.hash.isNotBlank() }.groupBy { it.hash.lowercase() }
        mixes to hashes
    }

    fun liked(song: Song): Boolean {
        if (song.local.isNotEmpty() || song.cloud) return false
        val (mixes, hashes) = likedIndex
        return song.mix in mixes || hashes[song.hash.lowercase()]?.any { it.matchesLiked(song) } == true
    }

    fun toggleLike(nav: Navigation, song: Song) =
        toggleLike(nav.p, song, { nav.go("登录酷狗", "login") }) { nav.p.message = it }

    fun toggleLike(p: PlaybackService, song: Song, login: () -> Unit, feedback: (String) -> Unit) {
        val shelf = p.library.shelf
        val entry = likedEntry
        val songs = likedSongs
        val remove = liked(song)
        when {
            song.local.isNotEmpty() || song.cloud || song.hash.isBlank() ->
                feedback("仅支持将酷狗在线歌曲添加到我喜欢")
            !p.library.signedIn -> login()
            savingLike -> feedback("正在更新我喜欢…")
            entry == null || songs == null -> {
                feedback(if (shelf.loading) "正在读取酷狗歌单…" else "未找到酷狗的我喜欢歌单，请刷新后重试")
                if (!shelf.loading) shelf.refresh()
            }
            else -> scope.launch {
                savingLike = true
                try {
                    if (songs.error.isNotEmpty()) songs.refresh()
                    snapshotFlow { songs.loading }.first { !it }
                    if (songs.error.isNotEmpty()) throw MusicError(songs.error)
                    if (p.library.shelf !== shelf || entry != likedEntry) return@launch
                    val existing = songs.data.firstOrNull { it.matchesLiked(song) }
                    // A refresh may have completed after the tap. Respect the displayed action.
                    if (remove != (existing != null)) return@launch
                    api.changeTrack(entry, existing ?: song, remove)
                    ensureActive()
                    if (existing == null) songs.data = listOf(song.copy(file = "")) + songs.data
                    else songs.data = songs.data - existing
                    if (existing != null) applyRemoval(entry, listOf(existing)) else playlistAdded(entry)
                    feedback(if (existing == null) "已添加到酷狗我喜欢" else "已从酷狗我喜欢移除")
                    shelf.refresh()
                } catch (e: Exception) {
                    ensureActive()
                    feedback(e.readable())
                } finally {
                    savingLike = false
                }
            }
        }
    }

    val initial get() = style("")

    fun style(tag: String) = json(listOf("style", tag)) {
        if (tag.isEmpty()) api.call("everyday_style_recommend")
        else api.call("everyday_style_recommend", obj("tagids" to tag))
    }

    // The visible request can outlive eviction from the bounded page cache.
    var activePlaylist: Pair<Entry, Remote<PagedResults>>? = null
    private val removing = mutableSetOf<Entry>()
    private val deletedFiles = mutableMapOf<String, MutableSet<String>>()

    fun visibleTracks(entry: Entry, rows: List<Song>): List<Song> {
        val removed = deletedFiles[entry.id]?.takeIf { entry.kind == "mine" } ?: return rows
        return rows.filterNot { it.file in removed }
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRemoval(entry: Entry, songs: List<Song>) {
        deletedFiles.getOrPut(entry.id) { mutableSetOf() }.addAll(songs.map { it.file }.filter { it.isNotBlank() })
        val key = listKey(entry)
        val cached = entries[key]?.request as? Remote<PagedResults>
        val active = activePlaylist?.takeIf { listKey(it.first) == key }?.second
        for (request in setOfNotNull(cached, active)) {
            val old = request.data
            val kept = visibleTracks(entry, old.songs)
            val delta = old.songs.size - kept.size
            if (delta > 0) request.replaceData(old.copy(songs = kept,
                offset = (old.offset - delta).coerceAtLeast(0),
                total = old.total?.let { (it - delta).coerceAtLeast(0) }))
        }
    }

    fun removeTracks(nav: Navigation, entry: Entry, songs: List<Song>) {
        val lib = nav.library
        val shelf = lib.shelf
        if (!removing.add(entry)) return
        scope.launch {
            try {
                if (entry.kind == "playlistLocal") {
                    if (entry.id !in lib.playlists) return@launch
                    val ids = songs.map { it.id }.toSet()
                    lib.changePlaylist(entry.id, lib.localPlaylist(entry.id).filterNot { it.id in ids })
                } else {
                    if (lib.shelf !== shelf) return@launch
                    api.removeTracks(entry, songs)
                    if (lib.shelf !== shelf) return@launch
                    applyRemoval(entry, songs)
                    shelf.refresh()
                }
                if (nav.page == entry) nav.selection.clear()
                nav.p.message = "已从歌单删除 ${songs.size} 首歌曲"
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                nav.p.message = e.readable()
            } finally { removing.remove(entry) }
        }
    }

    fun playlistAdded(entry: Entry) {
        deletedFiles.remove(entry.id)
        playlistChanged(entry)
    }

    private fun playlistChanged(entry: Entry) {
        val key = listKey(entry)
        setOfNotNull(entries[key]?.request, activePlaylist?.takeIf { listKey(it.first) == key }?.second)
            .forEach { it.refresh(restart = true) }
    }
}

internal val LocalPages = staticCompositionLocalOf<PageCache> { error("Missing page cache") }

@Composable
internal fun Refreshable(
    refreshing: Boolean,
    refresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val state = rememberPullToRefreshState()
    Box(modifier.fillMaxWidth().pullToRefresh(refreshing, state, enabled, onRefresh = refresh)) {
        content()
        PullToRefreshDefaults.Indicator(
            state, refreshing, Modifier.align(Alignment.TopCenter), color = tint,
        )
    }
}

@Composable
internal fun Refreshable(
    vararg requests: Remote<*>,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    LaunchedEffect(*requests) { requests.forEach { it.ensureLoaded() } }
    val context = LocalContext.current
    val failed = requests.filter { it.notifyFailure }
    LaunchedEffect(failed) {
        if (failed.isNotEmpty()) {
            Toast.makeText(context, "刷新失败，已保留原内容", Toast.LENGTH_SHORT).show()
            failed.forEach { it.notifyFailure = false }
        }
    }
    Refreshable(requests.any { it.refreshing }, { requests.forEach { it.refresh() } }, Modifier.fillMaxSize(), enabled) {
        content()
    }
}
