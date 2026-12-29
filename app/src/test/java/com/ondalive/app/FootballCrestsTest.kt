package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FootballCrestsTest {
    private val kickoff = Instant.parse("2026-12-29T18:00:00Z")
    private val fixture = """
        {"startTime":"2026-12-29T19:00:00+01:00",
         "homeCompetitor":{"id":75,"name":"Wrexham","imageVersion":1},
         "awayCompetitor":{"id":112,"name":"Blackburn Rovers","shortName":"Blackburn","imageVersion":2}}
    """.trimIndent()

    @Test fun indexesOnlyTheProvidedNamesAtTheSameKickoff() {
        val crests = parseFootballCrests("""{"games":[$fixture]}""")
        val base = "https://imagecache.365scores.com/image/upload/f_png,w_100,h_100,c_limit,q_auto:eco"
        val expected = "$base/v1/Competitors/75" to "$base/v2/Competitors/112"
        assertEquals(expected, crests[fixtureKey(kickoff, "Wrexham", "Blackburn Rovers")])
        assertEquals(expected, crests[fixtureKey(kickoff, "Wrexham", "Blackburn")])
        assertNull(crests[fixtureKey(kickoff.plusSeconds(60), "Wrexham", "Blackburn")])
        assertNull(crests[fixtureKey(kickoff, "Wrexham", "Rovers")])
    }

    @Test fun skipsIncompleteFixturesWithoutLosingValidOnes() {
        val incomplete = """{"startTime":"$kickoff","homeCompetitor":{"name":"Wrexham","id":75}}"""
        val badTime = fixture.replace("2026-12-29", "invalid")
        val games = """{"games":[null,$incomplete,$badTime,$fixture]}"""
        assertEquals(parseFootballCrests("""{"games":[$fixture]}"""), parseFootballCrests(games))
        assertTrue(parseFootballCrests("{}").isEmpty())
        assertTrue(parseFootballCrests("""{"games":[""").isEmpty())
    }

    @Test fun acceptsOneShortClubNameOnlyForUnambiguousArtwork() {
        val pair = "home" to "away"
        val crests = mapOf(fixtureKey(kickoff, "Hull City", "Leeds") to pair)
        val short = fixtureKey(kickoff, "Hull", "Leeds")
        assertEquals(pair, crests.crestsFor(short))
        assertNull(crests.crestsFor(fixtureKey(kickoff, "Hull", "Other")))
        assertNull(crests.crestsFor(fixtureKey(kickoff.plusSeconds(60), "Hull", "Leeds")))
        val ambiguous = crests + (fixtureKey(kickoff, "Hull United", "Leeds") to ("other" to "away"))
        assertNull(ambiguous.crestsFor(short))
        assertNull(mapOf(fixtureKey(kickoff, "Hull U21", "Leeds") to pair).crestsFor(short))
    }

    @Test fun requiresNumericCrestIdsAndVersions() {
        val badId = fixture.replace("112", "\"1/path\"")
        val badVersion = fixture.replace("\"imageVersion\":1", "\"imageVersion\":null")
        assertTrue(parseFootballCrests("""{"games":[$badId,$badVersion]}""").isEmpty())
    }
}
