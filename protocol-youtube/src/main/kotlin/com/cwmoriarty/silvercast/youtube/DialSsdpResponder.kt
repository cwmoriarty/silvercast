package com.cwmoriarty.silvercast.youtube

import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class DialSsdpResponder(
    private val udn: String,
    private val locationUrlProvider: () -> String
) {
    private var socket: MulticastSocket? = null
    private var listenJob: Job? = null

    fun start(scope: CoroutineScope) {
        stop()
        val group = InetAddress.getByName(MULTICAST_ADDRESS)
        val ms = MulticastSocket(null).apply {
            reuseAddress = true
            soTimeout = 1_500
            bind(InetSocketAddress(SSDP_PORT))
            @Suppress("DEPRECATION")
            joinGroup(group)
        }
        socket = ms

        listenJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(4096)
            while (isActive && !ms.isClosed) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    ms.receive(packet)
                    val message = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    if (shouldRespond(message)) {
                        val responseBytes = buildResponse(locationUrlProvider(), udn)
                            .toByteArray(Charsets.UTF_8)
                        val reply = DatagramPacket(responseBytes, responseBytes.size, packet.address, packet.port)
                        ms.send(reply)
                    }
                } catch (_: Exception) {
                    // Timeout or transient network error; loop continues while active.
                }
            }
        }
    }

    fun stop() {
        listenJob?.cancel()
        listenJob = null
        val ms = socket
        socket = null
        if (ms != null) {
            runCatching {
                val group = InetAddress.getByName(MULTICAST_ADDRESS)
                @Suppress("DEPRECATION")
                ms.leaveGroup(group)
            }
            runCatching { ms.close() }
        }
    }

    companion object {
        const val MULTICAST_ADDRESS = "239.255.255.250"
        const val SSDP_PORT = 1900
        const val DIAL_ST = "urn:dial-multiscreen-org:service:dial:1"

        fun shouldRespond(rawMessage: String): Boolean {
            if (!rawMessage.startsWith("M-SEARCH", ignoreCase = true)) return false
            val st = rawMessage.lineSequence()
                .firstOrNull { it.startsWith("ST:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?: return false
            return st.equals(DIAL_ST, ignoreCase = true) || st.equals("ssdp:all", ignoreCase = true)
        }

        fun buildResponse(locationUrl: String, udn: String): String {
            return buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("CACHE-CONTROL: max-age=1800\r\n")
                append("EXT:\r\n")
                append("LOCATION: $locationUrl\r\n")
                append("SERVER: Android/Silvercast UPnP/1.1 DIAL/1.7\r\n")
                append("ST: $DIAL_ST\r\n")
                append("USN: $udn::$DIAL_ST\r\n")
                append("BOOTID.UPNP.ORG: 1\r\n\r\n")
            }
        }
    }
}
