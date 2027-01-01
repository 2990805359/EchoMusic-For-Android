package com.hoowhoami.echomusic.mobile

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private const val FORMAT = "EchoMusic.localPlaylist"
private const val MAX_BYTES = 8 * 1024 * 1024

private fun String.portableCover(): String {
    val uri = runCatching { java.net.URI(this) }.getOrNull() ?: return ""
    val host = uri.host?.lowercase() ?: return ""
    return takeIf { length <= 2048 && uri.scheme == "https" && uri.userInfo == null &&
        (host.endsWith(".kgimg.com") || host.endsWith(".kugou.com")) }.orEmpty()
}

internal fun Library.saveLyricRef(song: Song, choice: JSONObject, target: Song, term: String = "", chosen: Boolean = false) {
    val ref = obj("id" to choice.text("id"), "hash" to target.hash, "mix" to target.mix, "query" to term)
    prefs.edit().putString((if (chosen) "chosenRef:" else "matchRef:") + song.id, ref.toString())
        .remove("restoreRef:" + song.id).apply()
}

private fun Library.lyricRef(song: Song): JSONObject? {
    val mode = prefs.getString("lyricsMode:" + song.id, "")
    if (mode == "local" || mode.isNullOrEmpty() && lyricsFile(song).exists()) return null
    val chosen = mode == "selected"
    val value = prefs.getString("restoreRef:" + song.id, null)
        ?: prefs.getString((if (chosen) "chosenRef:" else "matchRef:") + song.id, null)
    if (value != null) return JSONObject(value)
    // Older versions kept only the selected text. A fingerprint lets us recognise that version again.
    val file = if (chosen) chosenLyrics(song) else matchedLyrics(song)
    if (!file.exists()) return null
    return obj("fingerprint" to lyricFingerprint(file.readBytes()))
}

private fun lyricFingerprint(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { "%02x".format(it) }

internal suspend fun Library.restoreLyrics(song: Song): String? {
    val key = "restoreRef:" + song.id
    val saved = prefs.getString(key, null) ?: return null
    val ref = JSONObject(saved)
    val target = song.copy(hash = ref.text("hash"), mix = ref.text("mix"))
    val query = ref.text("query")
    val id = ref.text("id")
    val fingerprint = ref.text("fingerprint")
    // Legacy backups identify a version by its contents. Reuse it offline before asking for candidates.
    if (id.isEmpty() && fingerprint.isNotEmpty()) {
        for ((file, mode) in listOf(chosenLyrics(song) to "selected", matchedLyrics(song) to "auto")) {
            if (!file.isFile) continue
            val bytes = try { file.readBytes() } catch (_: java.io.IOException) { continue }
            if (lyricFingerprint(bytes) != fingerprint) continue
            if (prefs.getString(key, null) != saved) return null
            prefs.edit().putString("lyricsMode:" + song.id, mode).remove(key).apply()
            return bytes.toString(Charsets.UTF_8)
        }
    }
    val candidates = if (query.isNotBlank() || target.hash.isNotBlank()) api.lyricChoices(target, query) else emptyList()
    val choices = if (candidates.any { it.text("id") == id }) candidates else
        (candidates + api.lyricChoices(song, song.lookupTitle)).distinctBy { it.text("id") }
    val versions = if (id.isEmpty()) choices.take(24) else choices.filter { it.text("id") == id }
    for (candidate in versions) {
        val data = try { api.fetchLyric(candidate) } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            continue
        }
        if (id.isEmpty() && lyricFingerprint(data.toByteArray()) != fingerprint) continue
        if (Lyrics.parse(data).isEmpty() || prefs.getString(key, null) != saved) return null
        matchedLyrics(song).writeText(data)
        saveLyricRef(song, candidate, target, query)
        return data
    }
    return null
}

private fun Library.portableTrack(song: Song): JSONObject {
    if (song.missingRef.isNotEmpty()) return JSONObject(song.missingRef)
    val original = load("original:" + song.id).firstOrNull() ?: song
    val display = resolved(song)
    return obj("title" to display.title, "artist" to display.artist, "album" to display.album,
        "sourceTitle" to original.title, "sourceArtist" to original.artist, "sourceAlbum" to original.album,
        "ms" to song.ms, "hash" to song.hash, "mix" to song.mix,
        "cover" to display.cover.portableCover(), "lyric" to lyricRef(song))
}

internal fun Library.exportConfig(name: String, songs: List<Song>): String {
    require(songs.size <= 10000)
    val data = obj("format" to FORMAT, "version" to 1, "name" to name, "intro" to playlistIntro(name),
        "tracks" to JSONArray(songs.map { portableTrack(it) })).toString(2)
    if (data.toByteArray().size > MAX_BYTES) throw MusicError("歌单配置过大，请分成较小的歌单")
    return data
}

internal data class PlaylistConfig(val name: String, val intro: String, val rows: List<Song>)

internal fun parseConfig(text: String): PlaylistConfig {
    val root = JSONObject(text.removePrefix("\uFEFF"))
    require(root.text("format") == FORMAT && root.getInt("version") == 1)
    val name = root.text("name").take(40)
    val tracks = root.getJSONArray("tracks")
    require(name.isNotEmpty() && tracks.length() <= 10000)
    val songs = List(tracks.length()) { index ->
        val row = tracks.getJSONObject(index)
        val title = row.text("title")
        require(title.isNotBlank() && title.length <= 1024)
        val clean = JSONObject()
        for (field in listOf("title", "artist", "album", "sourceTitle", "sourceArtist", "sourceAlbum", "hash", "mix"))
            clean.put(field, row.text(field).take(1024))
        clean.put("ms", row.optLong("ms").coerceAtLeast(0))
        clean.put("cover", row.text("cover").portableCover())
        row.optJSONObject("lyric")?.let { ref ->
            if (ref.text("id").isNotEmpty() || ref.text("fingerprint").matches(Regex("[a-f0-9]{64}"))) {
                val choice = JSONObject()
                for (field in listOf("id", "hash", "mix", "query", "fingerprint"))
                    choice.put(field, ref.text(field).take(256))
                clean.put("lyric", choice)
            }
        }
        Song(title, clean.text("artist"), album = clean.text("album"), ms = clean.optLong("ms"),
            cover = clean.text("cover"), local = "missing:${UUID.randomUUID()}", missingRef = clean.toString())
    }
    return PlaylistConfig(name, root.text("intro").take(1000), songs)
}

private fun String.normal() = lowercase().filterNot { it.isWhitespace() }
internal class LocalIndex(songs: List<Song>) {
    private val audio = songs.filter { it.local.isNotBlank() && !it.missing && !it.cloud }
    private val hashes = audio.filter { it.hash.isNotBlank() }.groupBy { it.hash.lowercase() }
    private val titles = audio.groupBy { it.title.normal() }

    fun find(ref: JSONObject): Song? {
        hashes[ref.text("hash").lowercase()]?.firstOrNull()?.let { return it }
        val title = ref.text("sourceTitle", "title").normal()
        val artist = ref.text("sourceArtist", "artist").normal()
        val album = ref.text("sourceAlbum", "album").normal()
        val ms = ref.optLong("ms")
        val matches = titles[title].orEmpty().filter {
            val singer = it.artist.normal()
            val unknown = setOf("", "未知歌手", "<unknown>")
            (artist in unknown || singer in unknown || singer == artist || singer == ref.text("artist").normal()) &&
                (ms <= 0 || it.ms <= 0 || kotlin.math.abs(it.ms - ms) <= 3500)
        }
        val sameAlbum = matches.filter { it.album.normal() == album && album.isNotEmpty() }
        val best = sameAlbum.ifEmpty { matches.filter { album.isEmpty() || it.album.isBlank() ||
            it.album.normal() == ref.text("album").normal() } }
        if (best.size < 2) return best.singleOrNull()
        return best.singleOrNull { it.ms == ms && ms > 0 }
    }
}

internal fun Library.markFilesMissing(ids: Set<String>) {
    if (ids.isEmpty()) return
    for (name in playlists) {
        val rows = localPlaylist(name)
        if (rows.none { it.id in ids }) continue
        changePlaylist(name, rows.map {
            if (it.id !in ids) it else Song(it.title, it.artist, album = it.album, ms = it.ms, cover = it.cover,
                local = "missing:${UUID.randomUUID()}", missingRef = portableTrack(it).toString())
        })
    }
}

internal fun Library.relinkPlaylists(available: List<Song> = local, names: List<String> = playlists) {
    if (available.isEmpty()) return
    val index by lazy { LocalIndex(available) }
    for (name in names) {
        val rows = localPlaylist(name)
        if (rows.none { it.missingRef.isNotEmpty() }) continue
        // A local file may satisfy multiple references. Keep unresolved rows for the next scan.
        val used = rows.filterNot { it.missing }.mapTo(hashSetOf()) { it.id }
        val linked = rows.map { row ->
            if (row.missingRef.isEmpty()) return@map row
            val ref = JSONObject(row.missingRef)
            val source = index.find(ref) ?: return@map row
            if (!used.add(source.id)) return@map row
            val enriched = source.copy(cover = row.cover.ifBlank { source.cover },
                artist = row.artist.ifBlank { source.artist }, album = row.album.ifBlank { source.album })
            if (row.cover.isNotEmpty() || ref.has("lyric")) rememberMatch(source, enriched)
            ref.optJSONObject("lyric")?.let {
                val chosen = prefs.getString("lyricsMode:" + source.id, null) == "selected"
                val current = prefs.getString((if (chosen) "chosenRef:" else "matchRef:") + source.id, null)
                val cached = if (chosen) chosenLyrics(source) else matchedLyrics(source)
                if (it.text("id").isEmpty() || current == null || JSONObject(current).text("id") != it.text("id") || !cached.exists()) {
                    prefs.edit().putString("restoreRef:" + source.id, it.toString())
                        .putString("lyricsMode:" + source.id, "auto")
                        .putBoolean("preferMatched:" + source.id, true).apply()
                }
            }
            enriched
        }
        if (linked != rows) changePlaylist(name, linked)
    }
}

private fun Context.readPlaylist(uri: Uri): PlaylistConfig {
    val bytes = ByteArrayOutputStream()
    contentResolver.openInputStream(uri)!!.use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (bytes.size() + count > MAX_BYTES) throw MusicError("配置文件超过 8 MB")
            bytes.write(buffer, 0, count)
        }
    }
    return parseConfig(bytes.toString("UTF-8"))
}

@Composable
internal fun ImportPlaylistButton(nav: Navigation) {
    val lib = nav.library
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !nav.importing) nav.libraryScope.launch {
            nav.importing = true
            try {
                val config = withContext(Dispatchers.IO) { context.readPlaylist(uri) }
                val audio = lib.local
                val valid = withContext(Dispatchers.IO) {
                    val index = LocalIndex(audio)
                    config.rows.mapNotNull { index.find(JSONObject(it.missingRef)) }.distinctBy { it.id }.filter {
                        ensureActive()
                        runCatching { context.contentResolver.openFileDescriptor(Uri.parse(it.local), "r")?.use { true } }
                            .getOrNull() == true
                    }
                }
                var name = config.name
                var suffix = 2
                while (name in lib.playlists) name = config.name.take(32) + " (${suffix++})"
                lib.changePlaylist(name, config.rows)
                lib.editLocalPlaylist(name, name, config.intro, null)
                lib.relinkPlaylists(valid, listOf(name))
                val rows = lib.localPlaylist(name)
                val missing = rows.count { it.missing }
                nav.p.message = "已导入 ${rows.size} 首，缺少 $missing 首本地音源"
                nav.go(name, "playlistLocal", name)
                nav.lyricRevision++
                // Keep the list usable while resolving the saved versions. Offline failures retry on playback.
                val waiting = rows.filter { !it.missing && lib.prefs.contains("restoreRef:" + it.id) }
                if (waiting.isNotEmpty()) nav.libraryScope.launch(Dispatchers.IO) {
                    for (song in waiting) {
                        ensureActive()
                        try { lib.restoreLyrics(song) } catch (_: Exception) { ensureActive() }
                    }
                }
            } catch (e: Exception) {
                ensureActive()
                nav.p.message = if (e is MusicError) e.readable() else "无法导入，请选择 EchoMusic 导出的 TXT 歌单"
            } finally { nav.importing = false }
        }
    }
    Pill("导入", active = true) {
        if (!nav.importing) picker.launch(arrayOf("text/plain", "application/octet-stream", "application/json"))
        else nav.p.message = "请等待当前导入完成"
    }
}

@Composable
internal fun rememberExportPlaylist(nav: Navigation, name: String): () -> Unit {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) nav.libraryScope.launch {
            try {
                val lib = nav.library
                val songs = lib.localPlaylist(name)
                withContext(Dispatchers.IO) {
                    val data = lib.exportConfig(name, songs)
                    context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(data) }
                }
                nav.p.message = "已导出 ${songs.size} 首歌曲的配置"
            } catch (e: Exception) {
                ensureActive()
                nav.p.message = if (e is MusicError) e.readable() else "无法写入配置文件，请更换保存位置"
            }
        }
    }
    return { picker.launch(name.replace('/', '_') + ".txt") }
}
