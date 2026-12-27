package com.hoowhoami.echomusic.mobile

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudAction(icon: String, label: String, click: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) { Action(icon, label, onClick = click) }
}

@Composable
fun CloudUpload(nav: Navigation) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var percent by remember { mutableIntStateOf(0) }
    var filename by remember { mutableStateOf("") }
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
    CloudAction("upload", "上传音乐") { if (job == null) picker.launch(arrayOf("audio/*")) }
    if (job != null) AlertDialog(onDismissRequest = {},
        title = { Text(filename) },
        text = {
            androidx.compose.foundation.layout.Column {
                Text(status)
                if (percent == 0) LinearProgressIndicator(color = tint)
                else LinearProgressIndicator(progress = { percent / 100f }, color = tint)
            }
        },
        confirmButton = { TextButton(onClick = { job?.cancel() }) { Text("取消上传") } })
    else if (status.isNotBlank()) LaunchedEffect(status) {
        nav.p.message = status
        status = ""
    }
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
                            filename = name
                            percent = 0
                            status = "正在准备文件…"
                            nav.library.api.uploadAudio(context.cacheDir, name,
                                { resolver.openInputStream(uri) ?: throw MusicError("无法打开文件") },
                                { value ->
                                    percent = value
                                    status = if (value >= 99) "云盘正在保存…" else "正在上传 $value%"
                                })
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

