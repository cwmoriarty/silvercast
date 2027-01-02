package com.cwmoriarty.silvercast.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.cwmoriarty.silvercast.airplay.AirPlayVideoDecoder
import com.cwmoriarty.silvercast.core.PlaybackCommand
import com.cwmoriarty.silvercast.core.PlaybackState
import kotlinx.coroutines.delay

@Composable
fun MirroringScreen(
    state: PlaybackState.Mirroring,
    decoder: AirPlayVideoDecoder,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showOverlay by remember { mutableStateOf(true) }

    BackHandler(onBack = onStop)

    LaunchedEffect(showOverlay) {
        if (showOverlay) {
            delay(4_000L)
            showOverlay = false
        }
    }

    val aspectRatio = (state.width.toFloat() / state.height.coerceAtLeast(1).toFloat())
        .coerceIn(0.4f, 3.0f)
    val latestWidth by rememberUpdatedState(state.width)
    val latestHeight by rememberUpdatedState(state.height)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable { showOverlay = !showOverlay },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    isClickable = false
                    isFocusable = false
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            decoder.attachSurface(holder.surface, latestWidth, latestHeight)
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            decoder.attachSurface(holder.surface, latestWidth, latestHeight)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            decoder.detachSurface()
                        }
                    })
                }
            },
            onRelease = {
                decoder.detachSurface()
            },
            modifier = Modifier.aspectRatio(aspectRatio, matchHeightConstraintsFirst = true)
        )

        if (showOverlay) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = state.clientName,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
                FilledTonalIconButton(onClick = onStop) {
                    Icon(imageVector = Icons.Default.Close, contentDescription = "Disconnect mirroring")
                }
            }
        }
    }
}

@Composable
fun Media3VideoScreen(
    state: PlaybackState.VideoPlaying,
    player: ExoPlayer,
    onCommand: (PlaybackCommand) -> Unit,
    modifier: Modifier = Modifier
) {
    var showOverlay by remember { mutableStateOf(true) }

    BackHandler {
        onCommand(PlaybackCommand.Stop)
    }

    LaunchedEffect(showOverlay) {
        if (showOverlay) {
            delay(4_000L)
            showOverlay = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable { showOverlay = !showOverlay }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    isClickable = false
                    isFocusable = false
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { view -> view.player = player },
            modifier = Modifier.fillMaxSize()
        )

        if (showOverlay) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = state.metadata.title,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
                FilledTonalIconButton(
                    onClick = {
                        onCommand(if (state.isPlaying) PlaybackCommand.Pause else PlaybackCommand.Play)
                    }
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play"
                    )
                }
                FilledTonalIconButton(onClick = { onCommand(PlaybackCommand.Stop) }) {
                    Icon(imageVector = Icons.Default.Close, contentDescription = "Stop")
                }
            }
        }
    }
}

object WebViewUrlGuard {
    fun shouldLoad(lastRequestedUrl: String?, nextRequestedUrl: String): Boolean {
        return lastRequestedUrl != nextRequestedUrl
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeWebViewScreen(
    state: PlaybackState.WebSessionPlaying,
    onBindStopHook: ((() -> Unit)?) -> Unit = {},
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onStop)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    // TV user-agent so YouTube serves the Leanback TV interface
                    settings.userAgentString =
                        "Mozilla/5.0 (SMART-TV; Linux; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/4.0 Chrome/76.0.3809.146 TV Safari/537.36"
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = WebViewClient()
                    webChromeClient = WebChromeClient()
                    tag = state.url
                    loadUrl(state.url)
                    onBindStopHook {
                        Handler(Looper.getMainLooper()).post {
                            runCatching { loadUrl("about:blank") }
                        }
                    }
                }
            },
            update = { webView ->
                val lastRequested = webView.tag as? String
                if (WebViewUrlGuard.shouldLoad(lastRequested, state.url)) {
                    webView.tag = state.url
                    webView.loadUrl(state.url)
                }
            },
            onRelease = { webView ->
                onBindStopHook(null)
                webView.loadUrl("about:blank")
                webView.destroy()
            },
            modifier = Modifier.fillMaxSize()
        )

        FilledTonalIconButton(
            onClick = onStop,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(20.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Stop YouTube",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
