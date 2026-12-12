package com.ondalive.app

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URI

// Respect custom XMLTV feeds, including ones supplied by an M3U header.
internal fun Playlist.usesChannelGuide(): Boolean {
    if (epgOverride != null || epgUrl == null) return false
    val address = source?.let { webUri(it) } ?: return false
    return address.rawUserInfo == null && epgUrl == xtreamXmltvUrl(address)
}

// Work in the filtered lineup, including only the next two rows beyond the viewport.
internal fun tvGuideBatch(
    channels: List<Channel>,
    visible: IntRange,
    columns: Int,
    favorites: List<Channel>,
): List<Channel> {
    if (visible.isEmpty() || visible.first !in channels.indices || visible.last !in channels.indices) return emptyList()
    val screen = channels.subList(visible.first, visible.last + 1)
    val ahead = channels.subList(visible.last + 1, minOf(channels.size, visible.last + 1 + columns * 2))
    val pinned = favorites.take(8)
    return (screen.filter { it in pinned } + screen.take(2) + pinned.take(2) + screen + pinned + ahead)
        .distinctBy { it.id }
}

internal class TvChannelGuide(
    playlists: List<Playlist>,
    private val store: TvGuideStore? = null,
    private val fetch: suspend (URI) -> List<Programme> = ::loadShortGuide,
) {
    private val sources = playlists.filter { it.usesChannelGuide() }
        .mapNotNull { playlist -> XtreamOnDemand.from(playlist)?.let { playlist to it } }
    private val single = if (playlists.size == 1) sources.firstOrNull()?.second else null
    private val byChannel = buildMap {
        if (single == null) for ((playlist, provider) in sources) {
            for (channel in playlist.channels) put(channel.id, provider)
        }
    }
    private val cache = mutableStateMapOf<String, StoredGuide>()
    private val recent = linkedSetOf<String>()
    private val requests = Semaphore(2)

    operator fun get(channel: Channel): List<Programme> = cache[channel.id]?.programmes.orEmpty()

    private fun endpoint(channel: Channel) = (single ?: byChannel[channel.id])?.shortGuideUrl(channel)

    // Channel IDs already identify the playlist. A provider can reassign its stream number.
    private fun key(channel: Channel, url: URI): String =
        libraryId(channel.id + "\n" + url.rawQuery.substringAfterLast("&stream_id=").substringBefore('&'))

    suspend fun restore(channels: List<Channel>, now: Long) {
        if (sources.isEmpty()) return
        val missing = channels.distinctBy { it.id }.filter { channel ->
            recent.remove(channel.id)
            recent.add(channel.id)
            channel.id !in cache
        }
        while (recent.size > 256) {
            val id = recent.first()
            recent.remove(id)
            cache.remove(id)
        }
        if (store == null || missing.isEmpty()) return
        val saved = withContext(Dispatchers.IO) {
            missing.associate { channel ->
                ensureActive()
                val entry = endpoint(channel)?.let { store.read(key(channel, it)) }
                val valid = entry?.programmes.orEmpty().filter { it.endMillis > now }
                channel.id to StoredGuide(valid, entry?.retryAt ?: 0L)
            }
        }
        cache.putAll(saved)
    }

    suspend fun load(channels: List<Channel>, now: Long) = coroutineScope {
        restore(channels, now)
        for (channel in channels.distinctBy { it.id }) {
            if (now < (cache[channel.id]?.retryAt ?: 0)) continue
            val url = endpoint(channel) ?: continue
            launch {
                requests.withPermit {
                    if (now < (cache[channel.id]?.retryAt ?: 0)) return@withPermit
                    val result = try {
                        fetch(url)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    ensureActive()
                    val previous = get(channel).filter { it.endMillis > now }
                    val retryAt = when {
                        result == null -> now + 60_000
                        result.isEmpty() -> now + 15 * 60_000
                        else -> result.last().endMillis.coerceIn(now + 30_000, now + 6 * 60 * 60_000)
                    }
                    val entry = StoredGuide(result?.takeIf { it.isNotEmpty() } ?: previous, retryAt)
                    cache[channel.id] = entry
                    if (store != null && result != null) {
                        withContext(Dispatchers.IO) { store.write(key(channel, url), entry) }
                    }
                }
            }
        }
    }
}
