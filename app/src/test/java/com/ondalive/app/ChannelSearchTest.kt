package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelSearchTest {
    private val sport = Channel("sport", "PT: Sport TV 2 FHD", "Desporto", "https://example.com/sport")
    private val cinema = Channel("cinema", "Cinéma+", "Filmes", "https://example.com/cinema")
    private val channels = listOf(sport, cinema)
    private val search = ChannelSearch(channels)

    @Test
    fun `matches reordered fragments across the name and group`() {
        val terms = channelSearchTerms("  2   DESP SPOR ")

        assertEquals(listOf(sport), channels.filter { search.matches(it, terms) })
    }

    @Test
    fun `ignores accents and splits punctuation in channel names and queries`() {
        assertTrue(search.matches(cinema, channelSearchTerms("FILM-cinema")))
        assertTrue(search.matches(sport, channelSearchTerms("PT:sport/TV 2")))
        assertFalse(search.matches(sport, channelSearchTerms("sport filmes")))
    }

    @Test
    fun `keeps standalone punctuation searchable and blank input empty`() {
        assertEquals(emptyList<String>(), channelSearchTerms(" \t "))
        assertEquals(listOf(cinema), channels.filter { search.matches(it, channelSearchTerms("+")) })
    }
}
