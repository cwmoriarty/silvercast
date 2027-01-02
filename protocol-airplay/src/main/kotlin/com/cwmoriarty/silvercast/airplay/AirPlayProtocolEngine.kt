package com.cwmoriarty.silvercast.airplay

import com.cwmoriarty.silvercast.core.MediaMetadata
import com.cwmoriarty.silvercast.core.PlaybackCommand
import com.cwmoriarty.silvercast.core.PlaybackCoordinator
import com.cwmoriarty.silvercast.core.PlaybackState
import com.cwmoriarty.silvercast.core.ProtocolId
import com.cwmoriarty.silvercast.core.ProtocolStatus
import com.cwmoriarty.silvercast.core.ReceiverProtocol
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AirPlayProtocolEngine(
    private val coordinator: PlaybackCoordinator,
    private val nativeBridge: AirPlayNativeBridge,
    private val audioOutput: AirPlayAudioOutput,
    private val videoOutput: AirPlayVideoOutput,
    private val advertiser: AirPlayDiscoveryAdvertiser,
    private val videoUrlBridge: AirPlayVideoUrlBridge?,
    private val hwAddress: ByteArray = DEFAULT_HW_ADDRESS,
    private val keyFilePath: String = "",
    private val raopPort: Int = DEFAULT_RAOP_PORT,
    private val airplayPort: Int = DEFAULT_AIRPLAY_PORT,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) : ReceiverProtocol {

    override val id: ProtocolId = ProtocolId.AIRPLAY
    private val _status = MutableStateFlow(ProtocolStatus.STOPPED)
    override val status: StateFlow<ProtocolStatus> = _status.asStateFlow()

    private val lifecycleMutex = Mutex()
    private val audioActive = AtomicBoolean(false)
    private val mirroringActive = AtomicBoolean(false)
    private val playbackGated = AtomicBoolean(false)

    @Volatile private var currentVolume: Float = 0.85f
    @Volatile private var currentClientName: String = "AirPlay Device"
    @Volatile private var currentMetadata: MediaMetadata = MediaMetadata(title = "AirPlay Audio")
    @Volatile private var currentCodecType: Int = UxPlayNativeBridge.CODEC_PCM
    @Volatile private var currentSampleRate: Int = 44100
    @Volatile private var currentChannels: Int = 2

    private val eventListener = object : AirPlayEventListener {
        override fun onClientConnected(clientName: String) {
            playbackGated.set(false)
            if (clientName.isNotBlank()) {
                currentClientName = clientName
            }
        }

        override fun onClientDisconnected() {
            playbackGated.set(false)
            audioActive.set(false)
            mirroringActive.set(false)
            audioOutput.stop()
            videoOutput.reset()
            videoUrlBridge?.stop()
            currentMetadata = MediaMetadata(title = "AirPlay Audio")
            scope.launch {
                coordinator.clearIfActive(ProtocolId.AIRPLAY)
            }
        }

        override fun onAudioData(data: ByteArray, length: Int, codecType: Int, sampleRate: Int, channels: Int) {
            if (length <= 0 || playbackGated.get()) return
            val sr = if (sampleRate > 0) sampleRate else 44100
            val ch = if (channels > 0) channels else 2
            val firstPacket = audioActive.compareAndSet(false, true)
            if (firstPacket || codecType != currentCodecType || sr != currentSampleRate || ch != currentChannels) {
                currentCodecType = codecType
                currentSampleRate = sr
                currentChannels = ch
                audioOutput.start(codecType, sr, ch)
                audioOutput.setVolume(currentVolume)
            }
            if (firstPacket && !mirroringActive.get()) {
                val snapshot = currentMetadata
                val vol = currentVolume
                scope.launch {
                    coordinator.requestTakeover(
                        ProtocolId.AIRPLAY,
                        PlaybackState.AudioPlaying(
                            protocol = ProtocolId.AIRPLAY,
                            metadata = snapshot,
                            isPlaying = true,
                            positionMs = 0L,
                            volume = vol
                        )
                    )
                }
            }
            audioOutput.writeAudio(data, length, codecType)
        }

        override fun onAudioFlush() {
            audioOutput.flush()
        }

        override fun onVolumeDb(volumeDb: Float) {
            val linear = AirPlayMetadataParser.dbToLinearVolume(volumeDb)
            currentVolume = linear
            audioOutput.setVolume(linear)
            videoUrlBridge?.setVolume(linear)
            scope.launch {
                coordinator.updateState(ProtocolId.AIRPLAY) { state ->
                    when (state) {
                        is PlaybackState.AudioPlaying -> state.copy(volume = linear)
                        is PlaybackState.VideoPlaying -> state.copy(volume = linear)
                        is PlaybackState.Mirroring -> state.copy(volume = linear)
                        else -> state
                    }
                }
            }
        }

        override fun onMetadataDmap(dmapBytes: ByteArray) {
            val updated = AirPlayMetadataParser.parseDmap(dmapBytes, currentMetadata)
            currentMetadata = updated
            scope.launch {
                coordinator.updateState(ProtocolId.AIRPLAY) { state ->
                    if (state is PlaybackState.AudioPlaying) {
                        state.copy(metadata = updated)
                    } else {
                        state
                    }
                }
            }
        }

        override fun onCoverArt(imageBytes: ByteArray) {
            if (imageBytes.isEmpty()) return
            val updated = currentMetadata.copy(artworkBytes = imageBytes.copyOf())
            currentMetadata = updated
            scope.launch {
                coordinator.updateState(ProtocolId.AIRPLAY) { state ->
                    if (state is PlaybackState.AudioPlaying) {
                        state.copy(metadata = updated)
                    } else {
                        state
                    }
                }
            }
        }

        override fun onMirroringStarted(clientName: String, width: Int, height: Int) {
            playbackGated.set(false)
            val name = clientName.ifBlank { currentClientName }
            currentClientName = name
            mirroringActive.set(true)
            val vol = currentVolume
            scope.launch {
                coordinator.requestTakeover(
                    ProtocolId.AIRPLAY,
                    PlaybackState.Mirroring(
                        protocol = ProtocolId.AIRPLAY,
                        clientName = name,
                        width = width.coerceAtLeast(1),
                        height = height.coerceAtLeast(1),
                        volume = vol
                    )
                )
            }
        }

        override fun onVideoNal(data: ByteArray, ptsUs: Long, isCodecConfig: Boolean, isH265: Boolean) {
            if (data.isEmpty() || playbackGated.get()) return
            if (mirroringActive.compareAndSet(false, true)) {
                val name = currentClientName
                val vol = currentVolume
                scope.launch {
                    coordinator.requestTakeover(
                        ProtocolId.AIRPLAY,
                        PlaybackState.Mirroring(
                            protocol = ProtocolId.AIRPLAY,
                            clientName = name,
                            width = 1920,
                            height = 1080,
                            volume = vol
                        )
                    )
                }
            }
            videoOutput.feedNalUnit(data, ptsUs, isCodecConfig, isH265)
        }

        override fun onVideoUrl(url: String, startPositionSec: Float) {
            if (url.isBlank()) return
            playbackGated.set(false)
            mirroringActive.set(false)
            audioActive.set(false)
            audioOutput.stop()
            videoOutput.reset()
            val vol = currentVolume
            scope.launch {
                coordinator.requestTakeover(
                    ProtocolId.AIRPLAY,
                    PlaybackState.VideoPlaying(
                        protocol = ProtocolId.AIRPLAY,
                        metadata = MediaMetadata(title = "AirPlay Video"),
                        mediaUrl = url,
                        isPlaying = true,
                        positionMs = (startPositionSec.coerceAtLeast(0f) * 1000f).toLong(),
                        volume = vol
                    )
                )
                videoUrlBridge?.loadAndPlay(url)
                if (startPositionSec > 0.5f) {
                    videoUrlBridge?.seekTo((startPositionSec * 1000f).toLong())
                }
            }
        }

        override fun onVideoStop() {
            videoUrlBridge?.stop()
            scope.launch {
                coordinator.clearIfActive(ProtocolId.AIRPLAY)
            }
        }
    }

    override suspend fun start(deviceName: String) {
        lifecycleMutex.withLock {
            playbackGated.set(false)
            _status.value = ProtocolStatus.STARTING
            try {
                val started = nativeBridge.startServer(
                    deviceName = deviceName,
                    hwAddress = hwAddress,
                    raopPort = raopPort,
                    airplayPort = airplayPort,
                    keyFilePath = keyFilePath,
                    listener = eventListener
                )
                if (!started) {
                    _status.value = ProtocolStatus.ERROR
                    return
                }
                val boundPort = nativeBridge.getBoundPort().takeIf { it > 0 } ?: raopPort
                advertiser.start(
                    deviceName = deviceName,
                    hwAddressHex = formatHwAddress(hwAddress),
                    publicKeyHex = nativeBridge.getPublicKeyHex(),
                    raopPort = boundPort,
                    airplayPort = boundPort
                )
                _status.value = ProtocolStatus.RUNNING
            } catch (_: Throwable) {
                runCatching { advertiser.stop() }
                runCatching { nativeBridge.stopServer() }
                _status.value = ProtocolStatus.ERROR
            }
        }
    }

    override suspend fun stop() {
        lifecycleMutex.withLock {
            playbackGated.set(true)
            runCatching { advertiser.stop() }
            runCatching { nativeBridge.stopServer() }
            audioActive.set(false)
            mirroringActive.set(false)
            audioOutput.stop()
            videoOutput.reset()
            videoUrlBridge?.stop()
            _status.value = ProtocolStatus.STOPPED
        }
    }

    override suspend fun stopPlayback() {
        playbackGated.set(true)
        audioActive.set(false)
        mirroringActive.set(false)
        runCatching { nativeBridge.disconnectClient() }
        audioOutput.stop()
        videoOutput.reset()
        videoUrlBridge?.stop()
        currentMetadata = MediaMetadata(title = "AirPlay Audio")
    }

    override suspend fun handleCommand(command: PlaybackCommand) {
        when (command) {
            PlaybackCommand.Play -> {
                videoUrlBridge?.play()
                coordinator.updateState(ProtocolId.AIRPLAY) { state ->
                    if (state is PlaybackState.VideoPlaying) state.copy(isPlaying = true) else state
                }
            }
            PlaybackCommand.Pause -> {
                videoUrlBridge?.pause()
                coordinator.updateState(ProtocolId.AIRPLAY) { state ->
                    if (state is PlaybackState.VideoPlaying) state.copy(isPlaying = false) else state
                }
            }
            PlaybackCommand.Stop -> stopPlayback()
            is PlaybackCommand.SeekTo -> videoUrlBridge?.seekTo(command.positionMs)
            is PlaybackCommand.SetVolume -> {
                val vol = command.volume.coerceIn(0f, 1f)
                currentVolume = vol
                audioOutput.setVolume(vol)
                videoUrlBridge?.setVolume(vol)
                coordinator.updateState(ProtocolId.AIRPLAY) { state ->
                    when (state) {
                        is PlaybackState.AudioPlaying -> state.copy(volume = vol)
                        is PlaybackState.VideoPlaying -> state.copy(volume = vol)
                        is PlaybackState.Mirroring -> state.copy(volume = vol)
                        else -> state
                    }
                }
            }
            PlaybackCommand.Next, PlaybackCommand.Previous -> Unit
        }
    }

    companion object {
        const val DEFAULT_RAOP_PORT = 5000
        const val DEFAULT_AIRPLAY_PORT = 7000
        val DEFAULT_HW_ADDRESS = byteArrayOf(0x48, 0x5D, 0x60, 0x7C, 0xEE.toByte(), 0x22)

        fun formatHwAddress(bytes: ByteArray): String =
            bytes.joinToString(":") { "%02X".format(it) }
    }
}
