package com.ondalive.app

import android.util.JsonReader
import android.util.JsonToken
import android.util.MalformedJsonException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import java.io.UTFDataFormatException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

enum class OnDemandKind { Movies, Shows }

internal const val OnDemandSearchLimit = 500

internal data class OnDemandCategory(val id: String, val name: String)

data class OnDemandTitle(
    val id: String,
    val name: String,
    val artwork: String?,
    val extension: String?,
)

data class WatchedTitle(
    val playlistId: String,
    val kind: OnDemandKind,
    val title: OnDemandTitle,
    val episode: OnDemandEpisode? = null,
)

internal fun List<WatchedTitle>.withWatched(item: WatchedTitle): List<WatchedTitle> = buildList {
    add(item)
    var count = 1
    for (previous in this@withWatched) {
        if (previous.playlistId == item.playlistId && previous.kind == item.kind) {
            if (previous.title.id == item.title.id || count >= 12) continue
            count++
        }
        add(previous)
    }
}

data class OnDemandEpisode(
    val id: String,
    val name: String,
    val extension: String?,
    val number: Int? = null,
    val season: Int = 1,
    val hasNext: Boolean = false,
)

internal data class OnDemandSeason(val number: Int, val episodes: List<OnDemandEpisode>)

internal class XtreamOnDemand private constructor(
    val playlistId: String,
    private val server: String,
    private val username: String,
    private val password: String,
) {
    private val searchCaches = OnDemandKind.entries.associateWith { CatalogSearchCache() }

    companion object {
        private val liveStreamPath = Regex("""(?:.*/live/|/)[^/]+/[^/]+/([0-9]{1,20})(?:\.(?:ts|m3u8))?""", RegexOption.IGNORE_CASE)

        fun from(playlist: Playlist): XtreamOnDemand? {
            val saved = playlist.source?.let { webUri(it) } ?: return null
            val path = saved.rawPath.orEmpty()
            if (saved.rawUserInfo != null || !path.endsWith("/get.php", ignoreCase = true)) return null
            val parameters = saved.rawQuery.orEmpty().split('&').associate {
                it.substringBefore('=').lowercase(Locale.ROOT) to it.substringAfter('=', "")
            }
            val username = parameters["username"]?.let(::encodeSavedCredential) ?: return null
            val password = parameters["password"]?.let(::encodeSavedCredential) ?: return null
            val server = "${saved.scheme}://${saved.rawAuthority}${path.substringBeforeLast('/')}"
            return XtreamOnDemand(playlist.id, server, username, password)
        }
    }

    fun shortGuideUrl(channel: Channel): URI? {
        val path = webUri(channel.url)?.rawPath?.removePrefix(URI(server).rawPath) ?: return null
        val id = liveStreamPath.matchEntire(path)?.groupValues?.get(1) ?: return null
        return apiUrl("get_short_epg", "&stream_id=$id&limit=48")
    }

    suspend fun categories(kind: OnDemandKind): List<OnDemandCategory> {
        val action = if (kind == OnDemandKind.Movies) "get_vod_categories" else "get_series_categories"
        return request(action) { body, _ ->
            JSONArray(body).objects().mapNotNull { item ->
                val id = item.text("category_id")?.takeIf(::isIdentifier) ?: return@mapNotNull null
                val name = item.text("category_name") ?: return@mapNotNull null
                OnDemandCategory(id, name)
            }.distinctBy { it.id }.toList()
        }
    }

    suspend fun titles(kind: OnDemandKind, categoryId: String?): List<OnDemandTitle> {
        val movies = kind == OnDemandKind.Movies
        val action = if (movies) "get_vod_streams" else "get_series"
        val filter = categoryId?.let { "&category_id=${validIdentifier(it)}" }.orEmpty()
        return request(action, filter) { body, address ->
            JSONArray(body).objects().mapNotNull { item ->
                val id = item.text(if (movies) "stream_id" else "series_id")
                    ?.takeIf(::isIdentifier) ?: return@mapNotNull null
                val name = item.text("name") ?: item.text("title") ?: return@mapNotNull null
                val artwork = item.text(if (movies) "stream_icon" else "cover")
                    ?.let { webUri(it, address) }?.toASCIIString()
                OnDemandTitle(id, name, artwork, item.text("container_extension"))
            }.distinctBy { it.id }.toList()
        }
    }

    fun cachedSearchTitles(kind: OnDemandKind, query: String): List<OnDemandTitle>? =
        searchCaches.getValue(kind).lastSearch?.takeIf { it.query == query }?.titles

    suspend fun prepareSearch(kind: OnDemandKind) {
        searchIndex(kind)
    }

    suspend fun searchTitles(kind: OnDemandKind, query: String): List<OnDemandTitle> {
        currentCoroutineContext().ensureActive()
        cachedSearchTitles(kind, query)?.let { return it }
        val terms = channelSearchTerms(query)
        val titles = if (terms.isEmpty()) {
            emptyList()
        } else {
            val index = searchIndex(kind)
            withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                index.find(terms) { context.ensureActive() }
            }
        }
        currentCoroutineContext().ensureActive()
        searchCaches.getValue(kind).lastSearch = CompletedCatalogSearch(query, titles)
        return titles
    }

    private suspend fun searchIndex(kind: OnDemandKind): CatalogSearchIndex {
        val cache = searchCaches.getValue(kind)
        cache.index?.let { return it }
        return cache.mutex.withLock {
            cache.index ?: downloadSearchIndex(kind).also { cache.index = it }
        }
    }

    private suspend fun downloadSearchIndex(kind: OnDemandKind): CatalogSearchIndex {
        val movies = kind == OnDemandKind.Movies
        val action = if (movies) "get_vod_streams" else "get_series"
        return withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            readPlaylistResponse(apiUrl(action), xtream = true) { input, address ->
                val source = CatalogSearchInput(input) { context.ensureActive() }
                try {
                    JsonReader(source.bufferedReader(Charsets.UTF_8)).use { reader ->
                        CatalogSearchIndex.build(address) { add ->
                            reader.readIndexTitles(movies, add) { context.ensureActive() }
                        }
                    }
                } catch (_: MalformedJsonException) {
                    throw PlaylistException("The provider returned an invalid movies and shows catalog.")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IllegalStateException) {
                    throw PlaylistException("The provider returned an invalid movies and shows catalog.")
                }
            }
        }
    }

    suspend fun seasons(showId: String): List<OnDemandSeason> =
        request("get_series_info", "&series_id=${validIdentifier(showId)}") { body, _ ->
            val grouped = mutableMapOf<Int, MutableList<OnDemandEpisode>>()

            fun addEpisodes(items: JSONArray, knownSeason: Int?) {
                for (item in items.objects()) {
                    val id = item.text("id")?.takeIf(::isIdentifier) ?: continue
                    val season = knownSeason ?: item.text("season")?.toIntOrNull()?.takeIf { it >= 0 } ?: 1
                    val number = item.text("episode_num")?.toIntOrNull()?.takeIf { it > 0 }
                    val name = item.text("title") ?: item.text("name") ?: number?.let { "Episode $it" } ?: "Episode"
                    grouped.getOrPut(season) { mutableListOf() }
                        .add(OnDemandEpisode(id, name, item.text("container_extension"), number, season))
                }
            }

            when (val episodes = JSONObject(body).opt("episodes")) {
                is JSONObject -> for (key in episodes.keys()) {
                    val items = episodes.optJSONArray(key) ?: continue
                    addEpisodes(items, key.toIntOrNull()?.takeIf { it >= 0 })
                }
                is JSONArray -> addEpisodes(episodes, null)
                else -> throw PlaylistException("The provider didn’t return an episode list.")
            }
            grouped.toSortedMap().map { (number, episodes) ->
                OnDemandSeason(number, episodes.distinctBy { it.id }.sortedBy { it.number ?: Int.MAX_VALUE })
            }
        }

    fun movie(title: OnDemandTitle): Channel =
        stream("movie", title.id, title.name, "Movies", title.artwork, title.extension)

    fun episode(show: OnDemandTitle, episode: OnDemandEpisode): Channel =
        stream("series", episode.id, episode.name, show.name, show.artwork, episode.extension)

    private fun stream(
        type: String,
        id: String,
        name: String,
        group: String,
        artwork: String?,
        extension: String?,
    ): Channel {
        val streamId = validIdentifier(id)
        val suffix = extension?.lowercase(Locale.ROOT)?.trimStart('.')?.takeIf {
            it.length in 1..12 && it.all { character -> character in 'a'..'z' || character in '0'..'9' }
        } ?: "mp4"
        return Channel(
            id = libraryId("$playlistId\n$type\n$streamId"),
            name = name,
            group = group,
            url = "$server/$type/$username/$password/$streamId.$suffix",
            logo = artwork,
            mimeType = when (suffix) {
                "m3u8" -> HLS_MIME_TYPE
                "mpd" -> DASH_MIME_TYPE
                else -> null
            },
        )
    }

    private suspend fun <T> request(action: String, filter: String = "", decode: (String, URI) -> T): T =
        withContext(Dispatchers.IO) {
            readPlaylistResponse(apiUrl(action, filter), xtream = true) { input, address ->
                try {
                    decode(input.readCatalog(), address)
                } catch (_: JSONException) {
                    throw PlaylistException("The provider returned an invalid movies and shows catalog.")
                }
            }
        }

    private fun apiUrl(action: String, filter: String = ""): URI =
        URI("$server/player_api.php?username=$username&password=$password&action=$action$filter")
}

private const val MaxCatalogBytes = 16 * 1024 * 1024
private const val MaxSearchCatalogBytes = 128 * 1024 * 1024
private const val MaxSearchIndexRecords = 250_000
private const val MaxSearchIndexBytes = 24 * 1024 * 1024
private const val SearchIndexBufferSize = 16 * 1024

private class CatalogSearchCache {
    val mutex = Mutex()
    @Volatile var index: CatalogSearchIndex? = null
    @Volatile var lastSearch: CompletedCatalogSearch? = null
}

private class CompletedCatalogSearch(val query: String, val titles: List<OnDemandTitle>)

internal class CatalogSearchIndex private constructor(
    private val address: URI,
    private val compressed: ByteArray,
    private val records: Int,
) {
    companion object {
        fun build(address: URI, populate: ((OnDemandTitle) -> Unit) -> Unit): CatalogSearchIndex {
            val buffer = CatalogIndexBuffer()
            var records = 0
            val gzip = object : GZIPOutputStream(buffer, SearchIndexBufferSize) {
                init { def.setLevel(Deflater.BEST_SPEED) }
            }
            DataOutputStream(gzip.buffered(SearchIndexBufferSize)).use { output ->
                populate { title ->
                    if (records == MaxSearchIndexRecords) throw indexSizeError()
                    val artwork = title.artwork.orEmpty()
                    val extension = title.extension.orEmpty()
                    val metadataSize = title.id.utfRecordSize() + title.name.utfRecordSize() +
                        artwork.utfRecordSize() + extension.utfRecordSize()
                    try {
                        // Put the searchable name first so a miss can skip the entire metadata block.
                        output.writeUTF(normalizeSearchText(title.name))
                    } catch (_: UTFDataFormatException) {
                        throw invalidFieldSize()
                    }
                    output.writeInt(metadataSize)
                    output.writeUTF(title.id)
                    output.writeUTF(title.name)
                    output.writeUTF(artwork)
                    output.writeUTF(extension)
                    records++
                }
            }
            return CatalogSearchIndex(address, buffer.toByteArray(), records)
        }
    }

    fun find(terms: List<String>, checkActive: () -> Unit): List<OnDemandTitle> {
        val seenIds = mutableSetOf<String>()
        return DataInputStream(GZIPInputStream(compressed.inputStream(), SearchIndexBufferSize).buffered()).use { input ->
            buildList {
                for (record in 0 until records) {
                    checkActive()
                    val normalized = input.readUTF()
                    val metadataSize = input.readInt()
                    if (!terms.all { it in normalized }) {
                        if (input.skipBytes(metadataSize) != metadataSize) throw EOFException()
                        continue
                    }
                    val id = input.readUTF()
                    val name = input.readUTF()
                    val artwork = input.readUTF()
                    val extension = input.readUTF()
                    if (seenIds.add(id)) {
                        val artworkUrl = webUri(artwork, address)?.toASCIIString()
                        add(OnDemandTitle(id, name, artworkUrl, extension.ifEmpty { null }))
                        if (size == OnDemandSearchLimit) break
                    }
                }
            }
        }
    }
}

private class CatalogIndexBuffer : ByteArrayOutputStream(SearchIndexBufferSize) {
    override fun write(value: Int) {
        checkSize(1)
        super.write(value)
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        checkSize(length)
        super.write(bytes, offset, length)
    }

    private fun checkSize(length: Int) {
        if (size() + length > MaxSearchIndexBytes) throw indexSizeError()
    }
}

private fun String.utfRecordSize(): Int {
    var bytes = 0
    for (character in this) {
        bytes += when (character.code) {
            in 1..127 -> 1
            in 0..2047 -> 2
            else -> 3
        }
        if (bytes > 65535) throw invalidFieldSize()
    }
    return bytes + 2
}

private fun indexSizeError() =
    PlaylistException("The movies and shows catalog is too large to search. Browse by category.")

private fun invalidFieldSize() =
    PlaylistException("The provider returned a catalog field that is too long to search.")

private class CatalogSearchInput(input: InputStream, private val checkActive: () -> Unit) : FilterInputStream(input) {
    private var bytesRead = 0

    override fun read(): Int {
        checkActive()
        return `in`.read().also { if (it >= 0) count(1) }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        checkActive()
        return `in`.read(buffer, offset, length).also { if (it > 0) count(it) }
    }

    private fun count(size: Int) {
        bytesRead += size
        if (bytesRead > MaxSearchCatalogBytes) {
            throw PlaylistException("The movies and shows catalog is too large to search.")
        }
    }
}

private fun JsonReader.readIndexTitles(
    movies: Boolean,
    add: (OnDemandTitle) -> Unit,
    checkActive: () -> Unit,
) {
    val idField = if (movies) "stream_id" else "series_id"
    val artworkField = if (movies) "stream_icon" else "cover"
    beginArray()
    while (hasNext()) {
        checkActive()
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            continue
        }
        var id: String? = null
        var name: String? = null
        var title: String? = null
        var artwork: String? = null
        var extension: String? = null
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                idField -> id = readCatalogText()
                "name" -> name = readCatalogText()
                "title" -> title = readCatalogText()
                artworkField -> artwork = readCatalogText()
                "container_extension" -> extension = readCatalogText()
                else -> skipValue()
            }
        }
        endObject()
        val itemId = id?.takeIf(::isIdentifier) ?: continue
        val itemName = name ?: title ?: continue
        add(OnDemandTitle(itemId, itemName, artwork, extension))
    }
    endArray()
}

private fun JsonReader.readCatalogText(): String? = when (peek()) {
    JsonToken.STRING, JsonToken.NUMBER -> nextString().trim().takeIf(String::isNotEmpty)
    else -> {
        skipValue()
        null
    }
}

private fun InputStream.readCatalog(): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val size = read(buffer)
        if (size < 0) break
        if (output.size() + size > MaxCatalogBytes) {
            throw PlaylistException("This catalog is too large. Choose a smaller category.")
        }
        output.write(buffer, 0, size)
    }
    return output.toString(Charsets.UTF_8.name()).trimStart('\uFEFF')
}

private fun JSONArray.objects(): Sequence<JSONObject> = (0 until length()).asSequence().mapNotNull(::optJSONObject)

private fun JSONObject.text(key: String): String? =
    if (isNull(key)) null else optString(key).trim().takeIf(String::isNotEmpty)

private fun isIdentifier(id: String): Boolean = id.length in 1..20 && id.all { it in '0'..'9' }

private fun validIdentifier(id: String): String =
    id.takeIf(::isIdentifier) ?: throw PlaylistException("The provider returned an invalid catalog item.")

private fun encodeSavedCredential(value: String): String? {
    val decoded = try {
        URLDecoder.decode(value, Charsets.UTF_8.name())
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (decoded.isEmpty()) return null
    return URLEncoder.encode(decoded, Charsets.UTF_8.name()).replace("+", "%20")
}
