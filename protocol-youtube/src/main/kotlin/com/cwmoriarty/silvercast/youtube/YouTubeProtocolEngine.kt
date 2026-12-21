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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class YouTubeProtocolEngine(
    private val coordinator: PlaybackCoordinator,
    private val hostAddressProvider: () -> String,
    private val port: Int = 56789,
    private val udn: String = "uuid:${UUID.nameUUIDFromBytes("silvercast-dial".toByteArray())}"
) : ReceiverProtocol {

    override val id: ProtocolId = ProtocolId.YOUTUBE
    private val _status = MutableStateFlow(ProtocolStatus.STOPPED)
    override val status: StateFlow<ProtocolStatus> = _status.asStateFlow()

    private val lifecycleMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var deviceName: String = "Silvercast"
    @Volatile private var currentVolume: Float = 0.8f
    @Volatile
    var onStopWebView: (() -> Unit)? = null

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

    suspend fun openManualSession() {
        handleIncomingDialLaunch(YouTubeLaunchParams())
    }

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
            appStateController.markStopped()
            _status.value = ProtocolStatus.STOPPED
        }
    }

    override suspend fun stopPlayback() {
        appStateController.markStopped()
        onStopWebView?.invoke()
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
