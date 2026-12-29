package com.ondalive.app

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FootballTest {
    private fun row(name: String, time: String, status: String = "") = """
        <tr><td class="t"><time>$time</time></td>
        <td class="e" title="Fixture"><a href="/football/cup/${name.lowercase().replace(" ", "-")}/">$name</a>
        <small>Round 1</small></td><td class="t r">$status</td></tr>
    """

    private fun league(country: String, name: String = "Cup") = """
        <tr class="lg s-football"><th><a href="/football/${country.lowercase()}/${name.lowercase().replace(" ", "-")}/">$country: $name</a></th></tr>
    """

    @Test fun combinesPagesAndKeepsNationalTeamAndDomesticLeagueGroupsTogether() {
        val matches = footballDay("2026-12-29") { path ->
            val rows = when {
                "finished=1" in path -> league("Portugal", "Liga Portugal") + row("Finished", "09:00", "1-0")
                "page=2" in path -> league("Europe") + row("Italy vs Portugal", "14:00", "live") +
                    row("Later", "21:30") + row("Earlier", "18:00")
                else -> league("England") + row("Live", "13:45", "live") + row("Earlier", "18:00") +
                    league("Portugal", "Liga Portugal") + row("Benfica vs Sporting", "20:45") + row("Porto", "13:00", "live") +
                    row("Postponed", "10:00", "postponed")
            }
            Jsoup.parse("""
                <div class="views"><a href="?finished=1">Finished events <small>1</small></a></div>
                <table class="ev ph">$rows</table>
                <p class="pager"><a href="?sport=football&amp;page=2&amp;all=1">2</a></p>
            """)
        }
        assertEquals(listOf("Italy vs Portugal", "Earlier", "Later", "Porto", "Benfica vs Sporting",
            "Postponed", "Finished", "Live"), matches.map { it.name })
        assertEquals(3, matches.count { it.live })
        assertEquals("Portugal: Liga Portugal", matches.first { it.name == "Porto" }.league)
        assertEquals("1-0", matches.single { it.finished }.status)
    }

    @Test fun liveOnlyChangesOrderWithinTheCompetition() {
        val rows = league("Iran", "Persian Gulf Pro League") + row("Iran early", "11:00") + row("Iran live", "12:00", "live") +
            league("Portugal", "Liga Portugal 2") + row("Penafiel", "18:00", "live") +
            league("England", "Championship") + row("Wrexham", "18:00") +
            league("England", "Premier League") + row("Hull", "19:30") + row("Everton", "20:15", "live") +
            league("Spain", "LaLiga") + row("Barcelona", "17:00", "live") +
            league("Portugal", "Liga Portugal") + row("Benfica vs Sporting CP", "20:45") + row("Casa Pia", "18:45") +
            league("Europe", "Champions League") + row("Inter", "19:00")
        val day = footballDay("2026-12-29") { Jsoup.parse("""<table class="ev">$rows</table>""") }
        assertEquals(listOf("Casa Pia", "Benfica vs Sporting CP", "Inter", "Everton", "Hull", "Barcelona",
            "Iran live", "Iran early", "Penafiel", "Wrexham"), day.map { it.name })
    }

    @Test fun onlyUsesListedTelevisionChannelsAndSkipsPlaceholders() {
        val page = Jsoup.parse("""
            <table class="cc"><tr id="c-pt"><th>Portugal</th>
            <td class="ch"><a href="/channel/portugal/sport-tv-1/">Sport TV 1</a>
            <a href="/channel/portugal/canal-a-confirmar/">Canal a confirmar</a></td>
            <td class="net"><a href="/channel/portugal/other/">Other</a></td></tr>
            <tr id="c-gb"><td class="ch"><a href="/channel/uk/sky/">Sky Sports</a>
            <a href="/football/fixture/?stations=gb">3 local stations</a></td></tr></table>
        """)
        assertEquals(mapOf("pt" to setOf("Sport TV 1"), "gb" to setOf("Sky Sports")), footballStations(page))
    }

    @Test fun corroboratesPortugalByKickoffAndBothTeamsAndLeavesOtherMarketsAlone() {
        val guide = portugalBroadcasts(Jsoup.parse("""
            <section class="calendarGame" data-date="2026-08-29">
              <div class="gameMatch">
                <span class="badge-logo"><div class="col-12">BTV</div></span>
                <div class="homeTeam"><p>Benfica</p></div><div class="awayTeam"><p>Sporting</p></div>
                <div class="gameTime"><h4>20:45</h4></div>
              </div>
            </section>
        """))
        val kickoff = Instant.parse("2026-08-29T19:45:00Z")
        val match = fixtureKey(kickoff, "SL Benfica", "Sporting CP")
        assertEquals(setOf("btv"), guide[match])
        assertFalse(guide.containsKey(fixtureKey(kickoff.plusSeconds(3600), "Benfica", "Sporting")))
        assertFalse(guide.containsKey(fixtureKey(kickoff, "Benfica B", "Sporting CP B")))
        val page = Jsoup.parse("""
            <table><tr id="c-pt"><td class="ch">
            <a href="/channel/pt/btv/">Benfica TV</a><a href="/channel/pt/plus/">Sport TV+</a>
            <a href="/channel/pt/other/">Sport TV 1</a></td></tr>
            <tr id="c-fr"><td class="ch"><a href="/channel/fr/one/">beIN Sports 1</a></td></tr></table>
        """)
        assertEquals(mapOf("pt" to setOf("Benfica TV"), "fr" to setOf("beIN Sports 1")),
            footballStations(page, guide.getValue(match)))
        assertEquals(setOf("Benfica TV", "Sport TV 1"), footballStations(page)["pt"])
    }

    @Test fun onlySportTvPlusIsNotAnAvailablePortugueseBroadcast() {
        val plus = """<td class="ch"><a href="/channel/portugal/sport-tv-plus/">Sport TV+</a></td>"""
        val td = """<td class="t ab x"></td></tr>"""
        val day = footballDay("2026-12-29") {
            Jsoup.parse("""<table class="ev">${row("A vs B", "12:00").replace("</tr>", plus + td)}</table>""")
        }
        assertTrue(day.single().portugalTv.isEmpty())
        assertFalse(day.single().hasListing)
    }

    @Test fun retainsMatchesWithoutListingsAndRecognizesLocalOnlyBroadcasts() {
        val noInternational = """<td class="t ab x"><span class="none">–</span></td></tr>"""
        val local = """<td class="ch"><a href="/channel/portugal/sport-tv-1/">Sport TV 1</a></td>"""
        val matches = footballDay("2026-12-29") {
            Jsoup.parse("""
                <table class="ev">${league("Portugal")}
                ${row("First", "12:00").replace("</tr>", noInternational)}
                ${row("Second", "15:00").replace("</tr>", local + noInternational)}
                </table>
            """)
        }
        assertEquals(listOf("Second", "First"), matches.map { it.name })
        assertTrue(matches.first().hasListing)
        assertFalse(matches.last().hasListing)
    }
}
