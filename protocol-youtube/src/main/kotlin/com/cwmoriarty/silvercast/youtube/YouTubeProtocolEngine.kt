package com.cwmoriarty.silvercast.youtube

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

class YouTubeProtocolEngine(
    private val coordinator: PlaybackCoordinator,
    private val hostAddressProvider: () -> String,
    private val port: Int = 56789,
    private val udn: String = "uuid:${UUID.nameUUIDFromBytes("silvercast-dial".toByteArray())}"
) : ReceiverProtocol {

    override val id: ProtocolId = ProtocolId.YOUTUBE
    private val _status = MutableStateFlow(ProtocolStatus.STOPPED)
    override val status: StateFlow<ProtocolStatus> = _status.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var deviceName: String = "Silvercast"
    private var currentVolume: Float = 0.8f

    private val appStateController = DialAppStateController(
        onLaunch = { params -> handleIncomingDialLaunch(params) },
        onStop = {
            stopPlayback()
            coordinator.clearIfActive(ProtocolId.YOUTUBE)
        }
    )

    private val httpServer = DialHttpServer(
        port = port,
        udn = udn,
        hostAddressProvider = hostAddressProvider,
        deviceNameProvider = { deviceName },
        appStateController = appStateController
    )

    private val ssdpResponder = DialSsdpResponder(
        udn = udn,
        locationUrlProvider = { "http://${hostAddressProvider()}:$port/ssdp/device-desc.xml" }
    )

    fun isSessionRunning(): Boolean = appStateController.isRunning()

    suspend fun handleIncomingDialLaunch(params: YouTubeLaunchParams) {
        appStateController.markRunning()
        val leanbackUrl = YouTubeLeanbackUrlBuilder.buildUrl(params)
        coordinator.requestTakeover(
            ProtocolId.YOUTUBE,
            PlaybackState.WebSessionPlaying(
                protocol = ProtocolId.YOUTUBE,
                url = leanbackUrl,
                title = "YouTube TV",
                volume = currentVolume
            )
        )
    }

    override suspend fun start(deviceName: String) {
        this.deviceName = deviceName
        _status.value = ProtocolStatus.STARTING
        try {
            httpServer.start()
            ssdpResponder.start(scope)
            _status.value = ProtocolStatus.RUNNING
        } catch (_: Exception) {
            _status.value = ProtocolStatus.ERROR
        }
    }

    override suspend fun stop() {
        ssdpResponder.stop()
        httpServer.stop()
        appStateController.markStopped()
        _status.value = ProtocolStatus.STOPPED
    }

    override suspend fun stopPlayback() {
        appStateController.markStopped()
    }

    override suspend fun handleCommand(command: PlaybackCommand) {
        when (command) {
            PlaybackCommand.Stop -> stopPlayback()
            is PlaybackCommand.SetVolume -> {
                currentVolume = command.volume.coerceIn(0f, 1f)
                coordinator.updateState(ProtocolId.YOUTUBE) { state ->
                    if (state is PlaybackState.WebSessionPlaying) {
                        state.copy(volume = currentVolume)
                    } else {
                        state
                    }
                }
            }
            else -> Unit
        }
    }
}
