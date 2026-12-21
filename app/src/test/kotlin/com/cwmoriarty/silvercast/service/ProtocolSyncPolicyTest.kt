package com.cwmoriarty.silvercast.service

import com.cwmoriarty.silvercast.core.ProtocolId
import com.cwmoriarty.silvercast.settings.SilvercastSettings
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProtocolSyncPolicyTest {

    @Test
    fun `does not restart protocols when only display settings change`() {
        val prev = SilvercastSettings(deviceName = "Kitchen", dlnaEnabled = true, youtubeEnabled = true, keepScreenOn = true)
        val next = prev.copy(keepScreenOn = false, startOnBoot = false, idleDimSeconds = 60)

        assertFalse(ProtocolSyncPolicy.shouldRestartProtocol(ProtocolId.DLNA, prev, next, forceRestart = false))
        assertFalse(ProtocolSyncPolicy.shouldRestartProtocol(ProtocolId.YOUTUBE, prev, next, forceRestart = false))
    }

    @Test
    fun `restarts protocol when deviceName or its own enabled flag changes`() {
        val prev = SilvercastSettings(deviceName = "Kitchen", dlnaEnabled = true, youtubeEnabled = true)
        val renamed = prev.copy(deviceName = "Living Room")
        val dlnaDisabled = prev.copy(dlnaEnabled = false)

        assertTrue(ProtocolSyncPolicy.shouldRestartProtocol(ProtocolId.DLNA, prev, renamed, forceRestart = false))
        assertTrue(ProtocolSyncPolicy.shouldRestartProtocol(ProtocolId.YOUTUBE, prev, renamed, forceRestart = false))
        assertTrue(ProtocolSyncPolicy.shouldRestartProtocol(ProtocolId.DLNA, prev, dlnaDisabled, forceRestart = false))
        assertFalse(ProtocolSyncPolicy.shouldRestartProtocol(ProtocolId.YOUTUBE, prev, dlnaDisabled, forceRestart = false))
    }

    @Test
    fun `restarts all protocols on forced Wi-Fi reconnect`() {
        val prev = SilvercastSettings(deviceName = "Kitchen", dlnaEnabled = true, youtubeEnabled = true)
        assertTrue(ProtocolSyncPolicy.shouldRestartProtocol(ProtocolId.DLNA, prev, prev, forceRestart = true))
    }
}
