package com.hoowhoami.echomusic.mobile

import androidx.compose.runtime.*
import android.util.LruCache
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

private fun String.normalName() = lowercase().filterNot { it.isWhitespace() }
private fun String.unknownArtist() = isBlank() || this == "未知歌手" || this == "<unknown>"

internal fun Song.matchCandidate(results: List<Song>): Song? {
    val name = title.normalName()
    val singer = artist.normalName()
    return results.filter { it.title.normalName() == name }
        .filter { artist.unknownArtist() || it.artist.normalName() == singer ||
            it.artist.split('、', '&', '，', ',').any { a -> a.normalName() == singer } }
        .filter { ms == 0L || it.ms == 0L || kotlin.math.abs(ms - it.ms) <= 15000 }
        .minByOrNull { if (it.ms == 0L) Long.MAX_VALUE else kotlin.math.abs(ms - it.ms) }
}

// Keep source, IDs and quality tied to the original audio.
internal fun Song.withMetadata(other: Song?) = if (other == null) this else copy(
    artist = if (artist.unknownArtist()) other.artist else artist,
    album = album.ifBlank { other.album },
    cover = cover.ifBlank { other.cover },
    year = year.ifBlank { other.year },
)

internal class SongMetadata(private val api: KuGou) {
    private val cache = LruCache<String, Song>(300)
    private val locks = Array(32) { Mutex() }
    private val slots = Semaphore(3)

    suspend fun match(original: Song, force: Boolean = false): Song? {
        val song = original.copy(title = original.lookupTitle, artist = if (force || original.alias.isNotBlank()) "" else original.artist)
        if (!song.cloud && song.local.isBlank()) return null
        if (song.title.isBlank() || song.title in listOf("未知歌曲", "本地音乐")) return null
        val key = song.id + "|" + song.title
        return locks[key.hashCode() and 31].withLock {
            if (!force) cache.get(key)?.let { return@withLock it }
            try {
                val result = slots.withPermit {
                    val params = obj("keywords" to song.title, "type" to "song", "page" to 1, "pagesize" to 12)
                    song.matchCandidate(api.call("search", params).tracks())
                }
                if (result != null) cache.put(key, result)
                result
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                null
            }
        }
    }
}

@Composable
internal fun Library.displaySong(song: Song): Song {
    if ((!song.cloud && song.local.isBlank()) ||
        (song.cover.isNotBlank() && !song.artist.unknownArtist() && song.album.isNotBlank())) return song
    return key(song) {
        val display by produceState(song) {
            delay(180)
            value = song.withMetadata(metadata.match(song))
        }
        display
    }
}
