package com.hoowhoami.echomusic.mobile

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

const val ACCELERATOR = "github-accelerator"
const val MIRROR_INDEX = "https://raw.githubusercontent.com/T-T2333/github-accelerator/HEAD/mirrors.generated.json"
data class Mirror(val base: String, val region: String)

fun mirrorList(items: JSONArray?): List<Mirror> =
    items.objects().mapNotNull { row ->
        val url = row.text("base").toHttpUrlOrNull() ?: return@mapNotNull null
        if (!url.isHttps || url.port != 443 || url.query != null || url.fragment != null ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.encodedPath != "/" ||
            !url.host.matches(Regex("[a-z0-9.-]+[.][a-z]{2,}")) ||
            url.host.endsWith(".local") || url.host.endsWith(".localhost")) return@mapNotNull null
        Mirror("https://" + url.host, row.text("region").take(24))
    }.distinctBy { it.base }.take(48)

fun githubRoute(target: String, mirror: Mirror?): String {
    if (mirror == null) return target
    val url = target.toHttpUrlOrNull() ?: return target
    if (!url.isHttps || url.port != 443 || url.query != null || url.fragment != null ||
        url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.host !in setOf("github.com", "raw.githubusercontent.com", "codeload.github.com")) return target
    return mirror.base + "/" + url
}

// Never share app cookies with a mirror. A valid result must be an actual catalog,
// not a landing page, login screen or rate limit response.
object MirrorNetwork {
    private val client = OkHttpClient.Builder().followRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(7, TimeUnit.SECONDS).build()

    private suspend fun read(url: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use {
            require(it.isSuccessful)
            val body = requireNotNull(it.body)
            require(!body.source().request(262145))
            body.string()
        }
    }

    suspend fun refresh(): String {
        val raw = read(MIRROR_INDEX)
        require(mirrorList(JSONObject(raw).optJSONArray("mirrors")).isNotEmpty())
        return raw
    }

    suspend fun measure(mirror: Mirror): Long {
        val start = System.nanoTime()
        val index = parseIndex(read(githubRoute(OFFICIAL_INDEX, mirror)))
        require(index.any { it.text("id") == ACCELERATOR })
        return ((System.nanoTime() - start) / 1000000L).coerceAtLeast(1L)
    }
}

internal suspend fun <T> viaMirror(url: String, mirror: Mirror?, fetch: suspend (String) -> T): T {
    val route = githubRoute(url, mirror)
    if (route != url) {
        try {
            return fetch(route)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
        }
    }
    return fetch(url)
}
