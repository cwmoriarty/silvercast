package com.cwmoriarty.silvercast.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

class PlaybackCoordinator {
    private val mutex = Mutex()
    private val protocols = ConcurrentHashMap<ProtocolId, ReceiverProtocol>()
    private val _state = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    fun register(protocol: ReceiverProtocol) {
        protocols[protocol.id] = protocol
    }

    fun registeredProtocols(): List<ReceiverProtocol> = protocols.values.toList()

    suspend fun requestTakeover(protocolId: ProtocolId, newState: PlaybackState) {
        mutex.withLock {
            val previousProtocolId = _state.value.activeProtocol
            if (previousProtocolId != null && previousProtocolId != protocolId) {
                protocols[previousProtocolId]?.stopPlayback()
            }
            _state.value = newState
        }
    }

    suspend fun updateState(
        protocolId: ProtocolId,
        transform: (PlaybackState) -> PlaybackState
    ) {
        mutex.withLock {
            if (_state.value.activeProtocol == protocolId) {
                _state.value = transform(_state.value)
            }
        }
    }

    suspend fun clearIfActive(protocolId: ProtocolId) {
        mutex.withLock {
            if (_state.value.activeProtocol == protocolId) {
                _state.value = PlaybackState.Idle
            }
        }
    }

    suspend fun dispatchCommand(command: PlaybackCommand) {
        val sanitized = when (command) {
            is PlaybackCommand.SetVolume -> PlaybackCommand.SetVolume(command.volume.coerceIn(0f, 1f))
            else -> command
        }
        val activeId = mutex.withLock { _state.value.activeProtocol } ?: return
        protocols[activeId]?.handleCommand(sanitized)
        if (sanitized is PlaybackCommand.Stop) {
            clearIfActive(activeId)
        }
    }
}
