package com.ondalive.app

import android.content.Context
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.accessibility.CaptioningManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale

private enum class TvPlayerPanel { Quality, Channels, Tracks, Timing, Schedule }
internal const val SubtitleBackgroundPreference = "subtitle-background"

@OptIn(UnstableApi::class)
internal fun transparentCaptionStyle(context: Context): CaptionStyleCompat {
    val style = context.getSystemService(CaptioningManager::class.java)
        ?.takeIf { it.isEnabled }?.userStyle?.let(CaptionStyleCompat::createFromCaptionStyle)
        ?: CaptionStyleCompat.DEFAULT
    return CaptionStyleCompat(
        style.foregroundColor,
        android.graphics.Color.TRANSPARENT,
        android.graphics.Color.TRANSPARENT,
        CaptionStyleCompat.EDGE_TYPE_OUTLINE,
        if (android.graphics.Color.luminance(style.foregroundColor) < 0.18f) {
            android.graphics.Color.WHITE
        } else {
            android.graphics.Color.BLACK
        },
        style.typeface,
    )
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TvPlayback(
    channel: Channel,
    channels: List<Channel>,
    favorites: Set<String>,
    schedule: List<Programme>,
    now: Long,
    active: Boolean,
    onDemand: Boolean = false,
    onStarted: () -> Unit,
    onTune: (Channel) -> Unit,
    favoriteActions: FavoriteActions,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val history = if (onDemand) LocalWatchHistory.current else null
    val playback = remember(context, history) { Playback(context, history = history) }
    val preferences = remember(context) { context.getSharedPreferences("onda-tv-playback", Context.MODE_PRIVATE) }
    var showSubtitleBackground by remember(preferences) {
        mutableStateOf(preferences.getBoolean(SubtitleBackgroundPreference, true))
    }
    val transparentCaptionStyle = remember(context) { transparentCaptionStyle(context) }
    val status = playback.status
    val index = remember(channel.id, channels, onDemand) {
        if (onDemand) -1 else channels.indexOfFirst { it.id == channel.id }
    }
    val previous = channels.getOrNull(index - 1)
    val next = if (index >= 0) channels.getOrNull(index + 1) else null
    val saved = channel.id in favorites
    val current = remember(schedule, now) { schedule.currentProgramme(now) }
    val audio = remember(status.tracks) { status.tracks.options(C.TRACK_TYPE_AUDIO) }
    val subtitles = remember(status.tracks) { status.tracks.options(C.TRACK_TYPE_TEXT) }
    val controlsFocus = remember { FocusRequester() }
    val timelineFocus = remember { FocusRequester() }
    val videoFocus = remember { FocusRequester() }
    var controls by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf<TvPlayerPanel?>(null) }
    var interaction by remember { mutableIntStateOf(0) }
    var timelineFocused by remember { mutableStateOf(false) }
    var seekPreview by remember(channel.id) { mutableStateOf<Long?>(null) }
    val timelineAvailable = onDemand && !status.live && status.seekable && status.error == null
    val skipMs = if (onDemand) OnDemandStepMs else 15_000L

    fun interact() {
        controls = true
        interaction++
    }
    fun tune(target: Channel) {
        panel = null
        interact()
        onTune(target)
    }
    fun skip(delta: Long) {
        if (status.seekable) playback.seek((status.position + delta).coerceIn(0, status.duration))
        interact()
    }
    fun finishTimelineSeek() {
        val position = seekPreview
        seekPreview = null
        if (timelineAvailable && position != null) playback.seek(position.coerceIn(0, status.duration))
        interact()
    }

    DisposableEffect(playback) { onDispose { playback.release() } }
    LaunchedEffect(playback, channel) {
        interact()
        playback.tune(channel)
    }
    LaunchedEffect(playback, active) {
        playback.setForeground(active)
        while (active) {
            playback.update()
            delay(500)
        }
    }
    LaunchedEffect(status.playing) { if (onDemand && status.playing) onStarted() }
    LaunchedEffect(status.error, status.ended) { if (status.error != null || status.ended) interact() }
    val previewing = seekPreview != null
    val dialogOpen = panel != null || favoriteActions.pendingRemoval != null
    LaunchedEffect(controls, interaction, dialogOpen, status.playing, previewing) {
        if (controls && !dialogOpen && status.playing && !previewing) {
            delay(6_500)
            controls = false
        }
    }
    LaunchedEffect(controls, panel, if (onDemand) status.error else null) {
        if (panel == null) {
            withFrameNanos { }
            if (controls) controlsFocus.requestFocus() else videoFocus.requestFocus()
        }
    }
    BackHandler {
        if (panel != null) panel = null else onClose()
    }

    Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
        when (key.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (status.error == null && when (key.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PLAY -> !playback.player.playWhenReady || status.ended
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> playback.player.playWhenReady && !status.ended
                        else -> true
                    }) playback.toggle()
                interact()
                true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { skip(-skipMs); true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { skip(skipMs); true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (previous != null) tune(previous)
                true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (next != null) tune(next)
                true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                val reveal = !controls
                interact()
                reveal
            }
            else -> false
        }
    }) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    useController = false
                    isFocusable = false
                    descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    keepScreenOn = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setEnableComposeSurfaceSyncWorkaround(true)
                    player = playback.player
                }
            },
            update = { view ->
                view.subtitleView?.let { subtitles ->
                    if (showSubtitleBackground) subtitles.setUserDefaultStyle()
                    else subtitles.setStyle(transparentCaptionStyle)
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (!controls) {
            Box(Modifier.fillMaxSize().focusRequester(videoFocus).focusable()
                .semantics { contentDescription = "Playing ${channel.name}. Press Select for controls." })
        }
        if (controls && panel != TvPlayerPanel.Timing) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(
                    Brush.verticalGradient(
                        0f to PlayerBackground.copy(alpha = 0f),
                        .17f to PlayerTitleScrim,
                        1f to PlayerBackground.copy(alpha = .94f),
                    ),
                ).padding(start = 40.dp, end = 40.dp, bottom = 26.dp, top = 55.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!onDemand && status.live) {
                        val atLiveEdge = status.atLiveEdge
                        Text(
                            if (atLiveEdge) "● LIVE" else "TIME SHIFT",
                            Modifier.background(if (atLiveEdge) Gold else PlayerRaised, RoundedCornerShape(18.dp))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            color = if (atLiveEdge) OnGold else PlayerInk,
                            fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(channel.name, color = PlayerInk, fontSize = 36.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val showProgress = onDemand && status.duration > 0 && status.error == null
                val position = (seekPreview ?: status.position).coerceAtMost(status.duration)
                val progress = if (showProgress) position.toFloat() / status.duration else 0f
                val info = status.error ?: when {
                    status.loading && !previewing -> if (onDemand) "Loading video…" else "Tuning in…"
                    showProgress -> "${tvPlaybackTime(position)} / ${tvPlaybackTime(status.duration)}"
                    else -> current?.title ?: channel.group
                }
                Text(info, color = if (status.error == null) PlayerMuted else Gold, fontSize = 19.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (showProgress && timelineAvailable) {
                    var barUpPressTime by remember(channel.id) { mutableStateOf<Long?>(null) }
                    Slider(
                        value = progress,
                        onValueChange = { seekPreview = (it * status.duration).toLong() },
                        onValueChangeFinished = ::finishTimelineSeek,
                        modifier = Modifier.fillMaxWidth().height(28.dp).focusRequester(timelineFocus)
                            .focusProperties { down = controlsFocus }
                            .onFocusChanged {
                                timelineFocused = it.isFocused
                                if (!it.isFocused) {
                                    seekPreview = null
                                    barUpPressTime = null
                                }
                            }
                            .onPreviewKeyEvent { event ->
                                val key = event.nativeKeyEvent
                                if (key.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                                    if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
                                        barUpPressTime = key.downTime.takeUnless { key.isCanceled }
                                    } else if (key.action == KeyEvent.ACTION_UP) {
                                        // The Up press that focused the bar can release here too.
                                        val closeControls = barUpPressTime == key.downTime && !key.isCanceled
                                        barUpPressTime = null
                                        if (closeControls) {
                                            seekPreview = null
                                            controls = false
                                        }
                                    }
                                    return@onPreviewKeyEvent true
                                }
                                val forward = when (key.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_LEFT -> false
                                    KeyEvent.KEYCODE_DPAD_RIGHT -> true
                                    else -> return@onPreviewKeyEvent false
                                }
                                when (key.action) {
                                    KeyEvent.ACTION_DOWN -> seekPreview = timelineStep(seekPreview ?: status.position, status.duration, forward)
                                    KeyEvent.ACTION_UP -> if (key.isCanceled) seekPreview = null else finishTimelineSeek()
                                }
                                true
                            }
                            .border(2.dp, if (timelineFocused) Gold else Color.Transparent, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp)
                            .semantics { contentDescription = "Playback position" },
                        thumb = {
                            Box(Modifier.size(12.dp)
                                .background(if (timelineFocused || previewing) Gold else Color.Transparent, CircleShape))
                        },
                        track = { TvPlaybackProgress(progress, Modifier.clearAndSetSemantics { }) },
                    )
                } else if (showProgress) {
                    TvPlaybackProgress(progress)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvAction(if (onDemand) "Movies & Shows" else "Back", Glyph.Back, player = true, onClick = onClose)
                    if (!onDemand) {
                        TvAction("Previous", Glyph.Previous, enabled = previous != null, player = true) { previous?.let(::tune) }
                    }
                    val action = when {
                        status.error != null -> "Retry" to Glyph.Refresh
                        onDemand && status.ended -> "Replay" to Glyph.Play
                        status.playing || (status.loading && playback.player.playWhenReady) -> "Pause" to Glyph.Pause
                        else -> "Play" to Glyph.Play
                    }
                    TvAction(action.first, action.second, Modifier.focusRequester(controlsFocus).focusProperties {
                        if (timelineAvailable) up = timelineFocus
                    }, player = true) {
                        if (status.error == null) playback.toggle() else playback.retry()
                        interact()
                    }
                    if (!onDemand) {
                        TvAction("Next", Glyph.Next, enabled = next != null, player = true) { next?.let(::tune) }
                        playback.quality?.let { source ->
                            TvAction(source.label, Glyph.Filter, player = true) { panel = TvPlayerPanel.Quality }
                        }
                        TvAction("Channels", Glyph.Playlist, enabled = channels.isNotEmpty(), player = true) { panel = TvPlayerPanel.Channels }
                    }
                }
                val showTracks = audio.size > 1 || subtitles.isNotEmpty()
                val canSeek = status.seekable && status.error == null
                if (!onDemand || showTracks || canSeek) {
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!onDemand) {
                            TvAction(if (saved) "Saved" else "Favorite", if (saved) Glyph.HeartFill else Glyph.Heart,
                                selected = saved, player = true) {
                                favoriteActions.select(channel, saved)
                                interact()
                            }
                        }
                        if (showTracks) TvAction("Audio & CC", Glyph.Captions, player = true) { panel = TvPlayerPanel.Tracks }
                        if (!onDemand && schedule.isNotEmpty()) {
                            TvAction("Schedule", Glyph.Clock, player = true) { panel = TvPlayerPanel.Schedule }
                        }
                        if (canSeek) {
                            if (onDemand) TvAction("Start over", Glyph.Refresh, player = true) {
                                playback.seek(0)
                                interact()
                            }
                            TvAction("−${skipMs / 1000}s", player = true) { skip(-skipMs) }
                            TvAction("+${skipMs / 1000}s", player = true) { skip(skipMs) }
                            if (!onDemand && status.live && !status.atLiveEdge) TvAction("Go live", Glyph.Radio, player = true) {
                                playback.goLive()
                                interact()
                            }
                        }
                    }
                }
            }
        }
        if (status.loading) CircularProgressIndicator(Modifier.align(Alignment.Center).size(39.dp), color = Gold, strokeWidth = 3.dp)
    }

    FavoriteRemovalDialog(favoriteActions, television = true, player = true)
    when (panel) {
        TvPlayerPanel.Quality -> TvPicker("Stream quality", channel.sources.map { it.label },
            channel.sources.indexOfFirst { it == playback.quality }, player = true, onDismiss = { panel = null }) {
            playback.selectQuality(channel.sources[it])
            panel = null
            interact()
        }
        TvPlayerPanel.Channels -> {
            val names = remember(channels) { channels.map(Channel::name) }
            TvPicker("Channel lineup", names, index, player = true, onDismiss = { panel = null }) { choice ->
                channels.getOrNull(choice)?.let(::tune)
            }
        }
        TvPlayerPanel.Tracks -> {
            val choices = audio.map { Triple(C.TRACK_TYPE_AUDIO, it, "Audio · ${it.name}") } +
                (if (subtitles.isEmpty()) emptyList() else listOf(Triple(C.TRACK_TYPE_TEXT, null, "Subtitles off"))) +
                subtitles.map { Triple(C.TRACK_TYPE_TEXT, it, "Subtitles · ${it.name}") }
            val timing = onDemand && subtitles.any { it.selected }
            val labels = buildList {
                if (timing) add("Subtitle timing")
                addAll(choices.map { it.third })
                if (subtitles.isNotEmpty()) add(if (showSubtitleBackground) "Subtitle background on" else "Subtitle background off")
            }
            TvPicker("Audio & subtitles", labels, player = true, onDismiss = { panel = null }) { choice ->
                val index = if (timing) choice - 1 else choice
                if (index < 0) panel = TvPlayerPanel.Timing
                else if (index == choices.size) {
                    showSubtitleBackground = !showSubtitleBackground
                    preferences.edit().putBoolean(SubtitleBackgroundPreference, showSubtitleBackground).apply()
                } else {
                    val selected = choices[index]
                    playback.selectTrack(selected.first, selected.second)
                    panel = null
                }
            }
        }
        TvPlayerPanel.Timing -> SubtitleTimingDialog(playback) { panel = null }
        TvPlayerPanel.Schedule -> TvSchedule(channel.name, schedule, now) { panel = null }
        null -> Unit
    }
}

@Composable
private fun TvPlaybackProgress(progress: Float, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        progress = { progress },
        modifier = modifier.fillMaxWidth(),
        color = Gold,
        trackColor = PlayerRaised,
    )
}

private fun tvPlaybackTime(milliseconds: Long): String {
    val seconds = milliseconds / 1_000
    val minutes = seconds / 60
    return if (minutes < 60) String.format(Locale.ROOT, "%d:%02d", minutes, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d:%02d", minutes / 60, minutes % 60, seconds % 60)
}

@Composable
private fun TvSchedule(channelName: String, programmes: List<Programme>, now: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val time = remember(context) { DateFormat.getTimeFormat(context) }
    val listings = remember(programmes, now) { programmes.filter { it.endMillis > now }.take(48) }
    val focus = remember { FocusRequester() }
    TvDialog(channelName, onDismiss, player = true) {
        if (listings.isEmpty()) {
            Text("No upcoming programmes", color = PlayerMuted, fontSize = 17.sp)
        } else {
            var expanded by remember { mutableIntStateOf(-1) }
            LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(listings) { index, item ->
                    val showing = item.startMillis <= now && item.endMillis > now
                    TvSurface(Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(focus) else Modifier),
                        selected = showing,
                        player = true,
                        onClick = { expanded = if (expanded == index) -1 else index }) {
                        Text(if (showing) "Now" else time.format(Date(item.startMillis)),
                            color = if (showing) Gold else PlayerMuted, fontSize = 15.sp)
                        Column(Modifier.weight(1f)) {
                            Text(item.title, color = PlayerInk, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (expanded == index) item.description?.let { Text(it, color = PlayerMuted, fontSize = 14.sp, maxLines = 4) }
                        }
                        if (!item.description.isNullOrBlank()) OndaIcon(Glyph.Down, "Programme details", tint = PlayerMuted)
                    }
                }
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                focus.requestFocus()
            }
        }
    }
}
