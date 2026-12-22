package com.hoowhoami.echomusic.mobile

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

private suspend fun screenshot(resolver: ContentResolver, uri: Uri) = withContext(Dispatchers.IO) {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    if (opts.outWidth <= 0 || opts.outHeight <= 0) throw MusicError("无法读取截图")
    opts.inJustDecodeBounds = false
    opts.inSampleSize = 1
    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 3200) opts.inSampleSize *= 2
    val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        ?: throw MusicError("无法读取截图")
    try {
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out) || out.size() > 1500000)
            throw MusicError("图片过大，请裁剪歌单区域后重试")
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } finally { bitmap.recycle() }
}

@Composable
fun ImportList(nav: Navigation) = key(nav.library.shelf) {
    val lib = nav.library
    val shelf = lib.shelf
    val resolver = LocalContext.current.contentResolver
    val pref = "pendingImport." + shelf.owner
    var pending by remember { mutableLongStateOf(lib.prefs.getLong(pref, 0L)) }
    var mode by remember { mutableIntStateOf(0) }
    var link by remember { mutableStateOf("") }
    var names by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var images by remember { mutableStateOf(emptyList<Uri>()) }
    var matches by remember { mutableStateOf(emptyList<Pair<String, Song?>>()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) images = it
    }
    val url = importLink(link)
    val platform = platformName(url)
    val id = playlistId(url)
    val name = title.trim()
    val tracks = matches.mapNotNull { it.second }.distinctBy { it.id }
    fun checkOwner() {
        if (!lib.signedIn || lib.shelf !== shelf) throw MusicError("请重新登录后导入")
    }
    fun runTask(action: suspend () -> Unit) {
        busy = true
        message = "正在处理…"
        scope.launch {
            try { action() }
            catch (e: Exception) { ensureActive(); message = e.readable() }
            finally { busy = false }
        }
    }
    fun save(task: Long) {
        pending = task
        lib.prefs.edit().putLong(pref, task).apply()
    }
    suspend fun poll() {
        repeat(40) {
            checkOwner()
            val task = lib.api.importStatus(pending)
            val count = task.optInt("imported_num", task.optInt("matched_num"))
            val stage = task.optInt("status")
            if (stage == 3 || stage >= 10) {
                message = if (stage == 3) "导入完成 · 已导入 $count 首，未匹配 ${task.optInt("missed_num")} 首"
                    else "酷狗未能导入（状态 $stage），请检查链接或截图"
                save(0)
                shelf.refresh()
                return
            }
            message = "酷狗正在匹配 · 已导入 $count 首"
            delay(1500)
        }
        message = "任务仍在处理，可稍后继续查询"
    }
    suspend fun upload(songs: List<Song>) {
        checkOwner()
        val valid = songs.filter { it.hash.isNotBlank() }.distinctBy { it.id }
        if (valid.isEmpty()) throw MusicError("没有可导入的歌曲")
        val entry = lib.api.newImportList(shelf.owner, name, ::checkOwner)
        var added = 0
        try {
            for (batch in valid.chunked(30)) {
                currentCoroutineContext().ensureActive()
                checkOwner()
                lib.api.addTracks(entry, batch)
                added += batch.size
                message = "正在同步 $added / ${valid.size}"
            }
            message = "已向酷狗自建歌单《$name》提交 $added 首"
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            message = "歌单已创建，已提交 $added 首，请刷新核对。"+e.readable()
        } finally { shelf.refresh() }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Horizontal {
            listOf("歌单链接", "截图", "歌名列表").forEachIndexed { i, text ->
                Pill(text, active = mode == i) { if (!busy) { mode = i; message = "" } }
            }
        }
        if (pending > 0) {
            Button(enabled = !busy, onClick = { runTask { poll() } }) { Text("查询上次导入进度") }
            TextButton(enabled = !busy, onClick = { save(0); message = "" }) { Text("不再跟踪任务（不会撤销导入）") }
        }
        when (mode) {
            0 -> {
                Label("支持酷狗、EchoMusic、网易云、QQ 音乐、酷我、汽水、Spotify 和 Apple Music。跨平台链接由酷狗匹配，支持范围以云端为准。", 14, muted, lines = 5)
                OutlinedTextField(link, { link = it.take(2048) }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text("粘贴分享链接或全局 ID") }, maxLines = 4)
                if (platform != null) Label("将提交 $platform 链接，由酷狗创建歌单", 14, muted, lines = 2)
            }
            1 -> {
                Label("确认导入后，所选截图会上传至酷狗识别。请先裁掉个人信息，按歌单顺序选择图片。", 14, muted, lines = 4)
                OutlinedButton(enabled = !busy, onClick = { picker.launch(arrayOf("image/*")) }) {
                    Text(if (images.isEmpty()) "选择截图" else "重新选择 · 已选 ${images.size} 张")
                }
                Horizontal { images.forEach { coil.compose.AsyncImage(it, "歌单截图", Modifier.size(72.dp, 120.dp)) } }
            }
            else -> {
                OutlinedTextField(names, { names = it; matches = emptyList() }, Modifier.fillMaxWidth(),
                    enabled = !busy, label = { Text("每行一首，支持 歌名 - 歌手") }, minLines = 5, maxLines = 9)
                Button(enabled = !busy && names.isNotBlank(), onClick = {
                    runTask {
                        val rows = importNames(names)
                        matches = rows.mapIndexed { i, row ->
                            message = "正在匹配 ${i+1} / ${rows.size}"
                            val songs = lib.api.call("search", obj("keywords" to row.replace(" - ", " "), "type" to "song", "pagesize" to 15)).tracks()
                            row to matchImport(row, songs)
                        }
                        message = "匹配完成，请核对后导入"
                    }
                }) { Text("匹配歌曲") }
                if (matches.isNotEmpty()) {
                    Label("可导入 ${tracks.size} 首 · 未匹配 ${matches.count { it.second == null }} 首", 15, tint)
                    matches.forEach { (row, song) ->
                        Label(if (song == null) "未匹配 · $row" else "${song.title} · ${song.artist}", 14,
                            if (song == null) muted else ink, lines = 2)
                    }
                }
            }
        }
        if (mode != 0 || platform == null) {
            OutlinedTextField(title, { title = it.take(40) }, Modifier.fillMaxWidth(), enabled = !busy,
                label = { Text("新歌单名称") }, singleLine = true)
            Label("同步时会在酷狗账号创建私密歌单", 13, muted)
        }
        if (!lib.signedIn) Button(onClick = { nav.go("登录酷狗", "login") }) { Text("登录酷狗后同步") }
        else Button(enabled = !busy && pending == 0L && when (mode) {
            0 -> platform != null || (id != null && name.isNotBlank())
            1 -> images.isNotEmpty() && name.isNotBlank()
            else -> tracks.isNotEmpty() && name.isNotBlank()
        }, onClick = {
            runTask {
                checkOwner()
                when (mode) {
                    0 -> if (platform != null) { save(lib.api.startImport(url)); poll() }
                        else upload(lib.api.playlist(requireNotNull(id)) { message = "已读取 $it 首" })
                    1 -> {
                        val serial = shelf.owner + System.currentTimeMillis()
                        images.forEachIndexed { i, uri ->
                            message = "正在上传截图 ${i+1} / ${images.size}"
                            val encoded = screenshot(resolver, uri)
                            checkOwner()
                            lib.api.submitScreenshot(serial, encoded)
                        }
                        checkOwner()
                        val entry = lib.api.newImportList(shelf.owner, name, ::checkOwner)
                        shelf.refresh()
                        checkOwner()
                        save(lib.api.startScreenshotImport(serial, entry))
                        poll()
                    }
                    else -> upload(tracks)
                }
            }
        }) { Text(if (busy) "处理中…" else "确认导入到酷狗") }
        if (mode == 0 && platform == null) TextButton(enabled = !busy && name.isNotBlank() && id != null,
            onClick = { runTask {
                if (name in lib.playlists) throw MusicError("本机已有同名歌单")
                val songs = lib.api.playlist(requireNotNull(id)) { message = "已读取 $it 首" }
                if (songs.isEmpty()) throw MusicError("歌单为空或暂不可访问")
                lib.changePlaylist(name, songs)
                nav.back()
                nav.go(name, "playlistLocal", name)
            } }) { Text("仅导入本机") }
        if (message.isNotEmpty()) Label(message, 14, tint, lines = 5)
    }
}
