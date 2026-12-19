package com.hoowhoami.echomusic.mobile

import java.net.InetAddress
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class DlnaTest {
    private val location = "http://192.168.2.3:1400/root/desc.xml".toHttpUrl()
    private val xml = """<root xmlns="urn:schemas-upnp-org:device-1-0"><device>
        <friendlyName>客厅</friendlyName><serviceList><service>
        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
        <controlURL>../control</controlURL></service></serviceList></device></root>"""

    @Test fun localDevice() {
        assertTrue(Dlna.local(location, InetAddress.getByName("192.168.2.3")))
        assertFalse(Dlna.local(location, InetAddress.getByName("192.168.2.4")))
        assertNull(Dlna.parse(location, xml.replace("../control", "http://example.org/")))
        assertNull(Dlna.parse(location, "<!DOCTYPE root>" + xml))
    }

    @Test fun commands() {
        val sink = requireNotNull(Dlna.parse(location, xml))
        assertEquals("客厅", sink.name)
        assertEquals("/control", sink.endpoint.encodedPath)
        assertTrue(Dlna.envelope(sink, "SetAVTransportURI", "https://example.org/?a=1&b=2").contains("a=1&amp;b=2"))
        assertThrows(IllegalArgumentException::class.java) {
            Dlna.envelope(sink, "SetAVTransportURI", "content://local/music")
        }
    }
}
