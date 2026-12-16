package com.ondalive.app

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

internal val LocalWatchHistory = staticCompositionLocalOf<WatchHistory> { error("Missing watch history") }

internal fun List<OnDemandSeason>.following(current: OnDemandEpisode): OnDemandEpisode? {
    val number = current.number ?: return null
    if (current.season <= 0) return null
    val episodes = firstOrNull { it.number == current.season }?.episodes ?: return null
    episodes.firstOrNull { it.number == number + 1 }?.let { return it }
    if (episodes.lastOrNull()?.id != current.id) return null
    return firstOrNull { it.number == current.season + 1 }?.episodes?.firstOrNull()?.takeIf { it.number == 1 }
}

internal fun List<OnDemandSeason>.selected(episode: OnDemandEpisode) =
    episode.copy(hasNext = following(episode) != null)

internal data class WatchRecord(
    val id: String,
    val item: WatchedTitle,
    val position: Long,
    val duration: Long,
    val delays: Map<String, Int>,
) {
    val done get() = position >= duration * .95
    val resume get() = if (done) 0L else position
    val remaining get() = if (done) "✓ Watched" else "${(duration - position + 59_999) / 60_000} min left"
    val canContinue get() = !done || item.episode?.hasNext == true

    fun encode(): JSONObject {
        val json = encodeWatchedTitle(item).put("key", id).put("position", position).put("duration", duration)
            .put("delays", JSONObject(delays))
        item.episode?.let {
            json.put("episode", JSONObject().put("id", it.id).put("name", it.name).put("extension", it.extension)
                .put("number", it.number).put("season", it.season).put("next", it.hasNext))
        }
        return json
    }
}

internal fun decodeRecord(json: JSONObject): WatchRecord {
    val episode = json.optJSONObject("episode")?.let {
        OnDemandEpisode(it.getString("id"), it.getString("name"), it.optString("extension").ifEmpty { null },
            it.optInt("number").takeIf { number -> number > 0 }, it.getInt("season"), it.getBoolean("next"))
    }
    val offsets = json.getJSONObject("delays")
    return WatchRecord(json.getString("key"), decodeWatchedTitle(json).copy(episode = episode),
        json.getLong("position"), json.getLong("duration"), offsets.keys().asSequence().associateWith { offsets.getInt(it) })
}

internal fun OnDemandEpisode.label(records: Map<String, WatchRecord>) =
    records[id]?.let { "${it.remaining} · $name" } ?: name

internal class WatchHistory(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "watch.encrypted"))
    private var records by mutableStateOf(emptyList<WatchRecord>())
    private var readable = true
    var current: WatchedTitle? = null

    suspend fun load(playlists: Set<String>) {
        records = withContext(io) {
            try {
                val json = JSONArray(LibraryCipher.decrypt(file.readFully()).toString(Charsets.UTF_8))
                List(json.length()) { decodeRecord(json.getJSONObject(it)) }.filter { it.item.playlistId in playlists }
            } catch (_: FileNotFoundException) {
                emptyList()
            } catch (_: Exception) {
                readable = false
                emptyList()
            }
        }
    }

    fun find(id: String) = records.firstOrNull { it.id == id }

    fun episodes(playlist: String, show: String) = records.filter {
        it.item.playlistId == playlist && it.item.title.id == show && it.item.episode != null
    }.associateBy { it.item.episode!!.id }

    fun recent(playlist: String, kind: OnDemandKind) =
        records.filter { it.item.playlistId == playlist && it.item.kind == kind }.distinctBy { it.item.title.id }

    fun save(record: WatchRecord) = update(listOf(record) + records.filterNot { it.id == record.id }.take(999))

    fun remove(playlist: String) = update(records.filterNot { it.item.playlistId == playlist })

    private fun update(snapshot: List<WatchRecord>) {
        if (snapshot == records) return
        records = snapshot
        if (!readable) return
        CoroutineScope(io).launch {
            runCatching {
                val bytes = LibraryCipher.encrypt(JSONArray(snapshot.map { it.encode() }).toString().toByteArray())
                val output = file.startWrite()
                try {
                    output.write(bytes)
                    file.finishWrite(output)
                } catch (failure: Exception) {
                    file.failWrite(output)
                }
            }
        }
    }

    private companion object {
        // Serialize the last write on exit with a subsequent activity's first read.
        val io = Dispatchers.IO.limitedParallelism(1)
    }
}
