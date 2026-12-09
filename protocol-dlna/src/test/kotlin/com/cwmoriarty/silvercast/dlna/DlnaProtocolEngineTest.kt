package com.cwmoriarty.silvercast.dlna

import com.cwmoriarty.silvercast.core.PlaybackCommand
import com.cwmoriarty.silvercast.core.PlaybackCoordinator
import com.cwmoriarty.silvercast.core.PlaybackState
import com.cwmoriarty.silvercast.core.ProtocolId
import com.cwmoriarty.silvercast.core.ProtocolStatus
import com.cwmoriarty.silvercast.core.ReceiverProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DlnaProtocolEngineTest {

    private class RecordingPlayerBridge(val events: MutableList<String>) : DlnaMediaPlayerBridge {
        var loadAndPlayCount = 0
        var playCount = 0
        var pauseCount = 0
        var stopCount = 0
        var currentVolume = 0.8f

        override fun loadAndPlay(url: String, isVideo: Boolean) {
            loadAndPlayCount++
            events.add("dlna:loadAndPlay")
        }

        override fun play() {
            playCount++
            events.add("dlna:play")
        }

        override fun pause() {
            pauseCount++
            events.add("dlna:pause")
        }

        override fun stop() {
            stopCount++
            events.add("dlna:stop")
        }

        override fun seekTo(positionMs: Long) {}
        override fun setVolume(volume: Float) { currentVolume = volume }
        override fun currentPositionMs(): Long = 1000L
        override fun durationMs(): Long = 60_000L
    }

    private class RecordingOtherProtocol(val events: MutableList<String>) : ReceiverProtocol {
        override val id: ProtocolId = ProtocolId.YOUTUBE
        override val status: StateFlow<ProtocolStatus> = MutableStateFlow(ProtocolStatus.RUNNING)
        override suspend fun start(deviceName: String) {}
        override suspend fun stop() {}
        override suspend fun stopPlayback() { events.add("youtube:stopPlayback") }
        override suspend fun handleCommand(command: PlaybackCommand) {}
    }

    @Test
    fun `onPlay stops previous protocol before starting ExoPlayer`() = runTest {
        val events = mutableListOf<String>()
        val coordinator = PlaybackCoordinator()
        val yt = RecordingOtherProtocol(events)
        val bridge = RecordingPlayerBridge(events)
        val dlna = DlnaProtocolEngine(coordinator, bridge, { "127.0.0.1" }, port = 0)
        coordinator.register(yt)
        coordinator.register(dlna)

        coordinator.requestTakeover(
            ProtocolId.YOUTUBE,
            PlaybackState.WebSessionPlaying(ProtocolId.YOUTUBE, "https://www.youtube.com/tv", "YT", 0.8f)
        )

        dlna.soapHandler.handle(
            "/avtransport/control",
            "\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"",
            "<SetAVTransportURI><CurrentURI>http://192.168.1.5/a.mp3?x=1&amp;y=2</CurrentURI></SetAVTransportURI>"
        )
        dlna.soapHandler.handle(
            "/avtransport/control",
            "\"urn:schemas-upnp-org:service:AVTransport:1#Play\"",
            "<Play/>"
        )

        assertEquals(listOf("youtube:stopPlayback", "dlna:loadAndPlay"), events)
        val state = coordinator.state.value as PlaybackState.AudioPlaying
        assertEquals("http://192.168.1.5/a.mp3?x=1&y=2", state.mediaUrl)
    }

    @Test
    fun `Play resumes paused playback without reloading from start`() = runTest {
        val events = mutableListOf<String>()
        val coordinator = PlaybackCoordinator()
        val bridge = RecordingPlayerBridge(events)
        val dlna = DlnaProtocolEngine(coordinator, bridge, { "127.0.0.1" }, port = 0)
        coordinator.register(dlna)

        dlna.soapHandler.handle(
            "/avtransport/control",
            "\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"",
            "<SetAVTransportURI><CurrentURI>http://192.168.1.5/song.mp3</CurrentURI></SetAVTransportURI>"
        )
        dlna.soapHandler.handle("/avtransport/control", "\"#Play\"", "<Play/>")
        dlna.soapHandler.handle("/avtransport/control", "\"#Pause\"", "<Pause/>")
        dlna.soapHandler.handle("/avtransport/control", "\"#Play\"", "<Play/>")

        assertEquals(1, bridge.loadAndPlayCount)
        assertEquals(1, bridge.playCount)
    }

    @Test
    fun `SetVolume command updates PlaybackCoordinator state volume`() = runTest {
        val coordinator = PlaybackCoordinator()
        val bridge = RecordingPlayerBridge(mutableListOf())
        val dlna = DlnaProtocolEngine(coordinator, bridge, { "127.0.0.1" }, port = 0)
        coordinator.register(dlna)

        dlna.soapHandler.handle(
            "/avtransport/control",
            "\"#SetAVTransportURI\"",
            "<SetAVTransportURI><CurrentURI>http://192.168.1.5/song.mp3</CurrentURI></SetAVTransportURI>"
        )
        dlna.soapHandler.handle("/avtransport/control", "\"#Play\"", "<Play/>")

        coordinator.dispatchCommand(PlaybackCommand.SetVolume(0.35f))

        val state = coordinator.state.value as PlaybackState.AudioPlaying
        assertEquals(0.35f, state.volume)
    }

    @Test
    fun `onPlaybackEnded transitions coordinator back to Idle`() = runTest {
        val coordinator = PlaybackCoordinator()
        val bridge = RecordingPlayerBridge(mutableListOf())
        val dlna = DlnaProtocolEngine(coordinator, bridge, { "127.0.0.1" }, port = 0)
        coordinator.register(dlna)

        dlna.soapHandler.handle(
            "/avtransport/control",
            "\"#SetAVTransportURI\"",
            "<SetAVTransportURI><CurrentURI>http://192.168.1.5/song.mp3</CurrentURI></SetAVTransportURI>"
        )
        dlna.soapHandler.handle("/avtransport/control", "\"#Play\"", "<Play/>")
        assertTrue(coordinator.state.value is PlaybackState.AudioPlaying)

        dlna.onPlaybackEnded()
        assertEquals(PlaybackState.Idle, coordinator.state.value)
    }

    @Test
    fun `SCPD XML exposes required UPnP actions`() {
        assertTrue(DlnaHttpServer.AV_TRANSPORT_SCPD_XML.contains("<name>SetAVTransportURI</name>"))
        assertTrue(DlnaHttpServer.AV_TRANSPORT_SCPD_XML.contains("<name>Play</name>"))
        assertTrue(DlnaHttpServer.RENDERING_CONTROL_SCPD_XML.contains("<name>SetVolume</name>"))
        assertTrue(DlnaHttpServer.CONNECTION_MANAGER_SCPD_XML.contains("<name>GetProtocolInfo</name>"))
    }
}
