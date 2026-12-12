package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FavoriteOrderDialogTest {
    private val channels = listOf("a", "b", "c").map { Channel(it, "News", "TV", "") }

    @Test
    fun `repeated moves keep the picked channel and leave the original intact until save`() {
        val draft = channels.toMutableList()
        val picked = channels.first()
        assertEquals(1, draft.moveFavorite(picked, 1))
        assertEquals(2, draft.moveFavorite(picked, 1))
        assertEquals(listOf("b", "c", "a"), draft.map(Channel::id))
        assertEquals(1, draft.moveFavorite(picked, -1))
        assertEquals(listOf("b", "a", "c"), draft.map(Channel::id))
        assertEquals(listOf("a", "b", "c"), channels.map(Channel::id))
    }

    @Test
    fun `arrows stop at both ends without losing a favorite`() {
        val draft = channels.toMutableList()
        assertNull(draft.moveFavorite(channels.first(), -1))
        assertNull(draft.moveFavorite(channels.last(), 1))
        assertEquals(channels, draft)
    }
}
