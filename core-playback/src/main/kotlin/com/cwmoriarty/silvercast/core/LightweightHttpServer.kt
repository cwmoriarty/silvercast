package com.cwmoriarty.silvercast.core

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class HttpRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String
) {
    fun header(name: String): String? = headers[name.lowercase()]
}

data class HttpResponse(
    val statusCode: Int,
    val contentType: String = "text/plain; charset=utf-8",
    val body: String = "",
    val headers: Map<String, String> = emptyMap()
)

class LightweightHttpServer(
    private val port: Int,
    private val maxBodyBytes: Int = 65_536,
    private val handler: suspend (HttpRequest) -> HttpResponse
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: port

    fun start() {
        stop()
        val ss = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(port))
        }
        serverSocket = ss
        acceptJob = scope.launch {
            while (isActive && !ss.isClosed) {
                val client = try {
                    ss.accept()
                } catch (_: Exception) {
                    if (ss.isClosed) break else continue
                }
                launch { handleClient(client) }
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        val ss = serverSocket
        serverSocket = null
        runCatching { ss?.close() }
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { client ->
            runCatching {
                client.tcpNoDelay = true
                client.soTimeout = 5_000
                val input = BufferedInputStream(client.getInputStream(), 8192)
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawTarget = parts[1]
                val path = rawTarget.substringBefore('?')

                val headers = HashMap<String, String>(12)
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim().lowercase()
                        val value = line.substring(colon + 1).trim()
                        headers[key] = value
                    }
                }

                val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
                if (contentLength > maxBodyBytes) {
                    writeResponse(client, HttpResponse(413, body = "Payload Too Large"))
                    return
                }

                val isChunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
                val bodyBytes = when {
                    isChunked -> readChunkedBody(input, maxBodyBytes)
                    contentLength > 0L -> readFixedBody(input, contentLength.toInt())
                    else -> ByteArray(0)
                }
                if (bodyBytes == null) {
                    writeResponse(client, HttpResponse(413, body = "Payload Too Large"))
                    return
                }

                val request = HttpRequest(
                    method = method,
                    path = path,
                    headers = headers,
                    body = String(bodyBytes, Charsets.UTF_8)
                )
                val response = try {
                    handler(request)
                } catch (_: Exception) {
                    HttpResponse(500, body = "Internal Server Error")
                }
                writeResponse(client, response)
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream(128)
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else String(out.toByteArray(), Charsets.ISO_8859_1)
            }
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.ISO_8859_1)
            }
            if (out.size() > 8192) return null
            out.write(b)
            prev = b
        }
    }

    private fun readFixedBody(input: InputStream, length: Int): ByteArray {
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == length) buffer else buffer.copyOf(offset)
    }

    private fun readChunkedBody(input: InputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input)?.substringBefore(';')?.trim() ?: break
            val chunkSize = sizeLine.toIntOrNull(16) ?: break
            if (chunkSize == 0) {
                readLine(input)
                break
            }
            if (out.size() + chunkSize > limit) return null
            val chunk = readFixedBody(input, chunkSize)
            out.write(chunk)
            readLine(input) // trailing CRLF
        }
        return out.toByteArray()
    }

    private fun writeResponse(socket: Socket, response: HttpResponse) {
        val bodyBytes = response.body.toByteArray(Charsets.UTF_8)
        val reason = when (response.statusCode) {
            200 -> "OK"
            201 -> "Created"
            400 -> "Bad Request"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            500 -> "Internal Server Error"
            else -> "OK"
        }
        val headerBlock = buildString(256) {
            append("HTTP/1.1 ").append(response.statusCode).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(response.contentType).append("\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Connection: close\r\n")
            response.headers.forEach { (k, v) ->
                append(k).append(": ").append(v).append("\r\n")
            }
            append("\r\n")
        }
        val out = socket.getOutputStream()
        out.write(headerBlock.toByteArray(Charsets.ISO_8859_1))
        if (bodyBytes.isNotEmpty()) {
            out.write(bodyBytes)
        }
        out.flush()
    }
}
