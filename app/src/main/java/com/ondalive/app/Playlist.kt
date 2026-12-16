package com.ondalive.app

import java.io.Reader
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID

data class Channel(
    val id: String,
    val name: String,
    val group: String,
    val url: String,
    val logo: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val sources: List<QualitySource> = emptyList(),
    val qualityKey: String = "",
)

data class Playlist(
    val id: String,
    val name: String,
    val channels: List<Channel>,
    val source: String? = null,
    val epgUrl: String? = null,
    val epgOverride: String? = null,
    val xtream: Boolean = false,
    val liveOnly: Boolean = false,
) {
    internal val groupedChannels by lazy { groupChannels(this) }
    val guideUrl: String? get() = epgOverride ?: epgUrl
}

data class LibrarySnapshot(
    val playlists: List<Playlist> = emptyList(),
    val favorites: Set<String> = emptySet(),
    val recent: List<String> = emptyList(),
    val favoriteOrder: List<String> = emptyList(),
    val watched: List<WatchedTitle> = emptyList(),
) {
    fun favoriteChannels(channels: List<Channel>): List<Channel> {
        if (favorites.isEmpty()) return emptyList()
        val saved = channels.filter { it.id in favorites }
        if (favoriteOrder.isEmpty()) return saved
        val byId = saved.associateByTo(linkedMapOf(), Channel::id)
        return favoriteOrder.mapNotNull(byId::remove) + byId.values
    }

    fun withFavorites(ids: Set<String>) = copy(
        favorites = ids,
        favoriteOrder = if (favoriteOrder.isEmpty()) emptyList()
            else favoriteOrder.filter { it in ids } + (ids - favorites),
    )
}

class PlaylistException(message: String) : Exception(message)

internal const val HLS_MIME_TYPE = "application/x-mpegURL"
internal const val DASH_MIME_TYPE = "application/dash+xml"
internal const val DEFAULT_CHANNEL_GROUP = "Uncategorized"

internal fun libraryId(value: String): String =
    UUID.nameUUIDFromBytes(value.toByteArray(Charsets.UTF_8)).toString()

internal fun webUri(value: String, base: URI? = null): URI? {
    val address = value.trim()
    if (address.isEmpty()) return null
    val uri = runCatching {
        val candidate = URI(address.replace(" ", "%20"))
        when {
            candidate.isAbsolute -> candidate
            // URI.resolve drops the last path segment for query-only references.
            base != null && address.startsWith('?') ->
                URI(base.toASCIIString().substringBefore('#').substringBefore('?') + candidate)
            base != null -> base.resolve(candidate)
            address.startsWith("//") -> URI("https:$candidate")
            else -> null
        }
    }.getOrNull()
    return uri?.takeIf {
        (it.scheme.equals("https", true) || it.scheme.equals("http", true)) &&
            !it.host.isNullOrBlank()
    }
}

internal object PlaylistParser {
    private val attributes = Regex("""([\w-]+)\s*=\s*(?:"((?:\\.|[^"\\])*)"|'([^']*)'|([^\s,]+))""")
    private val guideAttributes = setOf("x-tvg-url", "url-tvg", "tvg-url")

    data class Result(
        val channels: List<Channel>,
        val isHlsManifest: Boolean = false,
        val epgUrl: String? = null,
    )

    private class Entry {
        var name: String? = null
        var attributes: Map<String, String> = emptyMap()
        var group: String? = null
        var mimeType: String? = null
        val headers = linkedMapOf<String, String>()
        var hasInfo = false

        fun addHeader(name: String, value: String?) {
            val header = when (name.trim().lowercase(Locale.ROOT)) {
                "user-agent", "http-user-agent" -> "User-Agent"
                "referer", "referrer", "http-referer", "http-referrer" -> "Referer"
                "origin", "http-origin" -> "Origin"
                else -> return
            }
            if (!value.isNullOrBlank() && value.none { it.isISOControl() }) {
                headers[header] = value.trim()
            }
        }
    }

    fun parse(
        reader: Reader,
        playlistId: String,
        base: URI? = null,
        includeStream: (URI) -> Boolean = { true },
    ): Result = reader.useLines { lines -> parse(lines, playlistId, base, includeStream) }

    fun parse(
        lines: Sequence<String>,
        playlistId: String,
        base: URI? = null,
        includeStream: (URI) -> Boolean = { true },
    ): Result {
        val channels = mutableListOf<Channel>()
        val identifiers = mutableMapOf<String, Int>()
        var entry = Entry()
        var hasHeader = false
        var epgUrl: String? = null
        for (rawLine in lines) {
            val line = rawLine.trim().trimStart('\uFEFF').trimStart()
            if (line.isEmpty()) continue
            val directive = line.substringBefore(':').uppercase(Locale.ROOT)
            val value = line.substringAfter(':', "").trim()
            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    hasHeader = true
                    if (epgUrl == null) {
                        epgUrl = readAttributes(line).asSequence()
                            .filter { (key, _) -> key in guideAttributes }
                            .flatMap { (_, value) -> value.splitToSequence(',') }
                            .firstNotNullOfOrNull { webUri(it, base)?.toASCIIString() }
                    }
                }
                directive.startsWith("#EXT-X-") -> return Result(emptyList(), isHlsManifest = true)
                directive == "#EXTINF" -> {
                    if (entry.hasInfo) entry = Entry()
                    val separator = titleSeparator(value)
                    val metadata = if (separator < 0) value else value.substring(0, separator)
                    entry.attributes = readAttributes(metadata)
                    entry.name = if (separator < 0) null else value.substring(separator + 1).trim()
                    entry.hasInfo = true
                }
                directive == "#EXTGRP" -> entry.group = value
                directive == "#EXTVLCOPT" -> entry.addHeader(value.substringBefore('='), value.substringAfter('=', ""))
                directive == "#KODIPROP" -> {
                    if (value.substringBefore('=').trim().equals("inputstream.adaptive.manifest_type", true)) {
                        entry.mimeType = when (value.substringAfter('=', "").trim().lowercase(Locale.ROOT)) {
                            "hls" -> HLS_MIME_TYPE
                            "mpd", "dash" -> DASH_MIME_TYPE
                            else -> null
                        }
                    }
                }
                !line.startsWith('#') -> {
                    val url = webUri(line.substringBefore('|'), base.takeIf { hasHeader || entry.hasInfo })
                    if (url != null && includeStream(url)) {
                        if ('|' in line) {
                            for (option in line.substringAfter('|').splitToSequence('&')) {
                                val header = decodeOption(option.substringBefore('=')) ?: continue
                                entry.addHeader(header, decodeOption(option.substringAfter('=', "")))
                            }
                        }
                        val name = entry.name?.takeIf(String::isNotBlank)
                            ?: entry.attributes["tvg-name"]?.takeIf(String::isNotBlank)
                            ?: url.path.orEmpty().substringAfterLast('/').takeIf(String::isNotBlank)
                            ?: "Channel ${channels.size + 1}"
                        val group = entry.attributes["group-title"]?.takeIf(String::isNotBlank)
                            ?: entry.group?.takeIf(String::isNotBlank) ?: DEFAULT_CHANNEL_GROUP
                        val stationId = entry.attributes["tvg-id"]?.takeIf(String::isNotBlank)
                        val identifier = "${stationId.orEmpty()}\n$group\n$name"
                        val occurrence = identifiers.getOrDefault(identifier, 0)
                        identifiers[identifier] = occurrence + 1
                        channels += Channel(
                            id = libraryId("$playlistId\n$identifier\n$occurrence"),
                            name = name,
                            group = group,
                            url = url.toASCIIString(),
                            logo = entry.attributes["tvg-logo"]?.takeIf(String::isNotBlank)
                                ?.let { webUri(it, base)?.toASCIIString() },
                            headers = entry.headers.toMap(),
                            mimeType = entry.mimeType ?: when {
                                url.path.orEmpty().endsWith(".m3u8", ignoreCase = true) -> HLS_MIME_TYPE
                                url.path.orEmpty().endsWith(".mpd", ignoreCase = true) -> DASH_MIME_TYPE
                                else -> null
                            },
                            tvgId = stationId,
                            tvgName = entry.attributes["tvg-name"]?.takeIf(String::isNotBlank),
                        )
                    }
                    entry = Entry()
                }
            }
        }
        return Result(channels, epgUrl = epgUrl)
    }

    private fun readAttributes(value: String): Map<String, String> = attributes.findAll(value).associate { match ->
        val attribute = match.groups[2]?.value?.replace("\\\"", "\"")
            ?: match.groups[3]?.value ?: match.groupValues[4]
        match.groupValues[1].lowercase(Locale.ROOT) to attribute.trim()
    }

    private fun decodeOption(value: String): String? = try {
        URLDecoder.decode(value, Charsets.UTF_8.name())
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun titleSeparator(value: String): Int {
        var quote: Char? = null
        var escaped = false
        value.forEachIndexed { index, character ->
            when {
                escaped -> escaped = false
                quote != null && character == '\\' -> escaped = true
                quote != null && character == quote -> quote = null
                quote == null && (character == '"' || character == '\'') -> quote = character
                quote == null && character == ',' -> return index
            }
        }
        return -1
    }
}
