package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FavoriteChannelsTest {
    private val channels = listOf("A", "B", "C", "D").map { Channel(it, it, "TV", "") }
    private val previous = LibrarySnapshot(favorites = setOf("C", "A", "B"))
    private val ordered = previous.copy(favoriteOrder = listOf("B", "A", "C"))

    @Test
    fun savingIsImmediateAndCancelKeepsTheOriginalOrder() {
        var library = ordered
        val actions = FavoriteActions { channel, saved ->
            val ids = library.favorites
            library = library.withFavorites(if (saved) ids + channel.id else ids - channel.id)
        }
        actions.select(channels[3], saved = false)
        assertNull(actions.pendingRemoval)
        assertEquals(listOf("B", "A", "C", "D"), library.favoriteOrder)

        val before = library
        actions.select(channels[0], saved = true)
        assertEquals(channels[0], actions.pendingRemoval)
        assertEquals(before, library)
        actions.cancel()
        actions.confirm()
        assertNull(actions.pendingRemoval)
        assertEquals(before, library)
    }

    @Test
    fun confirmationOnlyRemovesTheSelectedChannelOnce() {
        val changes = mutableListOf<Pair<String, Boolean>>()
        val actions = FavoriteActions { channel, saved -> changes.add(channel.id to saved) }
        actions.select(channels[1], saved = true)
        assertEquals(emptyList<Pair<String, Boolean>>(), changes)
        actions.confirm()
        actions.confirm()
        assertNull(actions.pendingRemoval)
        assertEquals(listOf("B" to false), changes)
    }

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
