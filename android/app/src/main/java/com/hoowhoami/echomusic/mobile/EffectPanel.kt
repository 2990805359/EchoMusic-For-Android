package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import kotlin.math.*

@Composable
internal fun ColumnScope.EffectPanel(p: PlaybackService, startEq: Boolean) {
    var tab by remember { mutableIntStateOf(if (startEq) 1 else 0) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("歌曲音效", "均衡器", "音效", "音效广场").forEachIndexed { i, name ->
            Box(Modifier.weight(1f).background(if (tab == i) tint.copy(.14f) else androidx.compose.ui.graphics.Color.Transparent,
                RoundedCornerShape(10.dp)).clickable { tab = i }.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                Label(name, 14, if (tab == i) tint else muted, tab == i)
            }
        }
    }
    if (tab == 3) {
        EffectPlaza(p)
        return
    }
    key(tab) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
            LocalEffects(tab, p)
        }
    }
}

@Composable
private fun LocalEffects(tab: Int, p: PlaybackService) {
    when (tab) {
        0 -> {
            Heading("歌曲音效")
            songEffects.entries.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (id, name) ->
                        val selected = id == p.currentEffect
                        Box(Modifier.weight(1f).background(if (selected) tint.copy(.15f) else tile, RoundedCornerShape(10.dp))
                            .clickable { p.selectEffect(id) }.padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                            Label(name, 14, if (selected) tint else ink, true)
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Label("仅适用于支持相应音源的在线歌曲。本地音乐和云盘保持原声。", 12, muted, lines = 2)
        }
        1 -> EqualizerControls(p)
        2 -> {
            ImpulseControls(p)
            EnhancementControls(p)
        }
    }
}

@Composable
private fun EqualizerControls(p: PlaybackService) {
    val lib = p.library
    LaunchedEffect(p.sessionNumber) { if (p.sessionNumber > 0) p.equalizer() }
    if (p.eq == null) Label(if (p.sessionNumber <= 0) "请先播放音乐" else "当前设备不支持系统均衡器", 14, muted)
    p.eq?.let { effect -> key(effect) {
        var enabled by remember { mutableStateOf(effect.enabled) }
        Heading("系统均衡器", if (enabled) "关闭" else "开启") {
            effect.enabled = !enabled
            enabled = effect.enabled
            lib.prefs.edit().putBoolean("eq", enabled).apply()
        }
        val limits = effect.bandLevelRange
        var revision by remember { mutableIntStateOf(0) }
        Horizontal {
            curves.forEach { (title, curve) ->
                Pill(title) {
                    val prefs = lib.prefs.edit()
                    runCatching {
                        repeat(effect.numberOfBands.toInt()) { i ->
                            val band = i.toShort()
                            val x = (5.0 + log2(effect.getCenterFreq(band) / 1_000_000.0)).coerceIn(0.0, 9.0)
                            val k = x.toInt()
                            val db = curve[k] + (x - k) * (curve[min(9, k+1)] - curve[k])
                            val level = (db * 100).roundToInt().coerceIn(limits[0].toInt(), limits[1].toInt())
                            effect.setBandLevel(band, level.toShort())
                            prefs.putInt("band$i", level)
                        }
                        effect.enabled = true
                        enabled = effect.enabled
                        prefs.putBoolean("eq", enabled).apply()
                    }.onFailure { p.message = "当前设备无法应用均衡器预设" }
                    revision++
                }
            }
        }
        repeat(effect.numberOfBands.toInt()) { i ->
            val band = i.toShort()
            var value by remember(revision) {
                mutableFloatStateOf(effect.getBandLevel(band).toFloat())
            }
            Label(
                "${effect.getCenterFreq(band)/1000} Hz    ${value.roundToInt()/100f} dB",
                13,
                muted,
            )
            Slider(
                value,
                { v ->
                    value = v
                    effect.setBandLevel(band, v.toInt().toShort())
                },
                enabled = enabled,
                valueRange = limits[0].toFloat()..limits[1].toFloat(),
                onValueChangeFinished = {
                    lib.prefs.edit().putInt("band$i", value.toInt()).apply()
                },
            )
        }
    } }
}

private val curves = linkedMapOf(
    "默认" to doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
    "流行" to doubleArrayOf(3.0, 3.0, 2.3, 0.7, -1.4, -4.0, -4.0, -3.2, -1.2, 3.0),
    "摇滚" to doubleArrayOf(5.0, 5.0, 4.3, 3.4, 0.8, -1.0, -1.0, -0.6, 1.2, 5.0),
    "古典" to doubleArrayOf(4.0, 4.0, 3.3, 2.4, 1.3, 0.0, 0.0, 0.4, 1.4, 4.0),
    "爵士" to doubleArrayOf(3.0, 3.0, 2.3, 1.4, 1.7, -1.0, -1.0, -0.6, 0.4, 3.0),
    "电子" to doubleArrayOf(6.0, 6.0, 5.3, 1.8, -1.4, -4.0, -1.5, 0.8, 2.8, 6.0),
    "重金属" to doubleArrayOf(4.0, 4.1, 5.4, 4.7, 1.1, -2.0, -0.7, 0.8, 3.2, 4.0),
    "民谣" to doubleArrayOf(2.0, 2.0, 1.3, 0.4, 0.7, 2.0, 2.0, 1.6, 0.6, 2.0),
)
