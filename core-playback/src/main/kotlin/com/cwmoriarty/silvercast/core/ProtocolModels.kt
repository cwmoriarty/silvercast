package com.cwmoriarty.silvercast.core

enum class ProtocolId(val displayName: String) {
    DLNA("DLNA"),
    YOUTUBE("YouTube TV"),
    AIRPLAY("AirPlay 2"),
    SPOTIFY("Spotify Connect")
}

enum class ProtocolStatus {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR
}

data class MediaMetadata(
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long = 0L
)

sealed interface PlaybackState {
    val activeProtocol: ProtocolId?
        get() = when (this) {
            is Idle -> null
            is AudioPlaying -> protocol
            is VideoPlaying -> protocol
            is WebSessionPlaying -> protocol
            is Error -> protocol
        }

    data object Idle : PlaybackState

    data class AudioPlaying(
        val protocol: ProtocolId,
        val metadata: MediaMetadata,
        val isPlaying: Boolean,
        val positionMs: Long,
        val volume: Float,
        val mediaUrl: String? = null
    ) : PlaybackState

    data class VideoPlaying(
        val protocol: ProtocolId,
        val metadata: MediaMetadata,
        val mediaUrl: String,
        val isPlaying: Boolean,
        val positionMs: Long,
        val volume: Float
    ) : PlaybackState

    data class WebSessionPlaying(
        val protocol: ProtocolId,
        val url: String,
        val title: String,
        val volume: Float
    ) : PlaybackState

    data class Error(
        val protocol: ProtocolId,
        val message: String
    ) : PlaybackState
}

sealed interface PlaybackCommand {
    data object Play : PlaybackCommand
    data object Pause : PlaybackCommand
    data object Stop : PlaybackCommand
    data object Next : PlaybackCommand
    data object Previous : PlaybackCommand
    data class SeekTo(val positionMs: Long) : PlaybackCommand
    data class SetVolume(val volume: Float) : PlaybackCommand
}
