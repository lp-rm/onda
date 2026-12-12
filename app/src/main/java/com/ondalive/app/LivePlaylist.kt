package com.ondalive.app

import java.io.Reader
import java.net.URI
import java.net.URLDecoder

private const val MaxLivePlaylistBytes = 64 * 1024 * 1024
private const val MaxChannelMetadataChars = 256 * 1024
private val ShortStreamId = Regex("""[0-9]+(?:\.(?:ts|m3u8))?""", RegexOption.IGNORE_CASE)

internal fun parseLivePlaylist(
    reader: Reader,
    playlistId: String,
    source: URI,
    base: URI,
    xtream: Boolean,
): PlaylistParser.Result {
    val includesStream: (URI) -> Boolean = if (xtream) {
        { stream -> isXtreamLiveStream(source, stream) }
    } else {
        LiveRoutes(source, base)::includes
    }
    return reader.useLines { lines ->
        PlaylistParser.parse(livePlaylistLines(lines, base, includesStream), playlistId, base)
    }
}

private fun livePlaylistLines(lines: Sequence<String>, base: URI, includesStream: (URI) -> Boolean): Sequence<String> = sequence {
    val metadata = mutableListOf<String>()
    var metadataLength = 0
    var hasInfo = false
    var retainedBytes = 0

    fun countRetained(line: String) {
        retainedBytes += line.toByteArray(Charsets.UTF_8).size + 1
        if (retainedBytes > MaxLivePlaylistBytes) throw PlaylistException("The live channels are larger than 64 MB.")
    }

    for (rawLine in lines) {
        val line = rawLine.trim().trimStart('\uFEFF').trimStart()
        if (line.isEmpty()) continue
        when {
            line.startsWith("#EXTM3U", ignoreCase = true) || line.startsWith("#EXT-X-", ignoreCase = true) -> {
                countRetained(line)
                yield(line)
            }
            line.startsWith("#") -> {
                val info = line.startsWith("#EXTINF:", ignoreCase = true)
                if (!info && !line.startsWith("#EXTGRP:", ignoreCase = true) &&
                    !line.startsWith("#EXTVLCOPT:", ignoreCase = true) && !line.startsWith("#KODIPROP:", ignoreCase = true)
                ) continue
                if (info && hasInfo) {
                    metadata.clear()
                    metadataLength = 0
                }
                hasInfo = hasInfo || info
                metadataLength += line.length
                if (metadataLength > MaxChannelMetadataChars) throw PlaylistException("A playlist entry contains too much metadata.")
                metadata.add(line)
            }
            else -> {
                val stream = webUri(line.substringBefore('|'), base)
                if (stream != null && includesStream(stream)) {
                    for (tag in metadata) {
                        countRetained(tag)
                        yield(tag)
                    }
                    countRetained(line)
                    yield(line)
                }
                metadata.clear()
                metadataLength = 0
                hasInfo = false
            }
        }
    }
}

private class LiveRoutes(source: URI, base: URI) {
    private val credentials = playlistCredentials(source)
    private val directories = listOf(source, base).map { it.rawPath.orEmpty().substringBeforeLast('/') + "/" }
        .distinct().sortedByDescending(String::length)

    fun includes(url: URI): Boolean {
        val path = url.normalize().rawPath.orEmpty()
        val routed = (directories.firstOrNull { path.startsWith(it) }?.let { path.substring(it.length) } ?: path)
            .trimStart('/')
        if (routed.startsWith("live/", ignoreCase = true)) return true
        if (routed.startsWith("movie/", ignoreCase = true) || routed.startsWith("series/", ignoreCase = true) ||
            routed.startsWith("vod/", ignoreCase = true)
        ) return false

        val login = credentials ?: return routed.endsWith(".m3u8", ignoreCase = true) ||
            routed.endsWith(".mpd", ignoreCase = true) || routed.endsWith(".ts", ignoreCase = true)
        val segments = routed.split('/', limit = 4)
        return segments.size == 3 && ShortStreamId.matches(segments[2]) &&
            decode(segments[0].replace("+", "%2B")) == login.first &&
            decode(segments[1].replace("+", "%2B")) == login.second
    }
}

private fun playlistCredentials(source: URI): Pair<String, String>? {
    if (!source.rawPath.orEmpty().endsWith("/get.php", ignoreCase = true)) return null
    var username: String? = null
    var password: String? = null
    for (field in source.rawQuery.orEmpty().splitToSequence('&')) {
        val key = field.substringBefore('=')
        if (key.equals("username", ignoreCase = true)) username = decode(field.substringAfter('=', ""))
        if (key.equals("password", ignoreCase = true)) password = decode(field.substringAfter('=', ""))
    }
    return if (!username.isNullOrEmpty() && !password.isNullOrEmpty()) username to password else null
}

private fun decode(value: String): String? = try {
    URLDecoder.decode(value, Charsets.UTF_8.name())
} catch (_: IllegalArgumentException) {
    null
}
