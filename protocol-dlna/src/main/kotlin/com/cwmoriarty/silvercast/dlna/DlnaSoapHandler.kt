package com.cwmoriarty.silvercast.dlna

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

interface DlnaCallbacks {
    suspend fun onSetUri(uri: String, metadataXml: String?)
    suspend fun onPlay()
    suspend fun onPause()
    suspend fun onStop()
    suspend fun onSeek(positionMs: Long)
    suspend fun onSetVolume(volume: Float)
    suspend fun onSetMute(mute: Boolean)
    fun getTransportState(): String
    fun getPositionMs(): Long
    fun getDurationMs(): Long
    fun getCurrentUri(): String
    fun getVolume(): Float
    fun isMuted(): Boolean
}

data class SoapResponse(
    val statusCode: Int,
    val body: String
)

class DlnaSoapHandler(private val callbacks: DlnaCallbacks) {

    suspend fun handle(servicePath: String, soapActionHeader: String, body: String): SoapResponse {
        val action = soapActionHeader.trim().trim('"').substringAfter('#')
        return when (action) {
            "SetAVTransportURI" -> {
                val uri = unescapeXml(extractElement(body, "CurrentURI").orEmpty())
                val metadata = extractElement(body, "CurrentURIMetaData")
                callbacks.onSetUri(uri, metadata)
                okResponse(AV_TRANSPORT_NS, "SetAVTransportURIResponse", "")
            }
            "Play" -> {
                callbacks.onPlay()
                okResponse(AV_TRANSPORT_NS, "PlayResponse", "")
            }
            "Pause" -> {
                callbacks.onPause()
                okResponse(AV_TRANSPORT_NS, "PauseResponse", "")
            }
            "Stop" -> {
                callbacks.onStop()
                okResponse(AV_TRANSPORT_NS, "StopResponse", "")
            }
            "Seek" -> {
                val target = extractElement(body, "Target").orEmpty()
                parseDurationMs(target)?.let { callbacks.onSeek(it) }
                okResponse(AV_TRANSPORT_NS, "SeekResponse", "")
            }
            "GetTransportInfo" -> {
                val inner = "<CurrentTransportState>${callbacks.getTransportState()}</CurrentTransportState>" +
                    "<CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>"
                okResponse(AV_TRANSPORT_NS, "GetTransportInfoResponse", inner)
            }
            "GetPositionInfo" -> {
                val duration = formatDuration(callbacks.getDurationMs())
                val relTime = formatDuration(callbacks.getPositionMs())
                val uri = escapeXml(callbacks.getCurrentUri())
                val inner = "<Track>1</Track><TrackDuration>$duration</TrackDuration>" +
                    "<TrackMetaData></TrackMetaData><TrackURI>$uri</TrackURI>" +
                    "<RelTime>$relTime</RelTime><AbsTime>$relTime</AbsTime>" +
                    "<RelCount>0</RelCount><AbsCount>0</AbsCount>"
                okResponse(AV_TRANSPORT_NS, "GetPositionInfoResponse", inner)
            }
            "GetMediaInfo" -> {
                val duration = formatDuration(callbacks.getDurationMs())
                val uri = escapeXml(callbacks.getCurrentUri())
                val inner = "<NrTracks>1</NrTracks><MediaDuration>$duration</MediaDuration>" +
                    "<CurrentURI>$uri</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>" +
                    "<NextURI></NextURI><NextURIMetaData></NextURIMetaData>" +
                    "<PlayMedium>NETWORK</PlayMedium><RecordMedium>NOT_IMPLEMENTED</RecordMedium>" +
                    "<WriteStatus>NOT_IMPLEMENTED</WriteStatus>"
                okResponse(AV_TRANSPORT_NS, "GetMediaInfoResponse", inner)
            }
            "SetVolume" -> {
                val desired = extractElement(body, "DesiredVolume")?.toIntOrNull() ?: 50
                callbacks.onSetVolume((desired.coerceIn(0, 100)) / 100f)
                okResponse(RENDERING_CONTROL_NS, "SetVolumeResponse", "")
            }
            "GetVolume" -> {
                val pct = (callbacks.getVolume().coerceIn(0f, 1f) * 100).toInt()
                okResponse(RENDERING_CONTROL_NS, "GetVolumeResponse", "<CurrentVolume>$pct</CurrentVolume>")
            }
            "SetMute" -> {
                val raw = extractElement(body, "DesiredMute")?.trim()
                val mute = raw == "1" || raw.equals("true", ignoreCase = true)
                callbacks.onSetMute(mute)
                okResponse(RENDERING_CONTROL_NS, "SetMuteResponse", "")
            }
            "GetMute" -> {
                val value = if (callbacks.isMuted()) "1" else "0"
                okResponse(RENDERING_CONTROL_NS, "GetMuteResponse", "<CurrentMute>$value</CurrentMute>")
            }
            "GetProtocolInfo" -> {
                val sinks = "http-get:*:audio/mpeg:*,http-get:*:audio/flac:*,http-get:*:audio/mp4:*," +
                    "http-get:*:audio/wav:*,http-get:*:video/mp4:*,http-get:*:video/x-matroska:*," +
                    "http-get:*:application/vnd.apple.mpegurl:*"
                okResponse(
                    CONNECTION_MANAGER_NS,
                    "GetProtocolInfoResponse",
                    "<Source></Source><Sink>$sinks</Sink>"
                )
            }
            else -> faultResponse(401, "Invalid Action")
        }
    }

    private fun okResponse(namespace: String, responseTag: String, innerXml: String): SoapResponse {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:$responseTag xmlns:u="$namespace">$innerXml</u:$responseTag>
  </s:Body>
</s:Envelope>"""
        return SoapResponse(200, xml)
    }

    private fun faultResponse(errorCode: Int, description: String): SoapResponse {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <s:Fault>
      <faultcode>s:Client</faultcode>
      <faultstring>UPnPError</faultstring>
      <detail>
        <UPnPError xmlns="urn:schemas-upnp-org:control-1-0">
          <errorCode>$errorCode</errorCode>
          <errorDescription>$description</errorDescription>
        </UPnPError>
      </detail>
    </s:Fault>
  </s:Body>
</s:Envelope>"""
        return SoapResponse(500, xml)
    }

    private fun extractElement(xml: String, tagName: String): String? {
        // Fast path for standard un-prefixed tags like <CurrentURI>...</CurrentURI>
        val openToken = "<$tagName>"
        val start = xml.indexOf(openToken)
        if (start >= 0) {
            val contentStart = start + openToken.length
            val end = xml.indexOf("</$tagName>", contentStart)
            if (end >= contentStart) {
                return xml.substring(contentStart, end)
            }
        }
        val regex = elementRegexCache.computeIfAbsent(tagName) { tag ->
            Regex(
                "<(?:[a-zA-Z0-9_-]+:)?${Regex.escape(tag)}(?:\\s[^>]*)?>(.*?)</(?:[a-zA-Z0-9_-]+:)?${Regex.escape(tag)}>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
        }
        return regex.find(xml)?.groupValues?.getOrNull(1)
    }

    private fun parseDurationMs(value: String): Long? {
        val parts = value.trim().split(":")
        if (parts.size != 3) return null
        val h = parts[0].toLongOrNull() ?: return null
        val m = parts[1].toLongOrNull() ?: return null
        val s = parts[2].substringBefore('.').toLongOrNull() ?: return null
        return ((h * 3600) + (m * 60) + s) * 1000L
    }

    private fun formatDuration(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L)) / 1000L
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    private fun escapeXml(input: String): String {
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    private fun unescapeXml(input: String): String {
        return input
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }

    companion object {
        private val elementRegexCache = ConcurrentHashMap<String, Regex>()
        const val AV_TRANSPORT_NS = "urn:schemas-upnp-org:service:AVTransport:1"
        const val RENDERING_CONTROL_NS = "urn:schemas-upnp-org:service:RenderingControl:1"
        const val CONNECTION_MANAGER_NS = "urn:schemas-upnp-org:service:ConnectionManager:1"
    }
}
