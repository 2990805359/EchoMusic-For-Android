package com.hoowhoami.echomusic.mobile

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request

internal val qualityNames = linkedMapOf("128" to "标准", "320" to "高品质", "flac" to "无损", "high" to "Hi-Res")

@Composable
internal fun DownloadSettings(nav: Navigation) {
    val lib = nav.library
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) try {
            lib.setDownloadLocation(uri)
        } catch (_: Exception) {
            nav.p.message = "无法保留该文件夹的读写权限，请重新选择"
        }
    }
    val tree = lib.downloadTree?.let(Uri::parse)
    val defaultPath = if (Build.VERSION.SDK_INT >= 29) "Music/EchoMusic" else "应用专属音乐目录"
    QualitySettings(lib, download = true)
    Option("folder", "下载位置", if (tree == null) defaultPath else "自定义") { chooser.launch(tree) }
    if (tree != null) Label(DocumentsContract.getTreeDocumentId(tree), 13, muted,
        modifier = Modifier.padding(horizontal = 8.dp), lines = 3)
    if (tree != null) Pill("恢复默认位置") { lib.setDownloadLocation(null) }
}

@Composable
internal fun DownloadAction(nav: Navigation, song: Song) {
    val downloads = nav.p.downloads
    if (song.id in downloads.active) {
        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(21.dp), color = Color.White, strokeWidth = 2.dp)
        }
    } else Action("download", "下载歌曲", Color.White, 23) { nav.actionSong = song; nav.sheet = "download" }
}

internal class DownloadTask(val song: Song) {
    var bytes by mutableLongStateOf(0L)
    var total by mutableLongStateOf(-1L)
    var speed by mutableLongStateOf(0L)
    var started by mutableStateOf(false)
    @Volatile var call: okhttp3.Call? = null
    @Volatile var cancelled = false
        private set
    var finishing by mutableStateOf(false)
        private set

    @Synchronized fun cancel() {
        if (finishing) return
        cancelled = true
        call?.cancel()
    }

    fun check() { if (cancelled) throw CancellationException("已取消下载") }

    @Synchronized fun finish() {
        check()
        finishing = true
    }
}

class MusicDownloads(
    private val service: PlaybackService,
    private val scope: CoroutineScope,
    private val client: OkHttpClient = OkHttpClient.Builder().mediaTransport().build(),
) {
    internal val active = mutableStateMapOf<String, DownloadTask>()

    internal fun cancel(task: DownloadTask) {
        if (active[task.song.id] !== task || task.finishing) return
        task.cancel()
        if (!task.started) active.remove(task.song.id)
    }

    private val slots = kotlinx.coroutines.sync.Semaphore(2)

    fun start(song: Song, quality: String) = enqueue(listOf(song), quality)

    fun start(songs: List<Song>) = enqueue(songs, service.library.downloadQuality)

    private fun enqueue(songs: List<Song>, quality: String) {
        val lib = service.library
        val tree = lib.downloadTree?.let(Uri::parse)
        val fallback = lib.downloadFallback
        val targets = songs.distinctBy { it.id }.filter {
            it.local.isEmpty() && it.hash.isNotBlank() && it.id !in active
        }
        if (targets.isEmpty()) {
            service.message = "没有可新增的下载任务"
            return
        }
        val tasks = targets.map { DownloadTask(it).also { task -> active[it.id] = task } }
        val shelf = lib.shelf
        scope.launch {
            var saved = 0
            var switched = 0
            var actual = quality
            var failed = 0
            var skipped = songs.size - targets.size
            var detail = ""
            if (songs.size > 1) service.message = "开始下载 ${targets.size} 首 · ${qualityNames[quality]}"
            var cancelled = 0
            for (task in tasks) {
                val song = task.song
                try {
                    slots.withPermit {
                        task.check()
                        task.started = true
                        if (lib.shelf !== shelf) throw MusicError("账号已切换，下载已停止")
                        val options = if (song.cloud || quality == "128") emptyMap() else try {
                            lib.api.qualitiesFor(song)
                        } catch (e: IOException) {
                            if (e is MusicError && (e.challenge || e.code in listOf(20017, 20018))) throw e
                            emptyMap()
                        }
                        if (lib.shelf !== shelf) throw MusicError("账号已切换，下载已停止")
                        task.check()
                        val routes = lib.api.playbackRoutes(song, quality, download = true, fallback = fallback,
                            downloadOptions = options)
                        task.check()
                        val level = routes.quality ?: "original"
                        val existing = lib.local.firstOrNull { it.downloadedLevel == level && it.matchesLiked(song) }
                        if (existing != null && withContext(Dispatchers.IO) {
                            runCatching { service.contentResolver.openInputStream(Uri.parse(existing.local))?.use { true } }.getOrNull() == true
                        }) {
                            skipped++
                            actual = level
                        } else {
                            val track = song.copy(downloadedLevel = level, quality = qualityNames[level] ?: "云盘原文件")
                            val uri = save(track, tree, routes, options[level]?.optLong("size") ?: 0L, task)
                            lib.addDownload(track, uri)
                            actual = level
                            routes.fallbackQuality?.let {
                                switched++
                                actual = it
                            }
                            saved++
                        }
                    }
                } catch (ex: Exception) {
                    ensureActive()
                    if (task.cancelled) { cancelled++; continue }
                    failed++
                    detail = when (ex) {
                        is MusicError -> ex.message.orEmpty()
                        is SecurityException -> "下载目录权限失效，请在设置中重新选择"
                        else -> "下载失败，请检查网络、下载位置及剩余空间"
                    }
                } finally {
                    if (active[song.id] === task) active.remove(song.id)
                }
            }
            service.message = when {
                songs.size > 1 -> "已下载 $saved 首，跳过 $skipped 首，失败 $failed 首，取消 $cancelled 首" + if (switched > 0) "，其中 $switched 首使用备用音质" else ""
                cancelled > 0 -> "已取消下载"
                failed > 0 -> detail
                saved > 0 -> "《${targets.first().title}》已下载到本地音乐" + " · ${qualityNames[actual] ?: "云盘原文件"}" + if (switched > 0) "（备用音质）" else ""
                else -> "本地已有该版本 · ${qualityNames[actual] ?: "云盘原文件"}"
            }
        }
    }

    internal suspend fun save(song: Song, tree: Uri?, routes: AudioRoutes, expectedSize: Long = 0, task: DownloadTask? = null): Uri {
        if (routes.preview) throw MusicError("试听片段不能下载")
        return withContext(Dispatchers.IO) {
            val temp = File.createTempFile("music-", ".part", service.cacheDir)
            try {
                val format = fetch(routes.candidates(true), temp, task, expectedSize)
                if (!matchesDownload(routes.quality, format.extension, temp.length(), expectedSize, song.ms))
                    throw MusicError("返回的音频与所选音质不符，未保存，请更换音质重试")
                task?.check()
                storeAudio(service, tree, song, temp, format, task)
            } finally {
                temp.delete()
            }
        }
    }

    private suspend fun fetch(urls: List<String>, temp: File, task: DownloadTask?, expected: Long): DownloadFormat {
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            try {
                val request = Request.Builder().url(url).header("User-Agent", "EchoMusic/${BuildConfig.VERSION_NAME} (Android)").build()
                val call = client.newCall(request)
                task?.call = call
                task?.check()
                call.execute().use { response ->
                    if (response.code == 206) {
                        val range = response.header("Content-Range").orEmpty()
                        val total = range.substringAfterLast('/').toLongOrNull() ?: return@use
                        if (range != "bytes 0-${total - 1}/$total" || response.body?.contentLength() != total)
                            return@use
                    } else if (response.code != 200) return@use
                    val body = response.body ?: return@use
                    val source = body.source()
                    if (!source.request(12)) return@use
                    val format = audioFormat(source.peek().readByteArray(12)) ?: return@use
                    task?.total = body.contentLength().takeIf { it > 0 } ?: expected
                    task?.bytes = 0L
                    task?.speed = 0L
                    var last = android.os.SystemClock.elapsedRealtime()
                    var previous = 0L
                    val count = temp.outputStream().use { out ->
                        body.byteStream().copyAudio(out, task) { bytes ->
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (task != null && now - last >= 350) {
                                task.speed = (bytes - previous) * 1000 / (now - last)
                                task.bytes = bytes
                                previous = bytes
                                last = now
                            }
                        }
                    }
                    task?.bytes = count
                    if (count > 12 && (body.contentLength() < 0 || count == body.contentLength())) return format
                }
            } catch (_: IOException) {
                task?.check()
                // A new route always starts from an empty staging file.
            }
        }
        throw MusicError("未能下载完整音频，请检查歌曲权限或网络")
    }
}

internal fun matchesDownload(level: String?, extension: String, bytes: Long, expected: Long, ms: Long): Boolean {
    if (level == null || level == "128") return true
    if (level in listOf("flac", "high") && extension !in listOf("flac", "wav")) return false
    if (expected > 0) return bytes == expected
    return level != "320" || ms <= 0 || bytes * 8 / ms >= 192
}

internal data class DownloadFormat(val extension: String, val mime: String)

internal fun audioFormat(header: ByteArray): DownloadFormat? {
    if (header.size < 12) return null
    val signature = header.toString(Charsets.ISO_8859_1)
    val flags = header[1].toInt() and 0xff
    return when {
        signature.startsWith("fLaC") -> DownloadFormat("flac", "audio/flac")
        signature.startsWith("OggS") -> DownloadFormat("ogg", "audio/ogg")
        signature.startsWith("RIFF") && signature.endsWith("WAVE") -> DownloadFormat("wav", "audio/wav")
        signature.startsWith("ftyp", 4) -> DownloadFormat("m4a", "audio/mp4")
        header[0].toInt() == -1 && (flags and 0xf6) == 0xf0 -> DownloadFormat("aac", "audio/aac")
        signature.startsWith("ID3") || (header[0].toInt() == -1 && (flags and 0xe0) == 0xe0) ->
            DownloadFormat("mp3", "audio/mpeg")
        else -> null
    }
}

private suspend fun InputStream.copyAudio(out: OutputStream, task: DownloadTask?, report: (Long) -> Unit = {}): Long {
    val buffer = ByteArray(65536)
    var total = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        task?.check()
        val n = read(buffer)
        if (n < 0) return total
        total += n
        out.write(buffer, 0, n)
        report(total)
    }
}

internal suspend fun storeAudio(context: Context, tree: Uri?, song: Song, temp: File, format: DownloadFormat, task: DownloadTask? = null): Uri {
    val resolver = context.contentResolver
    val base = listOf(song.artist, song.title).filter { it.isNotBlank() }.joinToString(" - ")
        .map { if (it < ' ' || it in "/\\:*?\"<>|") '_' else it }.joinToString("")
        .trim(' ', '.').take(70).ifBlank { "EchoMusic" }
    val name = "$base.${format.extension}"
    val uri = when {
        tree != null -> {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            DocumentsContract.createDocument(resolver, parent, format.mime, name)
        }
        Build.VERSION.SDK_INT >= 29 -> resolver.insert(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, format.mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/EchoMusic")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                put(MediaStore.Audio.Media.TITLE, song.title)
                put(MediaStore.Audio.Media.ARTIST, song.artist)
                put(MediaStore.Audio.Media.ALBUM, song.album)
            }
        )
        else -> {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
            var file = File(dir, name)
            var i = 1
            while (!file.createNewFile()) file = File(dir, "$base (${i++}).${format.extension}")
            Uri.fromFile(file)
        }
    } ?: throw MusicError("无法创建文件，请重新选择下载位置")
    try {
        val output = if (uri.scheme == "file") File(requireNotNull(uri.path)).outputStream()
            else resolver.openOutputStream(uri, "w") ?: throw IOException()
        output.use { out -> temp.inputStream().use { it.copyAudio(out, task) } }
        currentCoroutineContext().ensureActive()
        task?.finish()
        if (tree == null && Build.VERSION.SDK_INT >= 29) {
            val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, ready, null, null) != 1) throw IOException()
        }
        return uri
    } catch (ex: Exception) {
        runCatching {
            when {
                tree != null -> DocumentsContract.deleteDocument(resolver, uri)
                uri.scheme == "file" -> File(requireNotNull(uri.path)).delete()
                else -> resolver.delete(uri, null, null)
            }
        }
        throw ex
    }
}

internal fun OkHttpClient.Builder.mediaTransport() = followSslRedirects(false)
    .addNetworkInterceptor { chain ->
        val request = chain.request()
        if (!request.url.isHttps && (!request.url.isOriginalMediaHost() ||
                request.header("Cookie") != null || request.header("Authorization") != null ||
                chain.call().request().url != request.url))
            throw IOException("拒绝未授权的明文请求")
        chain.proceed(request)
    }

@Composable
internal fun DownloadChoices(p: PlaybackService, song: Song, close: () -> Unit) {
    QualityChoices(p, song, false, close)
}

@Composable
internal fun QualityChoices(p: PlaybackService, song: Song, playback: Boolean, close: () -> Unit) {
    Heading(if (playback) "播放音质" else "选择下载音质")
    if (playback && (song.cloud || song.local.isNotEmpty())) {
        Label("当前播放原文件，无法切换音质", 14, muted)
        return
    }
    if (!playback && song.cloud) {
        Option("download", "下载云盘原文件") { p.downloads.start(song, "128"); close() }
        return
    }
    Label(song.title + if (playback) " · 仅本首生效" else " · 仅本次下载", 13, muted)
    if (playback && p.songEffect != "none")
        Label("选择音质后，本首将使用原声音源", 13, muted)
    val shelf = p.library.shelf
    val checkedAt = shelf.now
    val qualities by produceState<Map<String, org.json.JSONObject>?>(null, song.id, shelf) {
        value = try {
            if (song.cloud) emptyMap() else p.library.api.qualitiesFor(song)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            emptyMap()
        }
    }
    val badges = listOf("SD", "HQ", "SQ", "HR", "VPT", "VPC", "VPA")
    val names = if (playback && p.library.viper) qualityNames + viperNames else qualityNames
    names.entries.forEachIndexed { index, (id, title) ->
        val info = qualities?.get(id)
        val size = info?.text("size_text").orEmpty()
        val badge = badges[index]
        if (!playback) {
            val unavailable = info != null && info.has("exists") && !info.optBoolean("exists") && info.optInt("exists") != 1
            val detail = when {
                qualities == null -> "查询中…"
                unavailable -> "暂无此音源"
                size.isBlank() -> "大小未知"
                else -> size
            }
            if (unavailable || qualities == null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp)) {
                    Label(title, 16, muted, modifier = Modifier.weight(1f))
                    Label("$detail · $badge", 14, muted)
                }
                return@forEachIndexed
            }
            Option("download", title, "$detail · $badge") {
                p.downloads.start(song, id)
                close()
            }
            return@forEachIndexed
        }
        val reason = when {
            qualities == null -> "正在查询音质…"
            qualities.isNullOrEmpty() && id !in viperNames -> ""
            else -> qualityRestriction(id, info, if (shelf.vipFailed) emptyList() else shelf.terms.filter { it.active(checkedAt) })
        }
        val available = reason.isEmpty()
        val selected = p.currentQuality == id
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(if (selected) tint.copy(alpha = .13f) else Color.Transparent)
                .clickable(enabled = available) { p.selectQuality(song, id); close() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Label(if (id == "320") "高品质" else title, 16,
                    if (!available) muted else if (selected) tint else ink, bold = true)
                if (!available || size.isNotBlank()) Label(if (available) size else reason, 13, muted)
            }
            val badgeColor = when (id) {
                "128" -> Color(0xff64748b)
                "320" -> Color(0xff8b5cf6)
                "flac" -> Color(0xff2563eb)
                "viper_tape" -> Color(0xffe11d48)
                "viper_clear" -> Color(0xff0891b2)
                "viper_atmos" -> Color(0xff9061df)
                else -> Color(0xfff59e0b)
            }
            val shape = RoundedCornerShape(4.dp)
            Label(badge, 12, badgeColor, true, Modifier.background(badgeColor.copy(.10f), shape)
                .border(1.dp, badgeColor.copy(.42f), shape).padding(horizontal = 6.dp, vertical = 2.dp))
            Spacer(Modifier.width(12.dp))
            if (selected) Glyph("check", 18, tint) else Spacer(Modifier.width(18.dp))
        }
    }
}
