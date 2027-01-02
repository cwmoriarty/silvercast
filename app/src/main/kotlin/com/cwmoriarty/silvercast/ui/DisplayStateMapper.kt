package com.cwmoriarty.silvercast.ui

import com.cwmoriarty.silvercast.core.PlaybackState
import com.cwmoriarty.silvercast.settings.SilvercastSettings

enum class DisplaySurface {
    AMBIENT_CLOCK,
    NOW_PLAYING,
    MEDIA3_VIDEO,
    MIRRORING,
    YOUTUBE_WEBVIEW
}

object DisplayStateMapper {

    fun surfaceFor(state: PlaybackState): DisplaySurface = when (state) {
        is PlaybackState.Idle, is PlaybackState.Error -> DisplaySurface.AMBIENT_CLOCK
        is PlaybackState.AudioPlaying -> DisplaySurface.NOW_PLAYING
        is PlaybackState.VideoPlaying -> DisplaySurface.MEDIA3_VIDEO
        is PlaybackState.Mirroring -> DisplaySurface.MIRRORING
        is PlaybackState.WebSessionPlaying -> DisplaySurface.YOUTUBE_WEBVIEW
    }

    fun activeProtocolLabels(settings: SilvercastSettings): List<String> = buildList {
        if (settings.dlnaEnabled) add("DLNA")
        if (settings.youtubeEnabled) add("YouTube TV")
        if (settings.airplayEnabled) add("AirPlay 2")
        if (settings.spotifyEnabled) add("Spotify Connect")
    }
}
