package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FootballChannelsTest {
    private fun channel(name: String, guide: String? = null, group: String = "Sports") =
        Channel(name, name, group, "https://example.test/live", tvgId = guide)

    @Test fun portugalFirstWithStableOrderAndNoDuplicates() {
        val sky = channel("UK | Sky Sports Main Event HD")
        val sport = channel("PT: Sport TV 2 FHD [BK1]")
        val espn = channel("ESPN 3", "espn3.br")
        val benfica = channel("[PT] BTV 1 HD")
        val dazn = channel("PT|DAZN 2")
        val stations = mapOf(
            "br" to setOf("ESPN3"), "gb" to setOf("Sky Sports Main Event"),
            "pt" to setOf("Sport.TV2", "Sport TV 2", "Benfica TV", "DAZN2 Portugal"),
        )
        assertEquals(listOf(sport, benfica, dazn, espn, sky),
            footballChannels(listOf(sky, sport, espn, benfica, sport, dazn), stations))
    }

    @Test fun keepsEachPreferredMarketsBackupsBeforeTheNextMarket() {
        val pt = channel("PT| BTV 1 FHD")
        val ptBackup = channel("PT| BTV 1 HD")
        val br = channel("BR| ESPN 3 HD")
        val brBackup = channel("BR| ESPN 3 SD")
        val brOther = channel("ESPN 4 HD", "espn4.br")
        val es = channel("ES| DAZN 1 HD")
        val esBackup = channel("DAZN 1 SD", group = "ES | Sports")
        val fr = channel("FR| BEIN SPORTS 1 HD")
        val uk = channel("UK| TNT SPORTS 1 HD")
        val stations = mapOf("fr" to setOf("beIN Sports 1"), "uk" to setOf("TNT Sports 1"),
            "es" to setOf("DAZN 1"), "br" to setOf("ESPN 3", "ESPN 4"), "pt" to setOf("Benfica TV"))
        val channels = listOf(fr, es, esBackup, br, brBackup, uk, pt, ptBackup, brOther)
        assertEquals(listOf(pt, ptBackup, br, brOther, brBackup, es, esBackup, fr, uk),
            footballChannels(channels, stations))
    }

    @Test fun regionNumbersAndPlusMustMatch() {
        val portugal = channel("DAZN 1 HD", "dazn1.pt")
        val france = channel("Canal+ Sport", group = "FR | Sports")
        val channels = listOf(portugal, france, channel("ES: DAZN 1"), channel("DAZN 1", "dazn1.de"),
            channel("DAZN 1 SD", group = "IT: Sports"), channel("PT: DAZN 11"), channel("PT: DAZN 1 +1"),
            channel("FR: Canal Sport"), channel("FR: Canal+ Sport 2"), channel("Cinema", group = "DAZN 1"))
        assertEquals(listOf(portugal, france),
            footballChannels(channels, mapOf("pt" to setOf("DAZN 1"), "fr" to setOf("CANAL+ Sport"))))
    }

    @Test fun benficaDerbySkipsPortugueseSportTvPlusEvenWhenListed() {
        val btv = channel("PT| BTV 1 FHD")
        val backup = channel("PT| BTV 1 HD")
        val bein = channel("FR| BEIN SPORTS 1 FHD")
        val plus = listOf(channel("PT| SPORT TV+ FHD", "sporttvplus.pt"), channel("PT| SPORT TV+ HD", "sporttvplus.pt"))
        val grouped = groupChannels(Playlist("p", "One", plus))
        val stations = mapOf("pt" to setOf("Benfica TV", "Benfica TV - BTV 1", "BTV1 HD", "Sport TV+"),
            "fr" to setOf("beIN Sports 1"))
        val channels = listOf(btv, grouped.single(), backup, bein, channel("PT| SPORT TV 1 HD"), channel("BG| BTV FHD"))
        assertEquals(listOf(btv, backup, bein), footballChannels(channels, stations))
    }

    @Test fun excludesOnlyPortugueseSportTvPlusAndItsAliases() {
        val numbered = channel("PT| SPORT TV 2 HD")
        val foreign = channel("BR| SPORT TV+ HD")
        val stations = mapOf("pt" to setOf("Sport TV Plus", "Sport TV Mais", "Sport TV2"), "br" to setOf("Sport TV+"))
        val channels = listOf(foreign, channel("PT: SPORT.TV PLUS HD [BK]"), channel("SPORT TV+ HD", "sporttvplus.pt"),
            channel("[PT] SPORT TV MAIS"), numbered, channel("UEFA-PT| SPORT TV + HD"), channel("SPORT TV+"))
        assertEquals(listOf(numbered, foreign), footballChannels(channels, stations))
    }

    @Test fun keepsQualityAndEventOnlyLabelsVisibleInThePicker() {
        assertEquals(FootballLabel("BTV 1", "Portugal", "FHD"), channel("PT| BTV 1 FHD").footballLabel())
        assertEquals(FootballLabel("BEIN SPORTS MAX4", "France · Event only", "HD"),
            channel("FR| BEIN SPORTS MAX4 HD (EVENT ONLY)").footballLabel())
        assertEquals(FootballLabel("Sport TV 1", "Sports", ""), channel("Sport TV 1").footballLabel())
    }

    @Test fun untaggedPlaylistKeepsGroupedSources() {
        val channels = listOf(channel("Sport TV 1 HD", "sport1"), channel("Sport TV 1 FHD", "sport1"))
        val grouped = groupChannels(Playlist("p", "One", channels))
        val result = footballChannels(grouped, mapOf("pt" to setOf("Sport TV1")))
        assertSame(grouped.single(), result.single())
        assertEquals(2, result.single().sources.size)
    }

    @Test fun regularPortugueseChannelsComeBeforeRelaysAndForeignFeeds() {
        val relay = channel("UEFA-PT| SPORT TV 1 4K", "sporttv1.pt", "VIP | UEFA PPV")
        val dazn = channel("PT| DAZN SPORT 2 HD [BK]", "elevensports2.pt")
        val sport = channel("PT| SPORT TV 1 FHD")
        val sky = channel("UK| SKY SPORTS MAIN EVENTS 50 FPS")
        val tnt = channel("UK| TNT SPORT 1 50 FPS")
        val stations = mapOf("pt" to setOf("DAZN 2", "Sport TV1"), "uk" to setOf("Sky Sports Main Event", "TNT Sports 1"))
        assertEquals(listOf(sport), footballChannels(listOf(relay, sport), stations, "portugal/liga-portugal"))
        assertEquals(listOf(dazn, sport, relay, sky, tnt),
            footballChannels(listOf(relay, sky, dazn, tnt, sport, channel("PT| DAZN SPORT 1 HD")), stations,
                "europe/champions-league"))
    }

    @Test fun distinguishesArabicBeinFromArgentinaAndOtherCountries() {
        val bein = channel("AR| BEIN SPORTS 02 HD [BK1]", "beinsports2.qa")
        val espn = channel("ARG| ESPN 2 FHD")
        val stations = mapOf("qa" to setOf("beIN Sports MENA 2"), "ar" to setOf("ESPN 2"))
        assertEquals(listOf(bein, espn), footballChannels(listOf(bein, espn,
            channel("AR| BEIN SPORTS 12 HD"), channel("FR| BEIN SPORTS 2 HD"), channel("AR| BEIN SPORTS MAX 2")), stations))
    }

    @Test fun switchingReachesOtherBroadcastersBeforeRepeatedBackups() {
        val first = channel("AR| BEIN SPORTS 02 HD")
        val backup = channel("AR| BEIN SPORTS 02 HD [BK1]")
        val sky = channel("UK| SKY SPORTS MAIN EVENTS UHD")
        val relay = channel("UEFA-UK| SKY SPORTS MAIN EVENT HD")
        val stations = mapOf("qa" to setOf("beIN Sports HD 2"), "gb" to setOf("Sky Sports Main Event"))
        assertEquals(listOf(first, sky, relay, backup),
            footballChannels(listOf(relay, first, backup, sky), stations, "europe/europa-league"))
    }

    @Test fun guideCanClarifyVariantsWithoutMixingNumbersOrPpvSlots() {
        val bar = channel("DE| DAZN 1 BAR HD", "dazn1.de")
        val spain = channel("ES| DAZN 1 ESPAÑA HD").copy(tvgName = "DAZN 1")
        val stations = mapOf("de" to setOf("DAZN 1", "Sky Sport 1"), "es" to setOf("DAZN 1"), "it" to setOf("DAZN 1"))
        assertEquals(listOf(spain, bar), footballChannels(listOf(bar, spain,
            channel("DE| DAZN 11 HD", "dazn1.de"), channel("DE| DAZN 1 +1 HD", "dazn1.de"),
            channel("DE| SKY SPORT F1 HD", "skysport1.de"), channel("IT| DAZN 1", group = "ITALY PPV-LIVE EVENTS")), stations))
    }
}
