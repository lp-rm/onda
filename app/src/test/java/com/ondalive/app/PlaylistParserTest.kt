package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class PlaylistParserTest {
    @Test
    fun `reads BOM quoted attributes relative assets and channel headers`() {
        val source = "\uFEFF" + """
            #EXTM3U
            #EXTINF:-1 tvg-id="news-1" tvg-logo="logos/city, news.png" group-title="City, News",City News, HD
            #EXTVLCOPT:http-user-agent=Provider Player/2.0
            #EXTVLCOPT:http-referrer=https://station.example/watch?region=1
            #KODIPROP:inputstream.adaptive.manifest_type=hls
            streams/city?token=a%2Bb
        """.trimIndent()
        val channel = parse(source).channels.single()

        assertEquals("City News, HD", channel.name)
        assertEquals("City, News", channel.group)
        assertEquals("https://example.com/iptv/logos/city,%20news.png", channel.logo)
        assertEquals("https://example.com/iptv/streams/city?token=a%2Bb", channel.url)
        assertEquals(HLS_MIME_TYPE, channel.mimeType)
        assertEquals(
            mapOf("User-Agent" to "Provider Player/2.0", "Referer" to "https://station.example/watch?region=1"),
            channel.headers,
        )
    }

    @Test
    fun `renders independent entries with optional metadata`() {
        val result = parse(
            """
            #EXTM3U
            #EXTINF:-1 group-title="",First
            #EXTGRP:Local
            #EXTVLCOPT:http-referer=https://station.example/
            https://one.example/channel.M3U8?quality=auto
            #EXTINF:-1 tvg-name='Second',
            //two.example/stream.mpd
            https://three.example/channel.ts
            """.trimIndent(),
        )

        assertEquals(listOf("First", "Second", "channel.ts"), result.channels.map { it.name })
        assertEquals(listOf("Local", DEFAULT_CHANNEL_GROUP, DEFAULT_CHANNEL_GROUP), result.channels.map { it.group })
        assertEquals(listOf(HLS_MIME_TYPE, DASH_MIME_TYPE, null), result.channels.map { it.mimeType })
        assertEquals("https://two.example/stream.mpd", result.channels[1].url)
        assertTrue(result.channels[1].headers.isEmpty())
        assertFalse(result.isHlsManifest)
    }

    @Test
    fun `keeps identity across provider token changes and distinguishes repeated ids`() {
        fun withToken(token: String, variants: List<String>) = parse(variants.joinToString("\n") { variant ->
            "#EXTINF:-1 tvg-id=\"station\",Station $variant\nhttps://example.com/$token/channel-$variant"
        }).channels.associateBy { it.name }

        val first = withToken("first", listOf("HD", "SD"))
        val refreshed = withToken("new", listOf("SD", "HD"))

        assertNotEquals(first.getValue("Station HD").id, first.getValue("Station SD").id)
        assertEquals(first.mapValues { it.value.id }, refreshed.mapValues { it.value.id })
        assertNotEquals(first.getValue("Station HD").url, refreshed.getValue("Station HD").url)
    }

    @Test
    fun `recognizes HLS media and master manifests instead of treating segments as channels`() {
        val media = parse("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\nsegment.ts")
        val master = parse("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=300000\nvideo.m3u8")

        assertTrue(media.isHlsManifest)
        assertTrue(master.isHlsManifest)
        assertTrue(media.channels.isEmpty())
        assertTrue(master.channels.isEmpty())
    }

    @Test
    fun `ignores unsupported protocols and plain server error bodies`() {
        assertTrue(parse("Access denied").channels.isEmpty())
        assertTrue(parse("#EXTM3U\nfile:///path/to/movie.mp4\nudp://239.0.0.1:1234").channels.isEmpty())
    }

    @Test
    fun `decodes supported stream URL headers and leaves the address query intact`() {
        val source = """
            #EXTM3U
            #EXTINF:-1,First
            #EXTVLCOPT:http-user-agent=Default Player
            streams/one.m3u8?token=a+b%7Cc|user-agent=New+Player%2F1%2B2&Referrer=https%3A%2F%2Fstation.example%2F%3Fx%3D1%26y%3D2&origin=https://station.example&Cookie=secret
            #EXTINF:-1,Second
            streams/two.m3u8|User-Agent=invalid%0D%0AHeader%3A+value&Referer=invalid%ZZ
            |User-Agent=missing+address
        """.trimIndent()
        val channels = parse(source).channels

        assertEquals(2, channels.size)
        assertEquals("https://example.com/iptv/streams/one.m3u8?token=a+b%7Cc", channels[0].url)
        assertEquals(
            mapOf(
                "User-Agent" to "New Player/1+2",
                "Referer" to "https://station.example/?x=1&y=2",
                "Origin" to "https://station.example",
            ),
            channels[0].headers,
        )
        assertTrue(channels[1].headers.isEmpty())
    }

    @Test
    fun `keeps the current response path for query-only relative references`() {
        val channel = parse("#EXTM3U\n#EXTINF:-1,Station\n?channel=1%2B2").channels.single()

        assertEquals("https://example.com/iptv/list.m3u?channel=1%2B2", channel.url)
    }

    @Test
    fun `discovers an XMLTV source and keeps station identifiers and names`() {
        val result = parse(
            """
            #EXTM3U X-TVG-URL="file:///guide.xml, guides/guide.xml.gz" tvg-url="https://other.example/guide.xml"
            #EXTINF:-1 tvg-id="station.one" tvg-name="Station One",Screen name
            https://example.com/live.m3u8
            """.trimIndent(),
        )

        assertEquals("https://example.com/iptv/guides/guide.xml.gz", result.epgUrl)
        assertEquals("station.one", result.channels.single().tvgId)
        assertEquals("Station One", result.channels.single().tvgName)
    }

    @Test
    fun `recognizes alternate playlist guide attributes`() {
        for (attribute in listOf("url-tvg", "tvg-url")) {
            val playlist = "#EXTM3U $attribute='https://example.com/guide.xml'\nhttps://example.com/live.m3u8"
            assertEquals("https://example.com/guide.xml", parse(playlist).epgUrl)
        }
    }

    @Test
    fun `derives a provider guide without reencoding the credentials`() {
        val source = URI("https://example.com:8443/provider/get.php?type=m3u_plus&password=a%26b%2Bc&username=user+name")

        assertEquals(
            "https://example.com:8443/provider/xmltv.php?username=user+name&password=a%26b%2Bc",
            xtreamXmltvUrl(source),
        )
        assertEquals(null, xtreamXmltvUrl(URI("https://example.com/get.php?username=user")))
        assertEquals(null, xtreamXmltvUrl(URI("https://example.com/playlist.php?username=user&password=pass")))
    }

    private fun parse(source: String): PlaylistParser.Result =
        PlaylistParser.parse(source.reader(), "playlist", URI("https://example.com/iptv/list.m3u"))
}
