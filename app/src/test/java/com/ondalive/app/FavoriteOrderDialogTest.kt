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

    @Test
    fun `position accepts only whole numbers in the favorites list`() {
        assertEquals(1, favoritePosition("1", 200))
        assertEquals(200, favoritePosition("200", 200))
        for (invalid in listOf("", "0", "201", "-1", "+1", "2.5", "1a", "999999999999")) {
            assertNull(favoritePosition(invalid, 200))
        }
    }

    @Test
    fun `moving across 200 favorites shifts intervening rows and only changes the draft`() {
        val original = (1..200).map { Channel(it.toString(), "News", "TV", "") }
        val draft = original.toMutableList()
        val picked = original[146]
        assertEquals(2, draft.moveFavorite(picked, 3 - 147))
        assertEquals(picked, draft[2])
        assertEquals(original.filterNot { it == picked }, draft.filterNot { it == picked })
        assertEquals(199, draft.moveFavorite(picked, 200 - 3))
        assertEquals(picked, draft.last())
        assertEquals(0, draft.moveFavorite(picked, 1 - 200))
        assertEquals(listOf(picked) + (original - picked), draft)
        assertEquals("147", original[146].id)
    }

    @Test
    fun `moving a selection uses list order even when marked backwards at the same start`() {
        val draft = channels.toMutableList()
        draft.moveFavoritesTo(setOf(channels[2], channels[0]), 1)
        assertEquals(listOf("a", "c", "b"), draft.map { it.id })
        assertEquals(listOf("a", "b", "c"), channels.map { it.id })
    }

    @Test
    fun `a block of favorites can end exactly at the last slot`() {
        val draft = (1..200).map { Channel(it.toString(), "News", "TV", "") }.toMutableList()
        val selected = setOf(draft[146], draft.first(), draft[2])
        val expected = draft.filterNot { it in selected }
        val original = draft.toList()
        draft.moveFavoritesTo(selected, 199)
        assertEquals(original, draft)
        draft.moveFavoritesTo(selected, 198)
        assertEquals(expected, draft.take(197))
        assertEquals(listOf("1", "3", "147"), draft.drop(197).map { it.id })
    }
}
