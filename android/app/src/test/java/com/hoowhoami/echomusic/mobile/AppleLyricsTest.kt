package com.hoowhoami.echomusic.mobile

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppleLyricsTest {
    @Test fun absoluteTimingsAndRests() {
        val rows = listOf(
            Line(900, "one two", listOf(Word(1000, 400, "one "), Word(1800, 1400, "two")), "译", "读"),
            Line(13000, "末行")
        )
        val song = playbackDocument(rows, 17000, LyricAlignment.RIGHT)
        assertEquals("Word", song.timing)
        val first = song.lines.first()
        assertEquals(900L, first.begin)
        assertEquals(3200L, first.end)
        assertTrue(first.main.tokens.first().spaceAfter)
        assertEquals(1800L, first.main.tokens.last().begin)
        assertEquals("译", first.main.translation)
        assertEquals("读", first.main.pronunciation)
        assertEquals(true, first.duetRightAligned)
        assertEquals(17000L, song.lines.last().end)
    }

    @Test fun lineTimingAndFilter() = runBlocking {
        val rows = parsePlaybackLyrics("[00:01.00]甲\n[00:02.00]过滤\n[00:03.00]乙", "过滤")
        val song = playbackDocument(rows, 0, LyricAlignment.CENTER)
        assertEquals("Line", song.timing)
        assertEquals(2, song.lines.size)
        assertEquals(3000L, song.lines.first().end)
        assertTrue(song.lines.all { it.main.tokens.isEmpty() })
    }

    @Test fun ttmlKeepsBackingVocalsAndNormalRows() = runBlocking {
        val rows = parsePlaybackLyrics("""
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:m="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="1" end="4"><span begin="1" end="3">甲</span><span m:role="x-bg"><span begin="2" end="4">乙</span></span></p>
                <p begin="6" end="9">过滤</p>
              </div></body>
            </tt>
        """.trimIndent(), "过滤")
        assertEquals("甲", rows.single().text)
        assertEquals(1000L, rows.single().words.first().at)
        val song = playbackDocument(rows, 12000, LyricAlignment.LEFT)
        assertEquals("Word", song.timing)
        assertEquals("乙", song.lines.single().background.text)
        assertEquals(2000L, song.lines.single().background.tokens.first().begin)
    }
}
