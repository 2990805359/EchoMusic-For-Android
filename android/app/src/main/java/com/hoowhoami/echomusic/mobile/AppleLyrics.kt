package com.hoowhoami.echomusic.mobile

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.zennmn.lyrickt.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Keep the structured voices alongside the conventional rows used by other lyric surfaces.
private class TtmlRows(val document: LyricSong, rows: List<Line>) : List<Line> by rows

internal suspend fun parsePlaybackLyrics(source: String, filter: String = ""): List<Line> {
    val pattern = filter.takeIf { it.isNotEmpty() }?.let(com.google.re2j.Pattern::compile)
    fun hidden(text: String) = pattern?.matcher(text)?.find() == true
    val xml = source.trimStart { it.isWhitespace() || it == '\uFEFF' }
    if (!xml.startsWith("<") || !Regex("""<(?:[\w.-]+:)?tt(?:\s|>)""").containsMatchIn(xml)) {
        val lines = Lyrics.parse(source)
        return if (pattern == null) lines else lines.filterNot { hidden(it.text) }
    }
    val song = TtmlLyricsParser.parse(xml)
    if (song.timing !in setOf("Line", "Word")) return emptyList()
    val visible = song.lines.filter { it.main.text.isNotBlank() && !hidden(it.main.text) }.sortedBy { it.begin }
    return TtmlRows(song.copy(lines = visible), visible.map { line ->
        val voice = line.main
        val words = voice.tokens.filter { it.isTimed }.map {
            Word(it.begin, (it.end - it.begin).coerceAtLeast(1), it.text + if (it.spaceAfter) " " else "")
        }
        Line(line.begin, voice.text, words, voice.translation, voice.pronunciation.ifBlank {
            voice.tokens.map { it.pronunciation }.filter { it.isNotBlank() }.joinToString(" ")
        })
    })
}

internal fun playbackDocument(rows: List<Line>, duration: Long, alignment: LyricAlignment): LyricSong {
    val rich = (rows as? TtmlRows)?.document
    val right = alignment == LyricAlignment.RIGHT
    if (rich != null) return rich.copy(
        duration = maxOf(duration, rich.duration),
        lines = rich.lines.map { if (it.narrow) it else it.copy(duetRightAligned = right) }
    )
    val lines = rows.mapIndexed { index, row ->
        val tokens = mutableListOf<LyricToken>()
        for (word in row.words) {
            val text = word.value.trim()
            if (tokens.isNotEmpty() && (text.isEmpty() || word.value.first().isWhitespace())) {
                tokens[tokens.lastIndex] = tokens.last().copy(spaceAfter = true)
            }
            if (text.isEmpty()) continue
            val begin = word.at.coerceAtLeast(0)
            tokens += LyricToken(begin, begin + word.duration.coerceAtLeast(1), text, word.value.last().isWhitespace())
        }
        val next = rows.getOrNull(index + 1)?.at ?: duration.takeIf { it > row.at } ?: (row.at + 4500)
        val end = (tokens.maxOfOrNull { it.end } ?: next).coerceAtLeast(row.at + 1)
        LyricLine(row.at, end, LyricVoice(row.text, tokens, row.translation, row.roma),
            duetRightAligned = right, sectionBreakBefore = false)
    }
    return LyricSong(if (lines.any { it.main.tokens.isNotEmpty() }) "Word" else "Line",
        maxOf(duration, lines.maxOfOrNull { it.end } ?: 0), lines)
}

internal class EchoLyricsView(context: Context, font: LyricFont) : NativeLyricsView(context, EchoInk(font)) {
    override val centerPlaybackRow = true
    var backdropLight = 0f
    override fun backdropLuminanceAt(x: Float, y: Float): Float = backdropLight
    private var lastSample = -1L

    fun sample(position: Long, playing: Boolean, preview: Long?) {
        when {
            preview != null -> previewSeek(preview, dragging = true)
            isScrubbing -> confirmSeek(position, playing)
            else -> syncPlayback(position, playing, discontinuity = position < lastSample)
        }
        lastSample = position
    }
}

private class EchoInk(private val font: LyricFont) : LyricInkTheme by DefaultLyricInkTheme {
    override fun typeface(context: Context, sizeSp: Float, weight: Int, exactWeight: Boolean): Typeface =
        when {
            font.name == "细黑体" -> font.face
            Build.VERSION.SDK_INT >= 28 -> Typeface.create(font.face, weight.coerceIn(1, 1000), false)
            else -> Typeface.create(font.face, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
        }
}

@Composable
internal fun rememberAppleLyrics(nav: Navigation, song: Song, rows: List<Line>): State<NativeLyricsView.PreparedSong?> {
    val p = nav.p
    val alignment = nav.library.lyricAlignment
    val duration = p.duration.takeIf { it > 0 } ?: song.ms
    return key(song.id, rows, duration, alignment) {
        produceState<NativeLyricsView.PreparedSong?>(null) {
            val initial = p.position + nav.library.prefs.getInt("offset:${song.id}", 0)
            value = withContext(Dispatchers.Default) {
                NativeLyricsView.prepareSong(playbackDocument(rows, duration, alignment), initial)
            }
        }
    }
}

@Composable
internal fun AppleLyrics(nav: Navigation, document: NativeLyricsView.PreparedSong, offset: Int,
                         previewMs: Long?, backdropLight: Float, cover: android.graphics.Bitmap?) {
    val p = nav.p
    val lib = nav.library
    val font = lib.fonts.current
    val alignment = lib.lyricAlignment
    val typography = remember(lib.lyricSize, lib.translationSize, alignment) {
        LyricTypography(mainTextSizeSp = lib.lyricSize * 1.12f,
            translationTextSizeSp = lib.translationSize.toFloat(), pronunciationTextSizeSp = 15f,
            leftContentInsetDp = 16f, rightContentInsetDp = 16f, centered = alignment == LyricAlignment.CENTER)
    }
    key(document) {
        var resumed by remember { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) {
            resumed = true
            onPauseOrDispose { resumed = false }
        }
        key(font) {
            val hdr = if (lib.lyricHdr && resumed && nav.full && nav.sheet.isEmpty() &&
                !nav.reduced && document.document.timing == "Word") rememberLyricHdr(cover) else null
            AndroidView(
                modifier = Modifier.fillMaxSize().lyricHdrLayer((hdr?.floatValue ?: 1f) > 1f),
                factory = { context ->
                    EchoLyricsView(context, font).apply {
                        playbackPositionReader = { p.player.currentPosition }
                        onSeek = { target ->
                            p.seek(target)
                            confirmSeek(p.position, p.playing, target)
                        }
                        setTypography(typography)
                        setLightweightMode(nav.reduced)
                        showAnnotations(lib.translation, lib.roma)
                        lyricOffsetMs = -offset.toLong()
                        val start = if (p.playing) p.player.currentPosition else p.position
                        setPreparedSong(document, start, p.playing)
                    }
                },
                onRelease = {
                    it.hdrHeadroom = 1f
                    it.setMotionPaused(true)
                    it.playbackPositionReader = null
                    it.onSeek = null
                },
                update = { view ->
                    view.hdrHeadroom = hdr?.floatValue ?: 1f
                    view.backdropLight = backdropLight
                    view.setMotionPaused(!resumed)
                    view.setLightweightMode(nav.reduced)
                    view.setTypography(typography)
                    view.showAnnotations(lib.translation, lib.roma)
                    view.lyricOffsetMs = -offset.toLong()
                    view.sample(p.position, p.playing, previewMs)
                }
            )
        }
    }
}
