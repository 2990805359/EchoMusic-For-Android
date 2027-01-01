package com.hoowhoami.echomusic.mobile

import com.dokar.quickjs.binding.function
import com.dokar.quickjs.quickJs
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class MusicError(message: String, val code: Int = 0, val challenge: Boolean = false, val rights: Boolean = false) :
    IOException(message)

fun obj(vararg pairs: Pair<String, Any?>) =
    JSONObject().apply { pairs.forEach { put(it.first, it.second) } }

fun JSONObject.text(vararg keys: String): String {
    keys.forEach { key ->
        val v = opt(key)
        if (v is String || v is Number) {
            val s = v.toString().trim()
            if (s.isNotEmpty() && s != "null") return s
        }
    }
    return ""
}

fun JSONObject.child(key: String) = optJSONObject(key) ?: JSONObject()

fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }

// Use ASCII JSON at the JNI boundary, including surrogate pairs and embedded NULs.
internal fun String.wire(): String =
    buildString(length) {
        for (c in this@wire) {
            if (c.code < 128) append(c)
            else append("\\u").append(c.code.toString(16).padStart(4, '0'))
        }
    }

open class KuGou(
    private val asset: () -> String,
    private val installation: String,
    private val profile: () -> JSONObject,
    private val transport: (JSONObject) -> JSONObject = ::request,
) {
    companion object {
        private val client =
            OkHttpClient.Builder().callTimeout(16, TimeUnit.SECONDS).followRedirects(false).build()
        private val smsClient = client.newBuilder().retryOnConnectionFailure(false).build()
        private val random = SecureRandom()

        fun request(options: JSONObject): JSONObject = send(options, null)

        internal fun send(options: JSONObject, chunk: ByteArray?): JSONObject {
            if (options.optBoolean("socialQr")) return socialRequest(options)
            val url =
                (options.getString("baseURL").trimEnd('/').replaceFirst("http://", "https://") +
                        options.getString("url"))
                    .toHttpUrl()
            require(url.isHttps && url.host.endsWith(".kugou.com") && url.port == 443)
            val target = url.newBuilder()
            val args = options.child("params")
            args.keys().forEach { key ->
                if (!args.isNull(key)) target.addQueryParameter(key, args.get(key).toString())
            }
            val builder = Request.Builder().url(target.build())
            val headers = options.child("headers")
            headers.keys().forEach { key ->
                if (!headers.isNull(key)) builder.header(key, headers.get(key).toString())
            }
            if (options.optString("method").equals("POST", true)) {
                val raw = options.opt("data")
                val body =
                    chunk ?: if (raw is JSONObject && raw.optString("type") == "Buffer") {
                        val data = raw.getJSONArray("data")
                        ByteArray(data.length()) { data.getInt(it).toByte() }
                    } else (raw?.toString() ?: "").toByteArray()
                builder.post(
                    body.toRequestBody(
                        headers
                            .text("Content-Type", "content-type")
                            .ifEmpty { "application/json" }
                            .toMediaType()
                    )
                )
            }
            val apiClient = when {
                url.encodedPath == "/v7/send_mobile_code" -> smsClient
                url.encodedPath.startsWith("/youth/") && options.has("rewardTimeout") -> {
                    val seconds = options.getLong("rewardTimeout").coerceIn(5, 60)
                    client.newBuilder().callTimeout(seconds, TimeUnit.SECONDS)
                        .readTimeout(seconds, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
                }
                else -> client
            }
            return apiClient.newCall(builder.build()).execute().use { res ->
                if (!res.isSuccessful) throw MusicError("酷狗服务暂不可用（${res.code}）")
                if (res.header("ssa-code") != null)
                    throw MusicError("请在酷狗客户端完成安全验证", challenge = true)
                val body = res.body ?: throw MusicError("酷狗响应为空")
                if (body.source().request(8_388_609)) throw MusicError("响应过大")
                val out = obj("headers" to JSONObject())
                if (options.optString("responseType") == "arraybuffer")
                    out.put("binary", Base64.getEncoder().encodeToString(body.bytes()))
                else {
                    val data = body.string().trim()
                    if (!data.startsWith("{") && !data.startsWith("["))
                        throw MusicError("酷狗返回了非预期内容")
                    out.put("data", if (data.startsWith("[")) JSONArray(data) else JSONObject(data))
                }
            }
        }
    }

    private val compiled by lazy { quickJs(Dispatchers.IO) { compile(asset(), "music-api.js") } }
    private val slots = Semaphore(3)

    // All calls use the packaged, read-only API code. Request and response data
    // cross the boundary as JSON, never as dynamically evaluated JavaScript.
    var trace: ((String) -> Unit)? = null
    open suspend fun call(module: String, args: JSONObject = JSONObject()): JSONObject {
        val log = trace ?: return execute(module, args, transport)
        val start = System.nanoTime()
        log("请求 $module page=${args.optInt("page")} size=${args.optInt("pagesize")}")
        try {
            return execute(module, args, transport).also {
                log("响应 $module status=${it.optInt("status", -1)} code=${it.optInt("error_code")} 耗时=${(System.nanoTime()-start)/1000000}ms")
            }
        } catch (e: Exception) {
            log("异常 $module ${e.javaClass.simpleName} code=${(e as? MusicError)?.code} 耗时=${(System.nanoTime()-start)/1000000}ms")
            throw e
        }
    }

    internal suspend fun execute(module: String, args: JSONObject, exchange: (JSONObject) -> JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            slots.withPermit {
                val payload =
                    obj(
                            "module" to module,
                            "args" to args,
                            "installation" to installation,
                            "profile" to
                                if (module.startsWith("login_") || module == "captcha_sent")
                                    JSONObject()
                                else profile(),
                        )
                        .toString()
                val job = currentCoroutineContext()
                val code = compiled
                var failure: MusicError? = null
                val result =
                    withTimeout(when {
                        module == "user_cloud_upload" -> 900_000L
                        module.startsWith("youth_") -> args.optLong("rewardTimeout", 20).coerceIn(5, 60) * 1000 + 5000
                        else -> 35_000L
                    }) {
                        quickJs {
                            memoryLimit = 64L * 1024 * 1024
                            function<String>("input") { payload.wire() }
                            function<Int, String>("randomHex") { n ->
                                ByteArray(n.coerceIn(1, 65536))
                                    .also { random.nextBytes(it) }
                                    .joinToString("") {
                                        (it.toInt() and 255).toString(16).padStart(2, '0')
                                    }
                            }
                            function<String>("resolveUrl") { (base, path) ->
                                base.toString().toHttpUrl().resolve(path.toString())?.toString().orEmpty()
                            }
                            function<String, String>("http") { raw ->
                                try {
                                    job.ensureActive()
                                    val options = JSONObject(raw)
                                    if (options.optString("url").startsWith("https://") &&
                                        module in setOf("login_qq_qr_create", "login_qq_qr_check", "login_wx_check")) {
                                        options.put("socialQr", true)
                                    }
                                    if (module.startsWith("youth_") && args.has("rewardTimeout"))
                                        options.put("rewardTimeout", args.getInt("rewardTimeout"))
                                    exchange(options).toString().wire()
                                } catch (e: Exception) {
                                    // Only a fixed description crosses into the UI. Never include a
                                    // URL or request body.
                                    failure =
                                        when (e) {
                                            is MusicError ->
                                                if (e.message?.contains("安全验证") == true)
                                                    MusicError("请在酷狗客户端完成安全验证", challenge = true)
                                                else e
                                            else -> MusicError(networkIssue(e))
                                        }
                                    obj("error" to "Network request failed").toString()
                                }
                            }
                            evaluate<Any?>(code)
                            evaluate<String>("ascii(await invoke())")
                        }
                    }
                val answer = JSONObject(result)
                failure?.let {
                    if (module == "captcha_sent")
                        throw MusicError("获取验证码 · " + it.message, it.code, it.challenge)
                    throw it
                }
                if (answer.has("error")) {
                    val errorCode = answer.optInt("code")
                    val detail =
                        when (errorCode) {
                            20017,
                            20018 -> "登录已失效，请重新登录"
                            20021 -> "验证码错误，请检查后重新输入"
                            20028,
                            34139 -> "请在酷狗客户端完成安全验证"
                            30799 -> "今日短信已达上限，请明天重试"
                            else -> answer.getString("error")
                        }
                    throw MusicError(
                        detail,
                        errorCode,
                        answer.optBoolean("challenge") || errorCode in setOf(20028, 34139),
                    )
                }
                answer.optJSONObject("body") ?: obj("data" to answer.opt("body"))
            }
        }
}

fun networkIssue(e: Throwable): String =
    when (e) {
        is java.net.UnknownHostException -> "域名解析失败"
        is javax.net.ssl.SSLException -> "HTTPS 安全连接失败"
        is java.net.SocketTimeoutException,
        is java.io.InterruptedIOException -> "连接超时"
        is java.net.ConnectException -> "无法连接服务器"
        is java.net.SocketException -> "连接中断"
        is org.json.JSONException -> "酷狗响应格式异常"
        else -> "网络请求失败"
    }
