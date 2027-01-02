package com.cwmoriarty.silvercast

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.cwmoriarty.silvercast.core.PlaybackCommand
import com.cwmoriarty.silvercast.core.PlaybackState
import com.cwmoriarty.silvercast.service.ReceiverForegroundService
import com.cwmoriarty.silvercast.settings.SilvercastSettings
import com.cwmoriarty.silvercast.ui.AmbientClockScreen
import com.cwmoriarty.silvercast.ui.DisplayStateMapper
import com.cwmoriarty.silvercast.ui.DisplaySurface
import com.cwmoriarty.silvercast.ui.Media3VideoScreen
import com.cwmoriarty.silvercast.ui.MirroringScreen
import com.cwmoriarty.silvercast.ui.NowPlayingScreen
import com.cwmoriarty.silvercast.ui.SettingsSheet
import com.cwmoriarty.silvercast.ui.YouTubeWebViewScreen
import com.cwmoriarty.silvercast.ui.theme.SilvercastTheme
import com.cwmoriarty.silvercast.youtube.YouTubeProtocolEngine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var overlayPermissionGranted by mutableStateOf(false)
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Receiver notification fallback uses system state dynamically */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureDisplayWindow()
        requestNotificationsIfNeeded()
        ReceiverForegroundService.start(this)
        overlayPermissionGranted = Settings.canDrawOverlays(this)

        val app = application as SilvercastApplication

        setContent {
            val playbackState by app.playbackCoordinator.state.collectAsState()
            val settings by app.settingsRepository.settings.collectAsState(initial = SilvercastSettings())
            var showSettings by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()

            LaunchedEffect(settings.keepScreenOn) {
                if (settings.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            SilvercastTheme(darkTheme = true) {
                Box(modifier = Modifier.fillMaxSize()) {
                    when (DisplayStateMapper.surfaceFor(playbackState)) {
                        DisplaySurface.AMBIENT_CLOCK -> AmbientClockScreen(
                            deviceName = settings.deviceName,
                            activeProtocols = DisplayStateMapper.activeProtocolLabels(settings),
                            idleDimSeconds = settings.idleDimSeconds,
                            onOpenSettings = { showSettings = true }
                        )
                        DisplaySurface.NOW_PLAYING -> {
                            val audio = playbackState as? PlaybackState.AudioPlaying
                            if (audio != null) {
                                NowPlayingScreen(
                                    state = audio,
                                    onCommand = { cmd ->
                                        scope.launch { app.playbackCoordinator.dispatchCommand(cmd) }
                                    },
                                    onOpenSettings = { showSettings = true }
                                )
                            }
                        }
                        DisplaySurface.MEDIA3_VIDEO -> {
                            val video = playbackState as? PlaybackState.VideoPlaying
                            if (video != null) {
                                Media3VideoScreen(
                                    state = video,
                                    player = app.media3PlayerController.player,
                                    onCommand = { cmd ->
                                        scope.launch { app.playbackCoordinator.dispatchCommand(cmd) }
                                    }
                                )
                            }
                        }
                        DisplaySurface.MIRRORING -> {
                            val mirroring = playbackState as? PlaybackState.Mirroring
                            if (mirroring != null) {
                                MirroringScreen(
                                    state = mirroring,
                                    decoder = app.airPlayVideoDecoder,
                                    onStop = {
                                        scope.launch {
                                            app.playbackCoordinator.dispatchCommand(PlaybackCommand.Stop)
                                        }
                                    }
                                )
                            }
                        }
                        DisplaySurface.YOUTUBE_WEBVIEW -> {
                            val web = playbackState as? PlaybackState.WebSessionPlaying
                            if (web != null) {
                                val ytEngine = remember(app) {
                                    app.playbackCoordinator.registeredProtocols()
                                        .filterIsInstance<YouTubeProtocolEngine>()
                                        .firstOrNull()
                                }
                                YouTubeWebViewScreen(
                                    state = web,
                                    onBindStopHook = { hook -> ytEngine?.onStopWebView = hook },
                                    onStop = {
                                        scope.launch {
                                            app.playbackCoordinator.dispatchCommand(PlaybackCommand.Stop)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    if (showSettings) {
                        SettingsSheet(
                            settings = settings,
                            hasOverlayPermission = overlayPermissionGranted,
                            onUpdateSettings = { block ->
                                scope.launch { app.settingsRepository.update(block) }
                            },
                            onRequestOverlayPermission = { openOverlayPermissionSettings() },
                            onOpenYouTubeTv = {
                                val ytEngine = app.playbackCoordinator.registeredProtocols()
                                    .filterIsInstance<YouTubeProtocolEngine>()
                                    .firstOrNull()
                                scope.launch { ytEngine?.openManualSession() }
                            },
                            onDismiss = { showSettings = false },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        overlayPermissionGranted = Settings.canDrawOverlays(this)
    }

    private fun configureDisplayWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
    }
}
