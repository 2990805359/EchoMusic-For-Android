package io.github.zennmn.lyrickt

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LyricViewportFadeTest {
    @Test fun lastStaticRowCanScrollAboveTheFade() {
        val lyrics = NativeLyricsView(RuntimeEnvironment.getApplication())
        lyrics.setSong(LyricSong(lines = listOf(LyricLine(0, 0, LyricVoice("末行")))))
        lyrics.layout(0, 0, 500, 2000)
        lyrics.setBottomObstruction(80f)
        assertTrue(lyrics.paddingBottom >= 280)
    }

    @Test fun bottomOnlyRowMirrorsTopAtVisibleBoundary() {
        val context = RuntimeEnvironment.getApplication()
        val lyrics = NativeLyricsView(context)
        lyrics.layout(0, 0, 100, 400)
        lyrics.setBottomObstruction(40f)
        // A solid row isolates the viewport mask from glyph shapes and word timing.
        val row = View(context).apply { setBackgroundColor(Color.WHITE) }
        lyrics.addView(row)
        fun sample(top: Int): List<Int> {
            row.layout(0, top, 100, top + 80)
            val bitmap = Bitmap.createBitmap(100, 400, Bitmap.Config.ARGB_8888)
            lyrics.draw(Canvas(bitmap))
            return (0 until 400).map { Color.alpha(bitmap.getPixel(50, it)) }
        }
        val bottom = sample(300)
        val top = sample(0)
        assertEquals(255, bottom[319])
        assertTrue(bottom[359] < 8)
        assertEquals(0, bottom[360])
        for (i in 0 until 40) {
            assertEquals(top[i].toDouble(), bottom[359 - i].toDouble(), 1.0)
            assertTrue(bottom[359 - i] < bottom[358 - i])
        }
    }
}
