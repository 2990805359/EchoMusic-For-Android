package com.hoowhoami.echomusic.mobile

import android.content.Context
import android.net.Uri
import java.io.File
import kotlinx.coroutines.*

internal val Song.lookupTitle get() = alias.ifBlank { title }
internal fun Song.renamed(name: String, newUri: String? = null): Song {
    val base = if (alias.isBlank()) title else title.removeSuffix("（$alias）")
    return copy(title = if (newUri == null) "$base（$name）" else name,
        alias = if (newUri == null) name else "", local = newUri ?: local)
}

internal fun Library.matchedLyrics(song: Song) = File(lyricsFile(song).path + ".matched")

internal data class LocalMatch(val song: Song, val lyrics: Boolean)
internal fun scanReport(total: Int, added: Int, matches: List<LocalMatch>): String {
    val failed = matches.count { it.song.cover.isBlank() && !it.lyrics }
    val partial = matches.count { it.song.cover.isNotBlank() != it.lyrics }
    return listOf("共扫描 $total 首，新增 $added 首",
        "匹配到封面  ${matches.count { it.song.cover.isNotBlank() }} 首",
        "匹配到歌词  ${matches.count { it.lyrics }} 首",
        "仅匹配一项  $partial 首", "两项匹配失败  $failed 首",
        "无法读取  ${total - matches.size} 首").joinToString("\n")
}

internal suspend fun Library.matchLocal(context: Context, song: Song, force: Boolean): LocalMatch =
    withContext(Dispatchers.IO) {
        val cache = matchedLyrics(song)
        val available = !force && (cache.exists() || chosenLyrics(song).exists() ||
            lyricsFile(song).exists() || runCatching {
                context.contentResolver.openInputStream(Uri.parse(song.local))?.use(::embeddedLyrics)
                    ?.let { Lyrics.parse(it).isNotEmpty() }
            }.getOrNull() == true)
        val hit = if (force || !available || song.cover.isBlank()) metadata.match(song, force) else null
        val result = if (force && hit != null) song.copy(
            artist = hit.artist.ifBlank { song.artist },
            album = hit.album.ifBlank { song.album },
            cover = hit.cover.ifBlank { song.cover },
            year = hit.year.ifBlank { song.year },
        ) else song.withMetadata(hit)
        val ok = available || runCatching {
            val target = hit ?: song.takeIf { !force && it.hash.isNotBlank() } ?: return@runCatching false
            val data = api.lyric(target)
            if (Lyrics.parse(data).isEmpty()) return@runCatching false
            cache.writeText(data)
            if (force) prefs.edit().putBoolean("preferMatched:" + song.id, true).apply()
            true
        }.getOrDefault(false)
        ensureActive()
        LocalMatch(result, ok)
    }

internal fun Navigation.updateLocal(changes: Map<String, Song>) {
    if (changes.isEmpty()) return
    val lib = library
    fun List<Song>.updated() = map { changes[it.id] ?: it }
    lib.local = lib.local.updated()
    lib.save("local", lib.local)
    if (lib.history.any { it.id in changes }) {
        lib.history = lib.history.updated()
        lib.save("history", lib.history)
    }
    lib.playlists.forEach { name ->
        val list = lib.localPlaylist(name)
        if (list.any { it.id in changes }) lib.changePlaylist(name, list.updated())
    }
    p.updateLocalItems(changes)
    if (p.current?.id in changes.keys || changes.values.any { it.id == p.current?.id }) {
        lyricRevision++
        p.desktop.invalidateLyrics()
        p.statusLyrics.hide()
    }
}

internal suspend fun Navigation.matchFiles(context: Context, songs: List<Song>, force: Boolean = false,
    progress: (Int) -> Unit = {}): List<LocalMatch> = coroutineScope {
    val results = mutableListOf<LocalMatch>()
    for (batch in songs.chunked(3)) {
        results += batch.map { async { library.matchLocal(context, it, force) } }.awaitAll()
        progress(results.size)
    }
    val current = library.local.associateBy { it.id }
    val changes = songs.zip(results).filter { (old, result) ->
        (old == current[old.id] || (force && current[old.id] == null)) && old != result.song
    }.associate { (old, result) -> old.id to result.song }
    updateLocal(changes)
    if (p.current?.id !in changes && songs.any { it.id == p.current?.id }) {
        lyricRevision++
        p.desktop.invalidateLyrics()
        p.statusLyrics.hide()
    }
    results
}
