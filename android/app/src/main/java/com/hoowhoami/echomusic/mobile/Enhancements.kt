package com.hoowhoami.echomusic.mobile

import android.content.SharedPreferences
import android.media.audiofx.BassBoost
import android.media.audiofx.LoudnessEnhancer
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import kotlin.math.roundToInt

class Enhancements {
    private var bass: BassBoost? = null
    private var loudness: LoudnessEnhancer? = null
    var bassLevel by mutableIntStateOf(0)
        private set
    var gain by mutableIntStateOf(0)
        private set
    var available by mutableStateOf(false)
        private set
    val bassSupported get() = bass != null
    val gainSupported get() = loudness != null

    fun attach(session: Int, prefs: SharedPreferences) {
        bass = runCatching { BassBoost(0, session) }.getOrNull()
        loudness = runCatching { LoudnessEnhancer(session) }.getOrNull()
        available = bass != null || loudness != null
        applyBass(prefs.getInt("bass", 0))
        applyGain(prefs.getInt("gainMb", 0))
    }

    fun applyBass(value: Int): Boolean = runCatching {
        val effect = bass ?: return false
        val level = value.coerceIn(0, 1000)
        if (effect.strengthSupported) effect.setStrength(level.toShort())
        effect.enabled = level > 0
        bassLevel = if (level > 0 && !effect.strengthSupported) 1000 else level
        true
    }.getOrDefault(false)

    fun applyGain(value: Int): Boolean = runCatching {
        val effect = loudness ?: return false
        val level = value.coerceIn(0, 600)
        effect.setTargetGain(level)
        effect.enabled = level > 0
        gain = level
        true
    }.getOrDefault(false)

    fun release() {
        runCatching { bass?.release() }
        runCatching { loudness?.release() }
        bass = null
        loudness = null
        available = false
    }
}

@Composable
fun EnhancementControls(p: PlaybackService) {
    val fx = p.enhancements
    val prefs = p.library.prefs
    Heading("低音与响度", "重置增强") {
        fx.applyBass(0)
        fx.applyGain(0)
        prefs.edit().remove("bass").remove("gainMb").apply()
    }
    if (!fx.available) Label("当前设备不支持低音及响度增强", 13, muted)
    else {
        if (fx.bassSupported) {
            Label("低音增强  ${fx.bassLevel / 10}%", 14)
            Slider(fx.bassLevel.toFloat(), {
                if (!fx.applyBass(it.roundToInt())) p.message = "设备无法调整低音"
            }, valueRange = 0f..1000f, onValueChangeFinished = {
                prefs.edit().putInt("bass", fx.bassLevel).apply()
            })
        }
        if (fx.gainSupported) {
            Label("响度增强  +${fx.gain / 100f} dB", 14)
            Slider(fx.gain.toFloat(), {
                if (!fx.applyGain(it.roundToInt())) p.message = "设备无法调整响度"
            }, valueRange = 0f..600f, onValueChangeFinished = {
                prefs.edit().putInt("gainMb", fx.gain).apply()
            })
        }
    }
}
