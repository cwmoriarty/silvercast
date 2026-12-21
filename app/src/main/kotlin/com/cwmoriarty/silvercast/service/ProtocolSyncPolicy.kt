package com.cwmoriarty.silvercast.service

import com.cwmoriarty.silvercast.core.ProtocolId
import com.cwmoriarty.silvercast.settings.SilvercastSettings

object ProtocolSyncPolicy {

    fun isEnabled(protocolId: ProtocolId, settings: SilvercastSettings): Boolean = when (protocolId) {
        ProtocolId.DLNA -> settings.dlnaEnabled
        ProtocolId.YOUTUBE -> settings.youtubeEnabled
        ProtocolId.AIRPLAY -> settings.airplayEnabled
        ProtocolId.SPOTIFY -> settings.spotifyEnabled
    }

    fun shouldRestartProtocol(
        protocolId: ProtocolId,
        previous: SilvercastSettings?,
        next: SilvercastSettings,
        forceRestart: Boolean
    ): Boolean {
        if (forceRestart || previous == null) return true
        if (previous.deviceName != next.deviceName) return true
        return isEnabled(protocolId, previous) != isEnabled(protocolId, next)
    }
}
