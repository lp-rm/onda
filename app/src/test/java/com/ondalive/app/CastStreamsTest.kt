package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CastStreamsTest {
    @Test
    fun `passes HLS and DASH links directly to the receiver`() {
        val hls = "https://example.com/live/playlist.M3U8?token=test"
        val dash = "https://example.com/live/manifest.mpd"

        assertEquals(listOf(CastStream(hls, HLS_MIME_TYPE)), castStreams(channel(hls), null, false))
        assertEquals(listOf(CastStream(dash, DASH_MIME_TYPE)), castStreams(channel(dash), null, false))
    }

    @Test
    fun `tries HLS first for Xtream TS while preserving encoded path and query`() {
        val url = "http://example.com:8080/provider/live/demo/p%40ss/42.ts?token=a%2Bb"
        val hls = "http://example.com:8080/provider/live/demo/p%40ss/42.m3u8?token=a%2Bb"

        assertEquals(
            listOf(CastStream(hls, HLS_MIME_TYPE), CastStream(url, "video/mp2t")),
            castStreams(channel(url), null, true),
        )
        assertEquals(listOf(CastStream(url, "video/mp2t")), castStreams(channel(url), null, false))
    }

    @Test
    fun `honors detected HLS and rejects streams requiring phone request headers`() {
        val url = "https://example.com/live/channel"
        val stream = channel(url)

        assertEquals(listOf(CastStream(url, HLS_MIME_TYPE)), castStreams(stream, HLS_MIME_TYPE, false))
        assertTrue(castStreams(stream.copy(headers = mapOf("Referer" to "https://example.com/")), null, false).isEmpty())
        assertTrue(castStreams(channel("file:///local.m3u8"), null, false).isEmpty())
    }

    @Test
    fun `tries the live HLS endpoint for short Xtream links from imported files`() {
        val url = "http://example.com:8080/demo/p%40ss/42?token=a%2Bb"
        val hls = "http://example.com:8080/live/demo/p%40ss/42.m3u8?token=a%2Bb"
        assertEquals(
            listOf(CastStream(hls, HLS_MIME_TYPE), CastStream(url, "video/mp2t")),
            castStreams(channel(url), null, false),
        )
    }

    private fun channel(url: String) = Channel("test", "Test channel", "Live", url)
}
