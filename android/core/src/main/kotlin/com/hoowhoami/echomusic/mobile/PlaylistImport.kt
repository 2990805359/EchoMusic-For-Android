package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

fun importLink(input: String): String =
    Regex("""https?://[^\s，。！、】」<>"]+""").find(input)?.value?.trimEnd(')', '）', ',', '.') ?: input.trim()

fun importNames(input: String) = input.lineSequence()
    .map { it.trim().replaceFirst(Regex("""^\d{1,4}[.、)]\s+"""), "").trim() }
    .filter { it.isNotEmpty() }.distinct().toList()

fun matchImport(name: String, songs: List<Song>): Song? {
    fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    val wanted = key(name)
    if (wanted.isEmpty()) return null
    return songs.firstOrNull { song ->
        val title = key(song.title)
        val artist = key(song.artist)
        song.hash.isNotEmpty() && title.isNotEmpty() &&
            (wanted == title || wanted == title + artist || wanted == artist + title)
    }
}

suspend fun KuGou.newImportList(owner: String, name: String, checkOwner: () -> Unit): Entry {
    val before = accountPlaylists(owner)
    if (before.any { it.group == ShelfGroup.OWN && it.entry.title == name })
        throw MusicError("已有同名自建歌单，请更换名称")
    currentCoroutineContext().ensureActive()
    checkOwner()
    createAccountPlaylist(owner, name, true)
    checkOwner()
    val old = before.map { it.entry.id }.toSet()
    return accountPlaylists(owner).singleOrNull {
        it.group == ShelfGroup.OWN && it.entry.kind == "mine" && !it.pinned &&
            it.entry.title == name && it.entry.id !in old
    }?.entry ?: throw MusicError("已创建歌单，未能确认编号，请刷新我的歌单")
}

suspend fun KuGou.submitScreenshot(serial: String, encoded: String) {
    val response = call("import_playlist", obj("operation" to "submit_img", "task_sn" to serial,
        "img_base64" to encoded))
    if (response.optInt("status") != 1) throw MusicError("截图提交失败，请检查图片后重试")
}

suspend fun KuGou.startScreenshotImport(serial: String, entry: Entry): Long {
    require(entry.kind == "mine")
    return call("import_playlist", obj("operation" to "add_task", "task_sn" to serial,
        "task_type" to 1, "listid" to entry.id.toLong(), "list_name" to entry.title))
        .child("data").optLong("id").takeIf { it > 0 } ?: throw MusicError("未获取到截图任务编号")
}
