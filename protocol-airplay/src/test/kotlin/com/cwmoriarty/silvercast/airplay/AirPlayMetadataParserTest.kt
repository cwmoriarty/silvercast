package com.cwmoriarty.silvercast.airplay

import com.cwmoriarty.silvercast.core.MediaMetadata
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AirPlayMetadataParserTest {

    private fun tlv(tag: String, value: String): ByteArray {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(8 + bytes.size)
            .put(tag.toByteArray(Charsets.US_ASCII))
            .putInt(bytes.size)
            .put(bytes)
            .array()
    }

    private fun wrapMlit(vararg children: ByteArray): ByteArray {
        val inner = ByteArrayOutputStream()
        children.forEach { inner.write(it) }
        val innerBytes = inner.toByteArray()
        return ByteBuffer.allocate(8 + innerBytes.size)
            .put("mlit".toByteArray(Charsets.US_ASCII))
            .putInt(innerBytes.size)
            .put(innerBytes)
            .array()
    }

    @Test
    fun `parses valid DMAP minm, asar, and asal tags inside mlit container`() {
        val payload = wrapMlit(
            tlv("minm", "Midnight City"),
            tlv("asar", "M83"),
            tlv("asal", "Hurry Up, We're Dreaming")
        )

        val result = AirPlayMetadataParser.parseDmap(payload, MediaMetadata(title = "AirPlay"))

        assertEquals("Midnight City", result.title)
        assertEquals("M83", result.artist)
        assertEquals("Hurry Up, We're Dreaming", result.album)
    }

    @Test
    fun `preserves existing metadata when DMAP payload is truncated or malformed`() {
        val existing = MediaMetadata(title = "Existing Song", artist = "Existing Artist")
        val truncated = byteArrayOf('m'.code.toByte(), 'i'.code.toByte(), 'n'.code.toByte(), 'm'.code.toByte(), 0, 0, 0, 50, 'A'.code.toByte())

        assertEquals(existing, AirPlayMetadataParser.parseDmap(byteArrayOf(), existing))
        assertEquals(existing, AirPlayMetadataParser.parseDmap(truncated, existing))
    }

    @Test
    fun `handles signed 32-bit TLV length overflow without throwing`() {
        val existing = MediaMetadata(title = "Safe Title", artist = "Safe Artist")
        // offset=0, length=0x7FFFFFF8 -> offset + 8 + length wraps negative if not guarded safely
        val overflowPayload = byteArrayOf(
            'm'.code.toByte(), 'i'.code.toByte(), 'n'.code.toByte(), 'm'.code.toByte(),
            0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xF8.toByte(),
            'A'.code.toByte(), 'B'.code.toByte()
        )
        assertEquals(existing, AirPlayMetadataParser.parseDmap(overflowPayload, existing))
    }
}
