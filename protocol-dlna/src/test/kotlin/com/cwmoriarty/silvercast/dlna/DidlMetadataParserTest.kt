package com.cwmoriarty.silvercast.dlna

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DidlMetadataParserTest {

    @Test
    fun `parses standard DIDL-Lite title artist album and artwork`() {
        val xml = """
            <DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"
                       xmlns:dc="http://purl.org/dc/elements/1.1/"
                       xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
              <item id="1" parentID="0" restricted="1">
                <dc:title>Midnight City</dc:title>
                <upnp:artist>M83</upnp:artist>
                <upnp:album>Hurry Up, We're Dreaming</upnp:album>
                <upnp:albumArtURI>http://192.168.1.10:8080/art.jpg</upnp:albumArtURI>
                <upnp:class>object.item.audioItem.musicTrack</upnp:class>
              </item>
            </DIDL-Lite>
        """.trimIndent()

        val result = DidlMetadataParser.parse(xml, "http://192.168.1.10/track.flac")

        assertEquals("Midnight City", result.metadata.title)
        assertEquals("M83", result.metadata.artist)
        assertEquals("Hurry Up, We're Dreaming", result.metadata.album)
        assertEquals("http://192.168.1.10:8080/art.jpg", result.metadata.artworkUrl)
        assertEquals(false, result.isVideo)
    }

    @Test
    fun `decodes double-escaped HTML entities from BubbleUPnP and Plex`() {
        val escaped = "&lt;DIDL-Lite&gt;&lt;item&gt;&lt;dc:title&gt;Rock &amp;amp; Roll&lt;/dc:title&gt;" +
            "&lt;dc:creator&gt;Led Zeppelin&lt;/dc:creator&gt;" +
            "&lt;upnp:class&gt;object.item.videoItem.movie&lt;/upnp:class&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;"

        val result = DidlMetadataParser.parse(escaped, "http://192.168.1.10/movie.mp4")

        assertEquals("Rock & Roll", result.metadata.title)
        assertEquals("Led Zeppelin", result.metadata.artist)
        assertEquals(true, result.isVideo)
    }

    @Test
    fun `falls back to URL filename when DIDL XML is malformed or blank`() {
        val malformed = DidlMetadataParser.parse("<broken><xml", "http://192.168.1.10/media/Summer%20Vibes.mp3")
        assertEquals("Summer Vibes", malformed.metadata.title)
        assertNull(malformed.metadata.artist)
        assertEquals(false, malformed.isVideo)

        val videoFallback = DidlMetadataParser.parse("", "http://192.168.1.10/clips/vacation.mp4?token=1")
        assertEquals("vacation", videoFallback.metadata.title)
        assertEquals(true, videoFallback.isVideo)
    }

    @Test
    fun `decodes numeric XML entities, CDATA sections, and infers video from res protocolInfo`() {
        val xml = """
            <DIDL-Lite xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
              <item id="2" parentID="0" restricted="1">
                <dc:title><![CDATA[Don&#39;t Stop &amp; Go &#x27;26]]></dc:title>
                <upnp:artist>Queen&#39;s Band</upnp:artist>
                <res protocolInfo="http-get:*:video/mp4:*">http://192.168.1.10:32400/library/parts/123</res>
              </item>
            </DIDL-Lite>
        """.trimIndent()

        val result = DidlMetadataParser.parse(xml, "http://192.168.1.10:32400/library/parts/123")

        assertEquals("Don't Stop & Go '26", result.metadata.title)
        assertEquals("Queen's Band", result.metadata.artist)
        assertEquals(true, result.isVideo)
    }
}
