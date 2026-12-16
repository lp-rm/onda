package com.ondalive.app

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.util.Locale

internal const val OnDemandStepMs = 5_000L

internal fun timelineStep(position: Long, duration: Long, forward: Boolean): Long =
    (position + if (forward) OnDemandStepMs else -OnDemandStepMs).coerceIn(0L, duration)

internal fun scrubPosition(start: Float, target: Float, end: Float): Float {
    if (target <= 0f || target >= end || target == start) return target
    // Fine control near the thumb, increasing to full travel at either edge.
    val delta = target - start
    val fraction = delta / if (delta > 0) end - start else start
    return start + delta * (.15f + .85f * fraction * fraction)
}

internal data class PlaybackStatus(
    val loading: Boolean = true,
    val playing: Boolean = false,
    val ended: Boolean = false,
    val live: Boolean = false,
    val seekable: Boolean = false,
    val duration: Long = 0,
    val position: Long = 0,
    val livePosition: Long = 0,
    val tracks: Tracks = Tracks.EMPTY,
    val error: String? = null,
) {
    val atLiveEdge get() = live && (!seekable || livePosition - position <= 5_000)
}

internal data class PlaybackTrack(
    val name: String,
    val group: Tracks.Group,
    val index: Int,
    val selected: Boolean,
)

@OptIn(UnstableApi::class)
internal class Playback(context: Context, enableCast: Boolean = false, private val history: WatchHistory? = null) : Player.Listener {
    private val appContext = context.applicationContext
    val sync = SubtitleSync()
    private val item = history?.current
    private var started = false
    private var savedAt = 0L
    val player: ExoPlayer = ExoPlayer.Builder(appContext).apply {
        if (history != null) setRenderersFactory(TimedRenderers(appContext, sync))
    }.build().apply {
        setAudioAttributes(AudioAttributes.DEFAULT, true)
        setHandleAudioBecomingNoisy(true)
        addListener(this@Playback)
    }

    var status by mutableStateOf(PlaybackStatus())
        private set

    private val qualityPrefs = appContext.getSharedPreferences(QualityPrefs, Context.MODE_PRIVATE)
    private var row: Channel? = null
    private var remaining = emptyList<QualitySource>()
    var quality by mutableStateOf<QualitySource?>(null)
        private set
    private var channel: Channel? = null
    private var xtreamChannel = false
    private var mimeType: String? = null
    private var triedHls = false
    private var recoveredLiveWindow = false
    private var wantsPlayback = true
    private var foreground = true
    private var startupPolicy: StartupLoadErrorHandlingPolicy? = null
    private var prepareWhenVisible = false
    private val window = Timeline.Window()
    private val cast = if (enableCast) CastPlayback(appContext, ::onCastOutputChanged, ::update) else null
    val castEnabled get() = cast?.available == true
    val castDeviceName get() = cast?.deviceName

    fun tune(channel: Channel, xtreamChannel: Boolean = false) {
        row = channel
        this.xtreamChannel = xtreamChannel
        remaining = channel.qualityOrder(qualityPrefs.getString(channel.qualityKey, null), qualityPrefs.getInt("mode", 0))
        playSource(channel)
    }

    fun selectQuality(source: QualitySource) {
        val group = row ?: return
        if (source !in group.sources) return
        qualityPrefs.edit().putString(group.qualityKey, source.label).apply()
        if (source != quality || status.error != null) tune(group, xtreamChannel)
    }

    private fun playSource(group: Channel) {
        quality = remaining.firstOrNull()
        remaining = remaining.drop(1)
        val channel = quality?.channel ?: group
        saveProgress()
        started = false
        sync.select(null)
        sync.offsets.clear()
        history?.find(channel.id)?.let { sync.offsets.putAll(it.delays) }
        this.channel = channel
        mimeType = channel.mimeType
        triedHls = false
        recoveredLiveWindow = false
        wantsPlayback = true
        startupPolicy?.allowStartupRetries = false
        if (castDeviceName != null) {
            cast?.tune(channel, mimeType, xtreamChannel, autoplay = true, force = false)
            return
        }
        tuneLocally(channel)
    }

    private fun tuneLocally(channel: Channel) {
        startupPolicy = Uri.parse(channel.url).scheme?.lowercase(Locale.ROOT)
            ?.takeIf { it == "http" || it == "https" }
            ?.let { StartupLoadErrorHandlingPolicy().apply { allowStartupRetries = foreground } }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        prepare(channel)
    }

    private fun onCastOutputChanged() {
        val current = channel ?: return
        if (castDeviceName != null) {
            sync.cancel()
            started = false
            startupPolicy?.allowStartupRetries = false
            prepareWhenVisible = false
            player.stop()
            player.clearMediaItems()
            cast?.tune(current, mimeType, xtreamChannel, wantsPlayback, force = false)
        } else {
            recoveredLiveWindow = false
            tuneLocally(current)
        }
    }

    private fun prepare(channel: Channel) {
        status = PlaybackStatus()
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
        channel.headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.let { http.setUserAgent(it.value) }
        http.setDefaultRequestProperties(channel.headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) })
        val item = MediaItem.Builder().setUri(Uri.parse(channel.url)).setMediaId(channel.id)
            .setMimeType(mimeType).build()
        val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(appContext, http))
        startupPolicy?.let(sources::setLoadErrorHandlingPolicy)
        val source = sources.createMediaSource(item)
        val resume = history?.find(channel.id)?.resume ?: 0L
        if (resume > 0) player.setMediaSource(source, resume) else player.setMediaSource(source)
        prepareWhileVisible()
        player.playWhenReady = foreground && wantsPlayback
    }

    private fun prepareWhileVisible() {
        prepareWhenVisible = !foreground
        if (foreground) player.prepare()
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (castDeviceName != null) return
        startupPolicy?.allowStartupRetries = active && wantsPlayback
        if (!active && startupPolicy?.hasStarted == false && player.playbackState == Player.STATE_BUFFERING) {
            prepareWhenVisible = true
            player.stop()
        } else if (active && prepareWhenVisible && wantsPlayback) {
            prepareWhileVisible()
        }
        player.playWhenReady = active && wantsPlayback
    }

    fun toggle() {
        if (castDeviceName != null) {
            wantsPlayback = !status.playing
            if (status.ended) retry() else cast?.setPlaying(wantsPlayback)
            return
        }
        wantsPlayback = !player.playWhenReady || player.playbackState == Player.STATE_ENDED
        if (wantsPlayback && player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        startupPolicy?.allowStartupRetries = foreground && wantsPlayback
        if (foreground && wantsPlayback && prepareWhenVisible) prepareWhileVisible()
        player.playWhenReady = foreground && wantsPlayback
    }

    fun retry() {
        val current = channel ?: return
        if (castDeviceName != null) {
            wantsPlayback = true
            cast?.tune(current, mimeType, xtreamChannel, autoplay = true, force = true)
        } else {
            tune(row ?: current, xtreamChannel)
        }
    }

    fun seek(position: Long) {
        sync.cancel()
        player.seekTo(position)
        update()
        if (position == 0L) saveProgress(restarted = true)
    }

    fun goLive() {
        player.seekToDefaultPosition()
        wantsPlayback = true
        startupPolicy?.allowStartupRetries = foreground
        if (foreground && prepareWhenVisible) prepareWhileVisible()
        player.playWhenReady = foreground
        update()
    }

    fun update() {
        if (castDeviceName != null) {
            cast?.let { status = it.status() }
            return
        }
        val duration = player.duration.coerceAtLeast(0)
        val timeline = player.currentTimeline
        val live = player.isCurrentMediaItemLive
        val seekable = player.isCurrentMediaItemSeekable && duration > 0
        val livePosition = if (live && !timeline.isEmpty) {
            timeline.getWindow(player.currentMediaItemIndex, window).defaultPositionMs
                .takeIf { it != C.TIME_UNSET } ?: duration
        } else {
            0
        }
        val wasPlaying = status.playing
        status = status.copy(
            loading = if (prepareWhenVisible) wantsPlayback else {
                player.playbackState == Player.STATE_BUFFERING ||
                    (timeline.isEmpty && player.playbackState == Player.STATE_IDLE && status.error == null)
            },
            playing = player.isPlaying,
            ended = player.playbackState == Player.STATE_ENDED,
            live = live,
            seekable = seekable,
            duration = duration,
            position = player.currentPosition.coerceAtLeast(0),
            livePosition = livePosition,
            tracks = player.currentTracks,
        )
        if (history != null) {
            sync.durationUs = duration * 1000
            if (status.playing) {
                started = true
                sync.update(status.position)
            }
            if (wasPlaying && !status.playing || status.ended || kotlin.math.abs(status.position - savedAt) >= 15_000)
                saveProgress()
        }
    }

    private fun saveProgress(restarted: Boolean = false) {
        val id = channel?.id ?: return
        if (!started || item == null || history == null || status.duration <= 0 || status.live) return
        val position = if (status.ended) status.duration else player.currentPosition.coerceIn(0, status.duration)
        if (position < 1_000 && !restarted) return
        history.save(WatchRecord(id, item, position, status.duration, sync.offsets.toMap()))
        savedAt = position
    }

    override fun onCues(cueGroup: CueGroup) {
        sync.sample?.cue(cueGroup.presentationTimeUs / 1000 + sync.delay, cueGroup.cues.isNotEmpty())
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (history == null) return
        val text = tracks.options(C.TRACK_TYPE_TEXT)
        val selected = text.indexOfFirst { it.selected }
        sync.select(text.getOrNull(selected)?.let {
            val format = it.group.getTrackFormat(it.index)
            libraryId("$selected/${format.id}/${format.language}/${format.label}")
        })
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (sync.matching) sync.cancel()
    }

    override fun onEvents(player: Player, events: Player.Events) = update()

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) startupPolicy?.hasStarted = true
    }

    override fun onPlayerError(error: PlaybackException) {
        if (castDeviceName != null) return
        val current = channel ?: return
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && !recoveredLiveWindow) {
            recoveredLiveWindow = true
            player.seekToDefaultPosition()
            prepareWhileVisible()
            return
        }
        // Some IPTV providers put HLS behind a URL with no playlist extension.
        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
            mimeType == null && !triedHls && Uri.parse(current.url).scheme in setOf("http", "https")) {
            triedHls = true
            mimeType = MimeTypes.APPLICATION_M3U8
            prepare(current)
            return
        }
        // Media3 has exhausted the current source's retries. Never persist an automatic fallback.
        if (remaining.isNotEmpty() && foreground && wantsPlayback) {
            row?.let { playSource(it); return }
        }
        val message = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Check your connection and try again."
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "The provider may be offline or the stream link may have expired."
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "This device can’t decode the format provided by this channel."
            else -> "The stream couldn’t start. Try again or switch channels."
        }
        prepareWhenVisible = false
        status = status.copy(loading = false, playing = false, error = message)
    }

    fun selectTrack(type: Int, track: PlaybackTrack?) {
        sync.cancel()
        val selection = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(type)
            .setTrackTypeDisabled(type, type == C.TRACK_TYPE_TEXT && track == null)
        track?.let { selection.addOverride(TrackSelectionOverride(it.group.mediaTrackGroup, it.index)) }
        player.trackSelectionParameters = selection.build()
    }

    fun release() {
        saveProgress()
        sync.cancel()
        cast?.release()
        player.removeListener(this)
        player.release()
    }
}

internal fun Tracks.options(type: Int): List<PlaybackTrack> = buildList {
    for (group in groups.filter { it.type == type }) {
        for (index in 0 until group.length) {
            if (!group.isTrackSupported(index)) continue
            val format = group.getTrackFormat(index)
            val language = format.language?.takeUnless { it == "und" }?.let {
                Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).ifBlank { null }
            }
            val name = format.label ?: language ?: "Track ${size + 1}"
            val label = if (any { it.name == name }) "$name · Track ${size + 1}" else name
            add(PlaybackTrack(label, group, index, group.isTrackSelected(index)))
        }
    }
}
