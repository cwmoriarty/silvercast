package com.cwmoriarty.silvercast.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackCoordinatorTest {

    private class FakeProtocol(override val id: ProtocolId) : ReceiverProtocol {
        private val _status = MutableStateFlow(ProtocolStatus.STOPPED)
        override val status: StateFlow<ProtocolStatus> = _status

        var startCount = 0
        var stopCount = 0
        var stopPlaybackCount = 0
        val receivedCommands = mutableListOf<PlaybackCommand>()

        override suspend fun start(deviceName: String) {
            startCount++
            _status.value = ProtocolStatus.RUNNING
        }

        override suspend fun stop() {
            stopCount++
            _status.value = ProtocolStatus.STOPPED
        }

        override suspend fun stopPlayback() {
            stopPlaybackCount++
        }

        override suspend fun handleCommand(command: PlaybackCommand) {
            receivedCommands.add(command)
        }
    }

    @Test
    fun `requestTakeover stops previously active protocol before switching state`() = runTest {
        val coordinator = PlaybackCoordinator()
        val dlna = FakeProtocol(ProtocolId.DLNA)
        val youtube = FakeProtocol(ProtocolId.YOUTUBE)
        coordinator.register(dlna)
        coordinator.register(youtube)

        val dlnaState = PlaybackState.AudioPlaying(
            protocol = ProtocolId.DLNA,
            metadata = MediaMetadata(title = "Track 1", artist = "Artist"),
            isPlaying = true,
            positionMs = 0L,
            volume = 0.8f
        )
        coordinator.requestTakeover(ProtocolId.DLNA, dlnaState)
        assertEquals(dlnaState, coordinator.state.value)
        assertEquals(0, dlna.stopPlaybackCount)

        val ytState = PlaybackState.WebSessionPlaying(
            protocol = ProtocolId.YOUTUBE,
            url = "https://www.youtube.com/tv?v=abc123",
            title = "YouTube TV",
            volume = 0.8f
        )
        coordinator.requestTakeover(ProtocolId.YOUTUBE, ytState)

        assertEquals(1, dlna.stopPlaybackCount)
        assertEquals(0, youtube.stopPlaybackCount)
        assertEquals(ytState, coordinator.state.value)
    }

    @Test
    fun `rapid back-to-back takeovers serialize cleanly with only last protocol active`() = runTest {
        val coordinator = PlaybackCoordinator()
        val dlna = FakeProtocol(ProtocolId.DLNA)
        val youtube = FakeProtocol(ProtocolId.YOUTUBE)
        coordinator.register(dlna)
        coordinator.register(youtube)

        val dlnaState1 = PlaybackState.AudioPlaying(
            protocol = ProtocolId.DLNA,
            metadata = MediaMetadata(title = "First"),
            isPlaying = true,
            positionMs = 0L,
            volume = 0.5f
        )
        val ytState = PlaybackState.WebSessionPlaying(
            protocol = ProtocolId.YOUTUBE,
            url = "https://www.youtube.com/tv?v=xyz",
            title = "Video",
            volume = 0.5f
        )
        val dlnaState2 = PlaybackState.AudioPlaying(
            protocol = ProtocolId.DLNA,
            metadata = MediaMetadata(title = "Final"),
            isPlaying = true,
            positionMs = 0L,
            volume = 0.5f
        )

        val jobs = listOf(
            async { coordinator.requestTakeover(ProtocolId.DLNA, dlnaState1) },
            async { coordinator.requestTakeover(ProtocolId.YOUTUBE, ytState) },
            async { coordinator.requestTakeover(ProtocolId.DLNA, dlnaState2) }
        )
        jobs.awaitAll()

        val finalState = coordinator.state.value
        assertTrue(finalState is PlaybackState.AudioPlaying)
        assertEquals(ProtocolId.DLNA, (finalState as PlaybackState.AudioPlaying).protocol)
        assertEquals(1, youtube.stopPlaybackCount)
    }

    @Test
    fun `updateState ignores updates from non-active protocol`() = runTest {
        val coordinator = PlaybackCoordinator()
        val dlna = FakeProtocol(ProtocolId.DLNA)
        val youtube = FakeProtocol(ProtocolId.YOUTUBE)
        coordinator.register(dlna)
        coordinator.register(youtube)

        val ytState = PlaybackState.WebSessionPlaying(
            protocol = ProtocolId.YOUTUBE,
            url = "https://www.youtube.com/tv",
            title = "YouTube",
            volume = 0.7f
        )
        coordinator.requestTakeover(ProtocolId.YOUTUBE, ytState)

        coordinator.updateState(ProtocolId.DLNA) { PlaybackState.Idle }
        assertEquals(ytState, coordinator.state.value)
    }

    @Test
    fun `dispatchCommand routes to active protocol and clamps SetVolume to 0f to 1f`() = runTest {
        val coordinator = PlaybackCoordinator()
        val dlna = FakeProtocol(ProtocolId.DLNA)
        coordinator.register(dlna)

        coordinator.requestTakeover(
            ProtocolId.DLNA,
            PlaybackState.AudioPlaying(
                protocol = ProtocolId.DLNA,
                metadata = MediaMetadata(title = "Song"),
                isPlaying = true,
                positionMs = 0L,
                volume = 0.5f
            )
        )

        coordinator.dispatchCommand(PlaybackCommand.SetVolume(1.5f))
        coordinator.dispatchCommand(PlaybackCommand.SetVolume(-0.2f))
        coordinator.dispatchCommand(PlaybackCommand.Pause)

        assertEquals(
            listOf(
                PlaybackCommand.SetVolume(1.0f),
                PlaybackCommand.SetVolume(0.0f),
                PlaybackCommand.Pause
            ),
            dlna.receivedCommands
        )
    }

    @Test
    fun `clearIfActive resets to Idle only when called by active protocol`() = runTest {
        val coordinator = PlaybackCoordinator()
        val dlna = FakeProtocol(ProtocolId.DLNA)
        val youtube = FakeProtocol(ProtocolId.YOUTUBE)
        coordinator.register(dlna)
        coordinator.register(youtube)

        val ytState = PlaybackState.WebSessionPlaying(
            protocol = ProtocolId.YOUTUBE,
            url = "https://www.youtube.com/tv",
            title = "YouTube",
            volume = 0.6f
        )
        coordinator.requestTakeover(ProtocolId.YOUTUBE, ytState)

        coordinator.clearIfActive(ProtocolId.DLNA)
        assertEquals(ytState, coordinator.state.value)

        coordinator.clearIfActive(ProtocolId.YOUTUBE)
        assertEquals(PlaybackState.Idle, coordinator.state.value)
    }
}
