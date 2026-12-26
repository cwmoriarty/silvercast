package com.cwmoriarty.silvercast.core

import java.net.HttpURLConnection
import java.net.URI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LightweightHttpServerTest {

    @Test
    fun `handles GET, POST, DELETE, custom headers, 404, and 413 payload limit`() {
        val server = LightweightHttpServer(port = 0, maxBodyBytes = 64) { req ->
            when {
                req.method == "GET" && req.path == "/ping" -> HttpResponse(
                    statusCode = 200,
                    contentType = "text/xml; charset=utf-8",
                    body = "<ok/>",
                    headers = mapOf("Application-URL" to "http://127.0.0.1/apps/")
                )
                req.method == "POST" && req.path == "/echo" -> HttpResponse(
                    statusCode = 201,
                    contentType = "text/plain; charset=utf-8",
                    body = "${req.header("SOAPACTION")}:${req.body}",
                    headers = mapOf("LOCATION" to "http://127.0.0.1/apps/run")
                )
                req.method == "DELETE" && req.path == "/run" -> HttpResponse(statusCode = 200)
                else -> HttpResponse(statusCode = 404, body = "Not Found")
            }
        }

        val startNs = System.nanoTime()
        server.start()
        val startMs = (System.nanoTime() - startNs) / 1_000_000L
        val port = server.boundPort
        assertTrue(port > 0)
        assertTrue(startMs < 200, "Expected fast startup (<200ms), was ${startMs}ms")

        try {
            // GET with custom header
            val getConn = URI.create("http://127.0.0.1:$port/ping").toURL().openConnection() as HttpURLConnection
            assertEquals(200, getConn.responseCode)
            assertEquals("http://127.0.0.1/apps/", getConn.getHeaderField("Application-URL"))
            assertEquals("<ok/>", getConn.inputStream.bufferedReader().readText())
            getConn.disconnect()

            // POST with case-insensitive header
            val postConn = (URI.create("http://127.0.0.1:$port/echo").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("soapaction", "\"#Play\"")
                outputStream.use { it.write("hello".toByteArray()) }
            }
            assertEquals(201, postConn.responseCode)
            assertEquals("http://127.0.0.1/apps/run", postConn.getHeaderField("LOCATION"))
            assertEquals("\"#Play\":hello", postConn.inputStream.bufferedReader().readText())
            postConn.disconnect()

            // POST exceeding maxBodyBytes -> 413
            val bigConn = (URI.create("http://127.0.0.1:$port/echo").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                outputStream.use { it.write("x".repeat(128).toByteArray()) }
            }
            assertEquals(413, bigConn.responseCode)
            bigConn.disconnect()

            // DELETE
            val delConn = (URI.create("http://127.0.0.1:$port/run").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
            }
            assertEquals(200, delConn.responseCode)
            delConn.disconnect()

            // 404
            val missConn = URI.create("http://127.0.0.1:$port/missing").toURL().openConnection() as HttpURLConnection
            assertEquals(404, missConn.responseCode)
            missConn.disconnect()
        } finally {
            server.stop()
        }
    }
}
