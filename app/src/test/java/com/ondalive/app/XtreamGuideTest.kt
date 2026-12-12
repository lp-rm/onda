package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XtreamGuideTest {
    private val source = "https://provider.test:8443/tv/get.php?username=tv%2Btest&password=p%40ss%2Fword&type=m3u_plus"
    private val account = requireNotNull(XtreamOnDemand.from(Playlist("account", "Test", emptyList(), source)))

    private fun guide(path: String) = account.shortGuideUrl(
        Channel("local-id", "Station", "Live", "https://cdn.test$path", tvgId = "station.pt"),
    )?.toASCIIString()

    @Test
    fun `requests use saved provider and live stream number only`() {
        val expected = "https://provider.test:8443/tv/player_api.php?username=tv%2Btest&password=p%40ss%2Fword" +
            "&action=get_short_epg&stream_id=8123&limit=48"
        assertEquals(expected, guide("/live/foo/bar/8123.ts?token=other"))
        assertEquals(expected, guide("/feeds/live/foo/bar/8123.m3u8"))
        assertEquals(expected, guide("/tv/foo/bar/8123"))
        assertEquals(expected, guide("/foo/bar/8123"))
        assertNull(guide("/movie/foo/bar/8123.ts"))
        assertNull(guide("/series/foo/bar/8123.m3u8"))
        assertNull(guide("/live/foo/bar/8123%26other.ts"))
        assertNull(guide("/live/foo/bar/playlist.m3u8"))
    }

    @Test
    fun `decodes Portuguese programme text and normalizes seconds and milliseconds`() {
        assertEquals(
            Programme("Telejornal – Edição da Noite", 1_798_000_000_000L, 1_798_003_600_000L, "Ação em Lisboa"),
            shortGuideProgramme(1_798_000_000, 1_798_003_600, "VGVsZWpvcm5hbCDigJMgRWRpw6fDo28gZGEgTm9pdGU=", "QcOnw6NvIGVtIExpc2JvYQ=="),
        )
        assertEquals(
            Programme("News", 1_798_000_000_000L, 1_798_003_600_000L, "Portugal hoje"),
            shortGuideProgramme(1_798_000_000_000L, 1_798_003_600_000L, "News", "Portugal hoje"),
        )
        assertNull(shortGuideProgramme(0, 1_798_003_600, "News", null))
        assertNull(shortGuideProgramme(1_798_003_600, 1_798_000_000, "News", null))
        assertNull(shortGuideProgramme(1_798_000_000, 1_798_003_600, " ", null))
    }
}
