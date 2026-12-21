package com.cwmoriarty.silvercast.dlna

import com.cwmoriarty.silvercast.core.MediaMetadata
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ParsedDidl(
    val metadata: MediaMetadata,
    val isVideo: Boolean
)

object DidlMetadataParser {
    private val videoExtensions = setOf("mp4", "mkv", "webm", "m3u8", "mov", "avi", "ts", "m4v")

    private val titleRegex = tagRegex("dc:title")
    private val artistRegex = tagRegex("upnp:artist")
    private val creatorRegex = tagRegex("dc:creator")
    private val albumRegex = tagRegex("upnp:album")
    private val artRegex = tagRegex("upnp:albumArtURI")
    private val classRegex = tagRegex("upnp:class")
    private val resProtocolInfoRegex = Regex(
        """<res\b[^>]*\bprotocolInfo\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val cdataRegex = Regex("""<!\[CDATA\[(.*?)]]>""", RegexOption.DOT_MATCHES_ALL)
    private val numericEntityRegex = Regex("""&#(x?[0-9a-fA-F]+);""")

    fun parse(didlXml: String?, fallbackUrl: String): ParsedDidl {
        val decoded = decodeEntities(didlXml.orEmpty()).trim()
        val title = extractTag(decoded, titleRegex)
            ?.let { cleanValue(it) }
            ?.takeIf { it.isNotBlank() }
            ?: fallbackTitleFromUrl(fallbackUrl)

        val artist = (extractTag(decoded, artistRegex) ?: extractTag(decoded, creatorRegex))
            ?.let { cleanValue(it) }
            ?.takeIf { it.isNotBlank() }

        val album = extractTag(decoded, albumRegex)
            ?.let { cleanValue(it) }
            ?.takeIf { it.isNotBlank() }

        val artworkUrl = extractTag(decoded, artRegex)
            ?.let { cleanValue(it) }
            ?.takeIf { it.isNotBlank() }

        val upnpClass = extractTag(decoded, classRegex)?.lowercase().orEmpty()
        val protocolInfo = resProtocolInfoRegex.find(decoded)?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
        val isVideo = when {
            upnpClass.contains("videoitem") -> true
            upnpClass.contains("audioitem") -> false
            protocolInfo.contains("video/") -> true
            protocolInfo.contains("audio/") -> false
            else -> isVideoUrl(fallbackUrl)
        }

        return ParsedDidl(
            metadata = MediaMetadata(
                title = title,
                artist = artist,
                album = album,
                artworkUrl = artworkUrl
            ),
            isVideo = isVideo
        )
    }

    private fun tagRegex(tagName: String): Regex = Regex(
        "<${Regex.escape(tagName)}(?:\\s[^>]*)?>(.*?)</${Regex.escape(tagName)}>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )

    private fun extractTag(xml: String, regex: Regex): String? {
        if (xml.isBlank()) return null
        return regex.find(xml)?.groupValues?.getOrNull(1)
    }

    private fun cleanValue(raw: String): String {
        val unwrapped = cdataRegex.replace(raw) { it.groupValues[1] }
        return decodeEntities(unwrapped).trim()
    }

    private fun decodeEntities(input: String): String {
        var current = input
        repeat(3) {
            val named = current
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&")
            val next = numericEntityRegex.replace(named) { match ->
                val token = match.groupValues[1]
                val codePoint = if (token.startsWith("x", ignoreCase = true)) {
                    token.substring(1).toIntOrNull(16)
                } else {
                    token.toIntOrNull(10)
                }
                if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                    String(Character.toChars(codePoint))
                } else {
                    match.value
                }
            }
            if (next == current) return current
            current = next
        }
        return current
    }

    private fun fallbackTitleFromUrl(url: String): String {
        val cleanPath = url.substringBefore('?').substringBefore('#')
        val lastSegment = cleanPath.substringAfterLast('/', "").trim()
        if (lastSegment.isBlank()) return "DLNA Media"
        val decoded = runCatching {
            URLDecoder.decode(lastSegment, StandardCharsets.UTF_8.name())
        }.getOrDefault(lastSegment)
        return decoded.substringBeforeLast('.').ifBlank { decoded }
    }

    private fun isVideoUrl(url: String): Boolean {
        val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
        return ext in videoExtensions
    }
}
