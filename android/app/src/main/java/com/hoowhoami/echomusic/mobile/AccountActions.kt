package com.hoowhoami.echomusic.mobile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import android.net.Uri
import coil.imageLoader
import coil.request.ImageRequest
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
fun AccountActions(nav: Navigation, e: Entry, onLongDismiss: (() -> Unit)? = null) {
    val lib = nav.library
    val shelf = lib.shelf
    val list = shelf.lists.find { it.entry.id == e.id && it.entry.kind == e.kind }
    if (!lib.signedIn || shelf.loading || shelf.error.isNotEmpty()) return
    if (list == null) {
        if (e.kind != "playlist" || !e.id.matches(Regex("collection_3_[0-9]+_[0-9]+_[0-9]+")) ||
            e.id.startsWith("collection_3_${shelf.owner}_")) return
    } else if (list.pinned || list.accountId <= 0) return
    val scope = rememberCoroutineScope()
    var action by remember(shelf, list) { mutableStateOf(
        if (onLongDismiss == null) "" else if (list?.group == ShelfGroup.OWN) "删除歌单" else "取消收藏"
    ) }
    var name by remember(shelf, list) { mutableStateOf(e.title) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var image by remember(shelf, list) { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && uri.scheme == "content") {
            image = uri
            action = "替换封面"
        }
    }
    if (onLongDismiss == null) Horizontal {
        when {
            list == null -> Pill("收藏到酷狗", "star") { action = "收藏歌单" }
            list.group == ShelfGroup.OWN -> {
                Pill("重命名", "pencil") { action = "重命名" }
                Pill("替换封面", "album") { picker.launch("image/*") }
                Pill("删除歌单", "trash") { action = "删除歌单" }
            }
            else -> Pill("取消收藏", "star") { action = "取消收藏" }
        }
    }
    if (action.isBlank()) return
    val rename = action == "重命名"
    fun dismiss() { if (!busy) { action = ""; error = ""; name = e.title; onLongDismiss?.invoke() } }
    AlertDialog(onDismissRequest = ::dismiss,
        title = { Text(action) },
        text = {
            androidx.compose.foundation.layout.Column {
                if (rename) OutlinedTextField(name, { name = it.take(40) }, enabled = !busy,
                    singleLine = true, label = { Text("酷狗歌单名称") })
                else if (action == "替换封面") {
                    Cover(image.toString(), 140)
                    Text("将图片居中裁成正方形并上传到酷狗，替换「${e.title}」的歌单封面。")
                }
                else Text(when (action) {
                    "删除歌单" -> "将从酷狗账号删除「${e.title}」，其他设备也会同步删除，可能无法恢复。"
                    "取消收藏" -> "从酷狗账号的收藏中移除「${e.title}」？"
                    else -> "将「${e.title}」收藏到当前酷狗账号？"
                })
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = ::dismiss, enabled = !busy) { Text("取消") } },
        confirmButton = {
            Button(enabled = !busy && (!rename || name.isNotBlank() && name.trim() != e.title), onClick = {
                busy = true
                scope.launch {
                    try {
                        if (lib.shelf !== shelf) return@launch
                        if (list == null) lib.api.savePublicList(e, shelf.owner)
                        else if (action == "替换封面") {
                            val filename = uploadPlaylistCover(nav.p, requireNotNull(image))
                            if (lib.shelf !== shelf) return@launch
                            lib.api.updateCover(list, filename)
                        }
                        else lib.api.manageList(list, if (rename) name else null)
                        if (lib.shelf === shelf) {
                            nav.p.message = "已完成$action"
                            if (list != null && action in listOf("删除歌单", "取消收藏")) {
                                shelf.forget(list)
                                onLongDismiss?.invoke()
                                nav.selection.clear()
                            }
                            if (nav.page == e && list != null && action != "替换封面") nav.back()
                            action = ""
                            shelf.refresh()
                        }
                    } catch (ex: Exception) {
                        currentCoroutineContext().ensureActive()
                        error = ex.readable()
                    } finally { busy = false }
                }
            }) { Text(if (busy) "处理中…" else "确认$action") }
        })
}

private suspend fun uploadPlaylistCover(context: android.content.Context, image: Uri): String =
    withContext(Dispatchers.IO) {
        val result = context.imageLoader.execute(ImageRequest.Builder(context).data(image)
            .size(1024).scale(coil.size.Scale.FIT).allowHardware(false).build())
        val bitmap = result.drawable?.toBitmap() ?: throw MusicError("无法读取图片，请重新选择")
        val side = minOf(bitmap.width, bitmap.height)
        val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        val bytes = java.io.ByteArrayOutputStream().use {
            if (!square.compress(Bitmap.CompressFormat.JPEG, 91, it)) throw MusicError("无法处理封面")
            it.toByteArray()
        }
        coverUpload(bytes)
    }
