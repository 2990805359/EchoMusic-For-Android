package com.hoowhoami.echomusic.mobile

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
fun AccountActions(nav: Navigation, e: Entry) {
    val lib = nav.library
    val shelf = lib.shelf
    val list = shelf.lists.find { it.entry.id == e.id && it.entry.kind == e.kind }
    if (!lib.signedIn || shelf.loading || shelf.error.isNotEmpty()) return
    if (list == null) {
        if (e.kind != "playlist" || !e.id.matches(Regex("collection_3_[0-9]+_[0-9]+_[0-9]+")) ||
            e.id.startsWith("collection_3_${shelf.owner}_")) return
    } else if (list.pinned || list.accountId <= 0) return
    val scope = rememberCoroutineScope()
    var action by remember(shelf, list) { mutableStateOf("") }
    var name by remember(shelf, list) { mutableStateOf(e.title) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    Horizontal {
        when {
            list == null -> Pill("收藏到酷狗", "star") { action = "收藏歌单" }
            list.group == ShelfGroup.OWN -> {
                Pill("重命名", "pencil") { action = "重命名" }
                Pill("删除歌单", "trash") { action = "删除歌单" }
            }
            else -> Pill("取消收藏", "star") { action = "取消收藏" }
        }
    }
    if (action.isBlank()) return
    val rename = action == "重命名"
    fun dismiss() { if (!busy) { action = ""; error = ""; name = e.title } }
    AlertDialog(onDismissRequest = ::dismiss,
        title = { Text(action) },
        text = {
            androidx.compose.foundation.layout.Column {
                if (rename) OutlinedTextField(name, { name = it.take(40) }, enabled = !busy,
                    singleLine = true, label = { Text("酷狗歌单名称") })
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
                        else lib.api.manageList(list, if (rename) name else null)
                        if (lib.shelf === shelf) {
                            nav.p.message = "已完成$action"
                            action = ""
                            if (nav.page == e && list != null) nav.back()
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
