package com.hoowhoami.echomusic.mobile

import android.content.pm.ActivityInfo.COLOR_MODE_HDR
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.Window
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import io.github.zennmn.lyrickt.NativeLyricsView.Companion.MAX_HDR_HEADROOM
import java.util.function.Consumer

// Adapted from AM++ LyricHdrWindow and PlayerComponents (AGPL-3.0).
internal fun lyricHdrUnavailableReason(sdk: Int) =
    if (sdk < 36) "歌词 HDR 增强需要 Android 16 或更高版本" else "此设备不支持HDR"

// Before requesting an HDR window, the current ratio can still be one.
internal fun supportsLyricHdr(display: Display?): Boolean =
    Build.VERSION.SDK_INT >= 36 && display != null && runCatching {
        display.isHdr && display.isHdrSdrRatioAvailable && display.highestHdrSdrRatio > 1f
    }.getOrDefault(false)

@Composable
internal fun rememberLyricHdr(cover: Bitmap?): FloatState? {
    if (Build.VERSION.SDK_INT < 36 || !LocalWindowInfo.current.isWindowFocused) return null
    val window = LocalActivity.current?.window ?: return null
    val view = LocalView.current
    val display = view.display ?: return null
    if (!view.isHardwareAccelerated || !supportsLyricHdr(display) ||
        (cover != null && !cover.isRecycled && cover.hasGainmap())) return null

    val ratio = remember(window, display) { mutableFloatStateOf(1f) }
    DisposableEffect(window, display) {
        var closed = false
        val listener = Consumer<Display> { current ->
            if (closed) return@Consumer
            val limit = window.desiredHdrHeadroom.takeIf { it >= 1f } ?: MAX_HDR_HEADROOM
            ratio.floatValue = if (window.colorMode == COLOR_MODE_HDR && current.isHdrSdrRatioAvailable) {
                minOf(current.hdrSdrRatio, limit, MAX_HDR_HEADROOM).coerceAtLeast(1f)
            } else 1f
        }
        var registered = false
        var restore: AutoCloseable? = null
        fun release() {
            closed = true
            if (registered) runCatching { display.unregisterHdrSdrRatioChangedListener(listener) }
            registered = false
            runCatching { restore?.close() }.onFailure { Log.w("EchoMusic", "HDR restore failed", it) }
            restore = null
            ratio.floatValue = 1f
        }
        try {
            display.registerHdrSdrRatioChangedListener(view.context.mainExecutor, listener)
            registered = true
            restore = requestLyricHdr(window)
            listener.accept(display)
        } catch (error: RuntimeException) {
            release()
            Log.w("EchoMusic", "HDR lyrics unavailable on this display", error)
        }
        onDispose { release() }
    }
    return ratio
}

/** Respect an existing HDR owner and any stricter headroom limit chosen by the host. */
@RequiresApi(35)
internal fun requestLyricHdr(window: Window): AutoCloseable {
    val previousMode = window.colorMode
    val previousRatio = window.desiredHdrHeadroom
    if (previousMode == COLOR_MODE_HDR || previousRatio == 1f) return AutoCloseable {}
    val requested = if (previousRatio > 1f) minOf(previousRatio, MAX_HDR_HEADROOM) else MAX_HDR_HEADROOM
    window.desiredHdrHeadroom = requested
    try {
        window.colorMode = COLOR_MODE_HDR
    } catch (error: RuntimeException) {
        window.desiredHdrHeadroom = previousRatio
        throw error
    }
    return AutoCloseable {
        if (window.desiredHdrHeadroom == requested) {
            if (window.colorMode == COLOR_MODE_HDR) window.colorMode = previousMode
            window.desiredHdrHeadroom = previousRatio
        }
    }
}

// Preserve only light already above premultiplied SDR white in the source. A bright
// background added to an ordinary white lyric must never create HDR on its own.
internal const val LyricHdrBlend = """
    half4 lyricBlend(half4 source, half4 destination) {
        half alpha = min(source.a + destination.a, 1.0);
        half3 white = fromLinearSrgb(half3(1.0));
        half3 delta = source.rgb - white * source.a;
        // Ignore one code value of rounding in normalized 8-bit layers.
        half excess = max(0.0, min(delta.r, min(delta.g, delta.b)) - 1.0 / 255.0);
        half3 ceiling = max(destination.rgb, white * alpha + excess);
        return half4(min(source.rgb + destination.rgb, ceiling), alpha);
    }
"""

internal fun Modifier.lyricHdrLayer(enabled: Boolean): Modifier {
    if (!enabled || Build.VERSION.SDK_INT < 36) return this
    return drawWithCache {
        val mode = runCatching {
            android.graphics.RuntimeXfermode(
                LyricHdrBlend + "half4 main(half4 s, half4 d) { return lyricBlend(s, d); }"
            )
        }.getOrNull()
        val paint = android.graphics.Paint().apply { xfermode = mode }
        onDrawWithContent {
            val canvas = drawContext.canvas.nativeCanvas
            if (mode == null || !canvas.isHardwareAccelerated) drawContent()
            else {
                val checkpoint = canvas.saveLayer(0f, 0f, size.width, size.height, paint)
                try {
                    drawContent()
                } finally {
                    canvas.restoreToCount(checkpoint)
                }
            }
        }
    }
}
