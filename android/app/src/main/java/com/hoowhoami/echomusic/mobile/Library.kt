package com.hoowhoami.echomusic.mobile

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.*
import java.io.File
import java.security.KeyStore
import java.util.*
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private object Account {
    private const val alias = "echo.account"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let {
            return it
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                        alias,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    fun seal(data: String): String =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key())
            Base64.getEncoder().encodeToString(iv + doFinal(data.toByteArray()))
        }

    fun open(data: String): JSONObject =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            val bytes = Base64.getDecoder().decode(data)
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            JSONObject(String(doFinal(bytes, 12, bytes.size - 12)))
        }
}

class Library(
    private val context: Context,
    client: KuGou? = null,
    private val lyricDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val prefs = context.getSharedPreferences("echo", Context.MODE_PRIVATE)
    var nextSmsAt = 0L
    private val installation =
        prefs.getString("install", null)
            ?: UUID.randomUUID().toString().replace("-", "").also {
                prefs.edit().putString("install", it).apply()
            }

    @Volatile
    private var account =
        runCatching { prefs.getString("account", null)?.let(Account::open) }.getOrNull()
    val api =
        client
            ?: KuGou(
                { context.assets.open("music-api.js").bufferedReader().use { it.readText() } },
                installation,
                { account ?: JSONObject() },
            )
    internal val matchChanges = mutableStateMapOf<String, Int>()
    internal val metadata = SongMetadata(api)
    var shelf by mutableStateOf(AccountShelf(account?.text("userid").orEmpty(), prefs))
        internal set

    var username by mutableStateOf(account?.text("nickname").orEmpty())
    var avatar by mutableStateOf(account?.text("pic").orEmpty())
    val signedIn
        get() = username.isNotBlank()

    suspend fun login(data: JSONObject) {
        val name = data.text("nickname", "username").ifBlank { "酷狗用户" }
        val user =
            obj(
                "token" to data.text("token"),
                "userid" to data.text("userid"),
                "nickname" to name,
                "pic" to data.text("pic", "avatar").cover(),
            )
        if (user.text("token").isBlank() || (user.text("userid").toLongOrNull() ?: 0L) <= 0L)
            throw MusicError("登录信息不完整，请重新登录")
        val sealed = withContext(Dispatchers.IO) { Account.seal(user.toString()) }
        prefs.edit().putString("account", sealed).apply()
        account = user
        shelf = AccountShelf(user.text("userid"), prefs)
        username = name
        avatar = user.text("pic")
    }

    fun logout(): Boolean {
        val removed = prefs.edit().remove("account").commit()
        account = null
        shelf = AccountShelf("")
        username = ""
        avatar = ""
        return removed
    }

    var theme by mutableIntStateOf(prefs.getInt("theme", 0))
    var accent by mutableIntStateOf(prefs.getInt("accent", 1))
    var hideDefault by mutableStateOf(prefs.getBoolean("hideDefault", false))
    var simultaneous by mutableStateOf(prefs.getBoolean("simultaneous", false))
    val displayedLists get() = if (!hideDefault) shelf.lists else shelf.lists.filterNot {
        it.group == ShelfGroup.OWN && it.entry.title == "默认收藏" && !it.likedList
    }
    var downloadTree by mutableStateOf(prefs.getString("downloadTree", null))
        private set

    fun setDownloadLocation(tree: Uri?) {
        if (tree != null) context.contentResolver.takePersistableUriPermission(
            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        downloadTree = tree?.toString()
        prefs.edit().putString("downloadTree", downloadTree).apply()
    }

    fun addDownload(song: Song, uri: Uri) {
        val track = song.copy(local = uri.toString(), cloud = false, file = "", vip = false)
        local = (listOf(track) + local).distinctBy { it.id }
        save("local", local)
        relinkPlaylists(listOf(track))
    }
    var playbackFallback by mutableStateOf(if (prefs.getString("playbackFallback", "auto") == "off") "off" else "auto")
    var viper by mutableStateOf(prefs.getBoolean("viper", false))
    var downloadFallback by mutableStateOf(prefs.getString("downloadFallback", "auto") ?: "auto")
    var downloadQuality by mutableStateOf(prefs.getString("downloadQuality", "128") ?: "128")
    var quality by mutableStateOf(prefs.getString("quality", "128") ?: "128")
    var translation by mutableStateOf(prefs.getBoolean("translation", true))
    var roma by mutableStateOf(prefs.getBoolean("roma", false))
    internal val fonts by lazy { LyricFonts(context) }
    var appleMusicLyrics by mutableStateOf(prefs.getBoolean("appleMusicLyrics", false))
    var lyricSize by mutableIntStateOf(prefs.getInt("lyricSize", 25).coerceIn(16, 34))
    var translationSize by mutableIntStateOf(prefs.getInt("translationSize", 16).coerceIn(12, 30))
    internal var lyricAlignment by mutableStateOf(
        LyricAlignment.entries.find { it.name == prefs.getString("lyricAlignment", null) } ?: LyricAlignment.CENTER
    )
    var coverLyrics by mutableStateOf(prefs.getBoolean("coverLyrics", true))
    var coverLyricSize by mutableIntStateOf(prefs.getInt("coverLyricSize", 16).coerceIn(12, 28))
    var insertSingle by mutableStateOf(prefs.getBoolean("insertSingle", false))
    var history by mutableStateOf(load("history"))
    var local by mutableStateOf(load("local"))
    var searches by mutableStateOf(strings("searches"))
    var playlists by mutableStateOf(strings("playlists"))
    var revision by mutableIntStateOf(0)

    private fun strings(key: String): List<String> {
        val list = JSONArray(prefs.getString(key, "[]"))
        return List(list.length()) { list.getString(it) }
    }

    fun saveSettings() {
        prefs
            .edit()
            .putInt("theme", theme)
            .putBoolean("insertSingle", insertSingle)
            .putInt("accent", accent)
            .putString("quality", quality)
            .putBoolean("hideDefault", hideDefault)
            .putBoolean("simultaneous", simultaneous)
            .putString("downloadQuality", downloadQuality)
            .putString("playbackFallback", playbackFallback)
            .putBoolean("viper", viper)
            .putString("downloadFallback", downloadFallback)
            .putBoolean("translation", translation)
            .putBoolean("roma", roma)
            .putBoolean("appleMusicLyrics", appleMusicLyrics)
            .putInt("lyricSize", lyricSize)
            .putInt("translationSize", translationSize)
            .putString("lyricAlignment", lyricAlignment.name)
            .putBoolean("coverLyrics", coverLyrics)
            .putInt("coverLyricSize", coverLyricSize)
            .apply()
    }

    fun load(key: String) = decodeSongs(prefs.getString(key, "[]"))

    private val localLists = mutableMapOf<String, List<Song>>()
    fun localPlaylist(name: String) = localLists.getOrPut(name) { load("list:$name") }

    fun save(key: String, list: List<Song>) = prefs.edit().putString(key, list.encode()).apply()

    fun record(song: Song) {
        history = (listOf(song) + history.filterNot { it.id == song.id }).take(300)
        save("history", history)
    }

    fun search(term: String) {
        searches =
            if (term.isBlank()) emptyList() else (listOf(term) + searches).distinct().take(12)
        prefs.edit().putString("searches", JSONArray(searches).toString()).apply()
    }

    fun playlistCover(name: String) = prefs.getString("listCover:$name", null)
        ?: localPlaylist(name).firstOrNull()?.cover.orEmpty()

    fun playlistIntro(name: String) = prefs.getString("listIntro:$name", "").orEmpty()

    private fun discardCover(uri: String?) {
        val name = uri?.substringAfterLast('/') ?: return
        val file = File(context.filesDir, name)
        if (name.startsWith("playlist-") && Uri.fromFile(file).toString() == uri) file.delete()
    }

    fun editLocalPlaylist(old: String, name: String, intro: String, cover: String?) {
        require(old in playlists && name.isNotBlank() && (old == name || name !in playlists))
        val previous = prefs.getString("listCover:$old", null)
        val edit = prefs.edit()
        if (old != name) {
            val songs = localPlaylist(old)
            localLists.remove(old)
            localLists[name] = songs
            playlists = playlists.map { if (it == old) name else it }
            edit.putString("playlists", JSONArray(playlists).toString())
                .remove("list:$old").putString("list:$name", songs.encode())
                .remove("listIntro:$old").remove("listCover:$old")
            for (prefix in listOf("resume:playlistLocal:", "sort:playlistLocal:")) {
                edit.putString(prefix + name, prefs.getString(prefix + old, null)).remove(prefix + old)
            }
        }
        edit.putString("listIntro:$name", intro).putString("listCover:$name", cover ?: previous).apply()
        if (cover != null && cover != previous) discardCover(previous)
        revision++
    }

    fun changePlaylist(name: String, songs: List<Song>?) {
        if (songs == null) {
            discardCover(prefs.getString("listCover:$name", null))
            prefs.edit().remove("listIntro:$name").remove("listCover:$name")
                .remove("sort:playlistLocal:$name").remove("resume:playlistLocal:$name").apply()
        }
        if (songs == null) localLists.remove(name) else localLists[name] = songs
        playlists = if (songs == null) playlists - name else (playlists + name).distinct()
        prefs
            .edit()
            .putString("playlists", JSONArray(playlists).toString())
            .putString("list:$name", songs?.encode())
            .apply()
        revision++
    }

    fun add(name: String, s: Song) =
        changePlaylist(name, (listOf(s) + localPlaylist(name)).distinctBy { it.id })

    internal fun readAudioTags(uri: Uri): Song {
        val name =
            context.contentResolver
                .query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?: "本地音乐"
        val m = MediaMetadataRetriever()
        try {
            m.setDataSource(context, uri)
            fun tag(k: Int) = m.extractMetadata(k).orEmpty()
            val image = runCatching { m.embeddedPicture }.getOrNull()
            val cover =
                if (image != null && image.size < 6_000_000) {
                    val f =
                        File(
                            context.filesDir,
                            "cover-" +
                                UUID.nameUUIDFromBytes(
                                    uri.toString().toByteArray()
                                ),
                        )
                    f.writeBytes(image)
                    Uri.fromFile(f).toString()
                } else ""
            val stem = name.substringBeforeLast('.')
            return Song(
                tag(MediaMetadataRetriever.METADATA_KEY_TITLE).ifBlank {
                    stem.substringAfter(" - ")
                },
                tag(MediaMetadataRetriever.METADATA_KEY_ARTIST).ifEmpty {
                    stem.substringBefore(" - ", "未知歌手")
                },
                album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                cover = cover,
                ms =
                    tag(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        .toLongOrNull() ?: 0,
                local = uri.toString(),
                year = releaseYear(tag(MediaMetadataRetriever.METADATA_KEY_YEAR)),
            )
        } finally {
            m.release()
        }
    }

    suspend fun import(uris: List<Uri>, persist: Boolean = true): List<Song> {
        val songs =
            withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    ensureActive()
                    runCatching {
                            if (persist) try {
                                context.contentResolver.takePersistableUriPermission(uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                            } catch (_: SecurityException) {
                                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            readAudioTags(uri)
                        }
                        .getOrNull()
                }
            }
        local = (local.filter { it.downloadedLevel.isNotBlank() } + songs + local).distinctBy { it.id }
        save("local", local)
        relinkPlaylists(songs)
        return songs
    }

    fun lyricsFile(s: Song) =
        File(context.filesDir, "lyrics-" + UUID.nameUUIDFromBytes(s.id.toByteArray()))

    fun chosenLyrics(s: Song) = File(context.filesDir, lyricsFile(s).name + ".chosen")

    suspend fun loadLyrics(s: Song) =
        withContext(lyricDispatcher) {
            val f = lyricsFile(s)
            val source =
                when {
                    prefs.getString("lyricsMode:" + s.id, "") == "selected" && chosenLyrics(s).exists() -> chosenLyrics(s).readText()
                    prefs.getString("lyricsMode:" + s.id, "") != "auto" && f.exists() -> f.readText()
                    s.cloud || s.local.isNotBlank() -> {
                        val matched = matchedLyrics(s)
                        val preferMatched = matched.exists() && prefs.getBoolean("preferMatched:" + s.id, false)
                        val embedded = if (!preferMatched && s.local.isNotBlank() && prefs.getString("lyricsMode:" + s.id, "") != "auto")
                            runCatching { context.contentResolver.openInputStream(Uri.parse(s.local))?.use(::embeddedLyrics) }.getOrNull()
                        else null
                        val restoring = prefs.contains("restoreRef:" + s.id)
                        val restored = if (restoring) try {
                            restoreLyrics(s)
                        } catch (_: Exception) {
                            ensureActive()
                            null
                        } else null
                        if (restoring && restored == null && prefs.contains("restoreRef:" + s.id)) ""
                        else restored ?: embedded ?: matched.takeIf { it.exists() }?.readText() ?: run {
                            if (prefs.getBoolean("unmatched:" + s.id, false) || prefs.contains("pending:" + s.id)) ""
                            else if (s.hash.isNotEmpty()) api.lyricChoices(s).singleOrNull()?.let { api.fetchLyric(it) }.orEmpty()
                            else ""
                        }
                    }
                    s.hash.isNotEmpty() -> api.lyric(s)
                    else -> ""
                }
            val lines = Lyrics.parse(source)
            val pattern = prefs.getString("lyricFilter", "").orEmpty()
            if (pattern.isEmpty()) lines else {
                val regex = com.google.re2j.Pattern.compile(pattern)
                lines.filterNot { regex.matcher(it.text).find() }
            }
        }
}

// Each login gets its own shelf. A late result can only update the old, detached shelf.
class AccountShelf(val owner: String, private val preferences: android.content.SharedPreferences? = null) {
    // The rewards endpoint may omit active products. Only a full lookup can revoke them.
    var accountTerms by mutableStateOf(emptyList<VipTerm>())
        private set
    var terms by mutableStateOf(emptyList<VipTerm>())
        private set
    var vipLoading by mutableStateOf(false)
        private set
    var vipFailed by mutableStateOf(false)
        private set
    var now by mutableLongStateOf(System.currentTimeMillis())
    suspend fun refreshVip(api: KuGou, concept: Boolean = false) {
        if (owner.isBlank() || vipLoading) return
        vipLoading = true
        try {
            val fresh = api.call(if (concept) "youth_union_vip" else "user_vip_detail").vipTerms()
            val checkedAt = System.currentTimeMillis()
            // Some responses omit lapsed products. Only carry over a known end
            // time from this account, never a cached active entitlement.
            val previousEnds = Membership.entries.mapNotNull { type ->
                val key = "vipEnd.$owner.${type.name}"
                val current = fresh.filter { it.type == type }.maxByOrNull { it.expires ?: Long.MAX_VALUE }
                if (current != null) {
                    preferences?.edit()?.putLong(key, current.expires ?: 0L)?.apply()
                    return@mapNotNull null
                }
                val end = preferences?.getLong(key, 0L) ?: 0L
                if (end !in 1..checkedAt) return@mapNotNull null
                VipTerm(type, "", vipDate(end.toString()), end, false)
            }
            terms = fresh + previousEnds
            if (!concept) accountTerms = terms
            vipFailed = false
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            vipFailed = true
        } finally {
            now = System.currentTimeMillis()
            vipLoading = false
        }
    }

    var lists by mutableStateOf<List<AccountList>>(emptyList())
        private set

    var loading by mutableStateOf(false)
        private set

    var error by mutableStateOf("")
        private set

    var revision by mutableIntStateOf(0)
        private set

    private val removed = mutableSetOf<Long>()

    fun applyLists(result: List<AccountList>) {
        removed.retainAll(result.map { it.accountId }.toSet())
        lists = result.filterNot { it.accountId in removed }
    }

    fun forget(list: AccountList) {
        removed.add(list.accountId)
        lists = lists.filterNot { it.accountId == list.accountId }
    }

    fun refresh() {
        revision++
    }

    suspend fun load(api: KuGou) {
        if (owner.isBlank()) return
        loading = true
        error = ""
        try {
            val result = api.accountPlaylists(owner)
            currentCoroutineContext().ensureActive()
            applyLists(result)
        } catch (ex: Exception) {
            currentCoroutineContext().ensureActive()
            error = ex.readable()
        } finally {
            loading = false
        }
    }
}
