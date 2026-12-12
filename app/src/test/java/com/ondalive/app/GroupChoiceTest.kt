package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupChoiceTest {
    private val groups = (1..24).map { "PT | Desporto $it" } + "ES | Desporto" + "PT | Cinema"
    private val names = groups.associateWith(::normalizeSearchText)

    @Test
    fun `a searched group reopens at its original row and pixel offset`() {
        val choice = GroupChoice(groups[16], "desp pt", 3, 29)
        val matches = matchingGroups(names, choice.query, emptySet())
        assertEquals(24, matches.size)
        assertEquals(13 to 29, choice.positionIn(matches))
    }

    @Test
    fun `newly pinned groups shift the restored window with the selected group`() {
        val choice = GroupChoice(groups[16], "", 3, 29)
        val matches = matchingGroups(names, choice.query, setOf(groups[21]))
        assertEquals(listOf(null, groups[21]), matches.take(2))
        assertEquals(15 to 29, choice.positionIn(matches))
    }

    @Test
    fun `pinning the selected group or losing it clamps to the top`() {
        val choice = GroupChoice(groups[16], "pt", 3, 29)
        val matches = matchingGroups(names, choice.query, setOf(groups[16]))
        assertEquals(0 to 0, choice.positionIn(matches))
        assertEquals(0 to 0, choice.positionIn(emptyList()))
    }
}
