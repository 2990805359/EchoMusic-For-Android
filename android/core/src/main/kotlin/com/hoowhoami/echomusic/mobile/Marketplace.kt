package com.hoowhoami.echomusic.mobile

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

const val OFFICIAL_INDEX = "https://raw.githubusercontent.com/hoowhoami/EchoMusicPlugins/main/echo-plugins.json"

private fun checkedUrl(input: String): HttpUrl {
    val u = input.toHttpUrlOrNull() ?: throw MusicError("请输入有效的 HTTPS 地址")
    if (!u.isHttps || u.username.isNotEmpty() || u.password.isNotEmpty() || u.fragment != null)
        throw MusicError("仅支持不含账号密码的 HTTPS 地址")
    return u
}

fun sourceIndex(input: String): String {
    val text = input.trim().trimEnd('/')
    val url = checkedUrl(if (text.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) "https://github.com/$text" else text)
    if (url.host == "github.com") {
        val parts = url.pathSegments
        if (parts.size < 2 || parts.size > 2 && (parts[2] !in listOf("tree","blob") || parts.size < 4))
            throw MusicError("请填写仓库主页或分支目录")
        val path = parts.drop(4).toMutableList()
        if (path.lastOrNull()?.endsWith(".json") != true) path += "echo-plugins.json"
        return HttpUrl.Builder().scheme("https").host("raw.githubusercontent.com")
            .addPathSegment(parts[0]).addPathSegment(parts[1].removeSuffix(".git"))
            .addPathSegment(parts.getOrNull(3) ?: "HEAD").apply { path.forEach { addPathSegment(it) } }.build().toString()
    }
    if (!url.encodedPath.endsWith(".json", true)) throw MusicError("请填写 GitHub 仓库或 HTTPS 索引 JSON 地址")
    return url.toString()
}

private fun under(base: String, relative: String): String {
    val path = relative.removePrefix("./")
    require(path.isNotBlank() && path.split('/').none { it in listOf("", ".", "..") } &&
        path.none { it in "\\:?#%" })
    val root = checkedUrl(base)
    val result = requireNotNull(root.resolve(path))
    require(result.host == root.host)
    return result.toString()
}

fun pluginManifest(source: String, item: JSONObject): String {
    val base = item.text("repo").takeIf { it.isNotEmpty() }?.let(::sourceIndex) ?: source
    val folder = item.text("packagePath","path").removePrefix("./").trimEnd('/')
    return under(base, if (folder.isEmpty() || folder == ".") "manifest.json" else "$folder/manifest.json")
}

fun parseIndex(raw: String): List<JSONObject> {
    val items = JSONObject(raw).getJSONArray("plugins").objects()
    val valid = items.filter { it.text("id").matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) }
        .distinctBy { it.text("id") }.take(500)
    if (valid.isEmpty()) throw MusicError("未找到含有效插件 ID 的 plugins 列表")
    return valid
}

object Marketplace {
    private val http = OkHttpClient.Builder().followSslRedirects(false)
        .callTimeout(35, TimeUnit.SECONDS).build()

    private suspend fun get(url: String, limit: Int, onBytes: (Int,Long) -> Unit): ByteArray =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(checkedUrl(url)).build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw MusicError("下载失败（HTTP ${response.code}）")
                val body = response.body ?: throw MusicError("下载内容为空")
                val size = body.contentLength()
                val buffer = ByteArray(8192)
                val output = ByteArrayOutputStream()
                val stream = body.byteStream()
                while (true) {
                    ensureActive()
                    val n = stream.read(buffer)
                    if (n < 0) break
                    if (size > limit || output.size() + n > limit) throw MusicError("文件过大，超出安卓插件限制")
                    output.write(buffer, 0, n)
                    onBytes(output.size(), size)
                }
                output.toByteArray()
            }
        }

    suspend fun index(url: String, mirror: Mirror? = null): String = viaMirror(url, mirror) { link ->
        String(get(link, 1048576) { _,_ -> }, Charsets.UTF_8).also { parseIndex(it) }
    }
    suspend fun repository(source: String, mirror: Mirror?): List<JSONObject> {
        if (!source.endsWith("/manifest.json")) {
            try {
                return parseIndex(index(source, mirror))
            } catch (e: MusicError) {
                if (!source.endsWith("/echo-plugins.json") || !e.message.orEmpty().contains("404")) throw e
            }
        }
        return viaMirror(pluginManifest(source, JSONObject()), mirror) { link ->
            val manifest = JSONObject(String(get(link, 65536) { _,_ -> }, Charsets.UTF_8))
            listOf(obj("id" to manifest.getString("id"), "name" to manifest.text("name")))
        }
    }

    suspend fun metadata(source: String, record: JSONObject, mirror: Mirror? = null): JSONObject =
        viaMirror(pluginManifest(source, record), mirror) { link ->
            val manifest = JSONObject(String(get(link, 65536) { _,_ -> }, Charsets.UTF_8))
            require(manifest.text("id") == record.text("id"))
            manifest
        }

    suspend fun download(source: String, record: JSONObject, manifest: JSONObject?,
        fetch: suspend (String, Int, (Int, Long) -> Unit) -> ByteArray = ::get,
        mirror: Mirror? = null,
        onBytes: (Int,Long) -> Unit): Extension =
        withContext(Dispatchers.IO) {
            val id = record.text("id")
            val zip = record.text("downloadUrl").ifBlank { manifest?.text("downloadUrl").orEmpty() }
            val checksum = record.text("sha256","checksum").ifBlank { manifest?.text("sha256","checksum").orEmpty() }
            fun validate(pkg: Extension): Extension {
                if (pkg.id != id) throw MusicError("下载内容与插件 ID 不符")
                if (!pkg.code.contains("activate") || Regex("""(?m)^\s*import\s+(?:[^;]*?\s+from\s+)?['"]""").containsMatchIn(pkg.code))
                    throw MusicError("此插件依赖桌面环境或其他模块，暂不能在安卓运行")
                return pkg
            }
            if (zip.isNotEmpty()) {
                val base = if (record.text("downloadUrl").isNotEmpty()) source else pluginManifest(source, record)
                val link = checkedUrl(base).resolve(zip)?.toString() ?: throw MusicError("安装包地址无效")
                checkedUrl(link)
                viaMirror(link, mirror) { route ->
                    val bytes = fetch(route, 1048576, onBytes)
                    if (checksum.isNotBlank()) {
                        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                        if (!actual.equals(checksum.substringAfter(':'), true)) throw MusicError("安装包校验失败")
                    }
                    validate(Extension.readZip(bytes.inputStream()))
                }
            } else {
                val info = manifest ?: throw MusicError("未获取插件清单，请刷新后重试")
                if (checksum.isNotEmpty()) throw MusicError("此项目需要可校验的 ZIP 下载地址")
                val main = info.text("main")
                if (!main.endsWith(".js") && !main.endsWith(".mjs")) throw MusicError("缺少安卓支持的 JS 入口")
                viaMirror(under(pluginManifest(source, record), main), mirror) { route ->
                    val bytes = fetch(route, 131072, onBytes)
                    validate(Extension.parse(info, String(bytes, Charsets.UTF_8)))
                }
            }
        }
}
