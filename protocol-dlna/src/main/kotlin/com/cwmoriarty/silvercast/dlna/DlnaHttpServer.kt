package com.cwmoriarty.silvercast.dlna

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing

class DlnaHttpServer(
    private val port: Int,
    private val udn: String,
    private val deviceNameProvider: () -> String,
    private val soapHandler: DlnaSoapHandler
) {
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    fun start() {
        stop()
        server = embeddedServer(CIO, port = port) {
            routing {
                get("/description.xml") {
                    call.respondText(
                        buildDeviceDescriptionXml(deviceNameProvider(), udn),
                        ContentType.Text.Xml
                    )
                }
                get("/avtransport/scpd.xml") {
                    call.respondText(AV_TRANSPORT_SCPD_XML, ContentType.Text.Xml)
                }
                get("/renderingcontrol/scpd.xml") {
                    call.respondText(RENDERING_CONTROL_SCPD_XML, ContentType.Text.Xml)
                }
                get("/connectionmanager/scpd.xml") {
                    call.respondText(CONNECTION_MANAGER_SCPD_XML, ContentType.Text.Xml)
                }
                post("/avtransport/control") {
                    if ((call.request.headers["Content-Length"]?.toLongOrNull() ?: 0L) > MAX_SOAP_BYTES) {
                        call.respondText("Payload too large", ContentType.Text.Plain, HttpStatusCode.PayloadTooLarge)
                        return@post
                    }
                    val action = call.request.headers["SOAPACTION"].orEmpty()
                    val body = call.receiveText()
                    val resp = soapHandler.handle("/avtransport/control", action, body)
                    call.respondText(resp.body, ContentType.Text.Xml, HttpStatusCode.fromValue(resp.statusCode))
                }
                post("/renderingcontrol/control") {
                    if ((call.request.headers["Content-Length"]?.toLongOrNull() ?: 0L) > MAX_SOAP_BYTES) {
                        call.respondText("Payload too large", ContentType.Text.Plain, HttpStatusCode.PayloadTooLarge)
                        return@post
                    }
                    val action = call.request.headers["SOAPACTION"].orEmpty()
                    val body = call.receiveText()
                    val resp = soapHandler.handle("/renderingcontrol/control", action, body)
                    call.respondText(resp.body, ContentType.Text.Xml, HttpStatusCode.fromValue(resp.statusCode))
                }
                post("/connectionmanager/control") {
                    if ((call.request.headers["Content-Length"]?.toLongOrNull() ?: 0L) > MAX_SOAP_BYTES) {
                        call.respondText("Payload too large", ContentType.Text.Plain, HttpStatusCode.PayloadTooLarge)
                        return@post
                    }
                    val action = call.request.headers["SOAPACTION"].orEmpty()
                    val body = call.receiveText()
                    val resp = soapHandler.handle("/connectionmanager/control", action, body)
                    call.respondText(resp.body, ContentType.Text.Xml, HttpStatusCode.fromValue(resp.statusCode))
                }
            }
        }.start(wait = false)
    }

    fun stop() {
        runCatching { server?.stop(250, 500) }
        server = null
    }

    companion object {
        private const val MAX_SOAP_BYTES = 65_536L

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
