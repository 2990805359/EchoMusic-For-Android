package com.hoowhoami.echomusic.mobile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

private val client by lazy { OkHttpClient.Builder().followRedirects(false).build() }
private const val MAX_SIZE = 8 * 1024 * 1024

private fun InputStream.bounded(): ByteArray = use {
    val out = java.io.ByteArrayOutputStream()
    val block = ByteArray(16384)
    while (true) {
        val n = read(block)
        if (n < 0) break
        require(out.size() + n <= MAX_SIZE)
        out.write(block, 0, n)
    }
    out.toByteArray()
}

internal fun impulseUrls(row: JSONObject): List<String> {
    if (row.optInt("privilege") > 0 || row.optInt("singer_privilege") > 0) return emptyList()
    return listOf("sound_bk", "sound").flatMap { key ->
        val values = row.optJSONArray(key) ?: JSONArray().put(row.optString(key))
        (0 until values.length()).mapNotNull {
            val url = values.optString(it).toHttpUrlOrNull() ?: return@mapNotNull null
            if ((!url.host.endsWith(".kugou.com") && url.host != "kugou.com") ||
                url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.port != (if (url.isHttps) 443 else 80) ||
                url.encodedPath.substringAfterLast('.').lowercase() !in listOf("irs", "wav", "wave"))
                return@mapNotNull null
            url.newBuilder().scheme("https").port(443).build().toString()
        }
    }.distinct()
}

private fun PlaybackService.effectsDir() = File(filesDir, "impulses").apply { mkdirs() }

private suspend fun applyImpulse(p: PlaybackService, name: String, bytes: ByteArray) {
    val ir = withContext(Dispatchers.IO) {
        val decoded = decodeImpulse(name, bytes)
        val file = File(p.effectsDir(), name)
        if (!file.exists() || !file.readBytes().contentEquals(bytes)) {
            val temp = File.createTempFile("ir-", ".tmp", p.effectsDir())
            try {
                temp.writeBytes(bytes)
                check(temp.renameTo(file))
            } finally {
                temp.delete()
            }
        }
        decoded
    }
    p.impulse.selected = ir
    p.library.prefs.edit().putString("impulse", name).apply()
    p.message = "已应用 $name"
}

internal fun PlaybackService.restoreImpulse(scope: CoroutineScope) {
    val prefs = library.prefs
    impulse.mix = prefs.getFloat("irMix", .4f).coerceIn(0f, 1f)
    val name = prefs.getString("impulse", null) ?: return
    scope.launch {
        val ir = withContext(Dispatchers.IO) {
            runCatching { decodeImpulse(name, File(effectsDir(), name).readBytes()) }.getOrNull()
        }
        if (name == prefs.getString("impulse", null)) impulse.selected = ir
    }
}

@Composable
internal fun ImpulseControls(p: PlaybackService) {
    val scope = rememberCoroutineScope()
    val prefs = p.library.prefs
    val fx = p.impulse
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val (name, bytes) = withContext(Dispatchers.IO) {
                    val title = p.contentResolver.query(uri, arrayOf("_display_name"), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                    val safe = title.orEmpty().substringBeforeLast('.').replace('/', '_').take(60).ifBlank { "本地音效" }
                    "本地 · $safe" to requireNotNull(p.contentResolver.openInputStream(uri)).bounded()
                }
                applyImpulse(p, name, bytes)
            } catch (e: Exception) {
                ensureActive()
                p.message = "无法导入，请选择 8 MB 以内、最长 4 秒的 WAV 或 IRS 脉冲响应"
            }
        }
    }
    Heading("我的音效", "导入") { picker.launch(arrayOf("*/*")) }
    val active = fx.selected?.name
    val files by produceState(emptyList<File>(), active) {
        value = withContext(Dispatchers.IO) {
            p.effectsDir().listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".tmp") }.sortedBy { it.name }
        }
    }
    if (active != null) {
        Option("check", active, "关闭") {
            fx.selected = null
            prefs.edit().remove("impulse").apply()
        }
        Label("混合比例  ${(fx.mix * 100).roundToInt()}%", 14)
        Slider(fx.mix, { fx.mix = it }, onValueChangeFinished = { prefs.edit().putFloat("irMix", fx.mix).apply() })
    } else Label("从音效广场添加，或导入 WAV / IRS 脉冲响应", 13, muted, lines = 2)
    files.filter { it.name != active }.forEach { file ->
        Option("wave-sine", file.name, "应用") {
            scope.launch {
                try {
                    applyImpulse(p, file.name, withContext(Dispatchers.IO) { file.readBytes() })
                } catch (e: Exception) {
                    ensureActive()
                    p.message = "无法读取音效"
                }
            }
        }
    }
}

@Composable
internal fun EffectPlaza(p: PlaybackService) {
    var removing by remember { mutableStateOf<String?>(null) }
    removing?.let { name ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("取消并删除音效？") },
            text = { Text("将停止使用「${name.substringBeforeLast(" · ")}」并删除本地副本。以后仍可从广场添加。") },
            dismissButton = { TextButton({ removing = null }) { Text("保留") } },
            confirmButton = {
                TextButton({
                    removing = null
                    if (p.impulse.selected?.name == name) {
                        val file = File(p.effectsDir(), name)
                        if (!file.exists() || file.delete()) {
                            p.impulse.selected = null
                            p.library.prefs.edit().remove("impulse").apply()
                            p.message = "已取消并删除音效"
                        } else p.message = "删除失败，请重试"
                    }
                }) { Text("取消并删除", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
    var sort by remember { mutableIntStateOf(2) }
    var page by remember { mutableIntStateOf(1) }
    var retry by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Horizontal {
        listOf("推荐", "最热", "最新").forEachIndexed { i, label ->
            Pill(label, active = sort == i + 2) { sort = i + 2; page = 1 }
        }
    }
    val result by produceState<JSONObject?>(null, sort, page, retry) {
        value = null
        value = try {
            p.library.api.call("get_model", obj("page" to page, "pagesize" to 12, "sort" to sort))
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            JSONObject()
        }
    }
    val response = result
    if (response == null) LinearProgressIndicator()
    else if (response.optInt("status") != 1) Pill("加载失败，点此重试") { retry++ }
    else {
        val rows = response.optJSONArray("data").objects()
        if (rows.isEmpty()) Label("暂无音效", 14, muted)
        rows.forEach { row ->
            val urls = impulseUrls(row)
            val title = row.text("name").replace('/', '_').take(56)
            val name = "$title · ${row.optLong("id")}"
            val action = when {
                name == busy -> "加载中…"
                name == p.impulse.selected?.name -> "已应用"
                row.optInt("privilege") > 0 || row.optInt("singer_privilege") > 0 -> "需授权"
                urls.isEmpty() -> "格式不支持"
                else -> "添加并应用"
            }
            Option("adjustments", title, action,
                onLongClick = if (action == "已应用" && busy.isEmpty()) ({ removing = name }) else null
            ) {
                if (urls.isNotEmpty() && busy.isEmpty() && name != p.impulse.selected?.name) scope.launch {
                    busy = name
                    try {
                        for (url in urls) try {
                            val bytes = withContext(Dispatchers.IO) {
                                client.newCall(Request.Builder().url(url).build()).execute().use {
                                    check(it.code == 200)
                                    requireNotNull(it.body).byteStream().bounded()
                                }
                            }
                            applyImpulse(p, name, bytes)
                            return@launch
                        } catch (e: Exception) { ensureActive() }
                        p.message = "音效下载失败或格式不兼容"
                    } finally { busy = "" }
                }
            }
        }
        Horizontal {
            if (page > 1) Pill("上一页") { page-- }
            Label("第 $page 页", 13, muted)
            if (page * 12 < response.optInt("total") || (response.optInt("total") == 0 && rows.size == 12))
                Pill("下一页") { page++ }
        }
    }
}
