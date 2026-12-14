package com.ondalive.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.GeneralSecurityException
import java.security.ProviderException

private const val MaxPlaylistMegabytes = 64
private const val MaxLiveOnlySourceMegabytes = 1_024
private const val MaxLiveOnlyLineBytes = 256 * 1024

class Library(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val file = AtomicFile(File(context.filesDir, "library.json"))
    private val persistence = Mutex()
    private var storageReadable = true

    suspend fun load(): LibrarySnapshot = withContext(Dispatchers.IO) {
        persistence.withLock {
            try {
                val bytes = file.openRead().use { it.readBytes() }
                val json = JSONObject(LibraryCipher.decrypt(bytes).toString(Charsets.UTF_8))
                LibrarySnapshot(
                    playlists = json.optJSONArray("playlists").mapObjects(::decodePlaylist),
                    favorites = json.optJSONArray("favorites").readStrings().toSet(),
                    favoriteOrder = json.optJSONArray("favoriteOrder").readStrings(),
                    recent = json.optJSONArray("recent").readStrings(),
                    watched = json.optJSONArray("watched").mapObjects(::decodeWatchedTitle),
                )
            } catch (_: FileNotFoundException) {
                LibrarySnapshot()
            } catch (_: IOException) {
                unreadableLibrary()
            } catch (_: JSONException) {
                unreadableLibrary()
            } catch (_: GeneralSecurityException) {
                unreadableLibrary()
            } catch (_: ProviderException) {
                unreadableLibrary()
            }
        }
    }

    suspend fun save(snapshot: LibrarySnapshot) = withContext(Dispatchers.IO) {
        persistence.withLock {
            if (!storageReadable) throw PlaylistException("Couldn’t write to the existing library.")
            val json = JSONObject()
                .put("playlists", JSONArray(snapshot.playlists.map(::encodePlaylist)))
                .put("favorites", JSONArray(snapshot.favorites))
                .put("favoriteOrder", JSONArray(snapshot.favoriteOrder))
                .put("recent", JSONArray(snapshot.recent))
                .put("watched", JSONArray(snapshot.watched.map(::encodeWatchedTitle)))
            try {
                val encrypted = LibraryCipher.encrypt(json.toString().toByteArray(Charsets.UTF_8))
                val output = file.startWrite()
                try {
                    output.write(encrypted)
                    file.finishWrite(output)
                } catch (exception: IOException) {
                    file.failWrite(output)
                    throw exception
                }
            } catch (_: IOException) {
                throw PlaylistException("Couldn’t save your library. Check your device storage and try again.")
            } catch (_: GeneralSecurityException) {
                throw PlaylistException("Couldn’t protect your library with Android Keystore.")
            } catch (_: ProviderException) {
                throw PlaylistException("Couldn’t protect your library with Android Keystore.")
            }
        }
    }

    private fun unreadableLibrary(): Nothing {
        storageReadable = false
        throw PlaylistException("Couldn’t read your library.")
    }

    suspend fun importUrl(url: String, name: String, liveOnly: Boolean = false): Playlist = withContext(Dispatchers.IO) {
        val source = webUri(url) ?: throw PlaylistException("Enter a valid HTTP or HTTPS playlist URL.")
        readRemote(source, name.ifBlank { source.host }.trim(), libraryId(source.toASCIIString()), liveOnly = liveOnly)
    }

    suspend fun importXtream(server: String, username: String, password: String): Playlist = withContext(Dispatchers.IO) {
        val source = xtreamSource(server, username, password)
        readRemote(source.playlistUrl, source.name, source.playlistId, xtream = true)
    }

    suspend fun importFile(uri: Uri, name: String): Playlist = withContext(Dispatchers.IO) {
        readDocument(uri, name.trim(), libraryId(uri.toString()), rememberPermission = true)
    }

    suspend fun refresh(playlist: Playlist): Playlist = withContext(Dispatchers.IO) {
        val source = playlist.source ?: throw PlaylistException("This playlist has no saved source to refresh.")
        val uri = Uri.parse(source)
        val refreshed = if (uri.scheme == "content") {
            readDocument(uri, playlist.name, playlist.id, rememberPermission = false)
        } else {
            val remote = webUri(source) ?: throw PlaylistException("This playlist’s saved URL is invalid.")
            readRemote(remote, playlist.name, playlist.id, xtream = playlist.xtream, liveOnly = playlist.liveOnly)
        }
        refreshed.copy(epgOverride = playlist.epgOverride)
    }

    private suspend fun readRemote(
        source: URI,
        name: String,
        id: String,
        xtream: Boolean = false,
        liveOnly: Boolean = false,
    ): Playlist =
        readPlaylistResponse(source, xtream) { input, address ->
            val result = parsePlaylist(
                input, id, address,
                xtreamSource = source.takeIf { xtream },
                liveOnlySource = source.takeIf { liveOnly },
            )
            val channels = when {
                xtream -> result.channels.ifEmpty {
                    throw PlaylistException("The Xtream server returned no live channels. Check your login details.")
                }
                result.isHlsManifest -> listOf(
                    Channel(libraryId("$id\nhls"), name, DEFAULT_CHANNEL_GROUP, source.toASCIIString(), mimeType = HLS_MIME_TYPE),
                )
                liveOnly && result.channels.isEmpty() ->
                    throw PlaylistException("This playlist doesn’t contain recognized live TV channels.")
                else -> requireChannels(result.channels)
            }
            val guide = when {
                xtream -> xtreamXmltvUrl(source)
                result.isHlsManifest -> null
                else -> result.epgUrl ?: xtreamXmltvUrl(source)
            }
            Playlist(id, name, channels, source.toASCIIString(), epgUrl = guide, xtream = xtream, liveOnly = liveOnly)
        }

    private fun readDocument(uri: Uri, name: String, id: String, rememberPermission: Boolean): Playlist {
        if (uri.scheme != "content") throw PlaylistException("Choose an M3U or M3U8 file from your device.")
        try {
            val input = resolver.openInputStream(uri) ?: throw PlaylistException("Couldn’t open the playlist file.")
            val result = parsePlaylist(input, id)
            if (result.isHlsManifest) throw PlaylistException("This file is a single HLS stream. Add its web URL to play it.")
            val channels = requireChannels(result.channels)
            val title = name.ifBlank {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }?.takeIf(String::isNotBlank) ?: "Local playlist"
            }
            val source = if (rememberPermission) {
                try {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    uri.toString()
                } catch (_: SecurityException) {
                    null
                }
            } else {
                uri.toString()
            }
            return Playlist(id, title, channels, source, epgUrl = result.epgUrl)
        } catch (_: SecurityException) {
            throw PlaylistException("Access to the playlist file expired. Import it again to restore access.")
        } catch (_: IOException) {
            throw PlaylistException("Couldn’t read the playlist file. Check that it’s available and try again.")
        }
    }

    private fun requireChannels(channels: List<Channel>): List<Channel> {
        if (channels.isEmpty()) throw PlaylistException("This playlist doesn’t contain playable channels.")
        return channels
    }
}

internal fun parsePlaylist(
    input: InputStream,
    id: String,
    base: URI? = null,
    xtreamSource: URI? = null,
    liveOnlySource: URI? = null,
): PlaylistParser.Result {
    val filteredSource = liveOnlySource ?: xtreamSource
    val reader = PlaylistInput(input, filteredSource != null).reader(Charsets.UTF_8)
    if (filteredSource == null) return PlaylistParser.parse(reader, id, base)
    return parseLivePlaylist(reader, id, filteredSource, base ?: filteredSource, xtream = liveOnlySource == null)
}

private class PlaylistInput(input: InputStream, private val liveOnly: Boolean) : FilterInputStream(input) {
    private val maxMegabytes = if (liveOnly) MaxLiveOnlySourceMegabytes else MaxPlaylistMegabytes
    private var bytesRead = 0
    private var lineBytes = 0

    override fun read(): Int = `in`.read().also { byte ->
        if (byte >= 0) {
            count(1)
            if (liveOnly) countLineByte(byte)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        `in`.read(buffer, offset, length).also { bytes ->
            if (bytes > 0) {
                count(bytes)
                if (liveOnly) {
                    for (index in offset until offset + bytes) countLineByte(buffer[index].toInt())
                }
            }
        }

    private fun count(bytes: Int) {
        bytesRead += bytes
        if (bytesRead > maxMegabytes * 1024 * 1024) {
            throw PlaylistException("The playlist file is larger than $maxMegabytes MB.")
        }
    }

    private fun countLineByte(byte: Int) {
        if (byte == '\n'.code || byte == '\r'.code) {
            lineBytes = 0
        } else if (++lineBytes > MaxLiveOnlyLineBytes) {
            throw PlaylistException("The playlist contains an entry line that’s too long to import.")
        }
    }
}

private fun decodePlaylist(json: JSONObject): Playlist = Playlist(
    id = json.getString("id"),
    name = json.getString("name"),
    channels = json.optJSONArray("channels").mapObjects { channel ->
        val headers = channel.optJSONObject("headers")
        Channel(
            id = channel.getString("id"),
            name = channel.getString("name"),
            group = channel.getString("group"),
            url = channel.getString("url"),
            logo = channel.readOptionalString("logo"),
            headers = headers?.keys()?.asSequence()?.associateWith(headers::getString).orEmpty(),
            mimeType = channel.readOptionalString("mimeType"),
            tvgId = channel.readOptionalString("tvgId"),
            tvgName = channel.readOptionalString("tvgName"),
        )
    },
    source = json.readOptionalString("source"),
    epgUrl = json.readOptionalString("epgUrl")
        ?: json.readOptionalString("source")?.let { webUri(it) }?.let(::xtreamXmltvUrl),
    epgOverride = json.readOptionalString("epgOverride"),
    xtream = json.optBoolean("xtream"),
    liveOnly = json.optBoolean("liveOnly"),
)

private fun encodePlaylist(playlist: Playlist): JSONObject = JSONObject()
    .put("id", playlist.id)
    .put("name", playlist.name)
    .put("source", playlist.source)
    .put("epgUrl", playlist.epgUrl)
    .put("epgOverride", playlist.epgOverride)
    .put("xtream", playlist.xtream)
    .put("liveOnly", playlist.liveOnly)
    .put("channels", JSONArray(playlist.channels.map { channel ->
        JSONObject()
            .put("id", channel.id)
            .put("name", channel.name)
            .put("group", channel.group)
            .put("url", channel.url)
            .put("logo", channel.logo)
            .put("headers", JSONObject(channel.headers))
            .put("mimeType", channel.mimeType)
            .put("tvgId", channel.tvgId)
            .put("tvgName", channel.tvgName)
    }))

internal fun encodeWatchedTitle(item: WatchedTitle): JSONObject = JSONObject()
    .put("playlist", item.playlistId)
    .put("series", item.kind == OnDemandKind.Shows)
    .put("id", item.title.id)
    .put("name", item.title.name)
    .put("artwork", item.title.artwork)
    .put("extension", item.title.extension)

internal fun decodeWatchedTitle(item: JSONObject) = WatchedTitle(
    item.getString("playlist"),
    if (item.getBoolean("series")) OnDemandKind.Shows else OnDemandKind.Movies,
    OnDemandTitle(item.getString("id"), item.getString("name"),
        item.readOptionalString("artwork"), item.readOptionalString("extension")),
)

private fun JSONObject.readOptionalString(key: String): String? = if (isNull(key)) null else getString(key)

private fun <T> JSONArray?.mapObjects(transform: (JSONObject) -> T): List<T> =
    if (this == null) emptyList() else List(length()) { transform(getJSONObject(it)) }

private fun JSONArray?.readStrings(): List<String> =
    if (this == null) emptyList() else List(length()) { getString(it) }
