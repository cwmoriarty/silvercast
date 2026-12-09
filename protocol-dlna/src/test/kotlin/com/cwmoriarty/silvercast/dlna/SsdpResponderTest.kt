package com.cwmoriarty.silvercast.dlna

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SsdpResponderTest {

    @Test
    fun `matches M-SEARCH for ssdp-all, MediaRenderer-1, and AVTransport-1`() {
        val msgAll = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nST: ssdp:all\r\n\r\n"
        val msgRenderer = "M-SEARCH * HTTP/1.1\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
        val msgAv = "M-SEARCH * HTTP/1.1\r\nST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n"
        val msgOther = "M-SEARCH * HTTP/1.1\r\nST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n"

        assertTrue(SsdpResponder.shouldRespond(msgAll))
        assertTrue(SsdpResponder.shouldRespond(msgRenderer))
        assertTrue(SsdpResponder.shouldRespond(msgAv))
        assertFalse(SsdpResponder.shouldRespond(msgOther))
    }

    @Test
    fun `builds valid SSDP response with LOCATION and USN`() {
        val response = SsdpResponder.buildResponse(
            searchTarget = "urn:schemas-upnp-org:device:MediaRenderer:1",
            locationUrl = "http://192.168.1.42:49152/description.xml",
            udn = "uuid:silvercast-1234"
        )
        assertTrue(response.startsWith("HTTP/1.1 200 OK\r\n"))
        assertTrue(response.contains("LOCATION: http://192.168.1.42:49152/description.xml\r\n"))
        assertTrue(response.contains("USN: uuid:silvercast-1234::urn:schemas-upnp-org:device:MediaRenderer:1\r\n"))
    }
}
