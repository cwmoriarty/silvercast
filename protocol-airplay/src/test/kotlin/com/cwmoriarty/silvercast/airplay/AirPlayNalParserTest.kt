package com.cwmoriarty.silvercast.airplay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AirPlayNalParserTest {

    @Test
    fun `splits concatenated H264 SPS, PPS, and IDR into separate codec-config and frame NALs`() {
        val packet = byteArrayOf(
            0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1E, // SPS (type 7)
            0, 0, 0, 1, 0x68, 0xCE.toByte(),    // PPS (type 8)
            0, 0, 0, 1, 0x65, 0x88.toByte(), 0x84.toByte() // IDR (type 5)
        )

        val nals = AirPlayNalParser.splitAnnexB(packet, isH265 = false)

        assertEquals(3, nals.size)
        assertTrue(nals[0].isCodecConfig)
        assertTrue(nals[1].isCodecConfig)
        assertFalse(nals[2].isCodecConfig)
        assertEquals(8, nals[0].data.size)
        assertEquals(6, nals[1].data.size)
        assertEquals(7, nals[2].data.size)
    }

    @Test
    fun `splits concatenated H265 VPS, SPS, PPS, and IDR correctly`() {
        val packet = byteArrayOf(
            0, 0, 0, 1, 0x40, 0x01, // VPS (type 32 -> (0x40 >> 1) & 0x3F = 32)
            0, 0, 0, 1, 0x42, 0x01, // SPS (type 33)
            0, 0, 0, 1, 0x44, 0x01, // PPS (type 34)
            0, 0, 0, 1, 0x26, 0x01  // IDR_W_RADL (type 19)
        )

        val nals = AirPlayNalParser.splitAnnexB(packet, isH265 = true)

        assertEquals(4, nals.size)
        assertTrue(nals[0].isCodecConfig)
        assertTrue(nals[1].isCodecConfig)
        assertTrue(nals[2].isCodecConfig)
        assertFalse(nals[3].isCodecConfig)
    }

    @Test
    fun `handles empty or start-code-less buffers safely`() {
        assertTrue(AirPlayNalParser.splitAnnexB(byteArrayOf(), isH265 = false).isEmpty())
    }
}
