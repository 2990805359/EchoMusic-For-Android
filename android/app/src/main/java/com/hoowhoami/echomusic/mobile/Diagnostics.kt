package com.hoowhoami.echomusic.mobile

import android.content.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.Executors

internal object Diagnostics {
    private val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private lateinit var folder: File
    var enabled by mutableStateOf(false)
        private set
    @Volatile var limit = 0L
        private set
    var revision by mutableIntStateOf(0)
    var failure by mutableStateOf(false)
    private var current: File? = null
    private var sequence = 0L
    private var used = 0L
    private const val MB = 1048576L

    fun init(ctx: Context, lib: Library) {
        folder = File(ctx.noBackupFilesDir, "diagnostics")
        resize(lib.prefs.getLong("logBytes", 10 * MB))
        enable(lib, lib.prefs.getBoolean("logEnabled", false))
        record("服务启动 版本=${BuildConfig.VERSION_NAME} SDK=${android.os.Build.VERSION.SDK_INT}")
    }

    fun enable(lib: Library, value: Boolean) {
        enabled = value
        lib.api.trace = if (value) ::record else null
        record("开始记录")
    }

    private fun files() = folder.listFiles().orEmpty().filter { it.extension == "log" }.sortedBy { it.name }
    private fun trim() {
        if (limit <= 0 || used <= limit) return
        for (file in files()) {
            if (used <= limit) break
            val size = file.length()
            check(file.delete())
            used -= size
            if (file == current) current = null
        }
    }

    fun resize(bytes: Long) {
        limit = bytes
        scope.launch {
            runCatching {
                used = files().sumOf { it.length() }
                trim()
            }.onFailure { failure = true }
        }
    }

    fun record(event: String) {
        if (!enabled) return
        val time = LocalDateTime.now()
        scope.launch {
            runCatching {
                val line = "$time $event\n".toByteArray()
                val chunk = if (limit > 0) minOf(MB, limit / 4) else MB
                val file = current?.takeIf { it.length() + line.size <= chunk } ?: run {
                    folder.mkdirs()
                    File(folder, "${System.currentTimeMillis()}-${(++sequence).toString().padStart(10, '0')}.log").also { current = it }
                }
                file.appendBytes(line)
                used += line.size
                trim()
            }.onFailure { failure = true }
        }
    }

    suspend fun preview(page: Int = 0) = withContext(worker) {
        var skip = page * 500
        val result = ArrayList<String>()
        for (file in files().asReversed()) {
            val rows = file.readLines().asReversed()
            if (skip >= rows.size) {
                skip -= rows.size
                continue
            }
            result.addAll(rows.asSequence().drop(skip).take(501 - result.size))
            skip = 0
            if (result.size >= 501) break
        }
        result
    }
    suspend fun copyText() = withContext(worker) {
        check(used <= 300000)
        files().joinToString("") { it.readText() }
    }
    suspend fun export(ctx: Context, uri: android.net.Uri) = withContext(worker) {
        checkNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { out ->
            files().forEach { file -> file.inputStream().use { it.copyTo(out) } }
        }
    }
    suspend fun clear() = withContext(worker) {
        files().forEach { check(it.delete()) }
        used = 0
        current = null
        failure = false
        revision++
    }
}

@Composable
internal fun PreferenceSwitch(nav: Navigation, key: String, title: String, hint: String) {
    val prefs = nav.library.prefs
    var value by remember(key) { mutableStateOf(prefs.getBoolean(key, false)) }
    ExperienceSwitch("adjustments", title, hint, value) {
        value = it
        prefs.edit().putBoolean(key, it).apply()
        if (key == "reduceMotion") nav.reduced = it
        Diagnostics.record("设置 $key=$it")
    }
}

@Composable
internal fun ObserveDiagnostics(nav: Navigation) {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event -> Diagnostics.record("生命周期 $event") }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    if (!Diagnostics.enabled) return
    val prefs = nav.library.prefs
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != null && key.matches(Regex("[A-Za-z_]{1,40}"))) Diagnostics.record("偏好变更 $key")
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(nav) {
        snapshotFlow {
            "页面 tab=${nav.tab} page=${nav.page?.kind} depth=${nav.stack.size} player=${nav.full} lyrics=${nav.lyrics} sheet=${nav.sheet.substringBefore(':')} selection=${nav.selection.size} retry=${nav.retry}"
        }.collect { Diagnostics.record(it) }
    }
}

@Composable
internal fun LogSettings(nav: Navigation) {
    val prefs = nav.library.prefs
    var enabled by remember { mutableStateOf(Diagnostics.enabled) }
    ExperienceSwitch("clipboard-list", "获取日志", "记录操作、播放和网络诊断信息，仅保存在本机。导出前请检查隐私。", enabled) {
        enabled = it
        prefs.edit().putBoolean("logEnabled", it).apply()
        Diagnostics.enable(nav.library, it)
    }
    if (!enabled) return
    Option("list-details", "查看日志", if (Diagnostics.failure) "写入失败，请检查存储空间" else "") { nav.go("查看日志", "logs") }
    var limit by remember { mutableLongStateOf(Diagnostics.limit) }
    var custom by remember { mutableStateOf(false) }
    fun applyLimit(bytes: Long) {
        limit = bytes
        Diagnostics.resize(bytes)
        prefs.edit().putLong("logBytes", bytes).apply()
    }
    val choices = listOf(5, 10, 50, 100).associate { (it * 1048576L).toString() to "$it MB" } + ("0" to "不限")
    val text = android.text.format.Formatter.formatShortFileSize(LocalContext.current, limit)
    SettingChoice("folder", "日志缓存大小上限", choices + ("custom" to
        if (limit.toString() in choices) "自定义" else "自定义 · $text"),
        limit.toString().takeIf { it in choices } ?: "custom", "达到上限后自动删除最早的日志。不限可能占用大量空间。") {
        if (it == "custom") custom = true else applyLimit(it.toLong())
    }
    if (custom) {
        var input by remember { mutableStateOf("") }
        var unit by remember { mutableStateOf("MB") }
        val units = mapOf("KB" to 1024L, "MB" to 1048576L, "GB" to 1073741824L)
        val bytes = (input.toLongOrNull() ?: 0) * units.getValue(unit)
        AlertDialog(onDismissRequest = { custom = false }, title = { Text("自定义日志上限") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(input, { if (it.length <= 9 && it.all(Char::isDigit)) input = it },
                        singleLine = true, label = { Text("大小") })
                    Row { units.keys.forEach { name -> TextButton(onClick = { unit = name }) {
                        Text(if (unit == name) "✓ $name" else name)
                    } } }
                }
            }, confirmButton = { TextButton(enabled = bytes > 0, onClick = { applyLimit(bytes); custom = false }) { Text("确定") } })
    }
}

@Composable
internal fun LogPage(nav: Navigation) {
    var page by remember(Diagnostics.revision) { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var lines by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Diagnostics.revision, page, refresh) {
        runCatching { Diagnostics.preview(page) }.onSuccess { lines = it }.onFailure { nav.p.message = "读取失败" }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { page = 0; refresh++ }) { Text("最新") }
        TextButton(onClick = { page = (page - 1).coerceAtLeast(0) }, enabled = page > 0) { Text("上一页") }
        TextButton(onClick = { page++ }, enabled = lines.size > 500) { Text("下一页") }
    }
    key(page, refresh) {
        LazyColumn {
            item { Label(if (lines.isEmpty()) "暂无日志" else "第 ${page + 1} 页 · 最新在前 · 下载可保存全部日志", 13, muted) }
            items(lines.take(500)) { Text(it, Modifier.padding(vertical = 5.dp), color = ink, fontSize = 12.sp, lineHeight = 17.sp) }
        }
    }
}

@Composable
internal fun LogActions(nav: Navigation) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            nav.p.message = runCatching { Diagnostics.export(ctx, uri); "日志已保存" }.getOrDefault("保存失败")
        }
    }
    Action("download", "下载日志") { save.launch("EchoMusic-${System.currentTimeMillis()}.txt") }
    Action("copy", "复制日志") {
        scope.launch {
            nav.p.message = runCatching {
                val text = Diagnostics.copyText()
                if (text.isBlank()) "暂无日志" else {
                    ctx.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText("EchoMusic", text))
                    "日志复制成功"
                }
            }.getOrDefault("复制失败，日志较大时请使用下载")
        }
    }
    Action("trash", "清空日志") { confirm = true }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清空所有日志？") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            scope.launch { nav.p.message = runCatching { Diagnostics.clear(); "日志已清空" }.getOrDefault("清空失败") }
        }) { Text("清空") } }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}
