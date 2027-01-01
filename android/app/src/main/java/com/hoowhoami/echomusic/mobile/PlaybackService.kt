package com.hoowhoami.echomusic.mobile

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
open class PlaybackService : MediaSessionService(), Player.Listener {
    inner class Connection : Binder() {
        val service
            get() = this@PlaybackService
    }

    // Media3 suppresses even idle notifications while its timeline is empty.
    private val notifications by lazy { getSystemService(android.app.NotificationManager::class.java) }
    private val idleId = 3401
    private val idleUnlock = "echo.unlock.desktop"

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != idleUnlock) return super.onStartCommand(intent, flags, startId)
        if (desktop.style.enabled && desktop.style.locked) desktop.setLocked(false)
        if (current == null) stopSelfResult(startId)
        return START_NOT_STICKY
    }

    internal fun refreshPlaybackCard() {
        if (current != null) {
            notifications.cancel(idleId)
            onUpdateNotification(session, player.isPlaying)
            return
        }
        if (!notifications.areNotificationsEnabled()) return
        val channel = "emptyQueue"
        notifications.createNotificationChannel(android.app.NotificationChannel(
            channel, "待播放", android.app.NotificationManager.IMPORTANCE_LOW))
        val card = android.app.Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.lyrics_off)
            .setContentTitle("EchoMusic")
            .setContentText("选择歌曲开始播放")
            .setContentIntent(session.sessionActivity)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .apply {
                if (desktop.style.enabled && desktop.style.locked) {
                    val unlock = PendingIntent.getService(this@PlaybackService, idleId,
                        Intent(this@PlaybackService, PlaybackService::class.java).setAction(idleUnlock),
                        PendingIntent.FLAG_IMMUTABLE)
                    addAction(android.app.Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(this@PlaybackService, R.drawable.lyrics_lock),
                        "解锁桌面歌词", unlock).build())
                }
            }
            .setStyle(android.app.Notification.MediaStyle().setMediaSession(session.platformToken))
            .build()
        runCatching { notifications.notify(idleId, card) }
    }

    private val binder = Connection()
    val downloads by lazy { MusicDownloads(this, scope) }

    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == "echo.local") binder else super.onBind(intent)

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    internal val statusLyrics by lazy { StatusLyrics(this, scope) }
    internal val desktop by lazy { DesktopLyrics(this, scope) }
    private var rewardState: Rewards? = null
    internal val rewards: Rewards
        get() = rewardState?.takeIf { it.account === library.shelf && it.day == rewardDay() }
            ?: Rewards(library, scope).also { rewardState = it }

    val plugins by lazy { ExtensionHost(this) }
    lateinit var library: Library
    lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private var cacheOwner: AccountShelf? = null
    private var cacheJob: Job? = null
    private lateinit var cache: PageCache

    // The notification and UI share one account-scoped list, even after the activity closes.
    internal fun pages(): PageCache {
        if (cacheOwner !== library.shelf) {
            cacheJob?.cancel()
            val job = SupervisorJob(scope.coroutineContext[Job])
            cacheJob = job
            cacheOwner = library.shelf
            cache = PageCache(CoroutineScope(scope.coroutineContext + job), library.api, library.prefs)
        }
        return cache
    }
    private val sources = ConcurrentHashMap<String, Song>()
    private val urls = ConcurrentHashMap<String, Pair<Long, AudioRoutes>>()
    var queue by mutableStateOf(emptyList<Song>())
        private set

    var index by mutableIntStateOf(0)
    val current
        get() = queue.getOrNull(index)

    var playing by mutableStateOf(false)
    var requested by mutableStateOf(false)
    var waiting by mutableStateOf(false)
    var position by mutableLongStateOf(0)
    var duration by mutableLongStateOf(0)
    var mode by mutableIntStateOf(0)
    var speed by mutableFloatStateOf(1f)
    var timer by mutableIntStateOf(0)
    var message by mutableStateOf("")
    internal val experience by lazy { PlaybackExperience(library.prefs) }
    private lateinit var overlap: Overlap
    private var skipJob: Job? = null
    private var skips = 0
    private var mvId by mutableStateOf<String?>(null)
    private val activeRoutes = ConcurrentHashMap<String, AudioRoutes>()
    internal fun routeFor(id: String?) = id?.let { activeRoutes[it] }
    var loudness by mutableStateOf<Loudness?>(null)
        private set

    var failureText by mutableStateOf("")
        private set

    var playbackLabel by mutableStateOf("")
        private set
    private var notifiedKey: String? = null
    var failedSong by mutableStateOf<String?>(null)
    var endAfterSong by mutableStateOf(false)
    var castDevice by mutableStateOf<Renderer?>(null)
    var castTitle by mutableStateOf("")
    var eq by mutableStateOf<Equalizer?>(null)
    var sessionNumber by mutableIntStateOf(0)
        private set
    internal val impulse = ImpulseProcessor()
    var songEffect by mutableStateOf("none")
        private set
    val enhancements by lazy { Enhancements() }
    private var until = 0L
    private var restoring = false
    private var queueOrigin: String? = null
    private var origins by mutableStateOf(emptyList<String?>())
    internal val collection get() = origins.getOrNull(index)
    private fun saveQueue() {
        library.prefs.edit().putString("queue", queue.encode())
            .putString("collection", queueOrigin)
            .putString("queueOrigins", org.json.JSONArray(origins).toString()).apply()
    }

    internal fun renameLocalOrigin(previous: String, next: String) {
        val old = "resume:playlistLocal:$previous"
        val new = "resume:playlistLocal:$next"
        if (old == new || old != queueOrigin && old !in origins) return
        if (queueOrigin == old) queueOrigin = new
        origins = origins.map { if (it == old) new else it }
        saveQueue()
    }

    fun setOrigin(i: Int, source: String?) {
        if (i !in origins.indices || origins[i] == source) return
        origins = origins.toMutableList().apply { set(i, source) }
        saveQueue()
    }

    protected open fun createLibrary() = Library(this)

    override fun onCreate() {
        super.onCreate()
        library = createLibrary()
        Diagnostics.init(this, library)
        restoreImpulse(scope)
        songEffect = library.prefs.getString("songEffect", null)?.takeIf { it in songEffects } ?: "none"
        // Resolution happens on ExoPlayer's loader thread, including while the activity is gone.
        // This client has no account headers. Never follow HTTPS to plaintext.
        val http =
            OkHttpDataSource.Factory(
                    OkHttpClient.Builder()
                        .mediaTransport()
                        .connectTimeout(7, TimeUnit.SECONDS)
                        .readTimeout(14, TimeUnit.SECONDS)
                        .build()
                )
                .setUserAgent("EchoMusic/${BuildConfig.VERSION_NAME} (Android)")
                .setContentTypePredicate { type ->
                    val mime = type.orEmpty().substringBefore(';').lowercase()
                    !mime.startsWith("text/") &&
                        mime !in setOf("application/json", "application/xml")
                }
        val upstream = DefaultDataSource.Factory(this, http)
        val resolver =
            DataSource.Factory {
                PlaybackSource(upstream.createDataSource()) { uri ->
                    val song = sources[uri.lastPathSegment] ?: throw MusicError("歌曲已从队列移除")
                    val temporary = overrideFor(song.id)?.takeIf { it !in viperNames || library.viper }
                    val quality = temporary ?: library.prefs.getString("quality", "128") ?: "128"
                    val effect = if (temporary == null) songEffect else "none"
                    val fallback = library.playbackFallback
                    val mv = mvId == song.id
                    val shelf = library.shelf
                    val key = if (mv) "${song.id}|mv" else "${song.id}|$quality|$effect|$fallback"
                    val now = SystemClock.elapsedRealtime()
                    val routes =
                        urls[key]?.takeIf { it.first > now && quality !in viperNames }?.second
                            ?: try {
                                runBlocking {
                                    if (mv) library.api.mvRoutes(song)
                                    else {
                                        if (quality in viperNames && shelf.owner.isNotBlank() && shelf.terms.isEmpty()) {
                                            if (!shelf.vipLoading) shelf.refreshVip(library.api)
                                            else while (shelf.vipLoading) delay(50)
                                        }
                                        library.api.playbackRoutes(song, quality, effect = effect, fallback = fallback,
                                            terms = shelf.terms.takeUnless { shelf.vipFailed }.orEmpty())
                                    }
                                }
                                    .also {
                                        if (shelf !== library.shelf) throw MusicError("账号已切换，请重试")
                                        urls[key] = SystemClock.elapsedRealtime() + 180_000L to it
                                    }
                            } catch (e: IOException) {
                                throw e
                            } catch (e: InterruptedException) {
                                Thread.currentThread().interrupt()
                                throw java.io.InterruptedIOException()
                            } catch (e: Exception) {
                                throw MusicError("解析播放响应失败，请重试")
                            }
                    activeRoutes[song.id] = routes
                    routes.candidates(true)
                }
            }
        val retry =
            object : DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(
                    loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo
                ): Long {
                    if (loadErrorInfo.exception is MusicError) return C.TIME_UNSET
                    return super.getRetryDelayMsFor(loadErrorInfo)
                }
            }
        player =
            ExoPlayer.Builder(this, effectRenderers(this, impulse))
                .setMediaSourceFactory(
                    DefaultMediaSourceFactory(resolver).setLoadErrorHandlingPolicy(retry)
                )
                .setAudioAttributes(AudioAttributes.DEFAULT, !library.simultaneous)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        overlap = Overlap {
            ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(resolver)).build().apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
            }
        }
        val intent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).setAction(OPEN_PLAYER)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val controls = NotificationControls(this)
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_ALWAYS)
        setMediaNotificationProvider(controls.provider)
        session = MediaSession.Builder(this, player)
            .setSessionActivity(intent)
            .setCallback(controls)
            .setMediaButtonPreferences(controls.buttons())
            .build()
        scope.launch {
            snapshotFlow { controls.state() }.collect {
                session.setMediaButtonPreferences(controls.buttons())
                if (current == null && desktop.style.enabled) refreshPlaybackCard()
            }
        }
        addSession(session)
        player.addListener(this)
        player.volume = 1f
        changeMode(library.prefs.getInt("mode", 0))
        changeSpeed(library.prefs.getFloat("speed", 1f))
        val saved = library.load("queue")
        if (saved.isNotEmpty()) {
            restoring = true
            play(
                saved,
                library.prefs.getInt("index", 0),
                library.prefs.getLong("position", 0),
                experience.autoPlay,
                library.prefs.getString("collection", null),
            )
            restoring = false
            if (!experience.autoPlay) current?.let { warmQuality(it) }
        }
        plugins.start()
        scope.launch {
            var ticks = 0
            while (isActive) {
                update()
                desktop.update()
                statusLyrics.update()
                if (until > 0) {
                    timer =
                        ((until - SystemClock.elapsedRealtime() + 999) / 1000)
                            .toInt()
                            .coerceAtLeast(0)
                    if (timer == 0) {
                        player.pause()
                        sleepPreset = 0
                        until = 0
                    }
                }
                if (player.skipSilenceEnabled != (experience.transition == "gapless"))
                    player.skipSilenceEnabled = experience.transition == "gapless"
                applyVolume(overlap.tick(this@PlaybackService))
                if (!experience.skip) skipJob?.cancel()
                if (playing && position > 3000) skips = 0
                if (playing) plugins.notifyPlayback("timeupdate")
                if (++ticks % 25 == 0 && playing) save()
                delay(if (playing && (position < experience.fadeMs || duration - position < 20000)) 40 else if (playing) 160 else 350)
            }
        }
    }

    private fun item(source: Song): MediaItem {
        val song = library.resolved(source)
        sources[song.id] = song
        val uri =
            if (song.local.isNotEmpty()) Uri.parse(song.local)
            else Uri.Builder().scheme("echo").authority("music").appendPath(song.id).build()
        val meta =
            MediaMetadata.Builder()
                .setTitle(song.title)
                .setArtist(song.artist)
                .setAlbumTitle(song.album)
                .setSubtitle(listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" - "))
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        if (song.cover.isNotEmpty()) meta.setArtworkUri(Uri.parse(song.cover))
        return MediaItem.Builder()
            .setMediaId(song.id)
            .setUri(uri)
            .setMediaMetadata(meta.build())
            .build()
    }

    // Keep the cursor independent of queue edits and alive when the search screen closes.
    internal class QueueFeed(val entry: Entry, val shelf: AccountShelf, initial: PagedResults, var included: Int) {
        val more get() = included < data.songs.size || data.more
        var data by mutableStateOf(initial)
        val lock = Mutex()
        var loading by mutableStateOf(false)
        var error by mutableStateOf("")
        var job: Job? = null
    }

    internal var feed by mutableStateOf<QueueFeed?>(null)
        private set

    private fun detachFeed() {
        feed?.job?.cancel()
        feed = null
    }

    internal fun extendQueue(retry: Boolean = false) {
        val source = feed ?: return
        if (source.shelf !== library.shelf || source.loading || !source.more ||
            (source.error.isNotEmpty() && !retry)) return
        source.loading = true
        source.error = ""
        source.job = scope.launch {
            try {
                do {
                    if (source.included < source.data.songs.size) acceptPage(source, source.data)
                    else loadNext(source.entry, source.data)
                    ensureActive()
                } while (feed === source && source.shelf === library.shelf && source.more &&
                    (source.entry.kind in listOf("rank", "album") || queue.lastIndex - index <= 3))
            } catch (ex: Exception) {
                ensureActive()
                source.error = ex.readable()
                message = "队列续载失败，可在播放队列底部重试"
            } finally {
                source.loading = false
            }
        }
    }

    internal suspend fun loadNext(entry: Entry, previous: PagedResults): PagedResults {
        val source = feed
        if (source == null || source.entry != entry || source.shelf !== library.shelf)
            return library.api.nextBatch(entry, previous)
        return source.lock.withLock {
            if (source.data.offset > previous.offset) return@withLock source.data
            val fillCollection = entry.kind == "rank" || entry.kind == "album"
            val next = library.api.nextBatch(entry, previous, fillCollection)
            withContext(Dispatchers.Main.immediate) {
                if (feed === source && source.shelf === library.shelf) acceptPage(source, next)
            }
            next
        }
    }

    internal fun acceptPage(source: QueueFeed, next: PagedResults) {
        if (feed !== source || source.shelf !== library.shelf || next.offset < source.data.offset) return
        val old = source.data.songs
        if (next.songs.size < old.size || next.songs.subList(0, old.size) != old) return
        val ids = queue.mapTo(hashSetOf()) { it.id }
        val until = if (source.entry.kind == "result") minOf(source.included + 10, next.songs.size)
            else next.songs.size
        val extra = next.songs.subList(source.included, until).filter { ids.add(it.id) }
        source.included = until
        source.data = next
        source.error = ""
        if (extra.isEmpty()) return
        player.addMediaItems(extra.map(::item))
        origins = origins + List(extra.size) { queueOrigin }
        queue = queue + extra
        saveQueue()
    }

    fun play(
        songs: List<Song>,
        start: Int = 0,
        ms: Long = 0,
        autoplay: Boolean = true,
        origin: String? = null,
        source: Entry? = null,
        page: PagedResults? = null,
    ) {
        if (songs.isEmpty()) return
        Diagnostics.record("载入队列 count=${songs.size} index=$start autoplay=$autoplay ms=$ms")
        overlap.clear()
        skipJob?.cancel()
        skips = 0
        mvId = null
        activeRoutes.keys.retainAll(songs.map { it.id }.toSet())
        detachFeed()
        if (current != null && !restoring) {
            update()
            save()
        }
        notifiedKey = null
        queueOrigin = origin
        failedSong = null
        val from = start.coerceIn(songs.indices)
        // Cached searches can already contain hundreds of songs. Start with the first
        // 50, or enough full batches to include the tapped track, then use cached rows first.
        val count = if (source?.kind == "result" && page != null)
            maxOf(50, (from / 10 + 1) * 10) else songs.size
        queue = if (count < songs.size) songs.take(count) else songs
        val savedOrigins = if (restoring) runCatching {
            org.json.JSONArray(library.prefs.getString("queueOrigins", "[]"))
        }.getOrNull()?.takeIf { it.length() == queue.size } else null
        origins = List(queue.size) { i ->
            if (savedOrigins == null) origin else if (savedOrigins.isNull(i)) null else savedOrigins.optString(i)
        }
        index = from
        val items = queue.map(::item)
        sources.keys.retainAll(queue.map { it.id }.toSet())
        urls.entries.removeIf { it.value.first <= SystemClock.elapsedRealtime() }
        notifications.cancel(idleId)
        if (!autoplay) player.pause()
        player.setMediaItems(items, from, ms)
        if (!restoring) saveQueue()
        if (source != null && page != null && (page.more || count < songs.size) && page.songs == songs) {
            feed = QueueFeed(source, library.shelf, page, queue.size)
            if (source.kind in listOf("rank", "album") || queue.lastIndex - from <= 3) extendQueue()
        }
        if (autoplay) resume()
        update()
        save()
    }

    fun resume() {
        if (current == null) return
        skipJob?.cancel()
        failedSong = null
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(index, 0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
        update()
    }

    fun toggle() {
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
            player.pause()
            update()
        } else resume()
    }

    fun select(i: Int) {
        if (i !in queue.indices) return
        player.seekTo(i, 0)
        resume()
    }

    fun seek(ms: Long) {
        overlap.clear()
        player.seekTo(ms.coerceAtLeast(0))
        update()
    }

    fun step(next: Boolean) {
        if (queue.isEmpty()) return
        if (next && player.hasNextMediaItem()) player.seekToNextMediaItem()
        else if (!next && player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
        else player.seekTo(if (next) 0 else queue.lastIndex, 0)
        resume()
    }

    fun enqueue(s: Song, next: Boolean, announce: Boolean = true, origin: String? = null) {
        if (queue.isEmpty()) {
            play(listOf(s), origin = origin)
            return
        }
        val i = if (next) index + 1 else queue.size
        origins = origins.toMutableList().apply { add(i, origin) }
        queue = queue.toMutableList().apply { add(i, s) }
        player.addMediaItem(i, item(s))
        saveQueue()
        if (announce) message = if (next) "已设为下一首" else "已添加到播放队列"
    }

    internal fun updateLocalItems(changes: Map<String, Song>) {
        if (queue.none { it.id in changes }) return
        val previous = queue
        queue = previous.map { changes[it.id] ?: it }
        previous.forEachIndexed { i, old ->
            changes[old.id]?.let { player.replaceMediaItem(i, item(it)) }
        }
        saveQueue()
    }

    fun remove(i: Int) {
        if (i !in queue.indices) return
        origins = origins.toMutableList().apply { removeAt(i) }
        queue = queue.toMutableList().apply { removeAt(i) }
        player.removeMediaItem(i)
        if (queue.isEmpty()) {
            detachFeed()
            player.pause()
        }
        update()
        saveQueue()
        save()
    }

    private fun applyVolume(outgoing: Float = 1f) {
        impulse.detectBeat = experience.transition == "rhythm"
        val gain = experience.gain(loudness)
        impulse.boost = gain.coerceAtLeast(1f)
        val intro = if (experience.fadeIn) (position.toFloat() / experience.fadeMs).coerceIn(0f, 1f) else 1f
        player.volume = minOf(1f, gain) * intro * outgoing
    }

    fun move(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices || from == to) return
        origins = origins.toMutableList().apply { add(to, removeAt(from)) }
        queue = queue.toMutableList().apply { add(to, removeAt(from)) }
        player.moveMediaItem(from, to)
        update()
        saveQueue()
        save()
    }

    fun clearQueue() {
        detachFeed()
        player.pause()
        player.clearMediaItems()
        queue = emptyList()
        origins = emptyList()
        queueOrigin = null
        sources.clear()
        activeRoutes.clear()
        urls.clear()
        failedSong = null
        sleep(0)
        update()
        refreshPlaybackCard()
        saveQueue()
        save()
    }

    fun changeMode(value: Int) {
        mode = value
        player.shuffleModeEnabled = value == 2
        player.repeatMode =
            when (value) {
                1 -> Player.REPEAT_MODE_ONE
                3 -> Player.REPEAT_MODE_OFF
                else -> Player.REPEAT_MODE_ALL
            }
        library.prefs.edit().putInt("mode", value).apply()
    }

    fun changeSpeed(value: Float) {
        speed = value.coerceIn(0.5f, 2f)
        player.setPlaybackSpeed(speed)
        library.prefs.edit().putFloat("speed", speed).apply()
    }

    var sleepPreset by mutableIntStateOf(0)
        private set

    fun sleep(minutes: Int) {
        sleepPreset = minutes
        timer = minutes.coerceAtLeast(0) * 60
        until = if (timer > 0) SystemClock.elapsedRealtime() + timer * 1000L else 0L
        endAfterSong = minutes == -1
        player.pauseAtEndOfMediaItems = endAfterSong
    }

    private var trackQuality by mutableStateOf<Pair<String, String>?>(null)
    private fun overrideFor(id: String?) = trackQuality?.takeIf { it.first == id }?.second
    val currentEffect get() = if (overrideFor(current?.id) == null) songEffect else "none"
    // Persist just the actual label for the last route, never its signed URL.
    private fun labelKey(key: String) = "${library.shelf.owner}|$key"
    private fun warmQuality(song: Song) {
        if (song.local.isNotEmpty() || song.cloud || song.hash.isBlank()) return
        val key = routeKey(song.id)
        val shelf = library.shelf
        val quality = library.quality
        val effect = songEffect
        val fallback = library.playbackFallback
        scope.launch {
            try {
                if (quality in viperNames && shelf.owner.isNotBlank() && shelf.terms.isEmpty()) {
                    if (!shelf.vipLoading) shelf.refreshVip(library.api)
                    else while (shelf.vipLoading) delay(50)
                }
                if (current != song || library.shelf !== shelf || requested || routeKey(song.id) != key) return@launch
                val routes = library.api.playbackRoutes(song, quality, effect = effect, fallback = fallback,
                    terms = shelf.terms.takeUnless { shelf.vipFailed }.orEmpty())
                if (current == song && library.shelf === shelf && !requested && routeKey(song.id) == key &&
                    routeFor(song.id) == null) {
                    urls[key] = SystemClock.elapsedRealtime() + 180_000L to routes
                    update()
                }
            } catch (e: Exception) {
                ensureActive() // Offline startup can still display the cached level.
            }
        }
    }

    private var resolvedQuality by mutableStateOf<String?>(null)
    val playingQualityLabel get() = when (val level = resolvedQuality) {
        "128" -> "标准音质"
        "320" -> "极高音质"
        "flac" -> "无损音质"
        "high" -> "Hi-Res"
        else -> viperNames[level].orEmpty()
    }
    val currentQuality get() = resolvedQuality ?: overrideFor(current?.id) ?: library.quality
    private fun routeKey(id: String?): String {
        if (mvId != null && mvId == id) return "$id|mv"
        val quality = overrideFor(id)
        val base = if (quality != null) "$id|$quality|none" else "$id|${library.quality}|$songEffect"
        return "$base|${library.playbackFallback}"
    }

    fun selectQuality(song: Song, id: String) {
        if (song != current || song.cloud || song.local.isNotEmpty() || (id !in qualityNames && !(library.viper && id in viperNames))) return
        if (overrideFor(song.id) == id && currentQuality == id && mvId == null && player.playerError == null) return
        mvId = null
        trackQuality = song.id to id
        reloadSource()
    }

    fun selectEffect(id: String) {
        if (id !in songEffects || (id == songEffect && trackQuality == null)) return
        trackQuality = null
        mvId = null
        songEffect = id
        library.prefs.edit().putString("songEffect", id).apply()
        val song = current ?: return
        if (song.cloud || song.local.isNotEmpty()) return
        reloadSource()
    }

    private fun reloadSource(start: Long? = null) {
        overlap.clear()
        skipJob?.cancel()
        current?.let { activeRoutes.remove(it.id) }
        notifiedKey = null
        val ms = start ?: player.currentPosition.coerceAtLeast(0)
        player.stop()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
        player.setMediaItems(queue.map(::item), index, ms)
        player.prepare()
    }

    override fun onTracksChanged(tracks: Tracks) {
        val key = routeKey(player.currentMediaItem?.mediaId)
        val mode = urls[key]?.second?.effect
        if (mode != "vocal" && mode != "accompaniment") return
        val choices = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it }
        }
        if (choices.isEmpty()) return
        val vocal = mode == "vocal"
        val keywords = if (vocal) listOf("人声", "vocal", "acappella") else listOf("伴奏", "instrumental", "accompaniment")
        val (group, i) = choices.firstOrNull { (g, n) ->
            val label = g.getTrackFormat(n).label.orEmpty().lowercase()
            keywords.any { it in label }
        } ?: choices.getOrNull(if (vocal) 1 else 0) ?: run {
            message = "本曲未提供独立人声音轨"
            return
        }
        if (!group.isTrackSelected(i)) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
        }
    }

    fun equalizer() {
        if (player.audioSessionId <= 0) {
            message = "请先播放音乐"
            return
        }
        if (eq != null) return
        runCatching {
                val effect = Equalizer(0, player.audioSessionId)
                for (i in 0 until effect.numberOfBands.toInt()) {
                    effect.setBandLevel(i.toShort(), library.prefs.getInt("band$i", 0).toShort())
                }
                effect.enabled = library.prefs.getBoolean("eq", false)
                eq = effect
            }
            .onFailure { message = "当前音频设备不支持系统均衡器" }
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        sessionNumber = audioSessionId
        enhancements.release()
        eq?.release()
        eq = null
        if (audioSessionId > 0) {
            enhancements.attach(audioSessionId, library.prefs)
            if (library.prefs.getBoolean("eq", false)) equalizer()
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (
            !playWhenReady &&
                endAfterSong &&
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
        )
            sleep(0)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        skipJob?.cancel()
        if (mediaItem?.mediaId != mvId) mvId = null
        val elapsed = if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) overlap.handoff(player)
            else { overlap.clear(); 0L }
        if (elapsed > 0) player.seekTo(elapsed)
        // onEvents can batch two rapid skips, including a return to the original song.
        if (trackQuality != null && overrideFor(mediaItem?.mediaId) == null) trackQuality = null
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
            completedTrack(sources[oldPosition.mediaItem?.mediaId])
    }

    private fun completedTrack(song: Song?) {
        if (song == null || song.local.isNotEmpty() || song.cloud || playbackLabel in listOf("试听", "MV 音频")) return
        if (library.shelf.owner.isNotBlank()) rewards.completed(song)
    }

    override fun onEvents(p: Player, events: Player.Events) {
        if (Diagnostics.enabled) Diagnostics.record("播放器 events=${(0 until events.size()).map { events[it] }} state=${p.playbackState} playing=${p.isPlaying} index=${p.currentMediaItemIndex} position=${p.currentPosition} buffered=${p.bufferedPosition}")
        update()
        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) || events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
            desktop.update()
            statusLyrics.update()
        }
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            plugins.notifyPlayback("trackchange")
        }
        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED))
            plugins.notifyPlayback(if (p.isPlaying) "play" else "pause")
        if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) plugins.notifyPlayback("seek")
        if (
            events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
                p.playbackState == Player.STATE_ENDED
        ) {
            completedTrack(current)
            plugins.notifyPlayback("ended")
        }
        if (events.contains(Player.EVENT_PLAYER_ERROR)) plugins.notifyPlayback("error")
        if (p.isPlaying) {
            failedSong = null
            skipJob?.cancel()
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) applyVolume()
        }
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            applyVolume()
            if (failedSong != current?.id) {
                failedSong = null
            }
        }
        if (
            p.isPlaying &&
                (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                    events.contains(Player.EVENT_IS_PLAYING_CHANGED))
        )
            current?.let { song ->
                if (library.history.firstOrNull()?.id != song.id) library.record(song)
            }
        if (
            !restoring &&
                (events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
                    events.contains(Player.EVENT_POSITION_DISCONTINUITY))
        )
            save()
    }

    override fun onPlayerError(error: PlaybackException) {
        Diagnostics.record("播放失败 ${error.errorCodeName} ${error.cause?.javaClass?.simpleName}")
        update()
        val key = routeKey(current?.id)
        urls.remove(key)
        val song = current
        val blocked = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<MusicError>()
            .any { it.challenge || it.code in listOf(20017, 20018) }
        val wasRequested = player.playWhenReady
        val previous = song?.let { activeRoutes.remove(it.id) }
        val lower = previous?.quality?.let { qualityOrder(it, "auto").drop(1).firstOrNull { level ->
            library.viper || level !in viperNames
        } }
        player.pause()
        overlap.clear()
        if (wasRequested && !blocked && song != null && lower != null && library.playbackFallback == "auto" &&
            error.errorCode in 2000..4999 && !previous.preview && mvId == null) {
            val ms = position
            scope.launch {
                yield()
                if (current == song && player.playerError === error) {
                    trackQuality = song.id to lower
                    message = "音源不可用，尝试${(qualityNames + viperNames)[lower]}"
                    reloadSource(ms)
                    resume()
                }
            }
            return
        }
        if (wasRequested && !blocked && experience.mv && song != null && !song.cloud &&
            song.local.isBlank() && song.mv.isNotBlank() && mvId != song.id) {
            mvId = song.id
            message = "音频播放失败，正在尝试 MV 音轨"
            scope.launch {
                yield()
                if (current == song && player.playerError === error) {
                    reloadSource(0)
                    resume()
                }
            }
            return
        }
        failedSong = song?.id
        skipJob?.cancel()
        if (wasRequested && !blocked && experience.skip && queue.size > 1 && skips < experience.limit &&
            !endAfterSong && player.hasNextMediaItem()) {
            skipJob = scope.launch {
                yield()
                delay(experience.delaySeconds * 1000L)
                if (experience.skip && current == song && player.playerError === error && !endAfterSong &&
                    player.hasNextMediaItem() && skips < experience.limit) {
                    skips++
                    step(true)
                }
            }
        }
        failureText = explainPlayback(error, current?.local?.isNotBlank() == true)
        if (generateSequence<Throwable>(error) { it.cause }.take(12).filterIsInstance<MusicError>().any { it.rights }) {
            val shelf = library.shelf
            if (shelf.terms.vipExpired()) failureText = "VIP 已过期，这首歌暂时无法试听"
            else if (shelf.owner.isNotEmpty()) {
                val failed = current?.id
                scope.launch {
                    if (!shelf.vipLoading) shelf.refreshVip(library.api)
                    else while (shelf.vipLoading) delay(100)
                    if (library.shelf === shelf && failedSong == failed && current?.id == failed) {
                        if (shelf.terms.vipExpired()) failureText = "VIP 已过期，这首歌暂时无法试听"
                        message = failureText
                    }
                }
                return
            }
        }
        message = failureText
    }

    private fun update() {
        val previousIndex = index
        index = player.currentMediaItemIndex.coerceAtLeast(0)
        if (trackQuality != null && overrideFor(current?.id) == null) trackQuality = null
        if (index != previousIndex && queue.lastIndex - index <= 3) extendQueue()
        playing = player.isPlaying
        requested =
            player.playWhenReady &&
                player.playbackState != Player.STATE_ENDED &&
                player.playerError == null &&
                current != null
        waiting =
            requested &&
                (player.playbackState == Player.STATE_BUFFERING ||
                    player.playbackState == Player.STATE_IDLE)
        position = player.currentPosition.coerceAtLeast(0)
        val key = routeKey(current?.id)
        val routes = routeFor(current?.id)
        loudness = routes?.loudness
        // The active song can keep playing its old route after the default quality changes.
        val matching = urls[key]?.takeIf { it.first > SystemClock.elapsedRealtime() }?.second
        val resolved = routes ?: matching
        val actual = resolved?.fallbackQuality ?: resolved?.quality
        val prefs = library.prefs
        val cacheKey = labelKey(key)
        val cached = if (prefs.getString("lastQualityKey", null) == cacheKey) prefs.getString("lastQuality", null) else null
        if (actual != null && actual != cached && resolved === matching)
            prefs.edit().putString("lastQualityKey", cacheKey).putString("lastQuality", actual).apply()
        resolvedQuality = actual ?: current?.downloadedLevel?.takeIf { it in qualityNames || it in viperNames }
            ?: cached?.takeIf { resolved == null }
        playbackLabel = when {
            routes?.mv == true -> "MV 音频"
            routes != null && routes.effect != "none" -> songEffects[routes.effect].orEmpty()
            routes?.preview == true -> "试听"
            routes?.fallbackQuality != null -> (qualityNames + viperNames)[routes.fallbackQuality].orEmpty()
            else -> ""
        }
        if (notifiedKey != key && playing && routes != null) {
            notifiedKey = key
            if (trackQuality == null && songEffect != "none" && routes.effect == "none" && !routes.preview && routes.fallbackQuality == null) {
                message = "本曲暂无所选音效，正在播放原声"
            } else if (routes.preview || routes.fallbackQuality != null) {
                val prefix = if (library.shelf.terms.vipExpired()) "VIP 已过期，" else ""
                message = prefix + if (routes.preview) "正在播放试听片段" else "已切换到$playbackLabel"
            }
        }
        duration = player.duration.takeIf { it > 0 } ?: if (routes?.preview == true) 0 else current?.ms ?: 0
    }

    private fun save() {
        val editor =
            library.prefs
                .edit()
                .putInt("index", index)
                .putLong("position", position)
                .putString("collection", queueOrigin)
        val track = current
        val key = collection
        if (key != null && track != null && failedSong == null) {
            editor.putString(key, "$position|${track.id}")
        }
        editor.apply()
    }

    fun logout() {
        skipJob?.cancel()
        overlap.clear()
        mvId = null
        val removed = library.logout()
        detachFeed()
        rewardState?.stop()
        rewardState = null
        notifiedKey = null
        activeRoutes.clear()
        urls.clear()
        player.pause()
        update()
        message = if (removed) "已退出登录" else "无法保存退出状态，请检查设备存储空间"
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        Diagnostics.record("播放服务关闭")
        notifications.cancel(idleId)
        overlap.clear()
        desktop.hide()
        statusLyrics.hide()
        plugins.stop()
        scope.cancel()
        save()
        enhancements.release()
        eq?.release()
        player.removeListener(this)
        session.release()
        player.release()
        super.onDestroy()
    }
}
