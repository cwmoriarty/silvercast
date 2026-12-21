package com.cwmoriarty.silvercast.youtube

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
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
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    fun start() {
        stop()
        server = embeddedServer(CIO, port = port) {
            routing {
                get("/ssdp/device-desc.xml") {
                    val appUrl = "http://${hostAddressProvider()}:$port/apps/"
                    call.response.header("Application-URL", appUrl)
                    call.respondText(
                        buildDeviceDescriptionXml(deviceNameProvider(), udn),
                        ContentType.Text.Xml
                    )
                }
                get("/apps/YouTube") {
                    call.respondText(appStateController.renderAppXml(), ContentType.Text.Xml)
                }
                post("/apps/YouTube") {
                    val contentLength = call.request.headers["Content-Length"]?.toLongOrNull() ?: 0L
                    if (contentLength > 8192L) {
                        call.respond(HttpStatusCode.PayloadTooLarge, "DIAL payload too large")
                        return@post
                    }
                    val body = call.receiveText()
                    val code = appStateController.handleLaunchPost(body)
                    if (code == 201) {
                        val runLocation = "http://${hostAddressProvider()}:$port/apps/YouTube/run"
                        call.response.header("LOCATION", runLocation)
                        call.respond(HttpStatusCode.Created)
                    } else {
                        call.respond(HttpStatusCode.BadRequest, "Invalid DIAL launch payload")
                    }
                }
                delete("/apps/YouTube/run") {
                    appStateController.handleStopDelete()
                    call.respond(HttpStatusCode.OK)
                }
            }
        }.start(wait = false)
    }

    fun stop() {
        runCatching { server?.stop(250, 500) }
        server = null
    }

    companion object {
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
