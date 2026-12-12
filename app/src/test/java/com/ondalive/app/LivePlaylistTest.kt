package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.SequenceInputStream
import java.net.URI
import java.util.Collections

class LivePlaylistTest {
    private val source = URI("https://provider.test/get.php?username=demo&password=access%2Btest&type=m3u_plus&output=ts")

    @Test
    fun `filters an Xtream-size catalog through the bounded importer`() {
        val metadata = "a".repeat(160)
        val catalogBlock = """
            #EXTINF:-1 tvg-name="$metadata" group-title="Cinema",Example movie
            https://provider.test/movie/demo/access%2Btest/700.mp4
            #EXTINF:-1 tvg-name="$metadata" group-title="Series",Example episode
            https://provider.test/series/demo/access%2Btest/800.mp4
        """.trimIndent() + "\n"
        val chunk = catalogBlock.repeat(2048).toByteArray(Charsets.UTF_8)
        val repeatCount = 384 * 1024 * 1024 / chunk.size + 1
        val header = "#EXTM3U x-tvg-url=\"guide.xml\"\n".byteInputStream()
        val live = buildString {
            for (index in 1..28_681) {
                appendLine("#EXTINF:-1 tvg-id=\"station-$index\" group-title=\"Live\",Channel $index")
                appendLine("https://provider.test/live/demo/access%2Btest/$index.ts")
            }
        }.byteInputStream()
        val input = SequenceInputStream(Collections.enumeration(listOf(header) + List(repeatCount) { chunk.inputStream() } + live))

        assertTrue(repeatCount.toLong() * chunk.size > 383L * 1024 * 1024)
        val result = parsePlaylist(input, "test", URI("https://delivery.test/feeds/list.m3u"), liveOnlySource = source)
        assertEquals(28_681, result.channels.size)
        assertEquals("Channel 28681", result.channels.last().name)
        assertEquals("station-28681", result.channels.last().tvgId)
        assertEquals("https://delivery.test/feeds/guide.xml", result.epgUrl)
    }

    @Test
    fun `Xtream login imports live channels when the full catalog exceeds 64 MB`() {
        val metadata = "a".repeat(512)
        val movie = "#EXTINF:-1 tvg-name=\"$metadata\",Movie\nhttps://provider.test/movie/demo/access%2Btest/700.mp4\n"
        val block = movie.repeat(1536).toByteArray(Charsets.UTF_8)
        val blocks = 64 * 1024 * 1024 / block.size + 1
        val header = "#EXTM3U\n".byteInputStream()
        val live = "#EXTINF:-1 tvg-id=\"station\",News\nhttps://provider.test/channels/news\n".byteInputStream()
        val input = SequenceInputStream(Collections.enumeration(listOf(header) + List(blocks) { block.inputStream() } + live))

        val result = parsePlaylist(input, "test", source, xtreamSource = source)

        assertEquals(listOf("News"), result.channels.map(Channel::name))
        assertEquals("station", result.channels.single().tvgId)
    }

    @Test
    fun `keeps provider stream options and skips video on demand`() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 group-title="Sports",Relative live
            #EXTVLCOPT:http-user-agent=TV Player
            live/demo/access%2Btest/101.ts|Referer=https%3A%2F%2Fprovider.test%2F
            #EXTINF:-1,Movie
            movie/demo/access%2Btest/102.mp4
            #EXTINF:-1,Show
            https://provider.test/series/demo/access%2Btest/103.m3u8
            #EXTINF:-1,Short live
            https://provider.test/demo/access%2Btest/104
        """.trimIndent()
        val base = URI("https://delivery.test/feeds/list.m3u")
        val result = parsePlaylist(playlist.byteInputStream(), "test", base, liveOnlySource = source)

        assertEquals(listOf("Relative live", "Short live"), result.channels.map(Channel::name))
        assertEquals("https://delivery.test/feeds/live/demo/access%2Btest/101.ts", result.channels.first().url)
        assertEquals(
            mapOf("User-Agent" to "TV Player", "Referer" to "https://provider.test/"),
            result.channels.first().headers,
        )
    }

    @Test
    fun `rejects a malformed oversized line before buffering it whole`() {
        val input = ("#EXTM3U\n" + "x".repeat(256 * 1024 + 1)).byteInputStream()
        assertThrows(PlaylistException::class.java) {
            parsePlaylist(input, "test", source, liveOnlySource = source)
        }
    }
}
