package com.cwmoriarty.silvercast.youtube

import com.cwmoriarty.silvercast.core.PlaybackCoordinator
import com.cwmoriarty.silvercast.core.PlaybackState
import com.cwmoriarty.silvercast.core.ProtocolId
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class YouTubeProtocolEngineTest {

    @Test
    fun `launch requests PlaybackCoordinator takeover with WebSessionPlaying Leanback URL`() = runTest {
        val coordinator = PlaybackCoordinator()
        val engine = YouTubeProtocolEngine(
            coordinator = coordinator,
            hostAddressProvider = { "192.168.1.42" },
            port = 56789
        )
        coordinator.register(engine)

        engine.handleIncomingDialLaunch(YouTubeLaunchParams(videoId = "xyz789"))

        val state = coordinator.state.value
        assertTrue(state is PlaybackState.WebSessionPlaying)
        val web = state as PlaybackState.WebSessionPlaying
        assertEquals(ProtocolId.YOUTUBE, web.protocol)
        assertTrue(web.url.contains("https://www.youtube.com/tv"))
        assertTrue(web.url.contains("v=xyz789"))
    }

    @Test
    fun `stopPlayback resets DIAL app state to stopped`() = runTest {
        val coordinator = PlaybackCoordinator()
        val engine = YouTubeProtocolEngine(
            coordinator = coordinator,
            hostAddressProvider = { "192.168.1.42" },
            port = 56789
        )
        coordinator.register(engine)

        engine.handleIncomingDialLaunch(YouTubeLaunchParams(videoId = "xyz789"))
        assertTrue(engine.isSessionRunning())

        engine.stopPlayback()
        assertEquals(false, engine.isSessionRunning())
    }
}
