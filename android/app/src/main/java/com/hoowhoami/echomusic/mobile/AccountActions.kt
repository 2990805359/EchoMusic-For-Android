package com.hoowhoami.echomusic.mobile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import android.net.Uri
import coil.imageLoader
import coil.request.ImageRequest
import androidx.core.graphics.drawable.toBitmap
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
fun AccountActions(nav: Navigation, e: Entry, toolbar: Boolean = false, onLongDismiss: (() -> Unit)? = null) {
    val lib = nav.library
    val shelf = lib.shelf
    val list = shelf.lists.find { it.entry.id == e.id && it.entry.kind == e.kind }
    if (!lib.signedIn || shelf.loading || shelf.error.isNotEmpty()) return
    if (toolbar && list == null) return
    if (!toolbar && onLongDismiss == null && list != null && list.group != ShelfGroup.ALBUM) return
    if (list == null) {
        if (e.kind != "playlist" || !e.id.matches(Regex("collection_3_[0-9]+_[0-9]+_[0-9]+")) ||
            e.id.startsWith("collection_3_${shelf.owner}_")) return
    } else if (!toolbar && (list.pinned || list.accountId <= 0)) return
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
    var privacy by remember(list) { mutableStateOf(list?.privateList) }
    if (toolbar && list != null) {
        val context = LocalContext.current
        var open by remember { mutableStateOf(false) }
        val editable = !list.pinned && list.accountId > 0
        val own = list.group == ShelfGroup.OWN
        Box {
            Action("dots-vertical", "歌单设置") { open = true }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                if (editable && own) {
                    DropdownMenuItem({ Text("重命名") }, { open = false; action = "重命名" })
                    DropdownMenuItem({ Text("替换封面") }, { open = false; picker.launch("image/*") })
                    DropdownMenuItem({ Text("歌单隐私权限") }, {
                        open = false
                        privacy = list.privateList
                        action = "歌单隐私权限"
                    })
                }
                DropdownMenuItem({ Text("分享歌单") }, {
                    open = false
                    val url = list.kugouLink(shelf.owner)
                    if (list.privateList == true) nav.p.message = "私密歌单无法分享"
                    else if (url == null) nav.p.message = "酷狗未返回分享编号，请刷新歌单"
                    else context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(Intent.EXTRA_TEXT, list.entry.title + "\n" + url), "分享歌单"))
                })
                if (editable) {
                    val remove = if (own) "删除歌单" else "取消收藏"
                    DropdownMenuItem({ Text(remove, color = MaterialTheme.colorScheme.error) },
                        { open = false; action = remove })
                }
            }
        }
    } else if (onLongDismiss == null) Horizontal {
        if (list == null) Pill("收藏到酷狗", "star") { action = "收藏歌单" }
        else Pill("取消收藏", "star") { action = "取消收藏" }
    }
    if (action.isBlank()) return
    val changingPrivacy = action == "歌单隐私权限"
    val rename = action == "重命名"
    fun dismiss() { if (!busy) { action = ""; error = ""; name = e.title; onLongDismiss?.invoke() } }
    AlertDialog(onDismissRequest = ::dismiss,
        title = { Text(action) },
        text = {
            androidx.compose.foundation.layout.Column {
                if (rename) OutlinedTextField(name, { name = it.take(40) }, enabled = !busy,
                    singleLine = true, label = { Text("酷狗歌单名称") })
                else if (changingPrivacy) {
                    Text("「${e.title}」的权限将同步到酷狗账号。")
                    for (privateMode in listOf(true, false)) {
                        TextButton(onClick = { privacy = privateMode }, enabled = !busy) {
                            RadioButton(privacy == privateMode, onClick = null)
                            Text(if (privateMode) "私密歌单" else "公开歌单", color = ink)
                        }
                    }
                }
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
            Button(enabled = !busy && (!changingPrivacy || privacy != null && privacy != list?.privateList) && (!rename || name.isNotBlank() && name.trim() != e.title), onClick = {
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
                        else if (changingPrivacy) {
                            val confirmed = lib.api.updatePrivacy(shelf.owner, list, requireNotNull(privacy))
                            if (lib.shelf === shelf) {
                                shelf.applyLists(confirmed)
                                nav.p.message = "歌单隐私权限已同步到酷狗"
                                action = ""
                            }
                            return@launch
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
            }) { Text(if (busy) "处理中…" else if (changingPrivacy) "确认同步" else "确认$action") }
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
