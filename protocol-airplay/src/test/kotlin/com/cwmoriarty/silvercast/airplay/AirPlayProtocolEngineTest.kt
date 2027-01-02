package com.cwmoriarty.silvercast.airplay

import com.cwmoriarty.silvercast.core.MediaMetadata
import com.cwmoriarty.silvercast.core.PlaybackCommand
import com.cwmoriarty.silvercast.core.PlaybackCoordinator
import com.cwmoriarty.silvercast.core.PlaybackState
import com.cwmoriarty.silvercast.core.ProtocolId
import com.cwmoriarty.silvercast.core.ProtocolStatus
import com.cwmoriarty.silvercast.core.ReceiverProtocol
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AirPlayProtocolEngineTest {

    private class FakeNativeBridge(private val throwLinkError: Boolean = false) : AirPlayNativeBridge {
        var started = false
        var stopCalls = 0
        var disconnectCalls = 0
        var listener: AirPlayEventListener? = null

        override fun startServer(
            deviceName: String,
            hwAddress: ByteArray,
            raopPort: Int,
            airplayPort: Int,
            keyFilePath: String,
            listener: AirPlayEventListener
        ): Boolean {
            if (throwLinkError) throw UnsatisfiedLinkError("libuxplay_jni.so missing")
            this.listener = listener
            started = true
            return true
        }

        override fun getPublicKeyHex(): String = "deadbeef"
        override fun getBoundPort(): Int = 5000

        override fun stopServer() {
            started = false
            stopCalls++
        }

        override fun disconnectClient() {
            disconnectCalls++
        }
    }

    private class FakeAudioOutput : AirPlayAudioOutput {
        var flushCalls = 0
        var stopCalls = 0
        var lastVolume = 0.8f
        val writtenBytes = mutableListOf<Int>()

        override fun start(codecType: Int, sampleRate: Int, channels: Int) {}
        override fun writeAudio(data: ByteArray, length: Int, codecType: Int) { writtenBytes.add(length) }
        override fun setVolume(volume: Float) { lastVolume = volume }
        override fun flush() { flushCalls++ }
        override fun stop() { stopCalls++ }
    }

    private class FakeVideoOutput : AirPlayVideoOutput {
        var resetCalls = 0
        var framesReceived = 0

        override fun feedNalUnit(data: ByteArray, ptsUs: Long, isCodecConfig: Boolean, isH265: Boolean) {
            framesReceived++
        }

        override fun reset() { resetCalls++ }
    }

    private class FakeMdns : AirPlayDiscoveryAdvertiser {
        var startCalls = 0
        var stopCalls = 0
        var lastPublicKey: String? = null
        override fun start(
            deviceName: String,
            hwAddressHex: String,
            publicKeyHex: String?,
            raopPort: Int,
            airplayPort: Int
        ) {
            startCalls++
            lastPublicKey = publicKeyHex
        }

        override fun stop() { stopCalls++ }
    }

    private class RecordingOtherProtocol : ReceiverProtocol {
        override val id: ProtocolId = ProtocolId.DLNA
        override val status: StateFlow<ProtocolStatus> = MutableStateFlow(ProtocolStatus.RUNNING)
        var stopPlaybackCalls = 0
        override suspend fun start(deviceName: String) {}
        override suspend fun stop() {}
        override suspend fun stopPlayback() { stopPlaybackCalls++ }
        override suspend fun handleCommand(command: PlaybackCommand) {}
    }

    @Test
    fun `incoming AirPlay audio takes over from DLNA and updates metadata and cover art`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = PlaybackCoordinator()
        val dlna = RecordingOtherProtocol()
        val bridge = FakeNativeBridge()
        val audio = FakeAudioOutput()
        val video = FakeVideoOutput()
        val mdns = FakeMdns()
        val engine = AirPlayProtocolEngine(
            coordinator = coordinator,
            nativeBridge = bridge,
            audioOutput = audio,
            videoOutput = video,
            advertiser = mdns,
            videoUrlBridge = null,
            scope = TestScope(dispatcher)
        )
        coordinator.register(dlna)
        coordinator.register(engine)

        coordinator.requestTakeover(
            ProtocolId.DLNA,
            PlaybackState.AudioPlaying(ProtocolId.DLNA, MediaMetadata("Old Track"), true, 0L, 0.8f)
        )

        engine.start("Kitchen Echo Show")
        assertEquals(ProtocolStatus.RUNNING, engine.status.value)
        assertEquals(1, mdns.startCalls)
        assertEquals("deadbeef", mdns.lastPublicKey)

        val listener = requireNotNull(bridge.listener)
        listener.onAudioData(ByteArray(1024), 1024, UxPlayNativeBridge.CODEC_AAC_LC, 44100, 2)
        val art = byteArrayOf(1, 2, 3, 4)
        listener.onCoverArt(art)
        listener.onVolumeDb(-6.0f)
        advanceUntilIdle()

        assertEquals(1, dlna.stopPlaybackCalls)
        val state = coordinator.state.value as PlaybackState.AudioPlaying
        assertEquals(ProtocolId.AIRPLAY, state.protocol)
        assertArrayEquals(art, state.metadata.artworkBytes)
        assertTrue(audio.writtenBytes.contains(1024))
    }

    @Test
    fun `incoming AirPlay mirroring switches state and stopPlayback disconnects and resets sinks`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = PlaybackCoordinator()
        val bridge = FakeNativeBridge()
        val audio = FakeAudioOutput()
        val video = FakeVideoOutput()
        val engine = AirPlayProtocolEngine(
            coordinator = coordinator,
            nativeBridge = bridge,
            audioOutput = audio,
            videoOutput = video,
            advertiser = FakeMdns(),
            videoUrlBridge = null,
            scope = TestScope(dispatcher)
        )
        coordinator.register(engine)
        engine.start("Silvercast")

        val listener = requireNotNull(bridge.listener)
        listener.onMirroringStarted("iPhone", 1920, 1080)
        listener.onVideoNal(byteArrayOf(0, 0, 0, 1, 0x67), 0L, true, false)
        advanceUntilIdle()

        val state = coordinator.state.value as PlaybackState.Mirroring
        assertEquals("iPhone", state.clientName)
        assertEquals(1920, state.width)
        assertEquals(1, video.framesReceived)

        engine.stopPlayback()
        assertEquals(1, bridge.disconnectCalls)
        assertEquals(1, audio.stopCalls)
        assertEquals(1, video.resetCalls)
    }

    @Test
    fun `UnsatisfiedLinkError sets status ERROR without crashing`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = PlaybackCoordinator()
        val engine = AirPlayProtocolEngine(
            coordinator = coordinator,
            nativeBridge = FakeNativeBridge(throwLinkError = true),
            audioOutput = FakeAudioOutput(),
            videoOutput = FakeVideoOutput(),
            advertiser = FakeMdns(),
            videoUrlBridge = null,
            scope = TestScope(dispatcher)
        )

        engine.start("Silvercast")
        assertEquals(ProtocolStatus.ERROR, engine.status.value)
    }

    @Test
    fun `drops stale in-flight audio packets after stopPlayback until new client connects`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = PlaybackCoordinator()
        val bridge = FakeNativeBridge()
        val audio = FakeAudioOutput()
        val engine = AirPlayProtocolEngine(
            coordinator = coordinator,
            nativeBridge = bridge,
            audioOutput = audio,
            videoOutput = FakeVideoOutput(),
            advertiser = FakeMdns(),
            videoUrlBridge = null,
            scope = TestScope(dispatcher)
        )
        coordinator.register(engine)
        engine.start("Silvercast")

        val listener = requireNotNull(bridge.listener)
        listener.onClientConnected("iPhone")
        listener.onAudioData(ByteArray(512), 512, UxPlayNativeBridge.CODEC_PCM, 44100, 2)
        advanceUntilIdle()
        assertEquals(ProtocolId.AIRPLAY, coordinator.state.value.activeProtocol)
        assertEquals(1, audio.writtenBytes.size)

        // Handoff stops AirPlay; simulate DLNA taking over while stale UDP audio packets still arrive
        engine.stopPlayback()
        coordinator.clearIfActive(ProtocolId.AIRPLAY)

        listener.onAudioData(ByteArray(512), 512, UxPlayNativeBridge.CODEC_PCM, 44100, 2)
        advanceUntilIdle()
        assertEquals(PlaybackState.Idle, coordinator.state.value)
        assertEquals(1, audio.writtenBytes.size)

        // New client connection re-opens audio gate cleanly
        listener.onClientConnected("iPad")
        listener.onAudioData(ByteArray(256), 256, UxPlayNativeBridge.CODEC_PCM, 44100, 2)
        advanceUntilIdle()
        assertEquals(ProtocolId.AIRPLAY, coordinator.state.value.activeProtocol)
        assertEquals(2, audio.writtenBytes.size)
    }
}
