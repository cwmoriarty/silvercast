package com.cwmoriarty.silvercast.airplay

import com.cwmoriarty.silvercast.core.MediaMetadata
import kotlin.math.pow

object AirPlayMetadataParser {

    /**
     * Parses Apple DAAP/DMAP TLV metadata frames (`minm`, `asar`, `asal`) sent over RAOP.
     * Truncated or invalid frames leave [existing] fields untouched.
     */
    fun parseDmap(bytes: ByteArray, existing: MediaMetadata): MediaMetadata {
        if (bytes.size < 8) return existing

        var title = existing.title
        var artist = existing.artist
        var album = existing.album

        parseTlvRange(bytes, 0, bytes.size) { tag, valueBytes ->
            val text = String(valueBytes, Charsets.UTF_8).trim()
            if (text.isNotEmpty()) {
                when (tag) {
                    "minm" -> title = text
                    "asar" -> artist = text
                    "asal" -> album = text
                }
            }
        }

        return existing.copy(title = title, artist = artist, album = album)
    }

    /**
     * Converts RAOP decibel attenuation (-30 dB..0 dB, or <= -144 dB for mute) to linear 0f..1f.
     */
    fun dbToLinearVolume(volumeDb: Float): Float {
        if (volumeDb <= -144f) return 0f
        if (volumeDb >= 0f) return 1f
        return 10.0.pow((volumeDb / 20.0)).toFloat().coerceIn(0f, 1f)
    }

    private fun parseTlvRange(
        bytes: ByteArray,
        start: Int,
        end: Int,
        onLeaf: (tag: String, value: ByteArray) -> Unit
    ) {
        var offset = start
        while (offset + 8 <= end) {
            val tag = String(bytes, offset, 4, Charsets.US_ASCII)
            val length = ((bytes[offset + 4].toInt() and 0xFF) shl 24) or
                ((bytes[offset + 5].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 6].toInt() and 0xFF) shl 8) or
                (bytes[offset + 7].toInt() and 0xFF)

            if (length < 0 || length > end - offset - 8) {
                return
            }

            val valueStart = offset + 8
            val valueEnd = valueStart + length

            if (tag == "mlit" || tag == "cmst") {
                parseTlvRange(bytes, valueStart, valueEnd, onLeaf)
            } else {
                onLeaf(tag, bytes.copyOfRange(valueStart, valueEnd))
            }
            offset = valueEnd
        }
    }
}
