package com.ondalive.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.URI

class TvChannelGuideTest {
    private val now = 1_798_000_000_000L
    private val hour = 3_600_000L

    @get:Rule
    val folder = TemporaryFolder()

    private fun cachedGuide(playlist: Playlist, fetch: suspend (URI) -> List<Programme>) =
        TvChannelGuide(listOf(playlist), TvGuideStore(folder.root), fetch)

    @Test
    fun `grid prioritizes visible favorites and preloads just two rows in the current lineup`() {
        val channels = playlist("first.test").channels
        val batch = tvGuideBatch(channels, 0..1, 2, listOf(channels[1], channels[7]))
        assertEquals(listOf(1, 0, 7, 2, 3, 4, 5).map(channels::get), batch)
        val filtered = channels.reversed()
        assertEquals(filtered.takeLast(2), tvGuideBatch(filtered, 6..7, 3, emptyList()))
        assertTrue(tvGuideBatch(filtered, 7..9, 3, emptyList()).isEmpty())
    }

    @Test
    fun `a restart uses the saved guide for hours and refreshes after three days away`() = runBlocking {
        val playlist = playlist("first.test")
        val channels = playlist.channels.take(1)
        val today = listOf(Programme("Sport", now, now + 8 * hour))
        cachedGuide(playlist) { today }.load(channels, now)

        val warm = cachedGuide(playlist) { throw AssertionError("Unexpected network request") }
        warm.restore(channels, now + 3 * hour)
        assertEquals(today, warm[channels.single()])
        warm.load(channels, now + 3 * hour)

        val later = now + 72 * hour
        val current = listOf(Programme("News", later, later + hour))
        var requests = 0
        val expired = cachedGuide(playlist) {
            requests++
            current
        }
        expired.restore(channels, later)
        assertEquals(0, requests)
        assertTrue(expired[channels.single()].isEmpty())
        expired.load(channels, later)
        assertEquals(1, requests)
        assertEquals(current, expired[channels.single()])
    }

    @Test
    fun `refresh failure preserves only programmes that have not finished`() = runBlocking {
        val playlist = playlist("first.test")
        val channels = playlist.channels.take(1)
        val live = Programme("Match", now + 5 * hour, now + 8 * hour)
        cachedGuide(playlist) { listOf(Programme("News", now, now + hour), live) }.load(channels, now)

        var attempted = false
        val offline = cachedGuide(playlist) {
            attempted = true
            throw PlaylistException("Offline")
        }
        offline.restore(channels, now + 7 * hour)
        offline.load(channels, now + 7 * hour)
        assertTrue(attempted)
        assertEquals(listOf(live), offline[channels.single()])
    }

    @Test
    fun `replacing the stream of a saved channel invalidates its guide`() = runBlocking {
        val playlist = playlist("first.test")
        val old = playlist.channels.first()
        cachedGuide(playlist) { listOf(Programme("News", now, now + hour)) }.load(listOf(old), now)

        val replacement = old.copy(url = old.url.replace("123.ts", "999.ts"))
        val channels = listOf(replacement)
        val guide = cachedGuide(playlist.copy(channels = channels)) { url ->
            assertTrue("stream_id=999" in url.query)
            listOf(Programme("Sport", now, now + hour))
        }
        guide.restore(channels, now)
        assertTrue(guide[replacement].isEmpty())
        guide.load(channels, now)
        assertEquals("Sport", guide[replacement].single().title)
    }

    @Test
    fun `only visible channels load and both listings and empty results are cached`() = runBlocking {
        val playlist = playlist("first.test")
        val (visible, empty, hidden) = playlist.channels
        val requests = mutableListOf<String>()
        val guide = TvChannelGuide(listOf(playlist)) { url ->
            val id = url.query.substringAfter("stream_id=").substringBefore('&')
            requests.add(id)
            if (id == "123") listOf(Programme("News", now, now + 60_000)) else emptyList()
        }

        guide.load(listOf(visible, empty, visible), now)
        guide.load(listOf(empty, visible), now + 30_000)
        assertEquals(listOf("123", "124"), requests.sorted())
        assertEquals("News", guide[visible].single().title)
        assertTrue(guide[empty].isEmpty())
        assertTrue(guide[hidden].isEmpty())

        guide.load(listOf(visible, empty), now + 60_001)
        assertEquals(listOf("123", "123", "124"), requests.sorted())
    }

    @Test
    fun `same stream number on different playlists goes to its own provider`() = runBlocking {
        val playlists = listOf(playlist("first.test"), playlist("second.test"))
        val guide = TvChannelGuide(playlists) { url ->
            listOf(Programme(url.host, now, now + 60_000))
        }
        val channels = playlists.map { it.channels.first() }
        guide.load(channels, now)
        assertEquals(listOf("first.test", "second.test"), channels.map { guide[it].single().title })
    }

    @Test
    fun `custom XMLTV sources and unrelated playlists never use the channel API`() = runBlocking {
        val playlists = listOf(
            playlist("custom.test").copy(epgOverride = "https://guide.test/custom.xml"),
            playlist("header.test").copy(epgUrl = "https://guide.test/header.xml"),
            playlist("other.test").copy(source = "https://other.test/live.m3u", xtream = false),
        )
        val guide = TvChannelGuide(playlists) { throw AssertionError("Unexpected channel request") }
        guide.load(playlists.flatMap(Playlist::channels), now)
    }

    @Test
    fun `only two requests run and scrolling away cancels the queued channels`() = runBlocking {
        val playlist = playlist("first.test")
        val started = CompletableDeferred<Unit>()
        var requests = 0
        val guide = TvChannelGuide(listOf(playlist)) { url ->
            requests++
            if (requests == 2) started.complete(Unit)
            if ("stream_id=130" !in url.query) awaitCancellation()
            listOf(Programme("Sports", now, now + 60_000))
        }

        withTimeout(3_000) {
            val previous = launch { guide.load(playlist.channels.dropLast(1), now) }
            started.await()
            yield()
            previous.cancelAndJoin()
            assertEquals(2, requests)
            val next = playlist.channels.last()
            guide.load(listOf(next), now)
            assertEquals("Sports", guide[next].single().title)
        }
    }

    private fun playlist(host: String): Playlist {
        val source = "https://$host/get.php?username=user&password=pass&type=m3u_plus&output=ts"
        val channels = (123..130).map { id ->
            Channel("$host-$id", "Station $id", "Live", "https://$host/live/user/pass/$id.ts")
        }
        return Playlist(host, host, channels, source, epgUrl = xtreamXmltvUrl(URI(source)), xtream = true)
    }
}
