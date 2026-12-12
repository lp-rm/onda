package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FavoriteChannelsTest {
    private val channels = listOf("A", "B", "C", "D").map { Channel(it, it, "TV", "") }
    private val previous = LibrarySnapshot(favorites = setOf("C", "A", "B"))
    private val ordered = previous.copy(favoriteOrder = listOf("B", "A", "C"))

    @Test
    fun existingLibraryKeepsPlaylistOrderUntilReordered() {
        assertEquals(listOf("A", "B", "C"), previous.favoriteChannels(channels).map(Channel::id))
        assertNotEquals(previous, ordered)
        assertEquals(listOf("B", "A", "C"), ordered.favoriteChannels(channels).map(Channel::id))
    }

    @Test
    fun customOrderSurvivesRefreshAndNewFavoritesAppend() {
        val changed = ordered.withFavorites(setOf("C", "A", "D"))
        assertEquals(listOf("A", "C", "D"), changed.favoriteChannels(channels.reversed()).map(Channel::id))
        assertEquals(listOf("C", "D"), changed.favoriteChannels(channels.drop(2)).map(Channel::id))
        assertEquals(listOf("A", "C", "D", "B"), changed.withFavorites(changed.favorites + "B").favoriteOrder)
    }
}
