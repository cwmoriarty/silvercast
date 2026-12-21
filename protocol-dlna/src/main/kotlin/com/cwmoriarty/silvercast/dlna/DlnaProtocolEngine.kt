package com.cwmoriarty.silvercast.dlna

import com.cwmoriarty.silvercast.core.MediaMetadata
import com.cwmoriarty.silvercast.core.PlaybackCommand
import com.cwmoriarty.silvercast.core.PlaybackCoordinator
import com.cwmoriarty.silvercast.core.PlaybackState
import com.cwmoriarty.silvercast.core.ProtocolId
import com.cwmoriarty.silvercast.core.ProtocolStatus
import com.cwmoriarty.silvercast.core.ReceiverProtocol
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface DlnaMediaPlayerBridge {
    fun loadAndPlay(url: String, isVideo: Boolean)
    fun play()
    fun pause()
    fun stop()
    fun seekTo(positionMs: Long)
    fun setVolume(volume: Float)
    fun currentPositionMs(): Long
    fun durationMs(): Long
}

class DlnaProtocolEngine(
    private val coordinator: PlaybackCoordinator,
    private val playerBridge: DlnaMediaPlayerBridge,
    private val hostAddressProvider: () -> String,
    private val port: Int = 49152,
    private val udn: String = "uuid:${UUID.nameUUIDFromBytes("silvercast-dlna".toByteArray())}"
) : ReceiverProtocol {

    override val id: ProtocolId = ProtocolId.DLNA
    private val _status = MutableStateFlow(ProtocolStatus.STOPPED)
    override val status: StateFlow<ProtocolStatus> = _status.asStateFlow()

    private val lifecycleMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var deviceName: String = "Silvercast"
    @Volatile private var currentUri: String = ""
    @Volatile private var currentMetadata: MediaMetadata = MediaMetadata("DLNA Media")
    @Volatile private var currentIsVideo: Boolean = false
    @Volatile private var currentVolume: Float = 0.8f
    @Volatile private var muted: Boolean = false
    @Volatile private var transportState: String = "STOPPED"

    internal val soapHandler = DlnaSoapHandler(object : DlnaCallbacks {
        override suspend fun onSetUri(uri: String, metadataXml: String?) {
            currentUri = uri
            val parsed = DidlMetadataParser.parse(metadataXml, uri)
            currentMetadata = parsed.metadata
            currentIsVideo = parsed.isVideo
            transportState = "STOPPED"
        }

        override suspend fun onPlay() {
            if (currentUri.isBlank()) return
            val resuming = transportState == "PAUSED_PLAYBACK"
            transportState = "PLAYING"
            val newState = if (currentIsVideo) {
                PlaybackState.VideoPlaying(
                    protocol = ProtocolId.DLNA,
                    metadata = currentMetadata,
                    mediaUrl = currentUri,
                    isPlaying = true,
                    positionMs = playerBridge.currentPositionMs(),
                    volume = currentVolume
                )
            } else {
                PlaybackState.AudioPlaying(
                    protocol = ProtocolId.DLNA,
                    metadata = currentMetadata,
                    isPlaying = true,
                    positionMs = playerBridge.currentPositionMs(),
                    volume = currentVolume,
                    mediaUrl = currentUri
                )
            }
            // Stop any prior active protocol BEFORE starting ExoPlayer to prevent dual playback.
            coordinator.requestTakeover(ProtocolId.DLNA, newState)
            if (resuming) {
                playerBridge.play()
            } else {
                playerBridge.loadAndPlay(currentUri, currentIsVideo)
            }
        }

        override suspend fun onPause() {
            transportState = "PAUSED_PLAYBACK"
            playerBridge.pause()
            coordinator.updateState(ProtocolId.DLNA) { state ->
                when (state) {
                    is PlaybackState.AudioPlaying -> state.copy(isPlaying = false)
                    is PlaybackState.VideoPlaying -> state.copy(isPlaying = false)
                    else -> state
                }
            }
        }

        override suspend fun onStop() {
            stopPlayback()
            coordinator.clearIfActive(ProtocolId.DLNA)
        }

        override suspend fun onSeek(positionMs: Long) {
            playerBridge.seekTo(positionMs)
            coordinator.updateState(ProtocolId.DLNA) { state ->
                when (state) {
                    is PlaybackState.AudioPlaying -> state.copy(positionMs = positionMs)
                    is PlaybackState.VideoPlaying -> state.copy(positionMs = positionMs)
                    else -> state
                }
            }
        }

        override suspend fun onSetVolume(volume: Float) {
            currentVolume = volume.coerceIn(0f, 1f)
            if (!muted) playerBridge.setVolume(currentVolume)
            coordinator.updateState(ProtocolId.DLNA) { state ->
                when (state) {
                    is PlaybackState.AudioPlaying -> state.copy(volume = currentVolume)
                    is PlaybackState.VideoPlaying -> state.copy(volume = currentVolume)
                    else -> state
                }
            }
        }

        override suspend fun onSetMute(mute: Boolean) {
            muted = mute
            playerBridge.setVolume(if (mute) 0f else currentVolume)
        }

        override fun getTransportState(): String = transportState
        override fun getPositionMs(): Long = playerBridge.currentPositionMs()
        override fun getDurationMs(): Long = playerBridge.durationMs()
        override fun getCurrentUri(): String = currentUri
        override fun getVolume(): Float = currentVolume
        override fun isMuted(): Boolean = muted
    })

    private val httpServer = DlnaHttpServer(
        port = port,
        udn = udn,
        deviceNameProvider = { deviceName },
        soapHandler = soapHandler
    )
    private val ssdpResponder = SsdpResponder(
        udn = udn,
        locationUrlProvider = { "http://${hostAddressProvider()}:$port/description.xml" }
    )

    suspend fun onPlaybackEnded() {
        transportState = "STOPPED"
        coordinator.clearIfActive(ProtocolId.DLNA)
    }

    override suspend fun start(deviceName: String) {
        lifecycleMutex.withLock {
            this.deviceName = deviceName
            _status.value = ProtocolStatus.STARTING
            try {
                httpServer.start()
                ssdpResponder.start(scope)
                _status.value = ProtocolStatus.RUNNING
            } catch (_: Exception) {
                ssdpResponder.stop()
                httpServer.stop()
                _status.value = ProtocolStatus.ERROR
            }
        }
    }

    override suspend fun stop() {
        lifecycleMutex.withLock {
            ssdpResponder.stop()
            httpServer.stop()
            _status.value = ProtocolStatus.STOPPED
        }
    }

    override suspend fun stopPlayback() {
        transportState = "STOPPED"
        playerBridge.stop()
    }

    override suspend fun handleCommand(command: PlaybackCommand) {
        when (command) {
            PlaybackCommand.Play -> {
                transportState = "PLAYING"
                playerBridge.play()
                coordinator.updateState(ProtocolId.DLNA) { state ->
                    when (state) {
                        is PlaybackState.AudioPlaying -> state.copy(isPlaying = true)
                        is PlaybackState.VideoPlaying -> state.copy(isPlaying = true)
                        else -> state
                    }
                }
            }
            PlaybackCommand.Pause -> {
                transportState = "PAUSED_PLAYBACK"
                playerBridge.pause()
                coordinator.updateState(ProtocolId.DLNA) { state ->
                    when (state) {
                        is PlaybackState.AudioPlaying -> state.copy(isPlaying = false)
                        is PlaybackState.VideoPlaying -> state.copy(isPlaying = false)
                        else -> state
                    }
                }
            }
            PlaybackCommand.Stop -> stopPlayback()
            is PlaybackCommand.SeekTo -> playerBridge.seekTo(command.positionMs)
            is PlaybackCommand.SetVolume -> {
                currentVolume = command.volume.coerceIn(0f, 1f)
                if (!muted) playerBridge.setVolume(currentVolume)
                coordinator.updateState(ProtocolId.DLNA) { state ->
                    when (state) {
                        is PlaybackState.AudioPlaying -> state.copy(volume = currentVolume)
                        is PlaybackState.VideoPlaying -> state.copy(volume = currentVolume)
                        else -> state
                    }
                }
            }
            PlaybackCommand.Next, PlaybackCommand.Previous -> Unit
        }
    }
}
