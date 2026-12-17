package com.hoowhoami.echomusic.mobile

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

@Composable
fun ExternalImport(nav: Navigation, platform: String?, input: String) {
    val lib = nav.library
    val shelf = lib.shelf
    val key = "pendingImport." + shelf.owner
    var id by remember(key) { mutableLongStateOf(lib.prefs.getLong(key, 0)) }
    var status by remember(key) { mutableStateOf("") }
    var busy by remember(key) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (id == 0L && platform == null && status.isBlank()) return
    if (!lib.signedIn) {
        Button(onClick = { nav.go("登录酷狗", "login") }) { Text("登录酷狗后导入") }
        return
    }
    fun save(value: Long) {
        id = value
        lib.prefs.edit().putLong(key, value).apply()
    }
    if (platform != null && id == 0L)
        Label("将把 $platform 歌单链接提交给酷狗，并在当前账号创建歌单。能否导入取决于酷狗支持范围。", 14, muted, lines = 4)
    if (id != 0L || platform != null) Button(enabled = !busy, onClick = {
        busy = true
        status = "正在提交…"
        scope.launch {
            try {
                if (id == 0L) save(lib.api.startImport(input))
                repeat(40) {
                    ensureActive()
                    if (lib.shelf !== shelf) return@launch
                    val task = lib.api.importStatus(id)
                    val stage = task.optInt("status")
                    val count = task.optInt("imported_num", task.optInt("matched_num"))
                    val missed = task.optInt("missed_num")
                    when {
                        stage == 3 -> {
                            status = "导入完成 · 已导入 $count 首，未匹配 $missed 首。可在「我的」查看。"
                            save(0)
                            shelf.refresh()
                            return@launch
                        }
                        stage >= 10 -> {
                            status = "酷狗未能导入此链接（状态 $stage），请确认歌单公开且平台受支持"
                            save(0)
                            return@launch
                        }
                        else -> status = "正在匹配 · 已导入 $count 首"
                    }
                    delay(1500)
                }
                status = "任务仍在处理，可稍后继续查询"
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                status = e.readable()
            } finally { busy = false }
        }
    }) { Text(if (busy) "处理中…" else if (id > 0) "查询上次导入进度" else "提交到酷狗账号") }
    if (id > 0 && !busy) TextButton(onClick = { save(0); status = "" }) { Text("不再跟踪任务（不会撤销导入）") }
    if (status.isNotBlank()) Label(status, 14, muted, lines = 4)
}

@Composable
fun CloudUpload(nav: Navigation) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val name = withContext(Dispatchers.IO) {
                runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.getOrNull()
            }
            if (name.isNullOrBlank()) status = "无法读取文件名" else selected = uri to name
        }
    }
    if (job == null) Option("cloud", "上传音乐", "选择本机音频") { picker.launch(arrayOf("audio/*")) }
    else TextButton(onClick = { job?.cancel() }) { Text("取消上传") }
    if (status.isNotBlank()) Label(status, 14, muted, lines = 3)
    selected?.let { (uri, name) ->
        AlertDialog(onDismissRequest = { selected = null },
            title = { Text("上传到酷狗云盘？") },
            text = { Text("$name\n单文件最大 256 MB，请确认有权上传。上传期间请停留在此页。") },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("取消") } },
            confirmButton = {
                Button(onClick = {
                    selected = null
                    job = scope.launch(start = CoroutineStart.LAZY) {
                        try {
                            status = "正在准备文件…"
                            nav.library.api.uploadAudio(context.cacheDir, name,
                                { resolver.openInputStream(uri) ?: throw MusicError("无法打开文件") },
                                { percent -> status = if (percent >= 99) "云盘正在保存…" else "正在上传 $percent%" })
                            status = "已上传 · $name"
                            nav.retry++
                        } catch (e: CancellationException) {
                            status = "上传已中断，请刷新核对"
                            throw e
                        } catch (e: Exception) {
                            status = e.readable()
                        } finally { job = null }
                    }
                    job?.start()
                }) { Text("上传") }
            })
    }
}
