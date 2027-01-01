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

internal data class LocalMatch(val song: Song, val lyrics: Boolean, val pending: Boolean = false)
internal fun scanReport(total: Int, added: Int, matches: List<LocalMatch>): String {
    val failed = matches.count { !it.pending && it.song.cover.isBlank() && !it.lyrics }
    val partial = matches.count { it.song.cover.isNotBlank() != it.lyrics }
    return listOf("共扫描 $total 首，新增 $added 首",
        "匹配到封面  ${matches.count { it.song.cover.isNotBlank() }} 首",
        "匹配到歌词  ${matches.count { it.lyrics }} 首",
        "仅匹配一项  $partial 首", "两项匹配失败  $failed 首",
        "待手动确认  ${matches.count { it.pending }} 首",
        "无法读取  ${total - matches.size} 首").joinToString("\n")
}

internal fun Library.clearMatchState(song: Song) {
    prefs.edit().remove("matchRef:" + song.id).remove("chosenRef:" + song.id)
        .remove("restoreRef:" + song.id).remove("pending:" + song.id).remove("matched:" + song.id)
        .remove("original:" + song.id).remove("unmatched:" + song.id).apply()
    matchChanged(song)
}

internal fun Library.matchChanged(song: Song) {
    matchChanges[song.id] = (matchChanges[song.id] ?: 0) + 1
}

internal fun Library.rememberMatch(song: Song, result: Song) {
    val edit = prefs.edit()
    if (!prefs.contains("original:" + song.id)) edit.putString("original:" + song.id, listOf(song).encode())
    edit.putString("matched:" + song.id, listOf(result).encode())
        .remove("pending:" + song.id).remove("unmatched:" + song.id).apply()
    matchChanged(song)
}

internal fun Song.replaceTags(hit: Song) = copy(
    artist = hit.artist.ifBlank { artist }, album = hit.album.ifBlank { album },
    cover = hit.cover.ifBlank { cover }, year = hit.year.ifBlank { year },
)

internal suspend fun Library.matchLocal(context: Context, source: Song, force: Boolean): LocalMatch =
    withContext(Dispatchers.IO) {
        val song = resolved(source)
        val cache = matchedLyrics(song)
        if (!force && prefs.contains("restoreRef:" + song.id)) {
            val restored = try { restoreLyrics(song) } catch (_: Exception) { ensureActive(); null }
            return@withContext LocalMatch(song, restored != null || cache.exists())
        }
        if (!force && prefs.contains("pending:" + song.id))
            return@withContext LocalMatch(song, cache.exists() || chosenLyrics(song).exists() || lyricsFile(song).exists(), true)
        val available = !force && (cache.exists() || chosenLyrics(song).exists() ||
            lyricsFile(song).exists() || (song.local.isNotEmpty() && runCatching {
                context.contentResolver.openInputStream(Uri.parse(song.local))?.use(::embeddedLyrics)
                    ?.let { Lyrics.parse(it).isNotEmpty() }
            }.getOrNull() == true))
        if (!force && (available && song.cover.isNotBlank() || prefs.getBoolean("unmatched:" + song.id, false)))
            return@withContext LocalMatch(song, available)
        val hits = try { metadata.candidates(song, force) } catch (_: Exception) {
            ensureActive()
            return@withContext LocalMatch(song, available, prefs.contains("pending:" + song.id))
        }
        val hit = hits.singleOrNull()
        val target = hit ?: song.takeIf { hits.isEmpty() && it.hash.isNotBlank() && !force }
        val versions = if (available || target == null) emptyList() else try {
            api.lyricChoices(target)
        } catch (_: Exception) { ensureActive(); emptyList() }
        if (hits.size > 1 || versions.size > 1) {
            save("pending:" + song.id, hits.ifEmpty { listOf(song) })
            matchChanged(song)
            return@withContext LocalMatch(song, available, true)
        }
        if (hit == null && versions.isEmpty()) return@withContext LocalMatch(song, available, prefs.contains("pending:" + song.id))
        val result = if (force && hit != null) song.replaceTags(hit) else song.withMetadata(hit)
        val ok = available || runCatching {
            val data = api.fetchLyric(versions.singleOrNull() ?: return@runCatching false)
            if (Lyrics.parse(data).isEmpty()) return@runCatching false
            cache.writeText(data)
            saveLyricRef(song, versions.single(), target ?: song)
            if (force) prefs.edit().putBoolean("preferMatched:" + song.id, true).apply()
            true
        }.getOrDefault(false)
        ensureActive()
        rememberMatch(source, result)
        LocalMatch(result, ok)
    }

internal fun Navigation.updateLocal(changes: Map<String, Song>) {
    if (changes.isEmpty()) return
    val lib = library
    fun List<Song>.updated() = map { changes[it.id] ?: it }
    if (lib.local.any { it.id in changes }) {
        lib.local = lib.local.updated()
        lib.save("local", lib.local)
    }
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
        (old.cloud || old == current[old.id] || (force && current[old.id] == null)) && old != result.song
    }.associate { (old, result) -> old.id to result.song }
    updateLocal(changes)
    if (songs.any { it.local.isNotBlank() }) {
        val ids = songs.mapTo(hashSetOf()) { it.id }
        library.relinkPlaylists(library.local.filter { it.id in ids })
    }
    if (p.current?.id !in changes && songs.any { it.id == p.current?.id }) {
        lyricRevision++
        p.desktop.invalidateLyrics()
        p.statusLyrics.hide()
    }
    results
}
