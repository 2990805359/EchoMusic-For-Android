package com.hoowhoami.echomusic.mobile

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

internal fun audioFilename(previous: String, input: String): String {
    val suffix = previous.substringAfterLast('.', "")
    val stem = input.trim()
    if (stem.isBlank() || stem in listOf(".", "..") || stem.length > 180 ||
        stem.any { it in "/\\:*?\"<>|" || it.isISOControl() }) throw MusicError("请检查文件名和长度")
    return if (suffix.isBlank() || stem.endsWith(".$suffix", true)) stem else "$stem.$suffix"
}

internal fun Context.modifyFile(uri: Uri, rename: String?): Uri {
    val resolver = contentResolver
    val document = DocumentsContract.isDocumentUri(this, uri)
    if (rename == null) {
        val ok = if (document) DocumentsContract.deleteDocument(resolver, uri)
            else resolver.delete(uri, null, null) == 1
        if (!ok) throw MusicError("删除失败，已保留列表记录")
        return uri
    }
    val previous = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: throw MusicError("无法读取原文件名")
    val name = audioFilename(previous, rename)
    if (name == previous) return uri
    if (document) return DocumentsContract.renameDocument(resolver, uri, name)
        ?: throw MusicError("文件提供方不支持重命名")
    val values = ContentValues().apply { put(OpenableColumns.DISPLAY_NAME, name) }
    if (resolver.update(uri, values, null, null) != 1) throw MusicError("文件重命名失败")
    return uri
}

private fun Navigation.removeLocal(song: Song, deleted: Boolean) {
    library.local = library.local.filterNot { it.id == song.id }
    library.save("local", library.local)
    if (deleted) library.markFilesMissing(setOf(song.id))
    if (deleted) p.queue.indices.reversed().filter { p.queue[it].id == song.id }.forEach(p::remove)
    p.message = if (deleted) "已删除本机文件" else "已移除，原文件已保留"
    sheet = ""
}

@Composable
internal fun LocalFileActions(nav: Navigation, song: Song) {
    val context = LocalContext.current
    val lib = nav.library
    val uri = Uri.parse(song.local)
    var dialog by remember { mutableStateOf("") }
    var input by remember { mutableStateOf(song.lookupTitle) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<String?>(null) }
    var systemDelete by remember { mutableStateOf(false) }
    fun rename(name: String, target: Uri?) {
        val next = song.renamed(name, target?.toString())
        if (next.id != song.id) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(requireNotNull(target),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            lib.lyricsFile(song).takeIf { it.exists() }?.renameTo(lib.lyricsFile(next))
            lib.chosenLyrics(song).takeIf { it.exists() }?.renameTo(lib.chosenLyrics(next))
            lib.prefs.edit().putString("lyricsMode:" + next.id, lib.prefs.getString("lyricsMode:" + song.id, null))
                .putInt("offset:" + next.id, lib.prefs.getInt("offset:" + song.id, 0)).apply()
        }
        lib.clearMatchState(song)
        lib.matchedLyrics(song).delete()
        lib.prefs.edit().remove("preferMatched:" + song.id).apply()
        nav.updateLocal(mapOf(song.id to next))
        nav.sheet = ""
        nav.libraryScope.launch {
            nav.p.message = "已重命名，正在重新匹配…"
            val match = nav.matchFiles(context, listOf(next), force = true).single()
            nav.p.message = "封面${if (match.song.cover.isBlank()) "未找到" else "可用"} · 歌词${if (match.lyrics) "匹配成功" else "未匹配"}"
        }
    }
    fun perform(name: String?, prompt: ((android.content.IntentSender) -> Unit)? = null) {
        busy = true
        error = ""
        nav.libraryScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { context.modifyFile(uri, name) }
                if (name == null) nav.removeLocal(song, true) else rename(name, result)
            } catch (e: SecurityException) {
                if (prompt != null && Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException)
                    prompt(e.userAction.actionIntent.intentSender)
                else error = "没有文件写入权限，请重新导入文件或仅修改备注"
            } catch (e: Exception) {
                ensureActive()
                error = if (e is MusicError) e.readable() else "文件操作失败，请检查文件状态和访问权限"
            } finally { busy = false }
        }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) {
            if (systemDelete) nav.removeLocal(song, true) else perform(pending)
        } else error = "已取消文件操作"
    }
    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) perform(pending) else error = "未授予文件写入权限"
    }
    fun request(name: String?) {
        pending = name
        systemDelete = false
        try {
            if (uri.authority == MediaStore.AUTHORITY && Build.VERSION.SDK_INT >= 30) {
                systemDelete = name == null
                val intent = if (name == null) MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                    else MediaStore.createWriteRequest(context.contentResolver, listOf(uri))
                consent.launch(IntentSenderRequest.Builder(intent.intentSender).build())
            } else if (uri.authority == MediaStore.AUTHORITY && Build.VERSION.SDK_INT <= 28 &&
                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                legacy.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            else perform(name) { consent.launch(IntentSenderRequest.Builder(it).build()) }
        } catch (_: Exception) { error = "无法请求文件操作权限" }
    }
    Option("pencil", "重命名") { dialog = "rename"; error = "" }
    Option("playlist-x", "从本地列表移除") { dialog = "remove"; error = "" }
    if (dialog.isEmpty()) return
    val remove = dialog == "remove"
    AlertDialog(onDismissRequest = { if (!busy) dialog = "" },
        title = { Text(if (remove) "是否保留本机原文件？" else "重命名") },
        text = {
            Column {
                if (remove) Text("《${song.title}》\n删除本机文件后，其他应用也将无法播放此文件。")
                else {
                    OutlinedTextField(input, { input = it }, label = { Text("歌曲名称（无需扩展名）") }, singleLine = true)
                    Text("确认后会按新名称重新匹配封面和歌词。")
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = {
            Column {
                if (remove) {
                    TextButton(enabled = !busy, onClick = { nav.removeLocal(song, false) }) { Text("保留原文件，仅移除记录") }
                    TextButton(enabled = !busy, onClick = { request(null) }) { Text("同时删除本机文件", color = MaterialTheme.colorScheme.error) }
                } else {
                    TextButton(enabled = !busy && input.isNotBlank(), onClick = { request(input.trim()) }) { Text("修改文件名") }
                    TextButton(enabled = !busy && input.isNotBlank(), onClick = { rename(input.trim(), null) }) { Text("仅备注（显示在括号内）") }
                }
            }
        }, dismissButton = { TextButton(enabled = !busy, onClick = { dialog = "" }) { Text("取消") } })
}

@Composable
internal fun CloudRemoval(nav: Navigation, song: Song) {
    val lib = nav.library
    val owner = remember { lib.shelf }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Option("trash", if (busy) "正在移除…" else "从云盘移除此歌曲") { if (!busy) confirm = true }
    if (confirm) ConfirmAction("从音乐云盘移除？", "将从当前账号云盘删除《${song.title}》，本机文件不受影响。此操作无法撤销。",
        { confirm = false }) {
        busy = true
        nav.libraryScope.launch {
            try {
                if (!lib.signedIn || owner !== lib.shelf || nav.page?.kind != "cloud")
                    throw MusicError("请回到当前账号的音乐云盘操作")
                val key = song.cloudKey.toLongOrNull()?.takeIf { it > 0 && it <= 9007199254740991L }
                    ?: throw MusicError("缺少有效云盘编号，请刷新云盘")
                val response = lib.api.call("user_cloud_del", obj("kv_id" to key, "album_audio_id" to song.mix))
                if (owner !== lib.shelf) return@launch
                if (response.optInt("status") != 1) throw MusicError("云盘未确认移除，请刷新核对")
                nav.retry++
                nav.p.message = "已从云盘移除"
                if (nav.actionSong == song) nav.sheet = ""
            } catch (e: Exception) {
                ensureActive()
                nav.p.message = e.readable()
            } finally { busy = false }
        }
    }
}
