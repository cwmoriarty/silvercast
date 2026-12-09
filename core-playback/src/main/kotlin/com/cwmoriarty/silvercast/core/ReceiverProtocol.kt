package com.cwmoriarty.silvercast.core

import kotlinx.coroutines.flow.StateFlow

interface ReceiverProtocol {
    val id: ProtocolId
    val status: StateFlow<ProtocolStatus>

    suspend fun start(deviceName: String)
    suspend fun stop()
    suspend fun stopPlayback()
    suspend fun handleCommand(command: PlaybackCommand)
}
