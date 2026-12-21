package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.*
import kotlin.math.roundToInt

@Composable
internal fun EffectLibrary(p: PlaybackService, onImport: () -> Unit, activate: suspend (File) -> Unit) {
    val fx = p.impulse
    val active = fx.selected?.name
    val prefs = p.library.prefs
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var presets by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<EffectSource?>(null) }
    var removing by remember { mutableStateOf<File?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val groups by produceState<Map<EffectSource, List<File>>?>(null, active, revision) {
        value = withContext(Dispatchers.IO) {
            p.effectsDir().listFiles().orEmpty().filter { it.isFile && !(it.name.startsWith("ir-") && it.name.endsWith(".tmp")) }
                .sortedBy { it.name }.groupBy { p.sourceOf(it.name) }
        }
    }
    LaunchedEffect(active) { if (active != null) chosen = p.sourceOf(active) }
    val category = chosen ?: groups?.keys?.firstOrNull() ?: EffectSource.LOCAL
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).background(tile, shape).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Glyph("wave-sine", 24, tint)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Label(active?.let(::effectTitle) ?: "原声", 16, bold = true, lines = 2)
                Label(active?.let { p.sourceOf(it).label } ?: "未开启空间音效", 12, muted)
            }
            if (active != null) Pill("关闭") { p.stopImpulse() }
        }
        Spacer(Modifier.height(12.dp))
        Row {
            Label("音效强度", 14, bold = true, modifier = Modifier.weight(1f))
            Label(if (active == null) "开启空间音效后可调" else "${(fx.mix * 100).roundToInt()}%", 13,
                if (active == null) muted else tint, true)
        }
        Slider(if (active == null) 0f else fx.mix, { fx.mix = it }, enabled = active != null,
            colors = SliderDefaults.colors(thumbColor = tint, activeTrackColor = tint, inactiveTrackColor = tint.copy(.15f)),
            onValueChangeFinished = { prefs.edit().putFloat("irMix", fx.mix).apply() })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Label("原声", 12, muted)
            Label("完整音效", 12, muted)
        }
    }
    Row(Modifier.fillMaxWidth().background(tile, shape).padding(4.dp)) {
        listOf("引擎预设", "我的音效").forEachIndexed { i, title ->
            val selected = presets == (i == 0)
            Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                .background(if (selected) tint.copy(.13f) else Color.Transparent)
                .clickable { presets = i == 0 }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Label(title, 14, if (selected) tint else muted, true)
            }
        }
    }
    if (presets) {
        val enhancements = p.enhancements
        if (enhancements.available) Horizontal {
            listOf(Triple("标准", 0, 0), Triple("低音", 350, 0), Triple("响度", 0, 200)).forEach { (title, bass, gain) ->
                if ((bass == 0 || enhancements.bassSupported) && (gain == 0 || enhancements.gainSupported)) {
                    Pill(title, active = enhancements.bassLevel == bass && enhancements.gain == gain) {
                        if (enhancements.bassSupported) enhancements.applyBass(bass)
                        if (enhancements.gainSupported) enhancements.applyGain(gain)
                        prefs.edit().putInt("bass", enhancements.bassLevel).putInt("gainMb", enhancements.gain).apply()
                    }
                }
            }
        }
        EnhancementControls(p)
        return
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        EffectSource.entries.forEach { source ->
            val selected = category == source
            Column(Modifier.weight(1f).clickable { chosen = source }, horizontalAlignment = Alignment.CenterHorizontally) {
                Label(source.label, 13, if (selected) tint else muted, selected)
                Label(groups?.get(source).orEmpty().size.toString(), 12, if (selected) tint else muted, selected)
                Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(2.dp).background(if (selected) tint else tile))
            }
        }
    }
    if (category == EffectSource.LOCAL) Heading("WAV / IRS", "导入", onImport)
    val files = groups?.get(category).orEmpty()
    removing?.let { file ->
        val enabled = active == file.name
        val action = if (enabled) "关闭并删除" else "删除"
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(if (enabled) "关闭并删除音效？" else "删除音效？") },
            text = {
                val note = if (category == EffectSource.LOCAL) "仅删除应用内副本，原文件会保留。"
                    else "以后可从音效广场重新添加。"
                Text("确定要${action}「${effectTitle(file.name)}」吗？$note")
            },
            dismissButton = { TextButton({ removing = null }) { Text("取消") } },
            confirmButton = {
                TextButton({
                    removing = null
                    if (p.deleteImpulse(file.name)) {
                        chosen = category
                        revision++
                    }
                }) { Text(action, color = MaterialTheme.colorScheme.error) }
            }
        )
    }
    if (groups == null || busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = tint)
    else if (files.isEmpty()) Label(if (category == EffectSource.LOCAL) "可导入 8 MB 以内、最长 4 秒的脉冲响应"
        else "暂无收藏，去音效广场开启后会自动保存", 13, muted, modifier = Modifier.padding(vertical = 18.dp), lines = 2)
    files.forEach { file ->
        val selected = active == file.name
        val title = effectTitle(file.name)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp).background(if (selected) tint.copy(.1f) else tile, shape)
            .pointerInput(file, busy) {
                if (!busy) detectTapGestures(onLongPress = { removing = file })
            }
            .semantics(mergeDescendants = true) {
                if (!busy) onLongClick("删除音效") { removing = file; true }
            }
            .padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(if (category == EffectSource.HEADPHONE) "headphones" else "wave-sine", 19, tint)
            Label(title, 14, if (selected) tint else ink, selected, Modifier.weight(1f).padding(horizontal = 10.dp), 2)
            if (file.name.startsWith(VIP_PREFIX)) Label("VIP", 11, MaterialTheme.colorScheme.error, true)
            Switch(selected, { enable ->
                if (!enable) p.stopImpulse()
                else scope.launch {
                    busy = true
                    try { activate(file) } finally { busy = false }
                }
            }, enabled = !busy, colors = SwitchDefaults.colors(checkedTrackColor = tint),
                modifier = Modifier.semantics { contentDescription = title + "开关" })
        }
    }
}
