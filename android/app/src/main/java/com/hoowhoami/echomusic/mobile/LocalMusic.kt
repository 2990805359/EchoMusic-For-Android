package com.hoowhoami.echomusic.mobile

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.FileNotFoundException
import kotlinx.coroutines.*

@Composable
internal fun DownloadRow(nav: Navigation, task: DownloadTask) {
    val song = task.song
    val ctx = LocalContext.current
    var confirm by remember(task) { mutableStateOf(false) }
    if (confirm && !task.finishing) ConfirmAction("取消下载", "取消下载《${song.title}》并清理未完成的文件？",
        { confirm = false }) { nav.p.downloads.cancel(task) }
    Row(Modifier.fillMaxWidth().padding(start = 2.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(song.cover, 46, 8)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Label(song.title, 15, bold = true)
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val bar = Modifier.weight(1f).height(4.dp)
                val fraction = (task.bytes.toFloat() / task.total.coerceAtLeast(1)).coerceIn(0f, 1f)
                if (task.total > 0 || !task.started)
                    LinearProgressIndicator(progress = { fraction }, modifier = bar, color = tint)
                else LinearProgressIndicator(modifier = bar, color = tint)
                Spacer(Modifier.width(8.dp))
                fun size(bytes: Long) = Formatter.formatShortFileSize(ctx, bytes)
                val progress = if (task.total > 0) "${(100 * fraction).toInt()}%" else size(task.bytes)
                Label(when {
                    !task.started -> "等待下载"
                    task.cancelled -> "正在取消"
                    task.finishing -> "正在保存"
                    else -> "$progress  ${size(task.speed)}/s"
                }, 12, muted)
            }
        }
        if (!task.finishing && !task.cancelled)
            Action("x", "取消下载 ${song.title}", muted, 28) { confirm = true }
        else Spacer(Modifier.width(46.dp))
    }
}

internal fun recordingPath(path: String): Boolean =
    path.lowercase().split('/').any { part ->
        part.contains("录音") || part.contains("录制") || part.contains("recorder") ||
            part.startsWith("record") || part.contains("recording") || part.contains("voice memo")
    }

@Suppress("DEPRECATION")
internal suspend fun Context.musicUris(): List<Uri> = withContext(Dispatchers.IO) {
    val audio = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val columns = mutableListOf("_id", if (Build.VERSION.SDK_INT >= 29) "relative_path" else "_data", "_display_name")
    if (Build.VERSION.SDK_INT >= 31) columns.add("is_recording")
    val found = mutableListOf<Uri>()
    contentResolver.query(audio, columns.toTypedArray(), "is_music != 0 AND _size > 0", null, null)?.use { rows ->
        while (rows.moveToNext()) {
            ensureActive()
            if (columns.size > 3 && rows.getInt(3) != 0) continue
            if (recordingPath(rows.getString(1).orEmpty() + "/" + rows.getString(2).orEmpty())) continue
            found.add(ContentUris.withAppendedId(audio, rows.getLong(0)))
        }
    } ?: throw MusicError("无法读取系统音乐库")
    found
}

internal suspend fun Library.refreshDownloads(context: Context): Int {
    val downloads = local.filter { it.downloadedLevel.isNotBlank() }
    val missing = withContext(Dispatchers.IO) {
        downloads.filter { song ->
            ensureActive()
            try {
                context.contentResolver.openFileDescriptor(Uri.parse(song.local), "r")?.close()
                false
            } catch (_: FileNotFoundException) {
                true
            }
        }.toSet()
    }
    markFilesMissing(missing.mapTo(hashSetOf()) { it.id })
    local = local.filterNot { it in missing }
    save("local", local)
    return missing.size
}

@Composable
internal fun LocalTools(nav: Navigation) {
    val context = LocalContext.current
    val lib = nav.library
    val scope = nav.libraryScope
    fun run(scan: Boolean) {
        if (nav.importing) return
        nav.importing = true
        scope.launch {
            try {
                nav.p.message = if (scan) {
                    val known = lib.local.map { it.local }.toHashSet()
                    val uris = context.musicUris()
                    val added = lib.import(uris.filterNot { it.toString() in known }, persist = false)
                    val byUri = lib.local.associateBy { it.local }
                    val songs = uris.mapNotNull { byUri[it.toString()] }
                    val results = nav.matchFiles(context, songs) { nav.scanProgress = "匹配中 $it/${songs.size}" }
                    nav.scanReport = scanReport(uris.size, added.size, results)
                    ""
                } else "已检查下载文件，移除 ${lib.refreshDownloads(context)} 条失效记录"
            } catch (e: Exception) {
                ensureActive()
                nav.p.message = if (e is SecurityException) "请检查音乐和下载目录的访问权限" else e.readable()
            } finally { nav.importing = false; nav.scanProgress = "" }
        }
    }
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    fun granted() = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (granted()) run(true)
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) run(true)
        else nav.p.message = "需要音乐和音频权限，再次点击扫描可前往设置"
    }
    fun scan() {
        when {
            granted() -> run(true)
            lib.prefs.getBoolean("asked:$permission", false) ->
                settings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            else -> {
                lib.prefs.edit().putBoolean("asked:$permission", true).apply()
                request.launch(permission)
            }
        }
    }
    var open by remember { mutableStateOf(false) }
    Box {
        Action("dots-vertical", "本地音乐设置") { open = true }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun item(icon: String, title: String, action: () -> Unit) {
                DropdownMenuItem({ Text(title) }, enabled = !nav.importing, leadingIcon = { Glyph(icon) }, onClick = {
                    open = false
                    action()
                })
            }
            item("search", "扫描歌曲", ::scan)
            ScrapeButton(nav, lib.local, dismiss = { open = false })
            item("refresh", "刷新下载") { run(false) }
            item("music-plus", "从设备导入音乐", nav.pickMusic)
        }
    }
}
