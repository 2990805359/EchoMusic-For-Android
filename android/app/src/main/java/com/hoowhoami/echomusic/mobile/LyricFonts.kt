package com.hoowhoami.echomusic.mobile

import android.content.Context
import android.graphics.Typeface
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.*

internal class LyricFont(val name: String, val description: String, val face: Typeface) {
    val family = FontFamily(face)
}

internal class LyricFonts(private val context: Context) {
    private val prefs = context.getSharedPreferences("echo", 0)
    private val folder = File(context.filesDir, "lyric-fonts")
    private val defaults = listOf(
        LyricFont("系统默认", "跟随系统字体", Typeface.DEFAULT),
        LyricFont("衬线体", "笔画带有装饰，适合阅读长句", Typeface.SERIF),
        LyricFont("等宽体", "英文和数字等宽排列", Typeface.MONOSPACE),
        LyricFont("细黑体", "字形轻盈，留白更宽松", Typeface.create("sans-serif-light", Typeface.NORMAL))
    )
    private fun load(file: File): LyricFont? = runCatching {
        Typeface.Builder(file).build()?.let { LyricFont(file.name, "从本机导入 · ${file.length() / 1024} KB", it) }
    }.getOrNull()
    private fun restored(): LyricFont {
        val name = prefs.getString("lyricFont", "") ?: ""
        return defaults.find { it.name == name } ?: folder.listFiles()?.find { it.name == name }?.let(::load)
            ?: defaults.first()
    }
    var current by mutableStateOf(restored())
        private set
    fun select(font: LyricFont) {
        current = font
        prefs.edit().putString("lyricFont", font.name).apply()
    }
    fun options() = defaults + folder.listFiles().orEmpty().filter { it.extension != "tmp" }.mapNotNull(::load)
    fun import(uri: android.net.Uri): LyricFont {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }?.substringAfterLast('/') ?: "导入字体.ttf"
        if (name.substringAfterLast('.').lowercase() !in setOf("ttf","otf","ttc"))
            throw MusicError("请选择 TTF、OTF 或 TTC 字体文件")
        folder.mkdirs()
        val tmp = File.createTempFile("font", ".tmp", folder)
        try {
            val input = resolver.openInputStream(uri) ?: throw MusicError("无法读取字体")
            input.use { stream ->
                tmp.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    var count = 0
                    while (true) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        count += n
                        if (count > 48 * 1024 * 1024) throw MusicError("字体不能超过 48 MB")
                        out.write(buffer, 0, n)
                    }
                }
            }
            val font = load(tmp) ?: throw MusicError("字体文件无效或不受支持")
            var target = File(folder, name)
            var i = 1
            while (target.exists()) target = File(folder, "${i++}-$name")
            if (!tmp.renameTo(target)) throw MusicError("无法保存字体")
            return LyricFont(target.name, font.description, font.face)
        } finally { tmp.delete() }
    }
}

@Composable
internal fun FontPicker(nav: Navigation) {
    val fonts = nav.library.fonts
    val scope = rememberCoroutineScope()
    var show by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<LyricFont?>(null) }
    var error by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                error = ""
                preview = withContext(Dispatchers.IO) { fonts.import(uri) }
                revision++
            } catch (e: Exception) {
                ensureActive()
                error = if (e is MusicError) e.readable() else "导入失败，请检查字体文件"
            }
        }
    }
    Option("language", "歌词字体", fonts.current.name) { show = true }
    if (!show) return
    val items by produceState(emptyList<LyricFont>(), revision) { value = withContext(Dispatchers.IO) { fonts.options() } }
    val font = preview
    if (font == null) AlertDialog(onDismissRequest = { show = false }, title = { Text("歌词字体") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                items.forEach { item ->
                    TextButton(onClick = { preview = item }) {
                        Text((if (item.name == fonts.current.name) "✓ " else "") + item.name, fontFamily = item.family)
                    }
                }
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = { TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("导入字体（TTF、OTF、TTC）") } },
        dismissButton = { TextButton(onClick = { show = false }) { Text("关闭") } })
    else AlertDialog(onDismissRequest = { preview = null }, title = { Text(font.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(font.description)
                Spacer(Modifier.height(18.dp))
                Text("晚风吹过安静的街道\nEcho Music · 01:32", fontFamily = font.family,
                    fontWeight = if (font.name == "细黑体") null else androidx.compose.ui.text.font.FontWeight.SemiBold,
                    fontSize = nav.library.lyricSize.sp, lineHeight = (nav.library.lyricSize * 1.4f).sp)
            }
        }, confirmButton = {
            TextButton(onClick = { fonts.select(font); nav.p.desktop.invalidateLyrics(); nav.p.desktop.update(); preview = null; show = false }) { Text("设为歌词字体") }
        }, dismissButton = { TextButton(onClick = { preview = null }) { Text("返回") } })
}
