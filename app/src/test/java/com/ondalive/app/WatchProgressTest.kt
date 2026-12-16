package com.ondalive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchProgressTest {
    private val first = OnDemandEpisode("11", "First", "mkv", 1)
    private val second = OnDemandEpisode("12", "Second", null, 2)
    private val third = OnDemandEpisode("13", "Third", null, 3)
    private val next = OnDemandEpisode("21", "Return", "mp4", 1, season = 2)
    private val seasons = listOf(OnDemandSeason(1, listOf(first, second)), OnDemandSeason(2, listOf(next)))

    @Test fun followsConsecutiveEpisodesAndSeasonsOnly() {
        assertEquals(second, seasons.following(first))
        assertEquals(next, seasons.following(second))
        assertNull(seasons.following(next))
        assertNull(seasons.following(first.copy(season = 0)))
        assertNull(seasons.following(first.copy(number = null)))
        assertNull(listOf(OnDemandSeason(1, listOf(first, third))).following(first))
        assertNull(listOf(seasons[0], OnDemandSeason(3, listOf(next.copy(season = 3)))).following(second))
    }

    @Test fun historyKeepsExactEpisodeProgressAndTrackOffsetsThroughReload() {
        val title = WatchedTitle("p", OnDemandKind.Shows, OnDemandTitle("1", "Series", null, null), seasons.selected(second))
        val record = WatchRecord("p12", title, 46_000, 100_000, mapOf("a" to -100, "b" to 700))
        assertEquals(record, decodeRecord(record.encode()))
        assertEquals(46_000L, record.resume)
        assertTrue(record.canContinue)
        assertFalse(record.done)
        val credits = record.copy(position = 95_000)
        assertTrue(credits.done)
        assertTrue(credits.canContinue)
        assertEquals(0L, credits.resume)
        assertFalse(credits.copy(item = title.copy(episode = next)).canContinue)
        val movie = record.copy(item = title.copy(kind = OnDemandKind.Movies, episode = null))
        assertEquals(movie, decodeRecord(movie.encode()))
        assertFalse(movie.copy(position = 100_000).canContinue)
    }

    private fun sample(offset: Long, repeated: Boolean = false, silent: Boolean = false): DialogueSample {
        val scan = DialogueSample(100_000)
        for (i in 0 until 300) {
            val speaking = i % (if (repeated) 27 else 24 + i / 60 * 3) < 12
            val time = scan.start + i * 100L
            scan.audio(time, if (speaking && !silent) 2400.0 + i else 12.0)
            scan.cue(time + offset, speaking)
        }
        return scan
    }

    @Test fun matchesLateAndEarlyTracksButRejectsLowConfidence() {
        for (delay in listOf(1200, -800, 0, -100, 2600))
            assertEquals(-delay, sample(delay.toLong()).match())
        assertNull(sample(1200, repeated = true).match())
        assertNull(sample(1200, silent = true).match())
        assertNull(DialogueSample(0).match())
    }

    @Test fun changesStayOnSelectedTrackAndManualAdjustmentCancelsMatching() {
        val sync = SubtitleSync()
        sync.select("a")
        sync.adjust(100)
        assertEquals(100_000L, sync.delayUs)
        sync.select("b")
        assertEquals(0, sync.delay)
        sync.start(0)
        sync.adjust(-200)
        assertFalse(sync.matching)
        sync.select("a")
        assertEquals(100, sync.delay)
        sync.adjust(0)
        sync.select("b")
        assertEquals(-200, sync.delay)
        sync.select(null)
        assertEquals(0, sync.delay)
        sync.select("a")
        assertEquals(0, sync.delay)
    }
}
