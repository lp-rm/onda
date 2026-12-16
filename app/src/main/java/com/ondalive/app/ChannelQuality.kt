package com.ondalive.app

import java.text.Normalizer
import java.util.Locale

internal val qualityModes = listOf("Highest available", "Prefer FHD", "Prefer HD", "Prefer SD", "Grouping off")
internal const val QualityPrefs = "onda-quality"
private val invalidIds = setOf("0", "-", "null", "none", "n/a", "unknown")
private val levels = listOf("4K", "UHD", "FHD", "HD", "SD", "HEVC")
private val suffix = Regex("""^(.+) (4K|UHD|FHD|HD|SD|HEVC)(?: \[(BK[0-9]*)])?$""", RegexOption.IGNORE_CASE)
private val spaces = Regex("""[\s\p{Z}]+""")

data class QualitySource(val channel: Channel, val quality: String, val backup: String) {
    val label get() = quality + when (backup) {
        "" -> ""
        "BK" -> " backup"
        else -> " backup " + backup.drop(2)
    }
}

// Use the original channel IDs for storage, the guide and Cast. A grouped row never goes to disk.
internal fun groupChannels(playlist: Playlist): List<Channel> {
    val bySource = mutableMapOf<String, Channel>()
    val sets = mutableMapOf<Pair<String, String>, MutableList<QualitySource>>()
    for (c in playlist.channels) {
        val name = spaces.replace(Normalizer.normalize(c.name, Normalizer.Form.NFC), " ").trim()
        val m = suffix.matchEntire(name)
        val key = c.group to (m?.groupValues?.get(1) ?: name).uppercase(Locale.ROOT)
        sets.getOrPut(key) { mutableListOf() }.add(QualitySource(c,
            m?.groupValues?.get(2).orEmpty().uppercase(Locale.ROOT),
            m?.groupValues?.get(3).orEmpty().uppercase(Locale.ROOT)))
    }
    val display = ArrayList<Channel>(sets.size)
    val first = mutableSetOf<String>()
    for ((key, choices) in sets) {
        if (choices.size < 2) continue
        val guide = choices.first().channel.tvgId
        if (guide.isNullOrBlank() || guide.lowercase(Locale.ROOT) in invalidIds || choices.any { it.quality.isEmpty() || it.channel.tvgId != guide }) continue
        if (choices.distinctBy { it.label }.size != choices.size) continue
        val resolutions = choices.map { if (it.quality == "UHD") "4K" else it.quality }.toSet() - "HEVC"
        if (resolutions.size < 2) continue
        first.add(choices.first().channel.id)
        choices.sortWith(compareBy({ levels.indexOf(it.quality) }, { it.backup }))
        val best = choices.first().channel
        val name = suffix.matchEntire(spaces.replace(best.name.trim(), " "))?.groupValues?.get(1) ?: key.second
        val row = best.copy(name = name, sources = choices,
            qualityKey = libraryId("${playlist.id}\n${key.first}\n${key.second}\n$guide"))
        choices.forEach { bySource[it.channel.id] = row }
    }
    for (channel in playlist.channels) {
        val group = bySource[channel.id]
        if (group == null) display.add(channel) else if (channel.id in first) display.add(group)
    }
    return display
}

internal class ChannelGroups(playlists: List<Playlist>) {
    private val bySource = mutableMapOf<String, Channel>()
    val playlists = playlists.map { playlist ->
        val display = playlist.groupedChannels
        for (row in display) for (choice in row.sources) bySource[choice.channel.id] = row
        playlist.copy(channels = display)
    }

    private fun row(id: String) = bySource[id]?.id ?: id

    fun display(raw: LibrarySnapshot): LibrarySnapshot {
        val saved = raw.favorites.mapTo(linkedSetOf(), ::row)
        val order = if (raw.favoriteOrder.isEmpty() && saved.isNotEmpty()) {
            raw.playlists.flatMap { p -> p.channels.filter { it.id in raw.favorites }.map { it.id } }
        } else raw.favoriteOrder
        return raw.copy(playlists = playlists, favorites = saved, favoriteOrder = order.map(::row).distinct(),
            recent = raw.recent.map(::row).distinct())
    }

    fun reordered(raw: LibrarySnapshot, ids: List<String>): List<String> {
        val order = raw.favoriteChannels(raw.playlists.flatMap { it.channels })
        val saved = order.groupBy { row(it.id) }
        if (saved.keys.toList() == ids) return order.map { it.id }
        return ids.flatMap { id -> saved[id].orEmpty().map { it.id } }
    }
}

internal val Channel.qualitySummary: String
    get() = sources.map { it.quality }.distinct().joinToString(" · ")

internal fun Channel.qualityOrder(preferred: String?, mode: Int): List<QualitySource> {
    val quality = listOf("", "FHD", "HD", "SD").getOrNull(mode)
    val pick = sources.find { it.label == preferred } ?: sources.find { it.quality == quality }
        ?: return sources
    val rest = sources - pick
    return listOf(pick) + rest.sortedBy {
        when {
            it.quality == pick.quality -> 0
            levels.indexOf(it.quality) > levels.indexOf(pick.quality) -> 1
            else -> 2
        }
    }
}
