package com.ondalive.app

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

data class Programme(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String? = null,
)

internal fun xtreamXmltvUrl(source: URI): String? {
    val path = source.rawPath ?: return null
    if (!path.endsWith("/get.php", ignoreCase = true)) return null
    val parameters = source.rawQuery?.splitToSequence('&') ?: return null
    val credentials = parameters.mapNotNull { parameter ->
        val key = parameter.substringBefore('=').lowercase(Locale.ROOT)
        val value = parameter.substringAfter('=', "")
        if ((key == "username" || key == "password") && value.isNotEmpty()) key to value else null
    }.toMap()
    val username = credentials["username"] ?: return null
    val password = credentials["password"] ?: return null
    val directory = path.substringBeforeLast('/')
    return "${source.scheme}://${source.rawAuthority}$directory/xmltv.php?username=$username&password=$password"
}

internal suspend fun loadProgramGuide(url: String, channels: List<Channel>): Map<String, List<Programme>> =
    withContext(Dispatchers.IO) {
        var address = webUri(url) ?: throw PlaylistException("Enter a valid HTTP or HTTPS guide URL.")
        try {
            repeat(6) {
                ensureActive()
                val connection = address.toURL().openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 12_000
                    connection.readTimeout = 60_000
                    connection.setRequestProperty("User-Agent", "Onda Live/1.0")
                    connection.setRequestProperty("Accept", "application/xml, text/xml, application/gzip, */*")
                    connection.setRequestProperty("Accept-Encoding", "gzip")

                    when (connection.responseCode) {
                        301, 302, 303, 307, 308 -> {
                            address = connection.getHeaderField("Location")?.let { webUri(it, address) }
                                ?: throw PlaylistException("The guide server sent an invalid redirect.")
                        }
                        401, 403 -> throw PlaylistException("The guide server denied access. Check the guide URL and credentials.")
                        404 -> throw PlaylistException("The guide wasn’t found. Check the guide URL and try again.")
                        in 200..299 -> return@withContext connection.inputStream.use { input ->
                            gzipOrPlainStream(input).use { parseProgramGuide(it, channels) }
                        }
                        else -> throw PlaylistException("The guide server returned an error.")
                    }
                } finally {
                    connection.disconnect()
                }
            }
        } catch (_: IOException) {
            throw PlaylistException("Couldn’t download the guide. Check your connection and try again.")
        } catch (_: XmlPullParserException) {
            throw PlaylistException("The guide server didn’t return a readable XMLTV file.")
        }
        throw PlaylistException("The guide server redirected too many times.")
    }

internal fun gzipOrPlainStream(input: InputStream): InputStream {
    val buffered = input.buffered()
    buffered.mark(2)
    val first = buffered.read()
    val second = buffered.read()
    buffered.reset()
    return if (first == 0x1f && second == 0x8b) GZIPInputStream(buffered) else buffered
}

internal suspend fun parseProgramGuide(
    input: InputStream,
    channels: List<Channel>,
    now: Long = System.currentTimeMillis(),
    parser: XmlPullParser = Xml.newPullParser(),
): Map<String, List<Programme>> {
    val coroutine = currentCoroutineContext()
    val windowEnd = now + TimeUnit.HOURS.toMillis(48)
    val precedingDay = now - TimeUnit.DAYS.toMillis(1)
    val time = XmlTvTime()
    val playlistIds = channels.mapNotNull { it.tvgId?.let(::stationKey) }.toSet()
    val playlistNames = channels.flatMap(Channel::guideNames).toSet()
    val idsByDisplayName = mutableMapOf<String, MutableSet<String>>()
    val matchingIds = playlistIds.toMutableSet()
    val guide = GuideBuffer(now)

    if (parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
    }
    parser.setInput(GuideInput(input), null)
    if (parser.nextTag() != XmlPullParser.START_TAG || parser.name != "tv") {
        throw PlaylistException("The guide server didn’t return a readable XMLTV file.")
    }
    parser.readChildren { tag ->
        coroutine.ensureActive()
        when (tag) {
            "channel" -> {
                val station = parser.getAttributeValue(null, "id")?.let(::stationKey) ?: return@readChildren
                parser.readChildren { field ->
                    if (field == "display-name") {
                        val name = nameKey(parser.readText(256))
                        if (name in playlistNames) {
                            idsByDisplayName.getOrPut(name) { mutableSetOf() }.add(station)
                            matchingIds.add(station)
                        }
                    }
                }
            }
            "programme" -> {
                val station = parser.getAttributeValue(null, "channel")?.let(::stationKey) ?: return@readChildren
                if (station !in matchingIds) {
                    val name = nameKey(station)
                    if (name !in playlistNames) return@readChildren
                    idsByDisplayName.getOrPut(name) { mutableSetOf() }.add(station)
                    matchingIds.add(station)
                }
                val start = time.parse(parser.getAttributeValue(null, "start")) ?: return@readChildren
                val end = time.parse(parser.getAttributeValue(null, "stop"))
                if (start >= windowEnd || (end != null && end <= start) ||
                    (start < precedingDay && (end == null || end <= now))
                ) return@readChildren
                guide.readProgramme(parser, station, start, end)
            }
        }
    }
    while (parser.next() != XmlPullParser.END_DOCUMENT) coroutine.ensureActive()

    val schedules = guide.schedules()
    return buildMap {
        for (channel in channels) {
            val explicit = channel.tvgId?.let(::stationKey)?.let(schedules::get)
            val schedule = explicit ?: channel.guideNames().firstNotNullOfOrNull { name ->
                val matchingStation = idsByDisplayName[name]?.filter(schedules::containsKey)?.singleOrNull()
                schedules[matchingStation ?: name]
            }
            if (schedule != null) put(channel.id, schedule)
        }
    }
}

private class GuideEntry(val title: String, val start: Long, val end: Long?, var description: String?)

// Bound what stays in memory, not how many XMLTV rows we can scan. A station at the
// end of a large feed gets the same lookahead as one at the beginning.
private class GuideBuffer(private val now: Long) {
    private val stations = mutableMapOf<String, ArrayList<GuideEntry>>()
    private val lastStarted = mutableMapOf<String, Long>()
    private var depth = 128
    private var descriptionDepth = depth
    private var descriptionChars = 0

    fun readProgramme(parser: XmlPullParser, station: String, start: Long, end: Long?) {
        if (start <= now) {
            // Only the most recent start with no stop can still be on air.
            val previous = lastStarted[station]
            if (previous == null || start > previous) {
                lastStarted[station] = start
                stations[station]?.removeAll {
                    val expired = it.end == null && it.start <= now
                    if (expired) discardDescription(it)
                    expired
                }
            } else if (end == null) return
            if (end != null && end <= now) return
        }

        val rows = stations.getOrPut(station) { ArrayList() }
        // Keep one extra start time to infer a missing stop on the last listing.
        if (rows.size > depth && start >= rows.last().start) return
        val match = rows.binarySearchBy(start) { it.start }
        if (match >= 0) return
        val index = -match - 1
        var title: String? = null
        var description: String? = null
        parser.readChildren { field ->
            when (field) {
                "title" -> if (title == null) title = parser.readText(256).takeIf(String::isNotBlank)
                "desc" -> if (index < descriptionDepth && description == null) {
                    description = parser.readText(1_024).takeIf(String::isNotBlank)
                }
            }
        }
        descriptionChars += description?.length ?: 0
        rows.add(index, GuideEntry(title.orEmpty(), start, end, description))
        if (rows.size > descriptionDepth) discardDescription(rows[descriptionDepth])
        if (rows.size > depth + 1) rows.removeAt(rows.lastIndex)

        if (stations.size * depth > 128_000 && depth > 2) {
            depth /= 2
            descriptionDepth = minOf(descriptionDepth, depth)
            for (list in stations.values) {
                for (i in depth until list.size) discardDescription(list[i])
                if (list.size > depth + 1) list.subList(depth + 1, list.size).clear()
            }
        }
        // Plot summaries can dominate the heap. Drop the most distant ones first.
        while (descriptionChars > 4_000_000) {
            descriptionDepth /= 2
            for (list in stations.values) {
                for (i in descriptionDepth until list.size) discardDescription(list[i])
            }
        }
    }

    private fun discardDescription(row: GuideEntry) {
        descriptionChars -= row.description?.length ?: 0
        row.description = null
    }

    fun schedules(): Map<String, List<Programme>> = buildMap {
        for ((station, rows) in stations) {
            val schedule = rows.take(depth).mapIndexedNotNull { index, entry ->
                val end = entry.end ?: rows.getOrNull(index + 1)?.start ?: return@mapIndexedNotNull null
                if (entry.title.isBlank()) null else Programme(entry.title, entry.start, end, entry.description)
            }.withoutOverlappingDuplicates()
            if (schedule.isNotEmpty()) put(station, schedule)
            rows.clear()
        }
    }
}

private fun List<Programme>.withoutOverlappingDuplicates(): List<Programme> {
    val previousByTitle = mutableMapOf<String, Programme>()
    return filter { programme ->
        val title = programme.title.lowercase(Locale.ROOT)
        val previous = previousByTitle[title]
        if (previous != null) {
            val overlap = minOf(previous.endMillis, programme.endMillis) - programme.startMillis
            val shorter = minOf(previous.endMillis - previous.startMillis, programme.endMillis - programme.startMillis)
            if (overlap * 2 >= shorter) return@filter false
        }
        previousByTitle[title] = programme
        true
    }
}

private val guideSpaces = Regex("[\\s_]+")
private fun stationKey(value: String): String = value.trim().lowercase(Locale.ROOT)
private fun nameKey(value: String): String = stationKey(value).replace(guideSpaces, " ").trim()
private fun Channel.guideNames(): List<String> = listOfNotNull(tvgName, name).map(::nameKey).filter(String::isNotEmpty)

private inline fun XmlPullParser.readChildren(read: (String) -> Unit) {
    val parent = depth
    while (next() != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.END_TAG && depth == parent) return
        if (eventType == XmlPullParser.START_TAG && depth == parent + 1) read(name)
    }
    throw XmlPullParserException("Unexpected end of document")
}

private fun XmlPullParser.readText(limit: Int): String {
    val element = depth
    val result = StringBuilder()
    while (next() != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.END_TAG && depth == element) return result.toString().trim()
        if (eventType == XmlPullParser.TEXT && result.length < limit) result.append(text.take(limit - result.length))
    }
    throw XmlPullParserException("Unexpected end of document")
}

private class XmlTvTime {
    // Many thousands of stations share the same few thousand time boundaries.
    private val timestamps = HashMap<String, Long>()
    private val pattern = Regex("([0-9]{12})([0-9]{2})?\\s*([+-][0-9]{2}:?[0-9]{2}|UTC|GMT|Z)?", RegexOption.IGNORE_CASE)
    private val parser = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.ROOT).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
    }

    fun parse(value: String?): Long? {
        if (value == null) return null
        timestamps[value]?.let { return it }
        val match = pattern.matchEntire(value.trim()) ?: return null
        val (minutes, seconds, zone) = match.destructured
        val offset = if (zone.startsWith('+') || zone.startsWith('-')) zone.replace(":", "") else "+0000"
        val result = parser.parse("$minutes${seconds.ifEmpty { "00" }} $offset", ParsePosition(0))?.time ?: return null
        if (timestamps.size < 8_192) timestamps[value] = result
        return result
    }
}

private class GuideInput(input: InputStream) : FilterInputStream(input) {
    private var bytesRead = 0L

    override fun read(): Int = `in`.read().also { if (it != -1) count(1) }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        `in`.read(buffer, offset, length).also { if (it > 0) count(it) }

    private fun count(bytes: Int) {
        bytesRead += bytes
        if (bytesRead > 1_024L * 1024 * 1024) throw PlaylistException("The uncompressed guide is larger than 1 GB.")
    }
}
