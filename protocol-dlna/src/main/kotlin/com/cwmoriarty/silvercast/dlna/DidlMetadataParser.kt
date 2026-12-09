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

    fun parse(didlXml: String?, fallbackUrl: String): ParsedDidl {
        val decoded = decodeEntities(didlXml.orEmpty()).trim()
        val title = extractTag(decoded, "dc:title")
            ?.let { decodeEntities(it).trim() }
            ?.takeIf { it.isNotBlank() }
            ?: fallbackTitleFromUrl(fallbackUrl)

        val artist = (extractTag(decoded, "upnp:artist") ?: extractTag(decoded, "dc:creator"))
            ?.let { decodeEntities(it).trim() }
            ?.takeIf { it.isNotBlank() }

        val album = extractTag(decoded, "upnp:album")
            ?.let { decodeEntities(it).trim() }
            ?.takeIf { it.isNotBlank() }

        val artworkUrl = extractTag(decoded, "upnp:albumArtURI")
            ?.let { decodeEntities(it).trim() }
            ?.takeIf { it.isNotBlank() }

        val upnpClass = extractTag(decoded, "upnp:class")?.lowercase().orEmpty()
        val isVideo = when {
            upnpClass.contains("videoitem") -> true
            upnpClass.contains("audioitem") -> false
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

    private fun extractTag(xml: String, tagName: String): String? {
        if (xml.isBlank()) return null
        val regex = Regex("<${Regex.escape(tagName)}(?:\\s[^>]*)?>(.*?)</${Regex.escape(tagName)}>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        return regex.find(xml)?.groupValues?.getOrNull(1)
    }

    private fun decodeEntities(input: String): String {
        var current = input
        repeat(3) {
            val next = current
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&")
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
