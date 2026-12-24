package com.hoowhoami.echomusic.mobile

import androidx.compose.runtime.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private fun String.normalName() = lowercase().filterNot { it.isWhitespace() }
private fun String.unknownArtist() = isBlank() || this == "未知歌手" || this == "<unknown>"

internal fun Song.matchCandidates(results: List<Song>): List<Song> {
    val name = title.normalName()
    val singer = artist.normalName()
    return results.filter { it.title.normalName() == name }
        .filter { artist.unknownArtist() || it.artist.normalName() == singer ||
            it.artist.split('、', '&', '，', ',').any { a -> a.normalName() == singer } }
        .filter { ms == 0L || it.ms == 0L || kotlin.math.abs(ms - it.ms) <= 15000 }
        .distinctBy { it.id to it.albumId }
        .sortedBy { if (it.ms == 0L) Long.MAX_VALUE else kotlin.math.abs(ms - it.ms) }
}

// Keep source, IDs and quality tied to the original audio.
internal fun Song.withMetadata(other: Song?) = if (other == null) this else copy(
    artist = if (artist.unknownArtist()) other.artist else artist,
    album = album.ifBlank { other.album },
    cover = cover.ifBlank { other.cover },
    year = year.ifBlank { other.year },
)

internal fun Song.matchCandidate(results: List<Song>) = matchCandidates(results).singleOrNull()

internal class SongMetadata(private val api: KuGou) {
    private val slots = Semaphore(3)

    suspend fun search(term: String): List<Song> = slots.withPermit {
        val params = obj("keywords" to term.trim(), "type" to "song", "page" to 1, "pagesize" to 30)
        api.call("search", params).rows().flatMap { row ->
            listOf(row) + row.optJSONArray("Group").objects() + row.optJSONArray("group").objects()
        }.mapNotNull { Song.parse(it) }.distinctBy { it.id to it.albumId }
    }

    suspend fun candidates(original: Song, force: Boolean = false): List<Song> {
        val song = original.copy(title = original.lookupTitle, artist = if (force || original.alias.isNotBlank()) "" else original.artist)
        if (!song.cloud && song.local.isBlank()) return emptyList()
        if (song.title.isBlank() || song.title in listOf("未知歌曲", "本地音乐")) return emptyList()
        return song.matchCandidates(search(song.title))
    }

    suspend fun match(song: Song) = candidates(song).singleOrNull()
}

internal fun Library.resolved(song: Song): Song {
    if (!song.cloud && song.local.isBlank()) return song
    val saved = load("matched:" + song.id).firstOrNull() ?: return song
    return song.copy(artist = saved.artist, album = saved.album, year = saved.year, cover = saved.cover)
}

@Composable
internal fun Library.displaySong(song: Song): Song {
    if (!song.cloud && song.local.isBlank()) return song
    return remember(song, matchChanges[song.id]) { resolved(song) }
}
