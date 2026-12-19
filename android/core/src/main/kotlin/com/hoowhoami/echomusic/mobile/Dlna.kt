package com.hoowhoami.echomusic.mobile

import java.io.ByteArrayOutputStream
import java.net.*
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.buffer
import okio.source
import org.w3c.dom.Element

data class Renderer(val name: String, val endpoint: HttpUrl, val service: String)

object Dlna {
    private const val TYPE = "urn:schemas-upnp-org:service:AVTransport:"
    private const val LIMIT = 262144

    internal fun local(url: HttpUrl, peer: InetAddress): Boolean =
        peer is Inet4Address && peer.isSiteLocalAddress && peer.hostAddress == url.host &&
            url.scheme == "http" && url.username.isBlank() && url.password.isBlank()

    internal fun parse(location: HttpUrl, xml: String): Renderer? {
        if (xml.contains("<!DOCTYPE", true)) return null
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(xml.byteInputStream())
        fun Element.field(name: String) = getElementsByTagNameNS("*", name).item(0)?.textContent?.trim().orEmpty()
        val root = doc.documentElement
        val base = root.field("URLBase").toHttpUrlOrNull() ?: location
        val services = root.getElementsByTagNameNS("*", "service")
        for (i in 0 until services.length) {
            val service = services.item(i) as Element
            val type = service.field("serviceType")
            if (type !in listOf(TYPE + 1, TYPE + 2, TYPE + 3)) continue
            val path = service.field("controlURL")
            if (path.isBlank()) continue
            val endpoint = base.resolve(path) ?: continue
            if (endpoint.host != location.host || endpoint.scheme != "http" || endpoint.username.isNotEmpty() ||
                endpoint.password.isNotEmpty()) continue
            return Renderer(root.field("friendlyName").take(64).ifBlank { location.host }, endpoint, type)
        }
        return null
    }

    // UPnP control is local HTTP. Accept only the responding private IPv4 address,
    // reject redirects, and leave Android's global cleartext policy unchanged.
    private fun exchange(url: HttpUrl, action: String = "", body: String = ""): String {
        require(url.host.matches(Regex("[0-9.]+")))
        val address = InetAddress.getByName(url.host)
        require(local(url, address))
        val bytes = body.toByteArray()
        val path = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        return Socket().use { socket ->
            socket.connect(InetSocketAddress(address, url.port), 2500)
            socket.soTimeout = 3500
            val headers = buildString {
                append(if (action.isEmpty()) "GET" else "POST")
                append(" $path HTTP/1.1\r\nHost: ${url.host}:${url.port}\r\nConnection: close\r\n")
                if (action.isNotEmpty()) {
                    append("Content-Type: text/xml; charset=\"utf-8\"\r\nSOAPACTION: \"$action\"\r\n")
                    append("Content-Length: ${bytes.size}\r\n")
                }
                append("\r\n")
            }
            socket.getOutputStream().apply { write(headers.toByteArray()); write(bytes); flush() }
            val input = socket.source().buffer()
            input.timeout().deadline(6, java.util.concurrent.TimeUnit.SECONDS)
            val code = input.readUtf8LineStrict(1024).split(" ").getOrNull(1)?.toIntOrNull() ?: 0
            if (code !in 200..299) throw MusicError("设备拒绝请求（$code）")
            if (action.isNotEmpty()) return@use ""
            var length: Long? = null
            var chunked = false
            var count = 0
            while (true) {
                require(++count < 100)
                val line = input.readUtf8LineStrict(4096)
                if (line.isEmpty()) break
                when (line.substringBefore(':').lowercase()) {
                    "content-length" -> length = line.substringAfter(':').trim().toLong()
                    "transfer-encoding" -> chunked = line.contains("chunked", true)
                }
            }
            when {
                chunked -> {
                    val data = ByteArrayOutputStream()
                    while (true) {
                        val n = input.readUtf8LineStrict(80).substringBefore(';').trim().toInt(16)
                        if (n == 0) break
                        require(n in 1..(LIMIT - data.size()))
                        data.write(input.readByteArray(n.toLong()))
                        require(input.readUtf8LineStrict(2).isEmpty())
                    }
                    data.toString("UTF-8")
                }
                length != null -> {
                    require(length in 1..LIMIT.toLong())
                    input.readUtf8(length)
                }
                else -> {
                    require(!input.request(LIMIT + 1L))
                    input.readUtf8()
                }
            }
        }
    }

    suspend fun discover(): List<Renderer> = withContext(Dispatchers.IO) {
        val locations = linkedSetOf<HttpUrl>()
        DatagramSocket().use { socket ->
            val request = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n").toByteArray()
            socket.send(DatagramPacket(request, request.size, InetAddress.getByName("239.255.255.250"), 1900))
            val until = System.nanoTime() + 2800000000L
            socket.soTimeout = 350
            while (System.nanoTime() < until && locations.size < 12) {
                ensureActive()
                val packet = DatagramPacket(ByteArray(4096), 4096)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                val url = String(packet.data, 0, packet.length).lineSequence()
                    .firstOrNull { it.startsWith("location:", true) }
                    ?.substringAfter(':')?.trim()?.toHttpUrlOrNull() ?: continue
                if (local(url, packet.address)) locations.add(url)
            }
        }
        locations.map { async { runCatching { parse(it, exchange(it)) }.getOrNull() } }
            .awaitAll().filterNotNull().distinctBy { it.endpoint }
    }

    internal fun envelope(device: Renderer, command: String, media: String): String {
        val args = when (command) {
            "SetAVTransportURI" -> {
                val url = requireNotNull(media.toHttpUrlOrNull())
                require(url.isHttps && url.username.isEmpty() && url.password.isEmpty())
                val escaped = url.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                "<CurrentURI>$escaped</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>"
            }
            "Play" -> "<Speed>1</Speed>"
            "Pause", "Stop" -> ""
            else -> error("Unknown command")
        }
        return """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$command xmlns:u="${device.service}"><InstanceID>0</InstanceID>$args</u:$command></s:Body></s:Envelope>"""
    }

    suspend fun send(device: Renderer, command: String, media: String = "") = withContext(Dispatchers.IO) {
        exchange(device.endpoint, "${device.service}#$command", envelope(device, command, media))
    }
}
