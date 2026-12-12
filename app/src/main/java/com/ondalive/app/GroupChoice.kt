package com.ondalive.app

import androidx.compose.foundation.lazy.LazyListState
import java.io.Serializable

internal data class GroupChoice(
    val name: String? = null,
    val query: String = "",
    private val rowsAbove: Int = 0,
    private val scrollOffset: Int = 0,
) : Serializable {
    // Pinning a group can change its index between visits. Keep it at the same height.
    fun positionIn(matches: List<String?>): Pair<Int, Int> {
        val first = matches.indexOf(name) - rowsAbove
        return if (first < 0) 0 to 0 else first to scrollOffset
    }
}

internal fun LazyListState.chooseGroup(name: String?, query: String, index: Int): GroupChoice =
    if (name == null) GroupChoice()
    else GroupChoice(name, query, (index - firstVisibleItemIndex).coerceAtLeast(0), firstVisibleItemScrollOffset)

internal fun matchingGroups(names: Map<String, String>, query: String, favorites: Set<String>): List<String?> {
    val terms = channelSearchTerms(query)
    val (saved, others) = names.keys.filter { group ->
        terms.all { it in names.getValue(group) }
    }.partition { it in favorites }
    return buildList {
        if (query.isBlank()) add(null)
        addAll(saved)
        addAll(others)
    }
}
