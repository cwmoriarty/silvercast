package com.cwmoriarty.silvercast.airplay

data class ParsedNalUnit(
    val data: ByteArray,
    val isCodecConfig: Boolean
)

object AirPlayNalParser {

    /**
     * Splits an Annex-B byte stream (which UxPlay often delivers as concatenated SPS+PPS+IDR)
     * into individual NAL units (each retaining its start code) classified as codec config vs frame.
     */
    fun splitAnnexB(buffer: ByteArray, isH265: Boolean): List<ParsedNalUnit> {
        if (buffer.size < 4) return emptyList()

        val startIndices = mutableListOf<Int>()
        var i = 0
        while (i <= buffer.size - 3) {
            val isFourByte = i <= buffer.size - 4 &&
                buffer[i] == 0.toByte() &&
                buffer[i + 1] == 0.toByte() &&
                buffer[i + 2] == 0.toByte() &&
                buffer[i + 3] == 1.toByte()
            val isThreeByte = !isFourByte &&
                buffer[i] == 0.toByte() &&
                buffer[i + 1] == 0.toByte() &&
                buffer[i + 2] == 1.toByte()
            if (isFourByte) {
                startIndices.add(i)
                i += 4
            } else if (isThreeByte) {
                startIndices.add(i)
                i += 3
            } else {
                i++
            }
        }

        if (startIndices.isEmpty()) return emptyList()

        val result = ArrayList<ParsedNalUnit>(startIndices.size)
        for (idx in startIndices.indices) {
            val start = startIndices[idx]
            val end = if (idx + 1 < startIndices.size) startIndices[idx + 1] else buffer.size
            val headerOffset = if (
                start + 3 < end &&
                buffer[start] == 0.toByte() &&
                buffer[start + 1] == 0.toByte() &&
                buffer[start + 2] == 0.toByte() &&
                buffer[start + 3] == 1.toByte()
            ) {
                start + 4
            } else {
                start + 3
            }
            if (headerOffset >= end) continue
            val headerByte = buffer[headerOffset].toInt() and 0xFF
            val isConfig = if (isH265) {
                val nalType = (headerByte shr 1) and 0x3F
                nalType == 32 || nalType == 33 || nalType == 34 // VPS / SPS / PPS
            } else {
                val nalType = headerByte and 0x1F
                nalType == 7 || nalType == 8 // SPS / PPS
            }
            result.add(ParsedNalUnit(buffer.copyOfRange(start, end), isConfig))
        }
        return result
    }
}
