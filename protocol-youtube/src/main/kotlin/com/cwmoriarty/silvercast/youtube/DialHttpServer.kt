package com.cwmoriarty.silvercast.youtube

import com.cwmoriarty.silvercast.core.HttpResponse
import com.cwmoriarty.silvercast.core.LightweightHttpServer
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

data class YouTubeLaunchParams(
    val videoId: String? = null,
    val pairingCode: String? = null,
    val rawQuery: String = ""
) {
    companion object {
        private const val MAX_PAYLOAD_LENGTH = 8192

        fun isValidPayload(body: String): Boolean {
            val trimmed = body.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_PAYLOAD_LENGTH) return false
            return trimmed.contains('=')
        }

        fun parse(body: String): YouTubeLaunchParams {
            val trimmed = body.trim()
            val map = trimmed.split('&')
                .mapNotNull { pair ->
                    val idx = pair.indexOf('=')
                    if (idx <= 0) null else {
                        val key = pair.substring(0, idx).trim()
                        val rawVal = pair.substring(idx + 1).trim()
                        val decoded = runCatching {
                            URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name())
                        }.getOrDefault(rawVal)
                        key to decoded
                    }
                }
                .toMap()
            return YouTubeLaunchParams(
                videoId = map["v"]?.takeIf { it.isNotBlank() },
                pairingCode = map["pairingCode"]?.takeIf { it.isNotBlank() },
                rawQuery = trimmed
            )
        }
    }
}

object YouTubeLeanbackUrlBuilder {
    fun buildUrl(params: YouTubeLaunchParams): String {
        val parts = mutableListOf<String>()
        params.videoId?.let {
            parts.add("v=${URLEncoder.encode(it, StandardCharsets.UTF_8.name())}")
        }
        params.pairingCode?.let {
            parts.add("pairingCode=${URLEncoder.encode(it, StandardCharsets.UTF_8.name())}")
        }
        return if (parts.isEmpty()) {
            "https://www.youtube.com/tv"
        } else {
            "https://www.youtube.com/tv?${parts.joinToString("&")}"
        }
    }
}

class DialAppStateController(
    private val onLaunch: suspend (YouTubeLaunchParams) -> Unit,
    private val onStop: suspend () -> Unit
) {
    private val running = AtomicBoolean(false)

    fun isRunning(): Boolean = running.get()

    fun markStopped() {
        running.set(false)
    }

    fun markRunning() {
        running.set(true)
    }

    fun renderAppXml(): String {
        val state = if (running.get()) "running" else "stopped"
        val link = if (running.get()) "\n  <link rel=\"run\" href=\"run\"/>" else ""
        return """<?xml version="1.0" encoding="UTF-8"?>
<service xmlns="urn:dial-multiscreen-org:schemas:dial" dialVer="1.7">
  <name>YouTube</name>
  <options allowStop="true"/>
  <state>$state</state>$link
</service>"""
    }

    suspend fun handleLaunchPost(body: String): Int {
        if (!YouTubeLaunchParams.isValidPayload(body)) return 400
        val params = YouTubeLaunchParams.parse(body)
        onLaunch(params)
        running.set(true)
        return 201
    }

    suspend fun handleStopDelete() {
        running.set(false)
        onStop()
    }
}

class DialHttpServer(
    private val port: Int,
    private val udn: String,
    private val hostAddressProvider: () -> String,
    private val deviceNameProvider: () -> String,
    private val appStateController: DialAppStateController
) {
    private var server: LightweightHttpServer? = null
    @Volatile private var cachedName: String? = null
    @Volatile private var cachedDescXml: String = ""

    fun start() {
        stop()
        server = LightweightHttpServer(port = port, maxBodyBytes = MAX_DIAL_BYTES) { req ->
            when {
                req.method == "GET" && req.path == "/ssdp/device-desc.xml" -> {
                    val appUrl = "http://${hostAddressProvider()}:$port/apps/"
                    HttpResponse(
                        statusCode = 200,
                        contentType = XML_CONTENT_TYPE,
                        body = getDeviceDescXml(),
                        headers = mapOf("Application-URL" to appUrl)
                    )
                }
                req.method == "GET" && req.path == "/apps/YouTube" -> {
                    HttpResponse(200, XML_CONTENT_TYPE, appStateController.renderAppXml())
                }
                req.method == "POST" && req.path == "/apps/YouTube" -> {
                    val code = appStateController.handleLaunchPost(req.body)
                    if (code == 201) {
                        val runLocation = "http://${hostAddressProvider()}:$port/apps/YouTube/run"
                        HttpResponse(
                            statusCode = 201,
                            headers = mapOf("LOCATION" to runLocation)
                        )
                    } else {
                        HttpResponse(400, body = "Invalid DIAL launch payload")
                    }
                }
                req.method == "DELETE" && req.path == "/apps/YouTube/run" -> {
                    appStateController.handleStopDelete()
                    HttpResponse(200)
                }
                else -> HttpResponse(404, body = "Not Found")
            }
        }.also { it.start() }
    }

    fun stop() {
        server?.stop()
        server = null
    }

    private fun getDeviceDescXml(): String {
        val currentName = deviceNameProvider()
        if (cachedName != currentName) {
            cachedDescXml = buildDeviceDescriptionXml(currentName, udn)
            cachedName = currentName
        }
        return cachedDescXml
    }

    companion object {
        private const val MAX_DIAL_BYTES = 8192
        private const val XML_CONTENT_TYPE = "text/xml; charset=utf-8"

        fun buildDeviceDescriptionXml(friendlyName: String, udn: String): String {
            val escaped = friendlyName
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
            return """<?xml version="1.0" encoding="utf-8"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <device>
    <deviceType>urn:dial-multiscreen-org:device:dial:1</deviceType>
    <friendlyName>$escaped</friendlyName>
    <manufacturer>Silvercast</manufacturer>
    <modelName>Silvercast Receiver</modelName>
    <UDN>$udn</UDN>
  </device>
</root>"""
        }
    }
}
