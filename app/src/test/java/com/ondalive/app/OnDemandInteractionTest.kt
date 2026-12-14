package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDemandInteractionTest {
    @Test
    fun `one timeline press moves five seconds even in a two hour movie`() {
        assertEquals(65_000L, timelineStep(60_000L, 7_200_000L, true))
        assertEquals(55_000L, timelineStep(60_000L, 1_800_000L, false))
        assertEquals(0L, timelineStep(2_000L, 1_800_000L, false))
        assertEquals(90_000L, timelineStep(88_000L, 90_000L, true))
    }

    @Test
    fun `short drags are finer in either direction and can still reach both ends`() {
        val start = 3_600_000f
        val end = 7_200_000f
        assertTrue(scrubPosition(start, start + 120_000f, end) in start + 1..start + 30_000f)
        assertTrue(scrubPosition(start, start - 120_000f, end) in start - 30_000f..start - 1)
        assertEquals(end, scrubPosition(start, end, end))
        assertEquals(0f, scrubPosition(start, 0f, end))
        assertEquals(0f, scrubPosition(0f, 0f, end))
        assertEquals(end, scrubPosition(end, end, end))
    }

    private fun title(id: String, kind: OnDemandKind = OnDemandKind.Movies, playlist: String = "one") =
        WatchedTitle(playlist, kind, OnDemandTitle(id, "Title $id", null, "mkv"))

    @Test
    fun `titles survive serialization without storing a playback URL`() {
        for (kind in OnDemandKind.entries) {
            val entry = title("71", kind)
            val json = encodeWatchedTitle(entry)
            assertEquals(entry, decodeWatchedTitle(org.json.JSONObject(json.toString())))
            assertTrue(!json.has("url"))
        }
    }

    @Test
    fun `watching again moves only that source and kind to the front`() {
        val a = title("1")
        val b = title("2")
        val show = title("1", OnDemandKind.Shows)
        val other = title("1", playlist = "two")
        val newer = a.copy(title = a.title.copy(name = "Updated"))
        val watched = listOf(other, show, b, a).withWatched(newer)
        assertEquals(listOf(newer, other, show, b), watched)
        assertEquals(watched, watched.withWatched(newer))
    }

    @Test
    fun `recent movies cannot evict other playlists or shows`() {
        val show = title("1", OnDemandKind.Shows)
        val other = title("1", playlist = "two")
        val watched = (1..30).fold(listOf(show, other)) { list, i -> list.withWatched(title("$i")) }
        assertEquals((30 downTo 19).map { title("$it") } + listOf(show, other), watched)
    }
}
