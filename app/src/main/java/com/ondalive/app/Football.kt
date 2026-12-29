package com.ondalive.app

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.TimeZone

private val matchPath = Regex("/football/[a-z0-9-]+/[a-z0-9-]+/")
private val portugalTeam = Regex("""(?:^| vs | - )Portugal(?:$| vs | - | U\d+| W\b)""")
private val clubAffixes = Regex("""\b(fc|cp|sc|ac|afc|sl|cf)\b""")
private val nonLetters = Regex("""[^\p{L}\p{N}]+""")

private val featured = listOf(
    "portugal/liga-portugal",
    "europe/champions-league", "world/world-cup", "world/fifa-world-cup", "europe/euro",
    "england/premier-league", "spain/laliga", "italy/serie-a", "germany/bundesliga", "france/ligue-1",
    "europe/europa-league", "europe/conference-league", "europe/uefa-nations-league",
    "portugal/taca-de-portugal", "portugal/league-cup", "portugal/super-cup",
)
private val otherTopFlights = setOf(
    "eredivisie", "jupiler-pro-league", "super-lig", "premiership", "super-league", "superliga", "eliteserien",
    "allsvenskan", "ekstraklasa", "bundesliga", "premier-league", "serie-a", "primera-division", "liga-profesional",
    "mls", "liga-mx", "ligue-1", "saudi-professional-league", "saudi-pro-league", "persian-gulf-pro-league",
    "uae-league", "ligat-ha-al", "j1-league", "k-league-1", "a-league", "nifl-premiership", "stars-league",
)

internal data class FixtureKey(val kickoff: Instant, val home: String, val away: String)

internal fun fixtureKey(kickoff: Instant, home: String, away: String): FixtureKey {
    fun team(name: String) = normalizeSearchText(name).replace("f.c.", "fc").replace(" utd", " united")
        .replace(clubAffixes, "").replace(nonLetters, " ").trim()
    return FixtureKey(kickoff, team(home), team(away))
}

internal data class FootballMatch(
    val path: String,
    val name: String,
    val league: String,
    val competition: String,
    val time: String,
    val status: String,
    val finished: Boolean,
    val portugal: Boolean,
    val hasListing: Boolean,
    val fixture: FixtureKey?,
    val portugalTv: List<String>,
) {
    val live get() = !finished && status.equals("live", ignoreCase = true)
    val home get() = name.substringBefore(" vs ")
    val away get() = name.substringAfter(" vs ", "")
}

private fun competitionRank(group: List<FootballMatch>): Int {
    if (group.any { it.home == "Portugal" || it.away == "Portugal" }) return -1
    val competition = group.first().competition
    val rank = featured.indexOf(competition)
    if (rank >= 0) return rank
    return featured.size + when {
        competition.substringAfter('/') in otherTopFlights -> 0
        competition == "portugal/liga-portugal-2" -> 1
        competition == "england/championship" -> 2
        else -> 3
    }
}

internal fun whichChannel(path: String): Document =
    Jsoup.connect("https://whichchannel.tv$path")
        .userAgent("Onda Live/1.0")
        .cookie("tz", URLEncoder.encode(TimeZone.getDefault().id, "UTF-8"))
        .followRedirects(false)
        .timeout(12_000)
        .get()

internal fun footballDay(date: String, fetch: (String) -> Document = ::whichChannel): List<FootballMatch> {
    val matches = mutableMapOf<String, FootballMatch>()
    val day = "/$date/?sport=football&all=1"
    fun readSection(finished: Boolean): Boolean {
        var page = 1
        var hasFinished = false
        do {
            val path = day + (if (finished) "&finished=1" else "") + (if (page > 1) "&page=$page" else "")
            val doc = fetch(path)
            check(doc.selectFirst("table.ev, h2.dayhead.s-football") != null)
            if (page == 1) {
                val count = doc.selectFirst(".views a[href*=finished=1] small")?.text()?.toIntOrNull()
                hasFinished = count != null && count > 0
            }
            var league = ""
            var competition = ""
            for (row in doc.select("table.ev tr")) {
                if (row.hasClass("lg")) {
                    val header = row.selectFirst("th a")
                    league = header?.text().orEmpty()
                    competition = header?.attr("href").orEmpty().removePrefix("/football/").trimEnd('/')
                    continue
                }
                val event = row.selectFirst("td.e a") ?: continue
                val href = event.attr("href")
                if (!matchPath.matches(href)) continue
                val name = event.text()
                val status = row.select("td.r").text()
                val time = row.select("time")
                val kickoff = try {
                    Instant.parse(time.attr("datetime"))
                } catch (_: DateTimeParseException) { null }
                val local = row.select("td.ch a[href^=/channel/portugal/]").eachText()
                    .filter { it.isMatchStation("pt") }.distinctBy(::footballStationKey)
                matches[href] = FootballMatch(
                    href, name, league, competition, time.text(), status, finished,
                    portugal = competition.startsWith("portugal/") || portugalTeam.containsMatchIn(name),
                    hasListing = row.selectFirst("td.ab.x") == null || local.isNotEmpty() ||
                        row.selectFirst("td.ch a:not([href^=/channel/portugal/])") != null,
                    fixture = if (kickoff != null && " vs " in name)
                        fixtureKey(kickoff, name.substringBefore(" vs "), name.substringAfter(" vs ")) else null,
                    portugalTv = local,
                )
            }
            page++
        } while (doc.select(".pager a").any { it.text().toIntOrNull() == page })
        return hasFinished
    }
    if (readSection(finished = false)) readSection(finished = true)
    val withinLeague = compareBy<FootballMatch> {
        when {
            it.finished -> 3
            it.live -> 0
            it.status.isBlank() -> 1
            else -> 2
        }
    }.thenByDescending { it.hasListing }.thenBy { it.time }
    return matches.values.groupBy { it.competition }.values
        .sortedWith(compareBy<List<FootballMatch>>(
            { group -> group.all { it.finished } }, ::competitionRank, { it.first().league }
        )).flatMap { it.sortedWith(withinLeague) }
}

private fun String.isMatchStation(country: String) = !equals("Canal a confirmar", ignoreCase = true) &&
    (country != "pt" || footballStationKey(this) != "sporttv+")

internal fun footballStations(page: Document, portugalGuide: Set<String> = emptySet()): Map<String, Set<String>> = buildMap {
    for (row in page.select("tr[id^=c-]")) {
        val country = row.id().removePrefix("c-")
        val names = row.select("td.ch a[href^=/channel/]").eachText()
            .filter { it.isMatchStation(country) }
            .filter { country != "pt" || portugalGuide.isEmpty() || footballStationKey(it) in portugalGuide }
        if (names.isNotEmpty()) put(country, names.toSet())
    }
}

internal fun portugalBroadcasts(page: Document): Map<FixtureKey, Set<String>> = buildMap {
    val lisbon = ZoneId.of("Europe/Lisbon")
    for (day in page.select("section.calendarGame[data-date]")) {
        for (game in day.select(".gameMatch")) {
            val stations = game.select(".badge-logo .col-12").eachText().map(::footballStationKey).toSet()
            if (stations.isEmpty()) continue
            val time = game.selectFirst(".gameTime h4")?.text() ?: continue
            val kickoff = try {
                LocalDateTime.parse(day.attr("data-date") + "T" + time).atZone(lisbon).toInstant()
            } catch (_: DateTimeParseException) { continue }
            val home = game.selectFirst(".homeTeam p")?.text() ?: continue
            val away = game.selectFirst(".awayTeam p")?.text() ?: continue
            put(fixtureKey(kickoff, home, away), stations)
        }
    }
}

internal fun loadPortugalBroadcasts() = portugalBroadcasts(
    Jsoup.connect("https://vsports.pt/vsports/agenda/").userAgent("Onda Live/1.0").timeout(5_000).get()
)
