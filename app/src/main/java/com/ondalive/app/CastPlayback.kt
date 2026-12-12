package com.ondalive.app

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManager
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import java.util.Locale

private const val CAST_ITEM_PREFIX = "onda-live:"
private const val CAST_LOG_TAG = "OndaCast"
private const val CAST_STREAM_ERROR = "The TV couldn’t play this stream. Try another channel or stop casting to watch on your phone."
private const val TS_MIME_TYPE = "video/mp2t"
private const val MP4_MIME_TYPE = "video/mp4"

internal data class CastStream(val url: String, val mimeType: String)

internal fun castStreams(channel: Channel, mimeType: String?, xtream: Boolean): List<CastStream> {
    val uri = webUri(channel.url) ?: return emptyList()
    if (channel.headers.isNotEmpty()) return emptyList()
    val path = uri.rawPath.orEmpty()
    val type = when (mimeType?.lowercase(Locale.ROOT)) {
        "application/x-mpegurl", "application/vnd.apple.mpegurl" -> HLS_MIME_TYPE
        DASH_MIME_TYPE -> DASH_MIME_TYPE
        TS_MIME_TYPE -> TS_MIME_TYPE
        MP4_MIME_TYPE -> MP4_MIME_TYPE
        else -> when (path.substringAfterLast('.').lowercase(Locale.ROOT)) {
            "m3u8", "m3u" -> HLS_MIME_TYPE
            "mpd" -> DASH_MIME_TYPE
            "mp4" -> MP4_MIME_TYPE
            else -> TS_MIME_TYPE
        }
    }
    val original = CastStream(uri.toASCIIString(), type)
    if (type != TS_MIME_TYPE) return listOf(original)

    val segments = path.removePrefix("/").split('/')
    val filename = segments.last()
    // Xtream M3U exports can use the short /user/password/id form without an extension.
    val shortXtreamPath = segments.size == 3 && segments.none { it.isEmpty() } &&
        (xtream || filename.all { it in '0'..'9' })
    if (!shortXtreamPath && (!xtream || segments.size < 3)) return listOf(original)

    val streamId = filename.removeSuffix(".ts")
    if (streamId.isEmpty() || !streamId.all { it in '0'..'9' }) return listOf(original)
    val livePath = if (shortXtreamPath) "/live$path" else path
    val prefix = "${uri.scheme}://${uri.rawAuthority}${livePath.substringBeforeLast('/')}"
    val query = uri.rawQuery?.let { "?$it" }.orEmpty()
    return listOf(CastStream("$prefix/$streamId.m3u8$query", HLS_MIME_TYPE), original)
}

internal class CastPlayback(
    context: Context,
    private val onOutputChanged: () -> Unit,
    private val onStatusChanged: () -> Unit,
) : RemoteMediaClient.Callback(), SessionManagerListener<CastSession> {
    var available by mutableStateOf(false)
        private set
    var deviceName by mutableStateOf<String?>(null)
        private set

    private var sessions: SessionManager? = null
    private var session: CastSession? = null
    private var client: RemoteMediaClient? = null
    private var itemId: String? = null
    private var loadVersion = 0
    private var fallback: (() -> Unit)? = null
    private var loading = false
    private var error: String? = null
    private var released = false

    init {
        CastContext.getSharedInstance(context, ContextCompat.getMainExecutor(context))
            .addOnSuccessListener { cast ->
                if (!released) {
                    sessions = cast.sessionManager.also { manager ->
                        manager.addSessionManagerListener(this, CastSession::class.java)
                        manager.currentCastSession?.takeIf { it.isConnected }?.let(::connect)
                    }
                    available = true
                }
            }
    }

    fun tune(channel: Channel, mimeType: String?, xtream: Boolean, autoplay: Boolean, force: Boolean) {
        val remote = client ?: return
        val id = CAST_ITEM_PREFIX + channel.id
        val streams = castStreams(channel, mimeType, xtream)
        val wasLoading = loading
        loadVersion++
        fallback = null
        loading = false
        error = null
        itemId = id
        if (streams.isEmpty()) {
            if (wasLoading || remote.mediaInfo?.contentId?.startsWith(CAST_ITEM_PREFIX) == true) remote.stop()
            error = if (channel.headers.isNotEmpty()) {
                "This channel requires request headers that the TV can’t send."
            } else {
                "This channel doesn’t have a web stream the TV can open."
            }
        } else if (force || wasLoading || remote.mediaInfo?.contentId != id || !remote.hasMediaSession()) {
            load(remote, loadVersion, id, channel.name, streams, autoplay)
        }
        onStatusChanged()
    }

    private fun load(
        remote: RemoteMediaClient,
        version: Int,
        id: String,
        title: String,
        streams: List<CastStream>,
        autoplay: Boolean,
    ) {
        val stream = streams.first()
        loading = true
        fallback = streams.getOrNull(1)?.let { original ->
            { load(remote, version, id, title, listOf(original), autoplay) }
        }
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_GENERIC).apply {
            putString(MediaMetadata.KEY_TITLE, title)
        }
        val media = MediaInfo.Builder(id)
            .setContentUrl(stream.url)
            .setContentType(stream.mimeType)
            .setStreamType(if (stream.mimeType == MP4_MIME_TYPE) MediaInfo.STREAM_TYPE_BUFFERED else MediaInfo.STREAM_TYPE_LIVE)
            .setMetadata(metadata)
            .build()
        remote.load(MediaLoadRequestData.Builder().setMediaInfo(media).setAutoplay(autoplay).build())
            .setResultCallback { result ->
                if (version != loadVersion || remote !== client) return@setResultCallback
                loading = false
                if (!result.status.isSuccess) {
                    Log.w(CAST_LOG_TAG, "Load failed format=${stream.mimeType} status=${result.status.statusCode} receiverCode=${result.mediaError?.detailedErrorCode}")
                    fallback?.let { return@setResultCallback it() }
                    error = CAST_STREAM_ERROR
                }
                onStatusUpdated()
            }
    }

    fun status(): PlaybackStatus {
        val remote = client ?: return PlaybackStatus(live = true)
        val selected = remote.mediaInfo?.contentId == itemId && itemId != null
        val stream = remote.mediaStatus?.takeIf { selected && !loading }
        val idleReason = stream?.idleReason
        val isLoading = loading || stream?.playerState == MediaStatus.PLAYER_STATE_LOADING ||
            stream?.playerState == MediaStatus.PLAYER_STATE_BUFFERING
        return PlaybackStatus(
            loading = error == null && isLoading,
            playing = stream?.playerState == MediaStatus.PLAYER_STATE_PLAYING,
            ended = idleReason == MediaStatus.IDLE_REASON_FINISHED,
            live = remote.mediaInfo?.streamType != MediaInfo.STREAM_TYPE_BUFFERED,
            error = error ?: CAST_STREAM_ERROR.takeIf { idleReason == MediaStatus.IDLE_REASON_ERROR },
        )
    }

    fun setPlaying(playing: Boolean) {
        client?.let { if (playing) it.play() else it.pause() }
    }

    override fun onStatusUpdated() {
        val remote = client
        val stream = remote?.mediaStatus
        if (!loading && itemId != null && remote?.mediaInfo?.contentId == itemId) {
            when {
                stream?.idleReason == MediaStatus.IDLE_REASON_ERROR -> fallback?.invoke()
                stream?.playerState == MediaStatus.PLAYER_STATE_PLAYING ||
                    stream?.playerState == MediaStatus.PLAYER_STATE_PAUSED -> fallback = null
            }
        }
        onStatusChanged()
    }

    override fun onMediaError(mediaError: MediaError) {
        Log.w(CAST_LOG_TAG, "Receiver reported error code=${mediaError.detailedErrorCode}")
    }

    private fun connect(current: CastSession) {
        val remote = current.remoteMediaClient ?: return
        detachClient()
        session = current
        client = remote
        remote.registerCallback(this)
        deviceName = current.castDevice?.friendlyName ?: "TV"
        onOutputChanged()
    }

    private fun detachClient() {
        loadVersion++
        client?.unregisterCallback(this)
        client = null
        itemId = null
        fallback = null
        loading = false
        error = null
    }

    override fun onSessionStarted(session: CastSession, sessionId: String) = connect(session)
    override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = connect(session)
    override fun onSessionEnded(session: CastSession, error: Int) {
        if (this.session !== session) return
        detachClient()
        this.session = null
        deviceName = null
        onOutputChanged()
    }
    override fun onSessionResumeFailed(session: CastSession, error: Int) = onSessionEnded(session, error)
    override fun onSessionSuspended(session: CastSession, reason: Int) {
        if (this.session !== session) return
        detachClient()
        onStatusChanged()
    }
    override fun onSessionStarting(session: CastSession) = Unit
    override fun onSessionStartFailed(session: CastSession, error: Int) = Unit
    override fun onSessionEnding(session: CastSession) = Unit
    override fun onSessionResuming(session: CastSession, sessionId: String) = Unit

    fun release() {
        released = true
        sessions?.removeSessionManagerListener(this, CastSession::class.java)
        detachClient()
        session = null
    }
}
