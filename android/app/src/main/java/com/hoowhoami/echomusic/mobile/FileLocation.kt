package com.hoowhoami.echomusic.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal data class FileLocation(val path: String, val folder: Uri?, val entries: List<String>, val name: String)

@Suppress("DEPRECATION")
private fun Context.locate(song: Song): FileLocation {
    val uri = Uri.parse(song.local)
    val storage = Environment.getExternalStorageDirectory().path
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: song.title
    var path = uri.path.takeIf { uri.scheme == "file" }
    var relative = ""
    if (uri.authority == "com.android.externalstorage.documents") {
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull().orEmpty()
        if (':' in id) {
            val volume = id.substringBefore(':')
            val root = if (volume == "primary") storage else "/storage/$volume"
            path = root + "/" + id.substringAfter(':')
        }
    }
    runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { row ->
            if (row.moveToFirst()) {
                fun field(key: String) = row.getColumnIndex(key).takeIf { it >= 0 }?.let { row.getString(it) }.orEmpty()
                name = field(OpenableColumns.DISPLAY_NAME).ifBlank { name }
                relative = field("relative_path")
                if (path == null) path = field("_data").takeIf { it.startsWith("/") }
            }
        }
    }
    val absolute = path.orEmpty()
    val parent = absolute.substringBeforeLast('/', "")
    val id = when {
        parent == storage -> "primary:"
        parent.startsWith("$storage/") -> "primary:" + parent.removePrefix("$storage/")
        parent.startsWith("/storage/") && !parent.startsWith("/storage/emulated/") -> {
            val rest = parent.removePrefix("/storage/")
            rest.substringBefore('/') + ":" + rest.substringAfter('/', "")
        }
        else -> null
    }
    val folder = id?.let { DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", it) }
    val names = mutableSetOf(name)
    if (parent.isNotEmpty() || relative.isNotEmpty()) runCatching {
        val column = if (relative.isNotEmpty()) "relative_path" else "_data"
        val query = if (relative.isNotEmpty()) "relative_path = ?" else "_data LIKE ?"
        val arg = relative.ifBlank { "$parent/%" }
        contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, arrayOf("_display_name", column),
            query, arrayOf(arg), null)?.use { cursor ->
            while (cursor.moveToNext()) {
                if (relative.isNotEmpty() || cursor.getString(1)?.substringBeforeLast('/') == parent)
                    cursor.getString(0)?.let { names.add(it) }
            }
        }
    }
    return FileLocation(absolute.ifBlank { if (relative.isNotBlank()) relative + name else song.local },
        folder, names.sortedBy { it.lowercase() }, name)
}

@Composable
internal fun fileLocation(song: Song): FileLocation? {
    val context = LocalContext.current
    return produceState<FileLocation?>(null, song.local, song.title) {
        value = withContext(Dispatchers.IO) { context.locate(song) }
    }.value
}

@Composable
internal fun LocateFile(song: Song) {
    val context = LocalContext.current
    var open by remember(song.id) { mutableStateOf(false) }
    Option("folder", "定位歌曲所在位置") { open = true }
    if (!open) return
    val location = fileLocation(song)
    var failed by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("歌曲所在位置") },
        text = {
            if (location == null) LinearProgressIndicator()
            else Column {
                SelectionContainer { Text(location.path, style = MaterialTheme.typography.bodySmall) }
                if (failed) Text("系统文件管理器无法打开此目录")
                Text("可访问的音乐文件", Modifier.padding(vertical = 10.dp))
                val index = location.entries.indexOf(location.name).coerceAtLeast(0)
                LazyColumn(Modifier.heightIn(max = 280.dp), state = rememberLazyListState(index)) {
                    items(location.entries) { name ->
                        val active = name == location.name
                        Text(name, Modifier.fillMaxWidth().background(if (active) tint.copy(.18f) else
                            androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp)).padding(12.dp),
                            color = if (active) tint else ink)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { open = false }) { Text("完成") } },
        dismissButton = {
            location?.folder?.let { uri ->
                TextButton(onClick = {
                    failed = runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR))
                    }.isFailure
                }) { Text("打开系统目录") }
            }
        })
}
