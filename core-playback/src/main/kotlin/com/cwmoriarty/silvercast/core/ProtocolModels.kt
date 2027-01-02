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
    val durationMs: Long = 0L,
    val artworkBytes: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MediaMetadata) return false
        return title == other.title &&
            artist == other.artist &&
            album == other.album &&
            artworkUrl == other.artworkUrl &&
            durationMs == other.durationMs &&
            artworkBytes.contentEquals(other.artworkBytes)
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + (artist?.hashCode() ?: 0)
        result = 31 * result + (album?.hashCode() ?: 0)
        result = 31 * result + (artworkUrl?.hashCode() ?: 0)
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + (artworkBytes?.contentHashCode() ?: 0)
        return result
    }
}

sealed interface PlaybackState {
    val activeProtocol: ProtocolId?
        get() = when (this) {
            is Idle -> null
            is AudioPlaying -> protocol
            is VideoPlaying -> protocol
            is Mirroring -> protocol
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

    data class Mirroring(
        val protocol: ProtocolId,
        val clientName: String,
        val width: Int,
        val height: Int,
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
