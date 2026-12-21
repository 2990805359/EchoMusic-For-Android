package com.hoowhoami.echomusic.mobile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.semantics.*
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

internal fun PlaybackService.effectsDir() = File(filesDir, "impulses").apply { mkdirs() }

internal enum class EffectSource(val label: String) {
    LOCAL("本地导入"), ARTIST("歌手音效"), HEADPHONE("耳机音效"), MARKET("音效市场")
}

internal const val VIP_PREFIX = "VIP · "
internal fun effectTitle(name: String) = if (name.startsWith("本地 · ")) name.removePrefix("本地 · ")
    else name.removePrefix(VIP_PREFIX).substringBeforeLast(" · ")

internal fun PlaybackService.sourceOf(name: String): EffectSource {
    if (name.startsWith("本地 · ")) return EffectSource.LOCAL
    val saved = library.prefs.getString("irSource.$name", null)
    return EffectSource.entries.find { it.name == saved }
        ?: if (effectTitle(name).endsWith("音效")) EffectSource.ARTIST else EffectSource.MARKET
}

internal fun PlaybackService.stopImpulse() {
    impulse.selected = null
    library.prefs.edit().remove("impulse").apply()
}

internal fun PlaybackService.deleteImpulse(name: String): Boolean {
    val file = File(effectsDir(), name)
    if (file.exists() && !file.delete()) {
        message = "删除失败，请重试"
        return false
    }
    val prefs = library.prefs
    val edit = prefs.edit().remove("irSource.$name")
    val active = impulse.selected?.name == name
    if (active) impulse.selected = null
    if (prefs.getString("impulse", null) == name) edit.remove("impulse")
    edit.apply()
    message = if (active) "已关闭并删除音效" else "已删除音效"
    return true
}

private fun AccountShelf.hasVip() = owner.isNotBlank() && !vipFailed && accountTerms.any { it.active(System.currentTimeMillis()) }

private suspend fun PlaybackService.checkArtistVip(): Boolean {
    val account = library.shelf
    if (account.owner.isNotBlank()) {
        while (account.vipLoading) delay(50)
        if (account === library.shelf) account.refreshVip(library.api)
    }
    message = when {
        account !== library.shelf -> "账号已切换，请重试"
        account.owner.isBlank() -> "请先登录酷狗账号，再开启 VIP 歌手音效"
        account.vipFailed -> "会员状态查询失败，请重试"
        !account.hasVip() -> "此歌手音效需要有效的酷狗 VIP"
        else -> return true
    }
    return false
}

internal fun saveLocalImpulse(dir: File, title: String, bytes: ByteArray): Impulse {
    val safe = title.substringBeforeLast('.').replace('/', '_').take(60).ifBlank { "本地音效" }
    val base = "本地 · $safe"
    val decoded = decodeImpulse(base, bytes)
    val temp = File.createTempFile("ir-", ".tmp", dir)
    try {
        temp.writeBytes(bytes)
        return synchronized(localImportLock) {
            var file = File(dir, base)
            var index = 2
            while (file.exists()) file = File(dir, "$base (${index++})")
            check(temp.renameTo(file))
            Impulse(file.name, decoded.rate, decoded.channels)
        }
    } finally {
        temp.delete()
    }
}

private val localImportLock = Any()

private fun PlaybackService.selectImpulse(ir: Impulse, source: EffectSource) {
    val name = ir.name
    impulse.selected = ir
    library.prefs.edit().putString("impulse", name).putString("irSource.$name", source.name).apply()
    message = "已应用 ${effectTitle(name)}"
}

private suspend fun applyImpulse(p: PlaybackService, name: String, bytes: ByteArray, source: EffectSource) {
    val account = p.library.shelf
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
    if (name.startsWith(VIP_PREFIX)) check(account === p.library.shelf && account.hasVip())
    p.selectImpulse(ir, source)
}

internal fun PlaybackService.restoreImpulse(scope: CoroutineScope) {
    val prefs = library.prefs
    impulse.mix = prefs.getFloat("irMix", .4f).coerceIn(0f, 1f)
    scope.launch {
        snapshotFlow { Triple(impulse.selected?.name, library.shelf, library.shelf.accountTerms) }
            .collectLatest { (name, account, terms) ->
                if (name?.startsWith(VIP_PREFIX) != true) return@collectLatest
                while (true) {
                    val now = System.currentTimeMillis()
                    val valid = terms.filter { it.active(now) }
                    if (valid.isEmpty()) {
                        if (impulse.selected?.name == name) stopImpulse()
                        break
                    }
                    val end = valid.map { it.expires ?: Long.MAX_VALUE }.max()
                    if (end == Long.MAX_VALUE) break
                    delay(end - now)
                    if (account !== library.shelf) break
                }
            }
    }
    val name = prefs.getString("impulse", null) ?: return
    scope.launch {
        val account = library.shelf
        if (name.startsWith(VIP_PREFIX) && !checkArtistVip()) return@launch
        val ir = withContext(Dispatchers.IO) {
            runCatching { decodeImpulse(name, File(effectsDir(), name).readBytes()) }.getOrNull()
        }
        if (name.startsWith(VIP_PREFIX) && (account !== library.shelf || !account.hasVip())) return@launch
        if (name == prefs.getString("impulse", null)) impulse.selected = ir
    }
}

@Composable
internal fun ImpulseControls(p: PlaybackService) {
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val imported = withContext(Dispatchers.IO) {
                    val title = p.contentResolver.query(uri, arrayOf("_display_name"), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                    saveLocalImpulse(p.effectsDir(), title.orEmpty(), requireNotNull(p.contentResolver.openInputStream(uri)).bounded())
                }
                p.selectImpulse(imported, EffectSource.LOCAL)
            } catch (e: Exception) {
                ensureActive()
                p.message = "无法导入，请选择 8 MB 以内、最长 4 秒的 WAV 或 IRS 脉冲响应"
            }
        }
    }
    EffectLibrary(p, onImport = { picker.launch(arrayOf("*/*")) }) { file ->
        if (!file.name.startsWith(VIP_PREFIX) || p.checkArtistVip()) {
            try {
                applyImpulse(p, file.name, withContext(Dispatchers.IO) { file.readBytes() }, p.sourceOf(file.name))
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                p.message = "无法读取音效"
            }
        }
    }
}

@Composable
internal fun ColumnScope.EffectPlaza(p: PlaybackService) {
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
                    if (p.impulse.selected?.name == name) p.deleteImpulse(name)
                }) { Text("取消并删除", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
    var category by remember { mutableIntStateOf(2) }
    var brand by remember { mutableStateOf<JSONObject?>(null) }
    var sort by remember { mutableIntStateOf(2) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val api = p.library.api
    val feeds = remember(api) { mutableMapOf<Pair<String, Int>, PlazaFeed>() }
    val module = when (category) {
        0 -> "effects_artist"
        1 -> if (brand == null) "effects_brand" else "effects_brand_detail"
        else -> "get_model"
    }
    val market = category == 2
    val directory = module == "effects_brand"
    val id = if (market) sort else if (category == 1) brand?.optInt("brand_id") ?: 0 else 0
    val feed = feeds.getOrPut(module to id) { PlazaFeed(module, id) }
    val common = remember(api) { PlazaFeed("effects_match", 0) }
    val list = rememberLazyListState()
    val filter = if (market) query.trim() else ""
    val saved = remember(market, busy, p.impulse.selected?.name) {
        if (market) p.effectsDir().list().orEmpty().filterNot { it.startsWith("本地 · ") }
            .mapNotNull { it.substringAfterLast(" · ", "").toLongOrNull() }.toSet()
        else emptySet()
    }
    val visible = remember(feed, feed.rows, filter, saved) {
        feed.rows.filter { row ->
            row.optLong("id") !in saved && (filter.isEmpty() ||
                listOf("name", "author", "tag_name", "label").any { row.optString(it, "").contains(filter, true) })
        }
    }
    LaunchedEffect(feed, filter, feed.refresh) { list.scrollToItem(0) }
    LaunchedEffect(directory, common.refresh) {
        if (directory && common.page == 0) common.load(api)
    }
    fun apply(item: PlazaItem) {
        if (busy.isNotEmpty() || item.urls.isEmpty()) return
        busy = item.name
        scope.launch {
            try {
                val account = p.library.shelf
                if (item.vip && !p.checkArtistVip()) return@launch
                var denied = false
                for (url in item.urls) try {
                    val bytes = withContext(Dispatchers.IO) {
                        client.newCall(Request.Builder().url(url).build()).execute().use {
                            if (it.code == 401 || it.code == 403) denied = true
                            check(it.code == 200)
                            requireNotNull(it.body).byteStream().bounded()
                        }
                    }
                    if (item.vip && account !== p.library.shelf) return@launch
                    applyImpulse(p, item.name, bytes, item.source)
                    return@launch
                } catch (e: Exception) { ensureActive() }
                p.message = if (denied) "酷狗未授权此音效，请确认账号权益" else "音效下载失败或格式不兼容"
            } finally { busy = "" }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf("歌手音效", "耳机专属", "音效市场").forEachIndexed { i, label ->
            val active = i == category
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                .background(if (active) tint.copy(.13f) else Color.Transparent)
                .clickable { category = i }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Label(label, 14, if (active) tint else muted, active)
            }
        }
        Action("refresh", "刷新音效", size = 18, touch = 40) {
            feed.reset()
            if (directory) common.reset()
        }
    }
    val selectedBrand = brand
    when {
        market -> Row(verticalAlignment = Alignment.CenterVertically) {
            listOf("推荐", "最热", "最新").forEachIndexed { i, label ->
                Pill(label, active = sort == i + 2) { sort = i + 2 }
            }
            Spacer(Modifier.weight(1f))
            if (feed.total > 0) Label("已显示 ${visible.size} 个", 12, muted)
        }
        directory -> Unit
        category == 1 && selectedBrand != null ->
            Heading(selectedBrand.text("brand"), "返回品牌") { brand = null }
        else -> Label("手动应用，切换歌手时不会自动更换音效。", 13, muted, lines = 2)
    }
    val active = p.impulse.selected?.name
    LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list,
        contentPadding = PaddingValues(top = 8.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (market) item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Label("搜索音效名称 / 作者 / 标签", 14, muted) },
                shape = RoundedCornerShape(16.dp),
                trailingIcon = { if (query.isNotEmpty()) Action("x", "清空搜索") { query = "" } })
        }
        if (directory) {
            item { Heading("通用耳机") }
            item {
                val model = common.rows.firstOrNull()
                when {
                    common.failed -> Pill("通用调音加载失败，重试") { common.reset() }
                    common.page == 0 -> LinearProgressIndicator()
                    model == null -> Label("暂无通用调音", 13, muted)
                    else -> EffectCard(model, true, active, busy, ::apply) { removing = it }
                }
            }
            item { Heading("按品牌查找" + if (feed.total > 0) " · ${feed.total} 个品牌" else "") }
            items(visible.chunked(2)) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { entry ->
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(tile)
                            .clickable { brand = entry }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Glyph("headphones", 19, tint)
                            Column(Modifier.padding(start = 9.dp)) {
                                Label(entry.text("brand"), 14, bold = true)
                                Label("${entry.optInt("model_count")} 款耳机", 12, muted)
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        } else items(visible) { row ->
            EffectCard(row, category == 1, active, busy, ::apply, if (category == 0) p else null) { removing = it }
        }
        item {
            when {
                feed.failed -> Pill("加载失败，点此重试") { feed.failed = false }
                feed.more -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    LaunchedEffect(feed, feed.refresh, feed.page) { feed.load(api) }
                }
                visible.isEmpty() -> Label(if (filter.isEmpty()) "暂无数据" else "没有匹配的音效", 14, muted)
                !directory -> Label("添加后可在「音效 → 我的音效」中切换", 12, muted)
            }
        }
    }
}
 
private class PlazaFeed(val module: String, val id: Int) {
    var rows by mutableStateOf(emptyList<JSONObject>())
    var total by mutableIntStateOf(0)
    var page by mutableIntStateOf(0)
    var refresh by mutableIntStateOf(0)
    var failed by mutableStateOf(false)
    var more by mutableStateOf(true)

    fun reset() {
        rows = emptyList()
        page = 0
        total = 0
        failed = false
        more = true
        refresh++
    }

    suspend fun load(api: KuGou) {
        val size = 30
        val args = obj("page" to page + 1, "pagesize" to size)
        if (module == "effects_brand_detail") args.put("brand_id", id)
        if (module == "get_model") args.put("sort", id)
        try {
            val result = api.call(module, args)
            currentCoroutineContext().ensureActive()
            check(result.optInt("status") == 1)
            val data = result.optJSONObject("data")
            val incoming = when (module) {
                "effects_match" -> listOfNotNull(data?.optJSONObject("common"))
                "effects_brand", "effects_brand_detail" -> data?.optJSONArray("list").objects()
                else -> result.optJSONArray("data").objects()
            }
            val brands = module == "effects_brand"
            val models = module == "effects_match" || module == "effects_brand_detail"
            val updated = (rows + incoming).filter {
                when {
                    brands -> it.optInt("brand_id") > 0 && it.text("brand").isNotBlank()
                    models -> (it.optJSONObject("sound")?.optLong("id") ?: 0) > 0
                    else -> it.optLong("id") > 0 && it.text("name").isNotBlank()
                }
            }.distinctBy {
                when {
                    brands -> it.text("brand_id")
                    models -> it.text("model_id").ifBlank { it.text("model") + it.getJSONObject("sound").text("id") }
                    else -> it.text("id")
                }
            }
            total = (data ?: result).optInt("total")
            page++
            more = module != "effects_match" && updated.size > rows.size &&
                (if (total > 0) page * size < total else incoming.size == size)
            rows = updated
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            failed = true
        }
    }
}

internal class PlazaItem(row: JSONObject, headphone: Boolean, singer: Boolean = false) {
    private val sound = if (headphone) row.getJSONObject("sound") else row
    val title = (if (headphone) row.text("model") else "").ifBlank { sound.text("name") }
    val source = when {
        singer -> EffectSource.ARTIST
        headphone -> EffectSource.HEADPHONE
        else -> EffectSource.MARKET
    }
    private val restricted = sound.optInt("privilege") > 0 || sound.optInt("singer_privilege") > 0
    val vip = singer && sound.optInt("privilege") == 1 && sound.optInt("singer_privilege") == 0
    val name = (if (vip) VIP_PREFIX else "") + title.replace('/', '_').take(56) + " · " + sound.optLong("id")
    val icon = row.text("model_icon").ifBlank { sound.text("icon_url") }
        .replace("{size}", "120").replace("http://", "https://")
    private val locked = (headphone || singer) && !row.isNull("is_unlocked") && row.optInt("is_unlocked") != 1
    val urls = if (locked || (restricted && !vip)) emptyList() else impulseUrls(sound)
    private val vpf = listOf("vpf", "vpf_bk").any { sound.optString(it, "").contains("http") }
    val reason = when {
        locked -> "尚未解锁"
        restricted && !vip -> "需要单独授权"
        vpf && urls.isEmpty() -> "需要 VPF 引擎"
        urls.isEmpty() -> "暂无兼容资源"
        vpf -> "仅应用空间音效"
        else -> "空间音效"
    }
    val byline = listOf(row.text("brand_name").ifBlank { sound.text("singername", "author") },
        sound.text("tag_name")).filter { it.isNotBlank() }.distinct().joinToString(" · ")
    val users = sound.optInt("user_count")
    val artist = sound.text("singername")
    val author = sound.text("author")
    val intro = sound.text("intro").let {
        if (artist.isEmpty()) it else it.substringBefore("生效范围：").substringBefore("生效范围:").trim()
    }
    val tags = buildList {
        add(sound.text("tag_name"))
        val labels = sound.optJSONArray("label")
        if (labels == null) add(sound.text("label"))
        else for (i in 0 until labels.length()) add(labels.optString(i))
    }.filter { it.isNotBlank() && it != "其他" }.distinct().joinToString(" · ")
}

@Composable
private fun EffectCard(row: JSONObject, headphone: Boolean, active: String?, busy: String,
                       apply: (PlazaItem) -> Unit, singerPlayer: PlaybackService? = null, remove: (String) -> Unit) {
    val singer = singerPlayer != null
    val item = remember(row, headphone, singer) { PlazaItem(row, headphone, singer) }
    var details by remember(item) { mutableStateOf(false) }
    val selected = item.name == active
    val supported = item.urls.isNotEmpty()
    val action = when {
        item.name == busy -> "加载中…"
        selected -> "已应用"
        !supported -> "不可用"
        singer -> "开启音效"
        else -> "添加并应用"
    }
    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    EffectArt(item, headphone)
                    Spacer(Modifier.width(12.dp))
                    Label(item.title, 18, bold = true, lines = 3)
                }
            },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (item.intro.isNotBlank()) Text(item.intro, color = ink, style = MaterialTheme.typography.bodyLarge)
                    if (item.artist.isNotBlank()) Text("歌手  ${item.artist}")
                    if (item.author.isNotBlank()) Text("音效作者  ${item.author}")
                    if (item.tags.isNotBlank()) Text(item.tags, color = muted)
                    if (item.users > 0) Text("${item.users} 人使用", color = muted)
                    if (item.vip) Text("开启时核验酷狗 VIP 权益", color = tint)
                    Text(item.reason, color = if (supported) tint else muted)
                }
            },
            confirmButton = {
                if (supported && !selected) Button(
                    enabled = busy.isEmpty(),
                    onClick = { details = false; apply(item) }
                ) { Text(action) }
                else TextButton({ details = false }) { Text("知道了") }
            },
            dismissButton = {
                if (supported && !selected) TextButton({ details = false }) { Text("关闭") }
            }
        )
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(if (selected) tint.copy(.11f) else if (singer) Color.Transparent else tile)
        .combinedClickable(onClickLabel = "查看音效详情",
            onLongClick = if (selected && busy.isEmpty()) ({ remove(item.name) }) else null,
            onClick = { details = true })
        .padding(horizontal = 11.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        EffectArt(item, headphone)
        Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
            if (singerPlayer != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(item.title, 15, bold = true, modifier = Modifier.weight(1f, fill = false), lines = 2)
                    if (item.vip) Label("VIP", 11, MaterialTheme.colorScheme.error, true, Modifier.padding(start = 6.dp))
                }
                Label(when {
                    !supported -> item.reason
                    item.users >= 10000 -> "${(item.users / 1000.0).roundToInt() / 10.0}万人用过"
                    item.users > 0 -> "${item.users}人用过"
                    else -> item.reason
                }, 12, muted)
            } else {
                Label(item.title, 14, bold = true, lines = 2)
                if (item.byline.isNotBlank()) Label(item.byline, 12, muted)
                Label(item.reason + if (supported && item.users > 0) " · ${item.users} 人使用" else "", 12, muted, lines = 2)
            }
        }
        if (singerPlayer != null) {
            if (busy == item.name) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
            else Switch(checked = selected, enabled = busy.isEmpty() && (supported || selected),
                modifier = Modifier.semantics { contentDescription = item.title + "开关" },
                colors = SwitchDefaults.colors(checkedTrackColor = tint),
                onCheckedChange = { if (it) apply(item) else singerPlayer.stopImpulse() })
        } else Label(action, 12, if (supported) tint else muted, bold = true,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface)
                .combinedClickable(enabled = busy.isEmpty() && (supported || selected),
                    onLongClick = if (selected) ({ remove(item.name) }) else null,
                    onClick = { if (selected) details = true else apply(item) })
                .padding(horizontal = 8.dp, vertical = 11.dp))
    }
}

@Composable
private fun EffectArt(item: PlazaItem, headphone: Boolean) {
    val artist = item.artist.isNotEmpty() && !headphone
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(11.dp))
        .background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
        Glyph(if (headphone) "headphones" else "music", 23, tint)
        if ((artist || headphone) && item.icon.startsWith("https://")) {
            coil.compose.AsyncImage(item.icon, null, Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
    }
}
