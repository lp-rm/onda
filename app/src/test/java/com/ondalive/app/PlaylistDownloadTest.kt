package com.ondalive.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

class PlaylistDownloadTest {
    @Test
    fun `waits for a slow server and imports 28000 entries above 24 megabytes`() {
        val logo = "https://images.example/logo.png?signature=" + "a".repeat(950)
        val playlist = buildString {
            appendLine("#EXTM3U")
            for (index in 1..28_000) {
                appendLine("#EXTINF:-1 tvg-id=\"station-$index\" tvg-logo=\"$logo&station=$index\" group-title=\"Live\",Channel $index")
                appendLine("live/test/dummy/$index.ts")
            }
        }.toByteArray(Charsets.UTF_8)
        assertTrue(playlist.size > 24 * 1024 * 1024)
        playlistServer(200 to playlist, responseDelayMillis = 16_000) { source, requests ->
            val result = runBlocking {
                readPlaylistResponse(source, xtream = false) { input, address ->
                    parsePlaylist(input, "playlist", address)
                }
            }
            assertEquals(28_000, result.channels.size)
            assertEquals("Channel 28000", result.channels.last().name)
            assertEquals("$logo&station=28000", result.channels.last().logo)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `retries a broken playlist body with the same request and accepts gzip without an encoding header`() {
        val playlist = "#EXTM3U\n#EXTINF:-1,Example channel\nstream.m3u8\n"
        val compressed = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(playlist.toByteArray(Charsets.UTF_8)) }
        }.toByteArray()
        playlistServer(200 to compressed.copyOf(compressed.size - 8), 200 to compressed) { source, requests ->
            val result = runBlocking {
                readPlaylistResponse(source, xtream = false) { input, address ->
                    PlaylistParser.parse(input.reader(), "playlist", address)
                }
            }
            val requestLine = "GET /get.php?${source.rawQuery} HTTP/1.1"
            assertEquals(listOf("Example channel"), result.channels.map(Channel::name))
            assertEquals(listOf(requestLine, requestLine), requests.map { it.first() })
            assertTrue(requests.last().any { it.equals("Accept-Encoding: identity", ignoreCase = true) })
            assertTrue(requests.last().any { it.equals("Connection: close", ignoreCase = true) })
        }
    }

    @Test
    fun `short guide caps the expanded response before parsing JSON`() {
        val compressed = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(ByteArray(512 * 1024 + 1)) }
        }.toByteArray()
        playlistServer(200 to compressed) { source, requests ->
            val error = assertThrows(PlaylistException::class.java) {
                runBlocking { loadShortGuide(source) }
            }
            assertEquals("The channel schedule is too large.", error.message)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `returns access denied after one request for a forbidden playlist`() {
        playlistServer(403 to byteArrayOf()) { source, requests ->
            val error = assertThrows(PlaylistException::class.java) {
                runBlocking { readPlaylistResponse(source, xtream = true) { _, _ -> error("Missing 403 handling") } }
            }
            assertEquals("The Xtream server denied access. Check your username and password.", error.message)
            assertEquals(1, requests.size)
        }
    }

    private fun playlistServer(
        vararg responses: Pair<Int, ByteArray>,
        responseDelayMillis: Long = 0,
        test: (URI, List<List<String>>) -> Unit,
    ) {
        val requests = CopyOnWriteArrayList<List<String>>()
        val worker = Executors.newSingleThreadExecutor()
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            val source = URI("http://127.0.0.1:${server.localPort}/get.php?username=test&password=dummy%2Btest")
            val complete = worker.submit {
                server.use {
                    for ((status, body) in responses) {
                        server.accept().use { client ->
                            val reader = client.getInputStream().bufferedReader(Charsets.US_ASCII)
                            requests.add(generateSequence(reader::readLine).takeWhile(String::isNotEmpty).toList())
                            if (responseDelayMillis > 0) Thread.sleep(responseDelayMillis)
                            val headers = "HTTP/1.1 $status Test\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                            val output = client.getOutputStream()
                            output.write(headers.toByteArray(Charsets.US_ASCII))
                            output.write(body)
                        }
                    }
                }
            }
            try {
                test(source, requests)
                complete.get(5, TimeUnit.SECONDS)
            } finally {
                worker.shutdownNow()
            }
        }
    }
}
