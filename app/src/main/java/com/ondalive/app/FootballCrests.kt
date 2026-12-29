package com.ondalive.app

import org.json.JSONException
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone

internal fun footballCrests(day: LocalDate): Map<FixtureKey, Pair<String, String>> {
    val date = day.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT))
    val response = try {
        Jsoup.connect("https://webws.365scores.com/web/games/allscores/")
            .userAgent("Onda Live/1.0")
            .data("appTypeId", "5", "langId", "1", "timezoneName", TimeZone.getDefault().id,
                "userCountryId", "1", "sports", "1", "startDate", date, "endDate", date)
            .ignoreContentType(true)
            .followRedirects(false)
            .timeout(8_000)
            .maxBodySize(6 * 1024 * 1024)
            .execute().body()
    } catch (_: IOException) {
        return emptyMap()
    }
    return parseFootballCrests(response)
}

internal fun parseFootballCrests(text: String): Map<FixtureKey, Pair<String, String>> = buildMap {
    val games = try {
        JSONObject(text).optJSONArray("games")
    } catch (_: JSONException) {
        null
    } ?: return@buildMap
    for (index in 0 until games.length()) {
        val game = games.optJSONObject(index) ?: continue
        val kickoff = runCatching { Instant.parse(game.optString("startTime")) }.getOrNull() ?: continue
        val home = game.optJSONObject("homeCompetitor") ?: continue
        val away = game.optJSONObject("awayCompetitor") ?: continue
        val crests = (home.crestUrl() ?: continue) to (away.crestUrl() ?: continue)
        val awayNames = away.teamNames()
        for (host in home.teamNames()) {
            for (guest in awayNames) put(fixtureKey(kickoff, host, guest), crests)
        }
    }
}

private fun JSONObject.teamNames() = listOfNotNull(opt("name") as? String, opt("shortName") as? String)
    .filter(String::isNotBlank)

// For artwork only, allow a missing city or club suffix on one side of an otherwise exact fixture.
internal fun Map<FixtureKey, Pair<String, String>>.crestsFor(key: FixtureKey?): Pair<String, String>? {
    if (key == null) return null
    get(key)?.let { return it }
    fun extended(short: String, full: String) = short.length >= 4 && full.startsWith("$short ") &&
        full.substring(short.length + 1).let { it.length >= 3 && it.all(Char::isLetter) }
    return entries.asSequence().filter { (other, _) ->
        other.kickoff == key.kickoff && (
            other.home == key.home && extended(key.away, other.away) ||
                other.away == key.away && extended(key.home, other.home))
    }.map { it.value }.distinct().singleOrNull()
}

private fun JSONObject.crestUrl(): String? {
    val id = optString("id").toLongOrNull() ?: return null
    val version = optString("imageVersion").toLongOrNull() ?: return null
    if (id <= 0 || version <= 0) return null
    return "https://imagecache.365scores.com/image/upload/f_png,w_100,h_100,c_limit,q_auto:eco/v$version/Competitors/$id"
}
