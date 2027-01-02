package com.cwmoriarty.silvercast.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cwmoriarty.silvercast.MainActivity
import com.cwmoriarty.silvercast.SilvercastApplication
import com.cwmoriarty.silvercast.airplay.AirPlayMdnsAdvertiser
import com.cwmoriarty.silvercast.airplay.AirPlayProtocolEngine
import com.cwmoriarty.silvercast.airplay.UxPlayNativeBridge
import com.cwmoriarty.silvercast.core.PlaybackState
import com.cwmoriarty.silvercast.core.ProtocolId
import com.cwmoriarty.silvercast.core.ReceiverProtocol
import com.cwmoriarty.silvercast.dlna.DlnaProtocolEngine
import com.cwmoriarty.silvercast.settings.SilvercastSettings
import com.cwmoriarty.silvercast.youtube.YouTubeProtocolEngine
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ReceiverForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastSettings: SilvercastSettings? = null
    @Volatile private var lastLocalIp: String = ""
    private lateinit var takeoverController: ForegroundTakeoverController

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels()
        acquireNetworkLocks()

        takeoverController = ForegroundTakeoverController(
            canDrawOverlays = { Settings.canDrawOverlays(this) },
            launchActivity = { launchMainActivity() },
            postTakeoverNotification = { title -> postIncomingCastNotification(title) }
        )

        val app = application as SilvercastApplication
        registerProtocolEngines(app)

        serviceScope.launch {
            app.settingsRepository.settings.distinctUntilChanged().collect { settings ->
                val previous = lastSettings
                lastSettings = settings
                if (lastLocalIp.isEmpty()) {
                    lastLocalIp = resolveLocalIpv4Address()
                }
                syncProtocols(
                    app = app,
                    previous = previous,
                    settings = settings,
                    forceRestart = false
                )
            }
        }

        serviceScope.launch {
            var wasIdle = true
            app.playbackCoordinator.state.collect { state ->
                val isIdle = state is PlaybackState.Idle
                if (wasIdle && !isIdle) {
                    wakeDisplayBriefly()
                    val title = when (state) {
                        is PlaybackState.AudioPlaying -> state.metadata.title
                        is PlaybackState.VideoPlaying -> state.metadata.title
                        is PlaybackState.Mirroring -> state.clientName
                        is PlaybackState.WebSessionPlaying -> state.title
                        is PlaybackState.Error -> state.message
                        PlaybackState.Idle -> "Silvercast"
                    }
                    takeoverController.onIncomingCast(title)
                }
                wasIdle = isIdle
            }
        }

        registerNetworkCallback(app)
    }

    private fun registerProtocolEngines(app: SilvercastApplication) {
        val existingIds = app.playbackCoordinator.registeredProtocols().map { it.id }.toSet()
        if (ProtocolId.DLNA !in existingIds) {
            val dlnaEngine = DlnaProtocolEngine(
                coordinator = app.playbackCoordinator,
                playerBridge = app.media3PlayerController,
                hostAddressProvider = { resolveLocalIpv4Address() }
            )
            app.media3PlayerController.onPlaybackEnded = {
                serviceScope.launch {
                    dlnaEngine.onPlaybackEnded()
                    val active = app.playbackCoordinator.state.value
                    if (active is PlaybackState.VideoPlaying && active.protocol == ProtocolId.AIRPLAY) {
                        app.playbackCoordinator.clearIfActive(ProtocolId.AIRPLAY)
                    }
                }
            }
            app.playbackCoordinator.register(dlnaEngine)
        }
        if (ProtocolId.YOUTUBE !in existingIds) {
            app.playbackCoordinator.register(
                YouTubeProtocolEngine(
                    coordinator = app.playbackCoordinator,
                    hostAddressProvider = { resolveLocalIpv4Address() }
                )
            )
        }
        if (ProtocolId.AIRPLAY !in existingIds) {
            val keyFile = File(filesDir, "airplay.key").absolutePath
            app.playbackCoordinator.register(
                AirPlayProtocolEngine(
                    coordinator = app.playbackCoordinator,
                    nativeBridge = UxPlayNativeBridge(),
                    audioOutput = app.airPlayAudioSink,
                    videoOutput = app.airPlayVideoDecoder,
                    advertiser = AirPlayMdnsAdvertiser(applicationContext),
                    videoUrlBridge = app.media3PlayerController,
                    keyFilePath = keyFile
                )
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildForegroundNotification("Ready for casts")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            // Android 15 may throw ForegroundServiceStartNotAllowedException on background/boot start.
            postIncomingCastNotification("Tap to start listening for casts")
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        val app = application as SilvercastApplication
        unregisterNetworkCallback()
        runBlocking(Dispatchers.IO) {
            syncMutex.withLock {
                app.playbackCoordinator.registeredProtocols().forEach {
                    runCatching { it.stop() }
                }
            }
        }
        releaseNetworkLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun syncProtocols(
        app: SilvercastApplication,
        previous: SilvercastSettings?,
        settings: SilvercastSettings,
        forceRestart: Boolean
    ) = syncMutex.withLock {
        coroutineScope {
            app.playbackCoordinator.registeredProtocols().map { protocol ->
                async(Dispatchers.IO) {
                    if (!ProtocolSyncPolicy.shouldRestartProtocol(protocol.id, previous, settings, forceRestart)) {
                        return@async
                    }
                    val enabled = ProtocolSyncPolicy.isEnabled(protocol.id, settings)
                    runCatching {
                        if (!enabled) {
                            protocol.stopPlayback()
                            app.playbackCoordinator.clearIfActive(protocol.id)
                        }
                        protocol.stop()
                        if (enabled) {
                            protocol.start(settings.deviceName)
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private fun acquireNetworkLocks() {
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        multicastLock = wifiManager?.createMulticastLock("silvercast_multicast")?.apply {
            setReferenceCounted(false)
            acquire()
        }
        @Suppress("DEPRECATION")
        wifiLock = wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "silvercast_wifi")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseNetworkLocks() {
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
    }

    private fun registerNetworkCallback(app: SilvercastApplication) {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val current = lastSettings ?: return
                val currentIp = resolveLocalIpv4Address()
                if (currentIp == lastLocalIp) return
                lastLocalIp = currentIp
                serviceScope.launch {
                    syncProtocols(app = app, previous = current, settings = current, forceRestart = true)
                }
            }
        }
        networkCallback = callback
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        runCatching { cm.registerNetworkCallback(request, callback) }
    }

    private fun unregisterNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private fun wakeDisplayBriefly() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        @Suppress("DEPRECATION")
        val lock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "silvercast:cast_wake"
        )
        runCatching { lock.acquire(5_000L) }
    }

    private fun launchMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
    }

    private fun ensureNotificationChannels() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SERVICE,
                "Silvercast Receiver",
                NotificationManager.IMPORTANCE_LOW
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_TAKEOVER,
                "Incoming Casts",
                NotificationManager.IMPORTANCE_HIGH
            )
        )
    }

    private fun buildForegroundNotification(text: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Silvercast")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun postIncomingCastNotification(title: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            TAKEOVER_NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_TAKEOVER)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Now Casting")
            .setContentText(title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        manager.notify(TAKEOVER_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val CHANNEL_SERVICE = "silvercast_service"
        private const val CHANNEL_TAKEOVER = "silvercast_takeover"
        private const val NOTIFICATION_ID = 1001
        private const val TAKEOVER_NOTIFICATION_ID = 1003

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ReceiverForegroundService::class.java)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ReceiverForegroundService::class.java))
        }

        fun resolveLocalIpv4Address(): String {
            return runCatching {
                val candidates = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .filter { it.isUp && !it.isLoopback }
                    .flatMap { iface ->
                        iface.inetAddresses.toList()
                            .filterIsInstance<Inet4Address>()
                            .filter { !it.isLoopbackAddress && !it.hostAddress.isNullOrBlank() }
                            .map { addr ->
                                NetworkInterfaceCandidate(
                                    interfaceName = iface.name.orEmpty(),
                                    ipv4Address = addr.hostAddress.orEmpty()
                                )
                            }
                    }
                NetworkAddressSelector.selectPreferredIpv4(candidates)
            }.getOrNull() ?: "127.0.0.1"
        }
    }
}
