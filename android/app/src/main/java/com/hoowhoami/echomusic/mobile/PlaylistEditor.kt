package com.hoowhoami.echomusic.mobile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

@Composable
internal fun LocalPlaylistMenu(nav: Navigation, page: Entry) {
    var open by remember { mutableStateOf(false) }
    val export = rememberExportPlaylist(nav, page.id)
    Box {
        Action("dots-vertical", "歌单设置") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem({ Text("编辑歌单") }, { open = false; nav.editingPlaylist = true })
            DropdownMenuItem({ Text("歌曲排序") }, { open = false; nav.sortOpen = true })
            DropdownMenuItem({ Text("导出歌单") }, { open = false; export() })
            DropdownMenuItem({ Text("删除歌单", color = MaterialTheme.colorScheme.error) },
                { open = false; nav.dialog = "delete" })
        }
    }
}

@Composable
internal fun PlaylistEditor(nav: Navigation, page: Entry) {
    val context = LocalContext.current
    val lib = nav.library
    val shelf = lib.shelf
    val local = page.kind == "playlistLocal"
    val list = remember(page, shelf) { shelf.lists.find { it.entry.kind == page.kind && it.entry.id == page.id } }
    val original = list?.entry ?: page
    val initialIntro = list?.intro ?: lib.playlistIntro(page.id)
    var name by remember { mutableStateOf(original.title) }
    var intro by remember { mutableStateOf(initialIntro) }
    var image by remember { mutableStateOf<Uri?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it?.scheme == "content") image = it
    }
    val duplicate = name.trim() != original.title && if (local) name.trim() in lib.playlists
        else shelf.lists.any { it.group == ShelfGroup.OWN && it.entry.title == name.trim() }
    val changed = name.trim() != original.title || intro.trim() != initialIntro || image != null
    fun close() { if (!saving) nav.editingPlaylist = false }
    fun save() {
        saving = true
        error = ""
        scope.launch {
            try {
                val title = name.trim()
                val text = intro.trim()
                val bytes = image?.let { playlistCoverBytes(context, it) }
                val updated = if (local) {
                    val cover = bytes?.let {
                        withContext(Dispatchers.IO) {
                            val file = File(context.filesDir, "playlist-${UUID.randomUUID()}.jpg")
                            file.writeBytes(it)
                            Uri.fromFile(file).toString()
                        }
                    }
                    lib.editLocalPlaylist(page.id, title, text, cover)
                    nav.p.renameLocalOrigin(page.id, title)
                    page.copy(id = title, title = title, cover = lib.playlistCover(title))
                } else {
                    val account = requireNotNull(list)
                    val file = bytes?.let { withContext(Dispatchers.IO) { coverUpload(it) } }
                    if (lib.shelf !== shelf) return@launch
                    lib.api.editPlaylist(account, title, text, file)
                    if (lib.shelf !== shelf) return@launch
                    val entry = original.copy(title = title,
                        cover = file?.let { "https://imge.kugou.com/custom/400/$it" } ?: original.cover)
                    shelf.applyLists(shelf.lists.map {
                        if (it.accountId == account.accountId) it.copy(entry = entry, intro = text) else it
                    })
                    shelf.refresh()
                    entry
                }
                nav.editingPlaylist = false
                if (nav.page == page) nav.stack[nav.stack.lastIndex] = updated
                nav.p.message = "歌单信息已保存"
            } catch (e: Exception) {
                ensureActive()
                error = e.readable()
            } finally { saving = false }
        }
    }
    Dialog(::close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().height(58.dp), verticalAlignment = Alignment.CenterVertically) {
                    Action("arrow-left", "退出编辑", onClick = ::close)
                    Box(Modifier.weight(1f), Alignment.Center) { Label("歌单信息", 18, bold = true) }
                    TextButton(onClick = ::save, enabled = changed && !duplicate && !saving && name.trim().length in 1..40 && intro.length <= 1000) {
                        Text("保存")
                    }
                }
                if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Row(Modifier.fillMaxWidth().background(tile, RoundedCornerShape(16.dp))
                        .clickable(enabled = !saving) { picker.launch("image/*") }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Label("更换封面", 16, modifier = Modifier.weight(1f))
                        Cover(image?.toString() ?: if (local) lib.playlistCover(page.id) else original.cover, 66)
                        Spacer(Modifier.width(8.dp))
                        Glyph("chevron-right", 18, muted)
                    }
                    OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), enabled = !saving,
                        singleLine = true, label = { Text("名称") }, isError = duplicate,
                        supportingText = { if (duplicate) Text("已有同名歌单") }, shape = RoundedCornerShape(14.dp))
                    OutlinedTextField(intro, { intro = it.take(1000) }, Modifier.fillMaxWidth(), enabled = !saving,
                        label = { Text("简介") }, placeholder = { Text("简单介绍一下这张歌单") },
                        minLines = 6, maxLines = 12, shape = RoundedCornerShape(14.dp),
                        supportingText = { Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { Text("${intro.length} / 1000") } })
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

internal fun playlistDownloads(local: List<Song>, tracks: List<Song>): List<Song> {
    val byHash = tracks.filter { it.hash.isNotBlank() }.groupBy { it.hash.lowercase() }
    val mixes = tracks.mapNotNull { it.mix.takeUnless { id -> id.isBlank() || id == "0" } }.toSet()
    return local.filter { file ->
        file.downloadedLevel.isNotBlank() && (file.local.startsWith("content://") || file.local.startsWith("file://")) &&
            (file.mix in mixes || byHash[file.hash.lowercase()]?.any { it.matchesLiked(file) } == true)
    }.distinctBy { it.id }
}

internal suspend fun Navigation.deleteDownloads(files: List<Song>) {
    val deleted = mutableSetOf<String>()
    for (file in files) {
        if (file !in library.local || file.downloadedLevel.isBlank()) continue
        try {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(file.local)
                if (uri.scheme == "file") {
                    val path = File(requireNotNull(uri.path)).canonicalFile
                    val dir = p.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC)
                    check(path.parentFile == dir?.canonicalFile || path.parentFile == p.filesDir.canonicalFile)
                    check(path.isFile && path.delete())
                } else {
                    check(uri.scheme == "content")
                    p.modifyFile(uri, null)
                }
            }
            deleted.add(file.id)
        } catch (_: Exception) { currentCoroutineContext().ensureActive() }
    }
    if (deleted.isNotEmpty()) {
        library.local = library.local.filterNot { it.id in deleted }
        library.save("local", library.local)
        library.history = library.history.filterNot { it.id in deleted }
        library.save("history", library.history)
        library.markFilesMissing(deleted)
        p.queue.indices.reversed().filter { p.queue[it].id in deleted }.forEach(p::remove)
    }
    val done = deleted.size
    val total = files.size
    p.message = "已清理 $done 个下载文件" + if (total == done) "" else "，${total - done} 个未删除，请检查文件权限"
}
