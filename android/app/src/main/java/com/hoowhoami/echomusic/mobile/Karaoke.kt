package com.hoowhoami.echomusic.mobile

import android.graphics.Canvas
import android.widget.TextView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.TextLayoutResult
import kotlinx.coroutines.flow.first

// Fractional UTF-16 offset. Preserve rests between timed words.
internal fun Line.sungOffset(position: Long, next: Long?): Float {
    if (position <= at) return 0f
    if (words.isEmpty()) {
        val length = ((next ?: (at + 4500)) - at).coerceAtLeast(1)
        return text.length * ((position - at).toFloat() / length).coerceIn(0f, 1f)
    }
    var count = 0
    for (word in words) {
        if (position < word.at) break
        val elapsed = position - word.at
        if (elapsed < word.duration)
            return (count + word.value.length * elapsed.toFloat() / word.duration).coerceAtMost(text.length.toFloat())
        count += word.value.length
    }
    return count.coerceAtMost(text.length).toFloat()
}

@Composable
internal fun Modifier.karaoke(p: PlaybackService, line: Line, next: Long?, offset: Int,
                              gradient: Boolean = false, layout: () -> TextLayoutResult?): Modifier {
    var cursor by remember(line, offset) { mutableFloatStateOf(0f) }
    LaunchedEffect(line, next, offset, p.playing, if (p.playing) null else p.position) {
        do {
            val observed = p.position
            cursor = line.sungOffset(p.player.currentPosition + offset, next)
            if (!p.playing) break
            if (cursor >= line.text.length) {
                // A seek can replay the same line during the rest after its final word.
                // Wait for a position update instead of polling every frame during rests.
                snapshotFlow { p.position }.first { it != observed }
            } else withFrameNanos { }
        } while (true)
    }
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val result = layout() ?: return@drawWithContent
        val i = cursor.toInt()
        if (i >= line.text.length) return@drawWithContent
        val box = result.getBoundingBox(i)
        val x = (box.left + box.width * (cursor - i)).coerceIn(0f, size.width)
        val n = result.getLineForOffset(i)
        val top = result.getLineTop(n)
        val bottom = result.getLineBottom(n)
        val shade = Color.White.copy(alpha = if (gradient) .42f else .55f)
        if (gradient) {
            // Keep the soft edge on the current visual line, including wrapped words.
            val radius = (bottom - top).coerceAtLeast(1f) * .45f
            val mask = Brush.horizontalGradient(listOf(Color.White, shade), x - radius, x + radius)
            drawRect(mask, Offset(0f, top), Size(size.width, bottom - top), blendMode = BlendMode.DstIn)
        } else {
            drawRect(shade, Offset(x, top),
                Size(size.width - x, bottom - top), blendMode = BlendMode.DstIn)
        }
        drawRect(shade, Offset(0f, bottom), Size(size.width, (size.height - bottom).coerceAtLeast(0f)), blendMode = BlendMode.DstIn)
    }
}

internal class KaraokeLabel(private val p: PlaybackService, private val bar: Boolean) : TextView(p) {
    var line: Line? = null
    var next: Long? = null
    var offset = 0
    var pendingColor = android.graphics.Color.WHITE

    override fun onDraw(canvas: Canvas) {
        val row = line
        val l = layout
        if (row == null || row.text.isEmpty() || l == null || l.lineCount == 0) {
            super.onDraw(canvas)
            return
        }
        val cursor = row.sungOffset(p.player.currentPosition + offset, next)
        val index = cursor.toInt().coerceAtMost(row.text.lastIndex)
        val n = l.getLineForOffset(index)
        val left = l.getPrimaryHorizontal(index)
        val right = if (index + 1 >= l.getLineEnd(n)) l.getLineRight(n) else l.getPrimaryHorizontal(index + 1)
        val x = left + (right - left) * (cursor - index)
        val widthPx = (width - compoundPaddingLeft - compoundPaddingRight).toFloat()
        val shift = if (bar) (x - l.getLineLeft(0) - widthPx * .46f)
            .coerceIn(0f, (l.getLineWidth(0) - widthPx).coerceAtLeast(0f)) else 0f
        canvas.save()
        val origin = if (bar) {
            val center = gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK == android.view.Gravity.CENTER_HORIZONTAL
            val margin = if (center) ((widthPx - l.getLineWidth(0)) / 2).coerceAtLeast(0f) else 0f
            margin - l.getLineLeft(0)
        } else 0f
        // TextView can scroll its single-line layout to the caret on its own.
        canvas.translate(scrollX + compoundPaddingLeft + origin - shift, extendedPaddingTop.toFloat())
        paint.drawableState = drawableState
        paint.color = pendingColor
        l.draw(canvas)
        paint.color = currentTextColor
        if (n > 0) {
            canvas.save()
            canvas.clipRect(0f, 0f, l.width.toFloat(), l.getLineTop(n).toFloat())
            l.draw(canvas)
            canvas.restore()
        }
        canvas.clipRect(0f, l.getLineTop(n).toFloat(), x, l.getLineBottom(n).toFloat())
        l.draw(canvas)
        canvas.restore()
        if (p.playing && cursor < row.text.length) postInvalidateOnAnimation()
    }
}
