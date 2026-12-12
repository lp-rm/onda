package com.ondalive.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPOutputStream

class EpgParserTest {
    @Test
    fun `large guide keeps current and next listings through the last station`() = runBlocking {
        val channels = (1..4_000).map { station("id$it", "Station $it", tvgId = "id$it") }
        val midnight = LocalDateTime.of(2026, 11, 26, 0, 0)
        val format = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        val times = (0L..48L).map { midnight.plusHours(it).format(format) }
        val description = "Guide".repeat(100)
        // 56,000 past and 136,000 current or upcoming programmes, over 96 MiB of XML before compression.
        val gzip = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).bufferedWriter().use { out ->
                out.write("<tv>")
                val hours = 0 until times.lastIndex
                for (channel in channels) {
                    val order = if (channel == channels.last()) hours.reversed() else hours
                    for (hour in order) {
                        out.write("""<programme channel="${channel.id}" start="${times[hour]}" stop="${times[hour + 1]}">""")
                        out.write("<title>${channel.name} hour $hour</title><desc>$description</desc></programme>")
                    }
                }
                out.write("</tv>")
            }
        }
        val now = epoch("2026-11-26T14:05:00Z")
        val schedules = gzipOrPlainStream(gzip.toByteArray().inputStream()).use {
            parseProgramGuide(it, channels, now, KXmlParser())
        }

        assertEquals(channels.size, schedules.size)
        for (channel in channels) {
            val schedule = schedules.getValue(channel.id)
            assertEquals("${channel.name} hour 14", schedule.currentProgramme(now)?.title)
            assertEquals("${channel.name} hour 15", schedule.nextProgramme(now)?.title)
            assertEquals(description, schedule.currentProgramme(now)?.description)
            assertEquals(description, schedule.nextProgramme(now)?.description)
        }
    }

    @Test
    fun `expired listings still close earlier programmes that have no stop`() = runBlocking {
        val xmltv = """
            <tv>
              <programme start="20261126160000" stop="20261126173000" channel="example"><title>Later</title></programme>
              <programme start="20261126120000" channel="example"><title>Earlier</title></programme>
              <programme start="20261126130000" stop="20261126140000" channel="example"><title>Finished</title></programme>
              <programme start="20261126123000" channel="example"><title>Also earlier</title></programme>
            </tv>
        """.trimIndent()
        val result = parseProgramGuide(
            xmltv.byteInputStream(),
            listOf(station("one", "Example")),
            epoch("2026-11-26T14:05:00Z"),
            KXmlParser(),
        )
        assertEquals(listOf("Later"), result.getValue("one").map { it.title })
    }

    @Test
    fun `loads gzipped schedules by station ID or display name and honors offsets`() = runBlocking {
        val xmltv = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE tv SYSTEM "https://invalid.example/xmltv.dtd">
            <tv>
              <channel id="news.ie"><display-name>News Network</display-name></channel>
              <channel id="mundo.br"><display-name>Mundo Televisão</display-name></channel>
              <channel id="other"><display-name>News Network</display-name></channel>
              <programme start="20261126150000 +0100" stop="20261126153000 +0100" channel="other"><title>Other channel</title></programme>
              <programme start="20261126144500+0100" stop="20261126154500+0100" channel="news.ie"><title>Current &amp; live</title><desc>News update</desc></programme>
              <programme start="202611261545 +01:00" stop="202611261645 +01:00" channel="news.ie"><title>Coming up</title></programme>
              <programme start="20261126110000 -0300" stop="20261126113000 -0300" channel="mundo.br"><title>Ao vivo</title></programme>
              <programme start="20261129110000 -0300" stop="20261129113000 -0300" channel="mundo.br"><title>Too far ahead</title></programme>
            </tv>
        """.trimIndent()
        val channels = listOf(
            station("news", "News Network", tvgId = "NEWS.IE"),
            station("mundo", "Mundo HD", tvgName = "Mundo_Televisão"),
            station("ambiguous", "News Network"),
        )
        val gzip = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(xmltv.toByteArray()) }
        }
        val now = epoch("2026-11-26T14:05:00Z")
        val result = gzipOrPlainStream(gzip.toByteArray().inputStream()).use { input ->
            parseProgramGuide(input, channels, now, KXmlParser())
        }

        assertEquals(listOf("Current & live", "Coming up"), result.getValue("news").map { it.title })
        assertEquals(
            Programme("Current & live", epoch("2026-11-26T13:45:00Z"), epoch("2026-11-26T14:45:00Z"), "News update"),
            result.getValue("news").first(),
        )
        assertEquals(listOf("Ao vivo"), result.getValue("mundo").map { it.title })
        assertFalse(result.containsKey("ambiguous"))
    }

    @Test
    fun `infers only known missing end times and ignores programmes outside the window`() = runBlocking {
        val xmltv = """
            <tv>
              <programme start="20261126120000" channel="example"><title>Earlier without end</title></programme>
              <programme start="20261126130000" stop="20261126133000 UTC" channel="example"><title>Finished</title></programme>
              <programme start="20261126140000 Z" channel="example"><title>Current</title></programme>
              <programme start="20261126143000 GMT" stop="20261126150000" channel="example"><title>Next</title></programme>
              <programme start="20261126150000" channel="example"><title>No known end</title></programme>
            </tv>
        """.trimIndent()
        val result = parseProgramGuide(
            xmltv.byteInputStream(),
            listOf(station("one", "Example")),
            epoch("2026-11-26T14:05:00Z"),
            KXmlParser(),
        ).getValue("one")

        assertEquals(listOf("Current", "Next"), result.map { it.title })
        assertEquals(epoch("2026-11-26T14:30:00Z"), result.first().endMillis)
    }

    @Test
    fun `removes substantially overlapping duplicates and keeps back to back broadcasts`() = runBlocking {
        val xmltv = """
            <tv>
              <programme start="20261126152900" stop="20261126162700" channel="example"><title>Evening News</title></programme>
              <programme start="20261126153000" stop="20261126163000" channel="example"><title>EVENING NEWS</title></programme>
              <programme start="20261126162700" stop="20261126170000" channel="example"><title>Evening News</title></programme>
            </tv>
        """.trimIndent()
        val result = parseProgramGuide(
            xmltv.byteInputStream(),
            listOf(station("one", "Example")),
            epoch("2026-11-26T15:45:00Z"),
            KXmlParser(),
        ).getValue("one")

        assertEquals(listOf("Evening News", "Evening News"), result.map { it.title })
        assertEquals(epoch("2026-11-26T15:29:00Z"), result[0].startMillis)
        assertEquals(epoch("2026-11-26T16:27:00Z"), result[1].startMillis)
    }

    private fun station(id: String, name: String, tvgId: String? = null, tvgName: String? = null) =
        Channel(id, name, "Test", "https://example.com/live.m3u8", tvgId = tvgId, tvgName = tvgName)

    private fun epoch(timestamp: String): Long = Instant.parse(timestamp).toEpochMilli()
}
