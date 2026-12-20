package com.hoowhoami.echomusic.mobile

import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlin.math.*

internal class PlaybackExperience(private val prefs: SharedPreferences) {
    private fun <T> setting(key: String, initial: T, save: SharedPreferences.Editor.(String, T) -> Unit) =
        object : ReadWriteProperty<Any?, T> {
            private val state = mutableStateOf(initial)
            override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
            override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
                state.value = value
                prefs.edit().apply { save(key, value) }.apply()
            }
        }
    private fun flag(key: String, default: Boolean = false) =
        setting(key, prefs.getBoolean(key, default)) { k, v -> putBoolean(k, v) }
    private fun number(key: String, default: Int, range: IntRange) =
        setting(key, prefs.getInt(key, default).coerceIn(range)) { k, v -> putInt(k, v) }
    private val legacy = prefs.getBoolean("fade", false)
    var autoPlay by flag("autoPlay")
    var transition by setting("transition", prefs.getString("transition", null) ?: if (legacy) "fade" else "none") { k, v -> putString(k, v) }
    var crossSeconds by number("crossSeconds", if (legacy) 1 else 5, 0..15)
    var fadeIn by flag("fadeIn", legacy || !prefs.contains("fade"))
    var fadeMs by number("fadeMs", if (legacy) 900 else 1000, 500..3000)
    var normalize by flag("normalize", true)
    var reference by number("referenceLufs", -14, -20..-8)
    var mv by flag("mvFallback")
    var skip by flag("skipErrors")
    var delaySeconds by number("skipDelay", 3, 0..600)
    var limit by number("skipLimit", 10, 1..999)

    fun gain(loudness: Loudness?) = if (normalize && loudness != null)
        10.0.pow(loudness.gainDb(reference) / 20).toFloat() else 1f
}

// Only the main player owns audio focus, the queue, history and the media session.
internal class Overlap(private val create: () -> ExoPlayer) {
    private var incoming: ExoPlayer? = null
    private var target = -1
    private var span = 0L

    fun clear() {
        incoming?.release()
        incoming = null
        target = -1
        span = 0
    }

    fun handoff(player: ExoPlayer): Long {
        val next = incoming
        val played = if (target == player.currentMediaItemIndex && next?.isPlaying == true)
            next.currentPosition else 0L
        clear()
        return played
    }

    fun tick(p: PlaybackService): Float {
        val player = p.player
        val x = p.experience
        val index = player.nextMediaItemIndex
        val song = p.queue.getOrNull(index)
        val remaining = p.duration - p.position
        if (x.transition == "none" || x.transition == "gapless" || !p.playing && incoming == null) {
            clear()
            return 1f
        }
        val natural = min(p.duration, song?.ms?.takeIf { it > 0 } ?: p.duration).div(35).coerceIn(1000, 8000)
        val window = when (x.transition) {
            "fade" -> x.crossSeconds * 1000L
            "natural" -> natural
            "rhythm" -> p.impulse.rhythm.beatMs.takeIf { it > 0 }?.times(8) ?: natural
            else -> 0L
        }.coerceAtMost(p.duration / 2).coerceAtMost((song?.ms?.takeIf { it > 0 } ?: Long.MAX_VALUE) / 2)
        if (song == null || p.duration <= 0 || window == 0L || p.endAfterSong || p.mode == 1 || index == p.index ||
            remaining > window + 4000 || !p.requested || p.playbackLabel == "试听" ||
            incoming?.currentMediaItem?.mediaId?.let { it != song.id } == true) {
            clear()
            return 1f
        }
        val next = incoming ?: create().also {
            incoming = it
            target = index
            it.volume = 0f
            it.setMediaItem(player.getMediaItemAt(index))
            it.prepare()
        }
        if ((span == 0L && remaining > window) || !p.playing || next.playerError != null) {
            if (next.playWhenReady) next.pause()
            return 1f
        }
        if (next.playbackState != Player.STATE_READY) return 1f
        if (span == 0L) span = remaining.coerceAtLeast(1)
        if (next.playbackParameters.speed != p.speed) next.setPlaybackSpeed(p.speed)
        if (!next.playWhenReady) next.play()
        val angle = (1.0 - remaining.toDouble() / span).coerceIn(0.0, 1.0) * PI / 2
        next.volume = (sin(angle).toFloat() * x.gain(p.routeFor(song.id)?.loudness)).coerceAtMost(1f)
        return cos(angle).toFloat()
    }
}
