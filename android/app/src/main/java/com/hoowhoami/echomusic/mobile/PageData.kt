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

    fun ensureLoaded() {
        if (!started) refresh()
    }

    fun refresh(restart: Boolean = false) {
        if (job?.isActive == true && !restart) return
        job?.cancel()
        refreshing = started
        started = true
        loading = true
        loaded = 0
        error = ""
        notifyFailure = false
        job = scope.launch {
            try {
                val result = fetch()
                ensureActive()
                data = result
                hasResult = true
            } catch (ex: Exception) {
                ensureActive()
                error = ex.readable()
                notifyFailure = hasResult
            } finally {
                if (isActive) {
                    loading = false
                    refreshing = false
                }
            }
        }
    }
}

// Each account (including guest mode) gets a fresh cache. A tab switch keeps jobs alive.
internal class PageCache(private val scope: CoroutineScope, private val api: KuGou) {
    private val styles = LinkedHashMap<String, Remote<JSONObject>>(16, .75f, true)
    private val releases = mutableMapOf<String, Remote<JSONObject>>()
    private val playlists = LinkedHashMap<Pair<String, String>, Remote<List<Song>>>(16, .75f, true)
    private var likedEntry: Entry? = null
    private var likedSongs by mutableStateOf<Remote<List<Song>>?>(null)
    private var savingLike = false

    fun syncLikes(entry: Entry?) {
        likedSongs = entry?.let { playlist(it) }
        likedEntry = entry
        likedSongs?.refresh()
    }

    fun liked(song: Song) = likedSongs?.data?.any { it.matchesLiked(song) } == true

    fun toggleLike(nav: Navigation, song: Song) {
        val shelf = nav.library.shelf
        val entry = likedEntry
        val songs = likedSongs
        val remove = liked(song)
        when {
            song.local.isNotEmpty() || song.cloud || song.hash.isBlank() ->
                nav.p.message = "仅支持将酷狗在线歌曲添加到我喜欢"
            !nav.library.signedIn -> nav.go("登录酷狗", "login")
            savingLike -> nav.p.message = "正在更新我喜欢…"
            entry == null || songs == null -> {
                nav.p.message = if (shelf.loading) "正在读取酷狗歌单…" else "未找到酷狗的我喜欢歌单，请刷新后重试"
                if (!shelf.loading) shelf.refresh()
            }
            else -> scope.launch {
                savingLike = true
                try {
                    if (songs.error.isNotEmpty()) songs.refresh()
                    snapshotFlow { songs.loading }.first { !it }
                    if (songs.error.isNotEmpty()) throw MusicError(songs.error)
                    if (nav.library.shelf !== shelf || entry != likedEntry) return@launch
                    val existing = songs.data.firstOrNull { it.matchesLiked(song) }
                    // A refresh may have completed after the tap. Respect the displayed action.
                    if (remove != (existing != null)) return@launch
                    api.changeTrack(entry, existing ?: song, remove)
                    ensureActive()
                    if (existing == null) songs.data = listOf(song.copy(file = "")) + songs.data
                    else songs.data = songs.data - existing
                    nav.p.message = if (existing == null) "已添加到酷狗我喜欢" else "已从酷狗我喜欢移除"
                    shelf.refresh()
                } catch (e: Exception) {
                    ensureActive()
                    nav.p.message = e.readable()
                } finally {
                    savingLike = false
                }
            }
        }
    }

    val initial = Remote(scope, JSONObject()) { api.call("everyday_style_recommend") }
    val albums = Remote(scope, JSONObject()) { api.call("top_playlist", obj("withsong" to 0)) }

    fun style(tag: String) = if (tag.isEmpty()) initial else styles.cached(tag) {
        Remote(scope, JSONObject()) {
            api.call("everyday_style_recommend", obj("tagids" to tag))
        }
    }

    fun releases(tag: String) = releases.getOrPut(tag) {
        Remote(scope, JSONObject()) { api.call("top_song", obj("tab" to tag)) }
    }

    fun playlist(entry: Entry): Remote<List<Song>> {
        if (entry.kind == likedEntry?.kind && entry.id == likedEntry?.id) likedSongs?.let { return it }
        return playlists.cached(entry.kind to entry.id) {
            Remote(scope, emptyList()) {
                api.playlist(entry.id, entry.kind == "mine") { loaded = it }
            }
        }
    }

    fun playlistChanged(entry: Entry) {
        if (entry.id != likedEntry?.id || entry.kind != likedEntry?.kind)
            playlists[entry.kind to entry.id]?.refresh(restart = true)
    }

    private fun <K, V> LinkedHashMap<K, V>.cached(key: K, create: () -> V): V =
        getOrPut(key) {
            if (size >= 16) remove(keys.first())
            create()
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
    Refreshable(requests.any { it.refreshing }, { requests.forEach { it.refresh() } }, Modifier.fillMaxSize()) {
        content()
    }
}
