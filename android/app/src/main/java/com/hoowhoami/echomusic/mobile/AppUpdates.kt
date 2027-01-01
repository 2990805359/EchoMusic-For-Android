package com.hoowhoami.echomusic.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

private const val repo = "orangetree618/EchoMusic-For-Android"
private val updatesHttp by lazy { OkHttpClient.Builder().followSslRedirects(false).build() }

internal data class AppRelease(val version: String, val notes: String, val url: String, val sha: String, val size: Long)

internal fun parseRelease(json: JSONObject, installed: String): AppRelease? {
    val version = json.getString("tag_name").removePrefix("v")
    require(version.matches(Regex("""\d+\.\d+\.\d+""")))
    val delta = version.split('.').zip(installed.split('.')).map { (a, b) -> a.toInt().compareTo(b.toInt()) }
    if ((delta.firstOrNull { it != 0 } ?: 0) <= 0) return null
    val assets = json.getJSONArray("assets")
    val name = "EchoMusic-Android-$version-standard.apk"
    val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.first { it.getString("name") == name }
    val url = "https://github.com/$repo/releases/download/v$version/$name"
    require(apk.getString("browser_download_url") == url)
    val body = json.optString("body")
    val notes = body.substringBefore("## 标准版").removePrefix("## 本次更新").trim()
        .replace(Regex("(?m)^- "), "• ").replace("**", "")
    require(apk.getLong("size") > 0)
    val sha = apk.optString("digest").removePrefix("sha256:")
    require(sha.matches(Regex("[a-fA-F0-9]{64}")))
    return AppRelease(version, notes, url, sha, apk.getLong("size"))
}

private suspend fun latest() = withContext(Dispatchers.IO) {
    val request = Request.Builder().url("https://api.github.com/repos/$repo/releases/latest").build()
    updatesHttp.newCall(request).execute().use {
        check(it.isSuccessful)
        parseRelease(JSONObject(it.body!!.string()), BuildConfig.VERSION_NAME)
    }
}

internal fun downloadRate(bytes: Long, elapsedMs: Long): String {
    val rate = bytes.coerceAtLeast(0) * 1000.0 / elapsedMs.coerceAtLeast(1)
    val units = listOf("B/S", "KB/S", "MB/S", "GB/S")
    var scaled = rate
    var index = 0
    while (scaled >= 1024 && index < units.lastIndex) {
        scaled /= 1024
        index++
    }
    return if (index == 0) "${scaled.toLong()} B/S"
        else "%.1f %s".format(java.util.Locale.ROOT, scaled, units[index])
}

internal fun validRange(header: String?, offset: Long, size: Long): Boolean {
    val parts = Regex("""bytes (\d+)-(\d+)/(\d+)""").matchEntire(header.orEmpty())?.groupValues ?: return false
    return parts[1].toLongOrNull() == offset && (parts[2].toLongOrNull() ?: -1L) in offset until size &&
        parts[3].toLongOrNull() == size
}

internal suspend fun fetchUpdatePart(
    client: OkHttpClient, url: String, temp: File, size: Long,
    received: java.util.concurrent.atomic.AtomicLong, call: java.util.concurrent.atomic.AtomicReference<okhttp3.Call?>
) = coroutineScope {
    val offset = temp.length()
    require(size > 0 && offset in 0..size)
    received.set(offset)
    if (offset < size) {
        val request = Request.Builder().url(url)
            .header("Accept-Encoding", "identity")
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
        val active = client.newCall(request)
        call.set(active)
        ensureActive()
        active.execute().use { response ->
            check(response.code == 200 || response.code == 206 &&
                validRange(response.header("Content-Range"), offset, size))
            val body = checkNotNull(response.body)
            val type = body.contentType()
            check(type?.type != "text" && type?.subtype != "json")
            check(response.header("Content-Encoding").orEmpty().let { it.isBlank() || it.equals("identity", true) })
            val end = if (response.code == 206)
                response.header("Content-Range")!!.substringAfter('-').substringBefore('/').toLong() + 1
            else size
            val expected = if (response.code == 206) end - offset else size
            check(body.contentLength() == -1L || body.contentLength() == expected)
            val input = body.byteStream()
            // A full response cannot be appended to a partial file.
            if (response.code == 200 && offset > 0) {
                var remaining = offset
                while (remaining > 0) {
                    ensureActive()
                    val skipped = input.skip(remaining)
                    check(skipped > 0)
                    remaining -= skipped
                }
            }
            java.io.FileOutputStream(temp, true).use { out ->
                val buffer = ByteArray(65536)
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(received.get() + count <= end)
                    out.write(buffer, 0, count)
                    received.addAndGet(count.toLong())
                }
            }
        }
    }
    check(temp.length() == size)
}

private val writer = kotlinx.coroutines.sync.Mutex()

private suspend fun download(ctx: Context, release: AppRelease, mirror: Mirror?,
    received: java.util.concurrent.atomic.AtomicLong, call: java.util.concurrent.atomic.AtomicReference<okhttp3.Call?>) =
    withContext(Dispatchers.IO) {
        writer.lock()
        try {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            val file = File(dir, "EchoMusic.apk")
            val temp = File(dir, release.sha + ".part")
            require(release.size > 0)
            dir.listFiles()?.filter { it != temp && it.name.matches(Regex("[a-fA-F0-9]{64}[.]part")) }
                ?.forEach { it.delete() }
            if (temp.length() > release.size) check(temp.delete())
            fetchUpdatePart(updatesHttp, githubRoute(release.url, mirror), temp, release.size, received, call)
            val digest = MessageDigest.getInstance("SHA-256")
            temp.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!hash.equals(release.sha, true) ||
                ctx.packageManager.getPackageArchiveInfo(temp.path, 0)?.packageName != ctx.packageName) {
                if (temp.delete()) received.set(0L)
                error("校验失败")
            }
            ensureActive()
            check(temp.renameTo(file))
            file
        } finally {
            call.set(null)
            writer.unlock()
        }
    }

internal fun AppRelease.shouldPrompt(manual: Boolean, ignoredVersion: String?) =
    manual || version != ignoredVersion

@Composable
internal fun UpdatePrompt(nav: Navigation) {
    val ctx = LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current
    val scope = rememberCoroutineScope()
    val p = nav.p
    var release by remember { mutableStateOf<AppRelease?>(null) }
    var busy by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf("") }
    var file by remember { mutableStateOf<File?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var received by remember { mutableStateOf(java.util.concurrent.atomic.AtomicLong()) }
    var speed by remember { mutableStateOf("0 B/S") }
    var opening by remember { mutableIntStateOf(0) }
    var handled by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) { opening++ }
    LaunchedEffect(nav.updateCheck, opening) {
        val manual = nav.updateCheck > handled
        if (opening == 0 || release != null) return@LaunchedEffect
        handled = nav.updateCheck
        if (!manual && activity !is MainActivity) return@LaunchedEffect
        if (BuildConfig.APPLICATION_ID.endsWith(".preview")) {
            if (manual) p.message = "预览版请使用配套安装包"
            return@LaunchedEffect
        }
        val prefs = p.library.prefs
        if (!manual && prefs.getBoolean("updatesOff", false)) return@LaunchedEffect
        if (manual) p.message = "正在检查更新…"
        try {
            release = latest()?.takeIf { it.shouldPrompt(manual, prefs.getString("ignoredRelease", null)) && (manual || !prefs.getBoolean("updatesOff", false)) }
            if (manual && release == null) p.message = "已是最新版本"
        } catch (e: Exception) {
            ensureActive()
            if (manual) p.message = "检查更新失败，请检查 GitHub 连接或稍后重试"
        }
    }
    SideEffect { nav.updateVisible = release != null }
    val item = release ?: return
    val prefs = p.library.prefs
    var ignored by remember(item.version) { mutableStateOf(prefs.getString("ignoredRelease", null) == item.version) }
    var mirror by remember(item) { mutableStateOf(p.plugins.mirror) }
    val sources = remember(item) {
        (listOf(null, mirror) + p.plugins.github.choices + defaultMirrors).distinctBy { it?.base }
    }
    LaunchedEffect(item) {
        val saved = withContext(Dispatchers.IO) { File(ctx.cacheDir, "updates/${item.sha}.part").length() }
        if (busy == null && file == null) progress = saved.coerceIn(0, item.size).toFloat() / item.size
    }
    var choosing by remember { mutableStateOf(false) }
    val call = remember(item) { java.util.concurrent.atomic.AtomicReference<okhttp3.Call?>() }
    var switched by remember { mutableIntStateOf(0) }
    var attempts by remember { mutableIntStateOf(0) }
    val threshold = prefs.getInt("updateSpeed", 100)
    DisposableEffect(call) { onDispose { call.get()?.cancel() } }
    fun change(source: Mirror?) {
        mirror = source
        switched++
        call.get()?.cancel()
    }
    LaunchedEffect(busy, switched) {
        if (busy == null) return@LaunchedEffect
        var last = received.get()
        var time = android.os.SystemClock.elapsedRealtime()
        var start = time
        var base = last
        while (isActive) {
            delay(500)
            val now = android.os.SystemClock.elapsedRealtime()
            val total = received.get()
            progress = total.toFloat() / item.size
            speed = downloadRate(total - last, now - time)
            if (threshold > 0 && total < item.size && now - start >= 8000 &&
                (total - base) * 1000 < threshold * 1024L * (now - start) && attempts < sources.size - 1) {
                attempts++
                change(sources[(sources.indexOf(mirror) + 1) % sources.size])
                break
            }
            if (now - start >= 8000) {
                start = now
                base = total
            }
            last = total
            time = now
        }
    }
    fun close() {
        busy?.cancel()
        call.get()?.cancel()
        busy = null
        release = null
        error = ""
        file = null
        progress = 0f
    }
    fun install(apk: File) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            error = "请允许 EchoMusic 安装应用，返回后点击安装。"
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
            return
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".updates", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    AlertDialog(onDismissRequest = ::close,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 560.dp).fillMaxWidth(),
        title = { Text("发现新版本 ${item.version}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(item.notes.ifBlank { "此版本未提供更新说明" },
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text((mirror?.base?.removePrefix("https://") ?: "GitHub 直连") + " · %.1f MB".format(item.size / 1048576f),
                        Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = muted)
                    if (file == null) Box {
                        Text("切换源", Modifier.clickable { choosing = true }.padding(vertical = 6.dp),
                            color = tint, style = MaterialTheme.typography.labelLarge)
                        DropdownMenu(choosing, { choosing = false }) {
                            sources.forEach { source ->
                                DropdownMenuItem(text = { Text((if (source == mirror) "✓ " else "") +
                                    (source?.base?.removePrefix("https://") ?: "GitHub 直连")) },
                                    onClick = {
                                        choosing = false
                                        attempts = 0
                                        if (source != mirror) change(source)
                                    })
                            }
                        }
                    }
                }
                if (busy != null || progress > 0f && file == null) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text(if (busy != null) speed else "已保留 ${(progress * 100).toInt()}%", Modifier.padding(top = 5.dp), color = muted, style = MaterialTheme.typography.labelMedium)
                }
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).toggleable(ignored, role = Role.Checkbox) {
                    ignored = it
                    prefs.edit().putString("ignoredRelease", if (it) item.version else null).apply()
                }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(ignored, null)
                    Text("此版本不再提示", Modifier.padding(start = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (MaterialTheme.colorScheme.surface.luminance() < .5f)
                            androidx.compose.ui.graphics.Color(0xffdddddd) else androidx.compose.ui.graphics.Color(0xff444444))
                }
                TextButton(onClick = ::close) { Text(if (busy == null) "稍后" else "取消下载") }
                Button(enabled = busy == null, contentPadding = PaddingValues(horizontal = 14.dp), onClick = {
                    error = ""
                    speed = "0 B/S"
                    attempts = 0
                    received = java.util.concurrent.atomic.AtomicLong((progress * item.size).toLong())
                    busy = scope.launch(start = CoroutineStart.LAZY) {
                        try {
                            var failures = 0
                            while (file == null) {
                                val revision = switched
                                try {
                                    Diagnostics.record("更新 下载 offset=${received.get()} source=${sources.indexOf(mirror)}")
                                    file = download(ctx, item, mirror, received, call)
                                } catch (e: Exception) {
                                    ensureActive()
                                    if (revision != switched) continue
                                    Diagnostics.record("更新失败 ${e.javaClass.simpleName} offset=${received.get()}")
                                    progress = received.get().toFloat() / item.size
                                    if (++failures >= 4) throw e
                                    error = "连接中断，正在重试（$failures/3）"
                                    if (threshold > 0) change(sources[(sources.indexOf(mirror) + 1) % sources.size])
                                    delay(1000L * failures)
                                    error = ""
                                }
                            }
                            install(checkNotNull(file))
                        } catch (e: Exception) {
                            ensureActive()
                            error = if (file == null) "下载或校验失败，请重试或切换加速源" else "无法打开安装程序，请检查安装权限"
                        } finally {
                            if (isActive) busy = null
                        }
                    }
                    busy?.start()
                }) { Text(if (busy != null) "${(progress * 100).toInt()}%" else if (file != null) "安装" else if (progress > 0f) "继续下载" else "立即更新") }
            }
        })
}
