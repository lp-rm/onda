package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class XtreamTest {
    @Test
    fun `normalizes provider address and encodes the explicit credentials`() {
        val source = xtreamSource(" EXAMPLE.com:8443/provider/player_api.php/ ", " Alice&+ ", " Pä ss+%?# ")

        assertEquals("example.com", source.name)
        assertEquals(
            "https://example.com:8443/provider/get.php?username=Alice%26%2B&password=%20P%C3%A4%20ss%2B%25%3F%23%20&type=m3u_plus&output=ts",
            source.playlistUrl.toASCIIString(),
        )
        assertEquals(
            "https://example.com:8443/provider/xmltv.php?username=Alice%26%2B&password=%20P%C3%A4%20ss%2B%25%3F%23%20",
            xtreamXmltvUrl(source.playlistUrl),
        )
    }

    @Test
    fun `keeps the playlist identity across password changes and equivalent URLs`() {
        val first = xtreamSource("https://EXAMPLE.COM:443/provider/get.php", "user", "old")
        val rotated = xtreamSource("example.com/provider/", "user", "new")
        val differentUser = xtreamSource("example.com/provider/", "other", "old")
        val differentProvider = xtreamSource("http://example.com/provider/", "user", "old")

        assertEquals(first.playlistId, rotated.playlistId)
        assertNotEquals(first.playlistUrl, rotated.playlistUrl)
        assertNotEquals(first.playlistId, differentUser.playlistId)
        assertNotEquals(first.playlistId, differentProvider.playlistId)
    }

    @Test
    fun `rejects invalid addresses and omitted login details without exposing inputs`() {
        for (address in listOf(
            "",
            "ftp://example.com",
            "https://user:secret@example.com",
            "https://example.com/?password=secret",
            "https://example.com/#secret",
            "https://example.com:65536",
        )) {
            val failure = assertThrows(PlaylistException::class.java) { xtreamSource(address, "username", "secret") }
            assertFalse(failure.message.orEmpty().contains("secret"))
        }
        assertThrows(PlaylistException::class.java) { xtreamSource("example.com", " ", "secret") }
        assertThrows(PlaylistException::class.java) { xtreamSource("example.com", "username", "") }
    }

    @Test
    fun `filters Xtream on demand routes while retaining live and short link routes`() {
        val source = xtreamSource("http://example.com/provider", "movie", "pass").playlistUrl
        val playlist = """
            #EXTM3U
            #EXTINF:-1,Live
            http://example.com/provider/live/movie/pass/1.ts
            #EXTINF:-1,Short live link
            http://example.com/provider/movie/pass/2
            #EXTINF:-1,Movie
            http://example.com/provider/movie/movie/pass/3.mp4
            #EXTINF:-1,Series
            http://example.com/SERIES/movie/pass/4.mp4
            #EXTINF:-1,Another live channel
            https://third-party.example/stream.m3u8
        """.trimIndent()

        val channels = PlaylistParser.parse(playlist.reader(), "test", source) { isXtreamLiveStream(source, it) }.channels

        assertEquals(listOf("Live", "Short live link", "Another live channel"), channels.map(Channel::name))
        assertEquals(5, PlaylistParser.parse(playlist.reader(), "test", source).channels.size)
    }
}
