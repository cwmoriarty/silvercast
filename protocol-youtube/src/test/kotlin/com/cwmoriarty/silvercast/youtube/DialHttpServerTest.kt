package com.cwmoriarty.silvercast.youtube

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DialHttpServerTest {

    @Test
    fun `builds valid DIAL device description XML with friendly name`() {
        val xml = DialHttpServer.buildDeviceDescriptionXml("Kitchen Show", "uuid:silvercast-dial")
        assertTrue(xml.contains("<friendlyName>Kitchen Show</friendlyName>"))
        assertTrue(xml.contains("<UDN>uuid:silvercast-dial</UDN>"))
    }

    @Test
    fun `parses valid YouTube DIAL POST payload with videoId and pairingCode`() {
        val params = YouTubeLaunchParams.parse("v=dQw4w9WgXcQ&pairingCode=1234-5678")
        assertEquals("dQw4w9WgXcQ", params.videoId)
        assertEquals("1234-5678", params.pairingCode)
    }

    @Test
    fun `builds YouTube Leanback URL safely encoding videoId and pairingCode`() {
        val url = YouTubeLeanbackUrlBuilder.buildUrl(
            YouTubeLaunchParams(videoId = "abc123", pairingCode = "9999-0000")
        )
        assertTrue(url.startsWith("https://www.youtube.com/tv?"))
        assertTrue(url.contains("v=abc123"))
        assertTrue(url.contains("pairingCode=9999-0000"))
    }

    @Test
    fun `rejects empty or oversized DIAL launch bodies`() {
        assertFalse(YouTubeLaunchParams.isValidPayload(""))
        assertFalse(YouTubeLaunchParams.isValidPayload("   "))
        assertFalse(YouTubeLaunchParams.isValidPayload("a".repeat(9_000)))
        assertTrue(YouTubeLaunchParams.isValidPayload("v=abc123"))
    }

    @Test
    fun `DIAL state machine transitions from stopped to running on launch and back on stop`() = runTest {
        val launches = mutableListOf<YouTubeLaunchParams>()
        var stops = 0
        val controller = DialAppStateController(
            onLaunch = { launches.add(it) },
            onStop = { stops++ }
        )

        assertTrue(controller.renderAppXml().contains("<state>stopped</state>"))

        val badCode = controller.handleLaunchPost("")
        assertEquals(400, badCode)
        assertTrue(controller.renderAppXml().contains("<state>stopped</state>"))

        val okCode = controller.handleLaunchPost("v=test123&pairingCode=1111")
        assertEquals(201, okCode)
        assertEquals(1, launches.size)
        assertTrue(controller.renderAppXml().contains("<state>running</state>"))

        controller.handleStopDelete()
        assertEquals(1, stops)
        assertTrue(controller.renderAppXml().contains("<state>stopped</state>"))
    }

    @Test
    fun `failed launch callback does not leave DIAL state stuck in running`() = runTest {
        val controller = DialAppStateController(
            onLaunch = { throw IllegalStateException("launch failed") },
            onStop = {}
        )

        var threw = false
        try {
            controller.handleLaunchPost("v=test123")
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertFalse(controller.isRunning())
    }
}
