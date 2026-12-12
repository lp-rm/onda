package com.ondalive.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal suspend fun loadShortGuide(url: URI): List<Programme> = withContext(Dispatchers.IO) {
    val context = currentCoroutineContext()
    readPlaylistResponse(url, xtream = true, connectTimeoutMillis = 4_000, readTimeoutMillis = 6_000) { input, _ ->
        val body = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            context.ensureActive()
            val size = input.read(buffer)
            if (size < 0) break
            if (body.size() + size > 512 * 1024) throw PlaylistException("The channel schedule is too large.")
            body.write(buffer, 0, size)
        }
        try {
            val rows = JSONObject(body.toString(Charsets.UTF_8.name())).getJSONArray("epg_listings")
            val programmes = (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                shortGuideProgramme(
                    row.optLong("start_timestamp"),
                    row.optLong("stop_timestamp", row.optLong("end_timestamp")),
                    row.opt("title") as? String,
                    row.opt("description") as? String,
                )
            }
            if (programmes.isEmpty() && rows.length() > 0) throw JSONException("No valid listings")
            val now = System.currentTimeMillis()
            programmes.filter { it.endMillis > now }.sortedBy { it.startMillis }.distinctBy { it.startMillis }.take(48)
        } catch (_: JSONException) {
            throw PlaylistException("The provider didn’t return a channel schedule.")
        }
    }
}

internal fun shortGuideProgramme(start: Long, stop: Long, title: String?, description: String?): Programme? {
    fun millis(timestamp: Long) = if (timestamp in 1..9_999_999_999L) timestamp * 1_000 else timestamp
    val from = millis(start)
    val until = millis(stop)
    if (from <= 0 || until <= from) return null
    val name = guideText(title) ?: return null
    return Programme(name.take(256), from, until, guideText(description)?.take(1_024))
}

@OptIn(ExperimentalEncodingApi::class)
private fun guideText(value: String?): String? {
    val text = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    // Some Xtream servers supply plain text even in fields normally encoded as Base64.
    val decoded = try {
        Base64.decode(text).decodeToString()
    } catch (_: IllegalArgumentException) {
        return text
    }
    if (decoded.any { it == '\uFFFD' || (it.isISOControl() && !it.isWhitespace()) }) return text
    return decoded.trim().takeIf(String::isNotEmpty)
}
