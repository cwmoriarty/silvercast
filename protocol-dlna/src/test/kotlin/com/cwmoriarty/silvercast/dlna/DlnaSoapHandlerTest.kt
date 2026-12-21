package com.cwmoriarty.silvercast.dlna

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DlnaSoapHandlerTest {

    private class FakeCallbacks : DlnaCallbacks {
        var lastUri: String? = null
        var lastDidl: String? = null
        var playCalls = 0
        var pauseCalls = 0
        var stopCalls = 0
        var lastSeekMs: Long? = null
        var currentVolume: Float = 0.5f
        var muted: Boolean = false

        override suspend fun onSetUri(uri: String, metadataXml: String?) {
            lastUri = uri
            lastDidl = metadataXml
        }

        override suspend fun onPlay() { playCalls++ }
        override suspend fun onPause() { pauseCalls++ }
        override suspend fun onStop() { stopCalls++ }
        override suspend fun onSeek(positionMs: Long) { lastSeekMs = positionMs }
        override suspend fun onSetVolume(volume: Float) { currentVolume = volume }
        override suspend fun onSetMute(mute: Boolean) { muted = mute }
        override fun getTransportState(): String = if (playCalls > 0) "PLAYING" else "STOPPED"
        override fun getPositionMs(): Long = lastSeekMs ?: 0L
        override fun getDurationMs(): Long = 180_000L
        override fun getCurrentUri(): String = lastUri.orEmpty()
        override fun getVolume(): Float = currentVolume
        override fun isMuted(): Boolean = muted
    }

    @Test
    fun `SetAVTransportURI and Play invoke callbacks and return valid SOAP 200 XML`() = runTest {
        val cb = FakeCallbacks()
        val handler = DlnaSoapHandler(cb)

        val setUriBody = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body>
                <u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  <CurrentURI>http://192.168.1.5/song.mp3</CurrentURI>
                  <CurrentURIMetaData>&lt;DIDL-Lite&gt;&lt;item&gt;&lt;dc:title&gt;Song&lt;/dc:title&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;</CurrentURIMetaData>
                </u:SetAVTransportURI>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        val setResp = handler.handle(
            "/avtransport/control",
            "\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"",
            setUriBody
        )
        assertEquals(200, setResp.statusCode)
        assertEquals("http://192.168.1.5/song.mp3", cb.lastUri)

        val playResp = handler.handle(
            "/avtransport/control",
            "\"urn:schemas-upnp-org:service:AVTransport:1#Play\"",
            "<Play/>"
        )
        assertEquals(200, playResp.statusCode)
        assertEquals(1, cb.playCalls)
        assertTrue(playResp.body.contains("PlayResponse"))
    }

    @Test
    fun `SetVolume clamps 0 to 100 and GetVolume returns integer percentage`() = runTest {
        val cb = FakeCallbacks()
        val handler = DlnaSoapHandler(cb)

        handler.handle(
            "/renderingcontrol/control",
            "\"urn:schemas-upnp-org:service:RenderingControl:1#SetVolume\"",
            "<SetVolume><DesiredVolume>140</DesiredVolume></SetVolume>"
        )
        assertEquals(1.0f, cb.currentVolume)

        val getResp = handler.handle(
            "/renderingcontrol/control",
            "\"urn:schemas-upnp-org:service:RenderingControl:1#GetVolume\"",
            "<GetVolume/>"
        )
        assertEquals(200, getResp.statusCode)
        assertTrue(getResp.body.contains("<CurrentVolume>100</CurrentVolume>"))
    }

    @Test
    fun `Seek parses HH-MM-SS target into milliseconds`() = runTest {
        val cb = FakeCallbacks()
        val handler = DlnaSoapHandler(cb)

        val resp = handler.handle(
            "/avtransport/control",
            "\"urn:schemas-upnp-org:service:AVTransport:1#Seek\"",
            "<Seek><Unit>REL_TIME</Unit><Target>01:02:03</Target></Seek>"
        )
        assertEquals(200, resp.statusCode)
        assertEquals(3_723_000L, cb.lastSeekMs)
    }

    @Test
    fun `unknown SOAP action returns UPnP 401 Invalid Action fault`() = runTest {
        val handler = DlnaSoapHandler(FakeCallbacks())
        val resp = handler.handle(
            "/avtransport/control",
            "\"urn:schemas-upnp-org:service:AVTransport:1#BogusAction\"",
            "<BogusAction/>"
        )
        assertEquals(500, resp.statusCode)
        assertTrue(resp.body.contains("<errorCode>401</errorCode>"))
    }

    @Test
    fun `GetMediaInfo returns current URI and duration`() = runTest {
        val cb = FakeCallbacks()
        cb.lastUri = "http://192.168.1.5/song.mp3?a=1&b=2"
        val handler = DlnaSoapHandler(cb)

        val resp = handler.handle(
            "/avtransport/control",
            "\"urn:schemas-upnp-org:service:AVTransport:1#GetMediaInfo\"",
            "<GetMediaInfo/>"
        )
        assertEquals(200, resp.statusCode)
        assertTrue(resp.body.contains("<CurrentURI>http://192.168.1.5/song.mp3?a=1&amp;b=2</CurrentURI>"))
        assertTrue(resp.body.contains("<MediaDuration>00:03:00</MediaDuration>"))
    }
}
