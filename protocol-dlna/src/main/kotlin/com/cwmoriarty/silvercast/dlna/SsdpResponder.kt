package com.cwmoriarty.silvercast.dlna

import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SsdpResponder(
    private val udn: String,
    private val locationUrlProvider: () -> String
) {
    @Volatile private var socket: MulticastSocket? = null
    private var listenJob: Job? = null

    fun start(scope: CoroutineScope) {
        stop()
        val group = InetAddress.getByName(MULTICAST_ADDRESS)
        val ms = MulticastSocket(null).apply {
            reuseAddress = true
            bind(InetSocketAddress(SSDP_PORT))
            @Suppress("DEPRECATION")
            joinGroup(group)
        }
        socket = ms

        listenJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(4096)
            val packet = DatagramPacket(buffer, buffer.size)
            sendNotify(ms, group, "ssdp:alive")
            launch {
                delay(150L)
                if (isActive && !ms.isClosed) {
                    sendNotify(ms, group, "ssdp:alive")
                }
            }
            while (isActive && !ms.isClosed) {
                try {
                    packet.length = buffer.size
                    ms.receive(packet)
                    val message = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    if (shouldRespond(message)) {
                        val st = extractHeader(message, "ST") ?: MEDIA_RENDERER_ST
                        val targets = if (st.equals("ssdp:all", ignoreCase = true)) {
                            listOf("upnp:rootdevice", MEDIA_RENDERER_ST)
                        } else {
                            listOf(st)
                        }
                        val location = locationUrlProvider()
                        targets.forEach { target ->
                            val responseBytes = buildResponse(target, location, udn)
                                .toByteArray(Charsets.UTF_8)
                            val reply = DatagramPacket(responseBytes, responseBytes.size, packet.address, packet.port)
                            ms.send(reply)
                        }
                    }
                } catch (_: Exception) {
                    if (ms.isClosed) break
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
                sendNotify(ms, group, "ssdp:byebye")
                @Suppress("DEPRECATION")
                ms.leaveGroup(group)
            }
            runCatching { ms.close() }
        }
    }

    private fun sendNotify(ms: MulticastSocket, group: InetAddress, nts: String) {
        val location = locationUrlProvider()
        SUPPORTED_TARGETS.forEach { nt ->
            val msg = buildString {
                append("NOTIFY * HTTP/1.1\r\n")
                append("HOST: $MULTICAST_ADDRESS:$SSDP_PORT\r\n")
                if (nts == "ssdp:alive") {
                    append("CACHE-CONTROL: max-age=1800\r\n")
                    append("LOCATION: $location\r\n")
                    append("SERVER: Android/Silvercast UPnP/1.1 Silvercast/1.0\r\n")
                }
                append("NT: $nt\r\n")
                append("NTS: $nts\r\n")
                append("USN: $udn::$nt\r\n\r\n")
            }
            val bytes = msg.toByteArray(Charsets.UTF_8)
            runCatching { ms.send(DatagramPacket(bytes, bytes.size, group, SSDP_PORT)) }
        }
    }

    companion object {
        const val MULTICAST_ADDRESS = "239.255.255.250"
        const val SSDP_PORT = 1900
        const val MEDIA_RENDERER_ST = "urn:schemas-upnp-org:device:MediaRenderer:1"
        const val AV_TRANSPORT_ST = "urn:schemas-upnp-org:service:AVTransport:1"
        const val RENDERING_CONTROL_ST = "urn:schemas-upnp-org:service:RenderingControl:1"
        const val CONNECTION_MANAGER_ST = "urn:schemas-upnp-org:service:ConnectionManager:1"

        private val SUPPORTED_TARGETS = setOf(
            "upnp:rootdevice",
            MEDIA_RENDERER_ST,
            AV_TRANSPORT_ST,
            RENDERING_CONTROL_ST,
            CONNECTION_MANAGER_ST
        )

        fun shouldRespond(rawMessage: String): Boolean {
            if (!rawMessage.startsWith("M-SEARCH", ignoreCase = true)) return false
            val st = extractHeader(rawMessage, "ST") ?: return false
            return st.equals("ssdp:all", ignoreCase = true) ||
                SUPPORTED_TARGETS.any { it.equals(st, ignoreCase = true) }
        }

        fun buildResponse(searchTarget: String, locationUrl: String, udn: String): String {
            return buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("CACHE-CONTROL: max-age=1800\r\n")
                append("EXT:\r\n")
                append("LOCATION: $locationUrl\r\n")
                append("SERVER: Android/Silvercast UPnP/1.1 Silvercast/1.0\r\n")
                append("ST: $searchTarget\r\n")
                append("USN: $udn::$searchTarget\r\n\r\n")
            }
        }

        private fun extractHeader(message: String, headerName: String): String? {
            return message.lineSequence()
                .firstOrNull { it.startsWith("$headerName:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
        }
    }
}
