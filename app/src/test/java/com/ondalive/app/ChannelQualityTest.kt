package com.ondalive.app

import org.junit.Assert.*
import org.junit.Test

class ChannelQualityTest {
    private fun channel(label: String, guide: String? = "abc", group: String = "Sports", id: String = label) =
        Channel(id, "TV| Team+ 1 $label", group, "https://example.test/$id", tvgId = guide)

    private val raw = listOf(channel("HD"), channel("SD"), channel("HD [BK]"), channel("FHD"), channel("4K"), channel("HEVC"))
    private val list = Playlist("p", "One", raw)
    private fun export(input: List<Channel>) = ChannelGroups(listOf(list.copy(channels = input))).playlists.single().channels

    @Test fun highestFirstRegardlessOfPlaylistOrder() {
        for (c in listOf(raw, raw.reversed())) {
            val row = export(c).single()
            assertEquals("TV| Team+ 1", row.name)
            assertEquals("4K", row.id)
            assertEquals(listOf("4K", "FHD", "HD", "HD backup", "SD", "HEVC"), row.qualityOrder(null, 0).map { it.label })
            assertEquals("FHD", row.qualityOrder("unavailable", 1).first().label)
            assertEquals(listOf("HD", "HD backup"), row.qualityOrder("HD", 0).take(2).map { it.label })
            assertTrue(ChannelSearch(listOf(row)).matches(row, listOf("hd", "bk")))
            assertFalse(ChannelSearch(listOf(row)).matches(row, listOf("fhd", "bk")))
        }
    }

    @Test fun keepAmbiguousChannelsSeparate() {
        for (other in listOf(channel("HD", null), channel("HD", "other"), channel("HD", group = "PPV"),
            channel("HD").copy(name = "TV| Team 1 HD"), channel("HD").copy(name = "TV| Team+ 2 HD"),
            channel("HD").copy(name = "TV| Team+ 1 +1 HD"), channel("HEVC"), channel("FHD [BK]"))) {
            assertEquals(2, export(listOf(channel("FHD"), other)).size)
        }
        assertEquals(3, export(listOf(channel("FHD"), channel("HD"), channel("HD", id = "again"))).size)
        assertEquals(3, export(listOf(channel("FHD"), channel("HD"), channel(""))).size)
        assertEquals(2, ChannelGroups(listOf(list.copy(channels = listOf(raw.first())),
            Playlist("q", "Two", listOf(raw.last { it.id == "4K" })))).playlists.flatMap { it.channels }.size)
    }

    @Test fun existingFavoriteIdsSurviveGroupingAndReorder() {
        val single = channel("Only")
        val channels = raw + single
        val ids = listOf("HD", "Only", "FHD")
        val library = LibrarySnapshot(listOf(list.copy(channels = channels)), ids.toSet(), ids, ids)
        val groups = ChannelGroups(library.playlists)
        val display = groups.display(library)
        assertEquals(listOf("4K", "Only"), display.favoriteOrder)
        assertEquals(display.favoriteOrder, display.recent)
        assertEquals(ids, groups.reordered(library, display.favoriteOrder))
        assertEquals(listOf("Only", "HD", "FHD"), groups.reordered(library, display.favoriteOrder.reversed()))
        assertEquals(ids, library.favoriteChannels(channels).map { it.id })
        assertTrue(library.playlists.single().channels.all { it.sources.isEmpty() })
        val legacy = library.copy(favorites = setOf("FHD", "Only"), favoriteOrder = emptyList())
        assertEquals(listOf("4K", "Only"), groups.display(legacy).favoriteOrder)
    }
}
