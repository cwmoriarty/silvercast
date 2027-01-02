package com.cwmoriarty.silvercast.ui

import com.cwmoriarty.silvercast.core.MediaMetadata
import com.cwmoriarty.silvercast.core.PlaybackState
import com.cwmoriarty.silvercast.core.ProtocolId
import com.cwmoriarty.silvercast.settings.SilvercastSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DisplayStateMapperTest {

    @Test
    fun `maps Idle to AmbientClock, AudioPlaying to NowPlaying, VideoPlaying to Media3Video, WebSessionPlaying to YouTubeWebView`() {
        assertEquals(DisplaySurface.AMBIENT_CLOCK, DisplayStateMapper.surfaceFor(PlaybackState.Idle))
        assertEquals(
            DisplaySurface.NOW_PLAYING,
            DisplayStateMapper.surfaceFor(
                PlaybackState.AudioPlaying(ProtocolId.DLNA, MediaMetadata("Track"), true, 0L, 0.8f)
            )
        )
        assertEquals(
            DisplaySurface.MEDIA3_VIDEO,
            DisplayStateMapper.surfaceFor(
                PlaybackState.VideoPlaying(ProtocolId.DLNA, MediaMetadata("Clip"), "http://x/a.mp4", true, 0L, 0.8f)
            )
        )
        assertEquals(
            DisplaySurface.YOUTUBE_WEBVIEW,
            DisplayStateMapper.surfaceFor(
                PlaybackState.WebSessionPlaying(ProtocolId.YOUTUBE, "https://www.youtube.com/tv", "YouTube TV", 0.8f)
            )
        )
        assertEquals(
            DisplaySurface.MIRRORING,
            DisplayStateMapper.surfaceFor(
                PlaybackState.Mirroring(ProtocolId.AIRPLAY, "iPhone", 1920, 1080, 0.85f)
            )
        )
    }

    @Test
    fun `formats active protocol status pills showing DLNA, YouTube TV, and AirPlay 2 when enabled`() {
        val pills = DisplayStateMapper.activeProtocolLabels(
            SilvercastSettings(dlnaEnabled = true, youtubeEnabled = true, airplayEnabled = true)
        )
        assertEquals(listOf("DLNA", "YouTube TV", "AirPlay 2"), pills)

        val dlnaOnly = DisplayStateMapper.activeProtocolLabels(
            SilvercastSettings(dlnaEnabled = true, youtubeEnabled = false, airplayEnabled = false)
        )
        assertEquals(listOf("DLNA"), dlnaOnly)
    }
}
