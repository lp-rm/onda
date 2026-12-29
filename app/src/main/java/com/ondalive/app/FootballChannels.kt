package com.ondalive.app

import java.util.Locale

private val countryPrefix = Regex("""^\s*[\[|(]?\s*([a-z]{2}|portugal|arg|dstv)\s*(?:[:|)\]-]|$)""", RegexOption.IGNORE_CASE)
private val qualitySuffix = Regex("""(?:[\s._-]+\[?(?:uhd|fhd|hdr|hd|sd|4k|hevc|bk\d*|\d{2}\s*fps)\]?)+$""")
private val separators = Regex("""[^\p{L}\p{N}+]+""")
private val leadingZeros = Regex("""(?<!\d)0+(?=\d)""")
private val daznSport = Regex("""^daznsports?(?=\d)""")
private val beinSport = Regex("""^beinsports?(?:mena|arabia|hd)?(?=\d)""")
private val tntSport = Regex("""^tntsport(?=\d)""")

private fun countryCode(value: String) = when (val code = value.lowercase()) {
    "uk" -> "gb"
    "portugal" -> "pt"
    "arg" -> "ar"
    "dstv" -> "za"
    else -> code
}

internal data class FootballLabel(val title: String, val detail: String, val quality: String)

internal fun Channel.footballLabel(): FootballLabel {
    val raw = name.removePrefix("UEFA-")
    val prefix = countryPrefix.find(raw)
    val label = raw.drop(prefix?.value?.length ?: 0).trim().ifBlank { raw }
    val station = label.removeSuffix(" (EVENT ONLY)")
    val quality = station.substringAfterLast(' ', "").takeIf { it in listOf("FHD", "HD", "4K", "UHD", "SD") }.orEmpty()
    val code = prefix?.let { countryCode(it.groupValues[1]) }
    val market = when {
        code == null -> group
        code == "ar" && footballStationKey(station).startsWith("bein") -> "Middle East"
        else -> Locale.forLanguageTag("und-$code").getDisplayCountry(Locale.ENGLISH)
    }
    return FootballLabel(station.removeSuffix(" $quality").trimEnd(),
        if (station == label) market else "$market · Event only", quality)
}

internal fun footballStationKey(label: String): String {
    val name = normalizeSearchText(label).replace(qualitySuffix, "").removeSuffix(" portugal")
    val key = name.replace(separators, "").replace(leadingZeros, "").replace("plus", "+")
    return when {
        key == "skysportsmainevents" -> "skysportsmainevent"
        key == "canal+360" -> "canal+sport360"
        key.startsWith("dazn") -> key.replace(daznSport, "dazn")
        key.startsWith("bein") -> key.replace(beinSport, "beinsports")
        key.startsWith("tnt") -> key.replace(tntSport, "tntsports")
        key == "benficatv" || key == "benficatvbtv1" || key == "btv1" -> "btv"
        key == "sporttvmais" || key == "sporttv++" -> "sporttv+"
        else -> key
    }
}

// Guide labels can clarify variants like "DAZN 1 BAR", but some providers reuse a
// neighbouring channel's ID. The alias must be a prefix with the same number and plus signs.
private fun Channel.numberedAlias(key: String, markets: Map<String, Set<String>>): Set<String>? {
    if (key.none(Char::isDigit) || (tvgName == null && tvgId == null)) return null
    val number = key.filter { it.isDigit() || it == '+' }
    for (alias in listOfNotNull(tvgName, tvgId?.substringBeforeLast('.'))) {
        val candidate = footballStationKey(alias)
        if (key.startsWith(candidate) && candidate.filter { it.isDigit() || it == '+' } == number) {
            markets[candidate]?.let { return it }
        }
    }
    return null
}

internal fun footballChannels(
    channels: List<Channel>,
    stations: Map<String, Set<String>>,
    competition: String = "",
): List<Channel> {
    if (stations.isEmpty()) return emptyList()
    val markets = mutableMapOf<String, MutableSet<String>>()
    for ((country, names) in stations) {
        for (name in names) {
            val key = footballStationKey(name)
            if (key.isNotEmpty()) markets.getOrPut(key) { mutableSetOf() }.add(countryCode(country))
        }
    }

    val primary = mutableListOf<Pair<Int, Channel>>()
    val backups = mutableListOf<Pair<Int, Channel>>()
    val seen = mutableSetOf<String>()
    val broadcasters = mutableSetOf<Pair<String?, String>>()
    val uefa = competition.startsWith("europe/uefa-") || competition in setOf(
        "europe/champions-league", "europe/europa-league", "europe/conference-league", "europe/euro")
    for (channel in channels) {
        val name = channel.name.removePrefix("UEFA-")
        val relay = name != channel.name
        if (relay && !uefa) continue
        if (!relay && channel.group.contains("PPV", ignoreCase = true)) continue
        val prefix = countryPrefix.find(name)
        val label = if (prefix == null) name else name.drop(prefix.value.length)
        val key = footballStationKey(label)
        val countries = markets[key] ?: channel.numberedAlias(key, markets) ?: continue
        val region = prefix?.groupValues?.get(1)
            ?: channel.tvgId?.substringAfterLast('.', "")?.takeIf { it.length == 2 }
            ?: countryPrefix.find(channel.group)?.groupValues?.get(1)
        // Some playlists label Arabic beIN as AR and Argentina as ARG.
        val country = if (region.equals("ar", true) && key.startsWith("bein")) "qa"
            else region?.let(::countryCode) ?: countries.singleOrNull()
        if (country != null && country !in countries) continue
        val portuguese = country == "pt" || (country == null && "pt" in countries)
        if (portuguese && key == "sporttv+") continue
        if (!seen.add(channel.id)) continue
        val priority = when {
            portuguese -> 0
            country == "br" -> 1
            country == "es" -> 2
            else -> 3
        }
        val target = if (relay || !broadcasters.add(country to key)) backups else primary
        target.add(priority to channel)
    }
    // Stable sort keeps distinct broadcasters ahead of backup feeds within each priority.
    return (primary + backups).sortedBy { it.first }.map { it.second }
}
