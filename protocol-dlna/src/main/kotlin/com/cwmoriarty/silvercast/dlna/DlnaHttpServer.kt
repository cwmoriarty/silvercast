package com.cwmoriarty.silvercast.dlna

import com.cwmoriarty.silvercast.core.HttpResponse
import com.cwmoriarty.silvercast.core.LightweightHttpServer

class DlnaHttpServer(
    private val port: Int,
    private val udn: String,
    private val deviceNameProvider: () -> String,
    private val soapHandler: DlnaSoapHandler
) {
    private var server: LightweightHttpServer? = null
    @Volatile private var cachedName: String? = null
    @Volatile private var cachedDescriptionXml: String = ""

    fun start() {
        stop()
        server = LightweightHttpServer(port = port, maxBodyBytes = MAX_SOAP_BYTES) { req ->
            when {
                req.method == "GET" && req.path == "/description.xml" -> {
                    HttpResponse(200, XML_CONTENT_TYPE, getDescriptionXml())
                }
                req.method == "GET" && req.path == "/avtransport/scpd.xml" -> {
                    HttpResponse(200, XML_CONTENT_TYPE, AV_TRANSPORT_SCPD_XML)
                }
                req.method == "GET" && req.path == "/renderingcontrol/scpd.xml" -> {
                    HttpResponse(200, XML_CONTENT_TYPE, RENDERING_CONTROL_SCPD_XML)
                }
                req.method == "GET" && req.path == "/connectionmanager/scpd.xml" -> {
                    HttpResponse(200, XML_CONTENT_TYPE, CONNECTION_MANAGER_SCPD_XML)
                }
                req.method == "POST" && (
                    req.path == "/avtransport/control" ||
                        req.path == "/renderingcontrol/control" ||
                        req.path == "/connectionmanager/control"
                    ) -> {
                    val action = req.header("SOAPACTION").orEmpty()
                    val resp = soapHandler.handle(req.path, action, req.body)
                    HttpResponse(resp.statusCode, XML_CONTENT_TYPE, resp.body)
                }
                else -> HttpResponse(404, body = "Not Found")
            }
        }.also { it.start() }
    }

    fun stop() {
        server?.stop()
        server = null
    }

    private fun getDescriptionXml(): String {
        val currentName = deviceNameProvider()
        if (cachedName != currentName) {
            cachedDescriptionXml = buildDeviceDescriptionXml(currentName, udn)
            cachedName = currentName
        }
        return cachedDescriptionXml
    }

    companion object {
        private const val MAX_SOAP_BYTES = 65_536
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
    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
    <friendlyName>$escaped</friendlyName>
    <manufacturer>Silvercast</manufacturer>
    <modelName>Silvercast Receiver</modelName>
    <UDN>$udn</UDN>
    <serviceList>
      <service>
        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
        <SCPDURL>/avtransport/scpd.xml</SCPDURL>
        <controlURL>/avtransport/control</controlURL>
        <eventSubURL>/avtransport/event</eventSubURL>
      </service>
      <service>
        <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
        <SCPDURL>/renderingcontrol/scpd.xml</SCPDURL>
        <controlURL>/renderingcontrol/control</controlURL>
        <eventSubURL>/renderingcontrol/event</eventSubURL>
      </service>
      <service>
        <serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:ConnectionManager</serviceId>
        <SCPDURL>/connectionmanager/scpd.xml</SCPDURL>
        <controlURL>/connectionmanager/control</controlURL>
        <eventSubURL>/connectionmanager/event</eventSubURL>
      </service>
    </serviceList>
  </device>
</root>"""
        }

        const val AV_TRANSPORT_SCPD_XML = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <actionList>
    <action><name>SetAVTransportURI</name></action>
    <action><name>Play</name></action>
    <action><name>Pause</name></action>
    <action><name>Stop</name></action>
    <action><name>Seek</name></action>
    <action><name>GetTransportInfo</name></action>
    <action><name>GetPositionInfo</name></action>
    <action><name>GetMediaInfo</name></action>
  </actionList>
  <serviceStateTable/>
</scpd>"""

        const val RENDERING_CONTROL_SCPD_XML = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <actionList>
    <action><name>GetVolume</name></action>
    <action><name>SetVolume</name></action>
    <action><name>GetMute</name></action>
    <action><name>SetMute</name></action>
  </actionList>
  <serviceStateTable/>
</scpd>"""

        const val CONNECTION_MANAGER_SCPD_XML = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <actionList>
    <action><name>GetProtocolInfo</name></action>
  </actionList>
  <serviceStateTable/>
</scpd>"""
    }
}
