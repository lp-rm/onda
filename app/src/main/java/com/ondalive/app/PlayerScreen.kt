package com.ondalive.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale


private val Glass = PlayerPanel.copy(alpha = .87f)
private val PlayerDivider = PlayerMuted.copy(alpha = .23f)

private enum class PlayerSheet { Quality, Channels, Tracks, Timing }

@OptIn(UnstableApi::class)
@Composable
internal fun PlayerScreen(
    channel: Channel,
    channels: List<Channel>,
    favorites: Set<String>,
    onTune: (Channel) -> Unit,
    favoriteActions: FavoriteActions,
    onBack: () -> Unit,
    active: Boolean = true,
    schedules: Map<String, List<Programme>> = emptyMap(),
    nowMillis: Long = System.currentTimeMillis(),
    onSchedule: (Channel) -> Unit = {},
    pictureInPicture: Boolean = false,
    xtreamChannel: Boolean = false,
    onPipPlayerChanged: (Playback?) -> Unit = {},
    onPipViewChanged: (PlayerView?) -> Unit = {},
    onDemand: Boolean = false,
    onStarted: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val history = if (onDemand) LocalWatchHistory.current else null
    val playback = remember(context, history) { Playback(context, enableCast = true, history = history) }
    val preferences = remember(context) { context.getSharedPreferences("onda-phone-playback", Context.MODE_PRIVATE) }
    var showSubtitleBackground by remember(preferences) {
        mutableStateOf(preferences.getBoolean(SubtitleBackgroundPreference, true))
    }
    val transparentStyle = remember(context) { transparentCaptionStyle(context) }
    val updatePipPlayer by rememberUpdatedState(onPipPlayerChanged)
    val updatePipView by rememberUpdatedState(onPipViewChanged)
    val status = playback.status
    var controls by rememberSaveable { mutableStateOf(true) }
    var locked by rememberSaveable { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    val index = remember(channels, channel.id, onDemand) {
        if (onDemand) -1 else channels.indexOfFirst { it.id == channel.id }
    }
    val audio = remember(status.tracks) { status.tracks.options(C.TRACK_TYPE_AUDIO) }
    val captions = remember(status.tracks) { status.tracks.options(C.TRACK_TYPE_TEXT) }
    val hasTrackOptions = audio.size > 1 || captions.isNotEmpty()
    val saved = channel.id in favorites
    val programmes = if (onDemand) emptyList() else schedules[channel.id].orEmpty()
    val currentProgramme = remember(programmes, nowMillis) { programmes.currentProgramme(nowMillis) }
    val nextProgramme = remember(programmes, nowMillis) { programmes.nextProgramme(nowMillis) }

    fun interact() {
        controls = true
        interaction++
    }
    fun tune(target: Channel) {
        sheet = null
        interact()
        onTune(target)
    }
    fun rotate() {
        interact()
        activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    DisposableEffect(playback) {
        updatePipPlayer(playback)
        onDispose {
            updatePipPlayer(null)
            playback.release()
        }
    }
    DisposableEffect(activity) {
        val initialOrientation = activity?.requestedOrientation
        val window = activity?.window
        val screenOnFlag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val keepScreenOn = window?.attributes?.flags?.and(screenOnFlag) == screenOnFlag
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            if (initialOrientation != null) activity.requestedOrientation = initialOrientation
            if (!keepScreenOn) window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    DisposableEffect(activity, landscape) {
        val window = activity?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val previousBehavior = insets?.systemBarsBehavior
        if (landscape) {
            insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (landscape) {
                insets?.show(WindowInsetsCompat.Type.systemBars())
                if (previousBehavior != null) insets.systemBarsBehavior = previousBehavior
            }
        }
    }
    LaunchedEffect(playback, channel, xtreamChannel) {
        dragging = false
        interact()
        playback.tune(channel, xtreamChannel = xtreamChannel)
    }
    LaunchedEffect(playback, active) {
        playback.setForeground(active)
        while (active) {
            playback.update()
            delay(500)
        }
    }
    LaunchedEffect(status.playing) { if (onDemand && status.playing) onStarted() }
    LaunchedEffect(status.ended) {
        if (status.ended) interact()
    }
    LaunchedEffect(pictureInPicture) {
        if (pictureInPicture) {
            sheet = null
            dragging = false
        }
    }
    val dialogOpen = sheet != null || favoriteActions.pendingRemoval != null
    LaunchedEffect(controls, locked, interaction, status.playing, dragging, dialogOpen, pictureInPicture) {
        if (!pictureInPicture && controls && (status.playing || locked) && !dragging && !dialogOpen) {
            delay(if (locked) 2_800 else 4_000)
            controls = false
        }
    }
    BackHandler(enabled = !pictureInPicture) {
        when {
            sheet != null -> sheet = null
            locked -> { locked = false; interact() }
            landscape -> rotate()
            else -> onBack()
        }
    }

    val openQuality = { sheet = PlayerSheet.Quality; interact() }
    val openChannels = { sheet = PlayerSheet.Channels; interact() }
    val openTracks = { sheet = PlayerSheet.Tracks; interact() }
    val openSchedule = { sheet = null; interact(); onSchedule(channel) }
    val toggleFavorite = { favoriteActions.select(channel, saved); interact() }
    val toggleLock = { locked = !locked; interact() }
    val previous = channels.getOrNull(index - 1)
    val next = channels.getOrNull(index + 1).takeIf { index >= 0 }
    val portraitChrome = !landscape && !pictureInPicture
    val backLabel = if (onDemand) "Back to Movies & Shows" else "Back to live TV"
    val live = !onDemand && status.live

    Column(
        Modifier.fillMaxSize().background(if (pictureInPicture) Color.Black else PlayerBackground).then(
            if (portraitChrome) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier,
        ),
    ) {
        if (portraitChrome) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerIconButton(Glyph.Back, backLabel, enabled = !locked, onClick = onBack)
                Spacer(Modifier.width(11.dp))
                Text("Now watching", color = PlayerInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                if (playback.castEnabled && !locked) PlayerCastButton()
                PlayerIconButton(Glyph.Lock, if (locked) "Unlock controls" else "Lock controls",
                    selected = locked, onClick = toggleLock)
            }
        }
        Box(
            Modifier.fillMaxWidth().then(if (portraitChrome) Modifier.aspectRatio(16f / 9f) else Modifier.fillMaxHeight())
                .background(Color.Black),
        ) {
            AndroidView(
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        setEnableComposeSurfaceSyncWorkaround(true)
                        player = playback.player
                    }.also(updatePipView)
                },
                update = { view ->
                    view.subtitleView?.let { subtitles ->
                        if (showSubtitleBackground) subtitles.setUserDefaultStyle()
                        else subtitles.setStyle(transparentStyle)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = {
                    updatePipView(null)
                    it.player = null
                },
            )
            if (pictureInPicture) return@Box
            Box(Modifier.fillMaxSize().pointerInput(locked) {
                detectTapGestures(onTap = { if (controls) controls = false else interact() })
            })

            if (status.loading && status.error == null && (!controls || locked)) {
                LoadingStream(onDemand, Modifier.align(Alignment.Center))
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = (controls || status.error != null) && !locked && sheet != PlayerSheet.Timing,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to PlayerBackground.copy(alpha = .77f),
                            .46f to PlayerBackground.copy(alpha = .14f),
                            1f to PlayerBackground.copy(alpha = .92f),
                        ),
                    ).windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
                ) {
                    if (landscape) {
                        Row(
                            Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = 24.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlayerIconButton(Glyph.Back, backLabel, glass = true, onClick = onBack)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(channel.name, color = PlayerInk, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val subtitle = when {
                                    currentProgramme != null -> "Now · ${currentProgramme.title}"
                                    nextProgramme != null -> "Next · ${nextProgramme.title}"
                                    else -> channel.group
                                }
                                Text(subtitle, color = PlayerInk.copy(alpha = .79f), fontSize = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (playback.castEnabled) PlayerCastButton(glass = true)
                            if (programmes.isNotEmpty()) {
                                PlayerIconButton(Glyph.Clock, "TV schedule", glass = true, onClick = openSchedule)
                            }
                            if (!onDemand) {
                                PlayerIconButton(Glyph.Heart, if (saved) "Remove from favorites" else "Add to favorites",
                                    glass = true, selected = saved, onClick = toggleFavorite)
                            }
                            PlayerIconButton(Glyph.Lock, "Lock controls", glass = true, onClick = toggleLock)
                        }
                    } else {
                        PlayerIconButton(Glyph.Expand, "Full screen", glass = true,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp), onClick = ::rotate)
                    }

                    TransportButtons(
                        status, onDemand, previous?.let { { tune(it) } }, next?.let { { tune(it) } },
                        onSkip = { delta ->
                            playback.seek((playback.player.currentPosition + delta).coerceIn(0, status.duration))
                            interact()
                        },
                        onToggle = { playback.toggle(); interact() },
                        onRetry = playback::retry,
                        compact = !landscape,
                        modifier = Modifier.align(Alignment.Center),
                    )

                    if (landscape) {
                        Column(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().widthIn(max = 880.dp)
                                .padding(horizontal = 26.dp, vertical = 12.dp),
                        ) {
                            if (status.seekable && status.error == null) {
                                TimelineSlider(status, playback::seek, onDemand) { dragging = it; interact() }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (live) LiveAction(status.atLiveEdge) { playback.goLive(); interact() }
                                if (onDemand && status.seekable) PlayerAction(Glyph.Refresh, "Start over") {
                                    playback.seek(0)
                                    interact()
                                }
                                Spacer(Modifier.weight(1f))
                                if (hasTrackOptions) PlayerIconButton(Glyph.Captions, "Audio and subtitles", onClick = openTracks)
                                playback.quality?.let { PlayerAction(Glyph.Filter, it.label, onClick = openQuality) }
                                if (!onDemand) PlayerAction(Glyph.Playlist, "Channels", onClick = openChannels)
                                PlayerIconButton(Glyph.Expand, "Exit full screen", onClick = ::rotate)
                            }
                        }
                    }
                }
            }

            playback.castDeviceName?.let { deviceName ->
                Text(
                    "Casting to $deviceName",
                    modifier = Modifier.align(Alignment.TopCenter)
                        .padding(top = if (landscape) 78.dp else 12.dp, start = 16.dp, end = 16.dp)
                        .widthIn(max = 320.dp).clip(CircleShape).background(Glass)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    color = PlayerInk,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            androidx.compose.animation.AnimatedVisibility(landscape && controls && locked, Modifier.align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).padding(12.dp),
                enter = fadeIn(), exit = fadeOut()) {
                PlayerAction(Glyph.Lock, "Unlock controls", onClick = toggleLock)
            }
        }

        if (portraitChrome) {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(start = 22.dp, end = 22.dp, top = 21.dp, bottom = 25.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (live) LivePill(status.atLiveEdge)
                    playback.quality?.let { PlayerAction(Glyph.Filter, it.label, enabled = !locked, onClick = openQuality) }
                    Text(channel.group, color = PlayerMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(7.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(channel.name, Modifier.weight(1f), color = PlayerInk, fontSize = 31.sp,
                        lineHeight = 35.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.1).sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!onDemand) {
                        Spacer(Modifier.width(12.dp))
                        PlayerIconButton(Glyph.Heart, if (saved) "Remove from favorites" else "Add to favorites",
                            glass = true, selected = saved, enabled = !locked, onClick = toggleFavorite)
                    }
                }
                if (status.seekable && status.error == null) {
                    Spacer(Modifier.height(13.dp))
                    TimelineSlider(status, playback::seek, onDemand, enabled = !locked) { dragging = it; interact() }
                }
                Spacer(Modifier.height(19.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!onDemand) PlayerAction(Glyph.Playlist, "Channels", filled = true, enabled = !locked, onClick = openChannels)
                    if (live && !status.atLiveEdge) {
                        PlayerAction(Glyph.Radio, "Go live", enabled = !locked) { playback.goLive(); interact() }
                    }
                    if (onDemand && status.seekable) PlayerIconButton(Glyph.Refresh, "Start over", glass = true,
                        enabled = !locked, onClick = { playback.seek(0); interact() })
                    if (hasTrackOptions && onDemand) {
                        PlayerAction(Glyph.Captions, "Audio & subtitles", enabled = !locked, onClick = openTracks)
                    } else if (hasTrackOptions) {
                        PlayerIconButton(Glyph.Captions, "Audio and subtitles", glass = true,
                            enabled = !locked, onClick = openTracks)
                    }
                }
                if (programmes.isNotEmpty()) {
                    Spacer(Modifier.height(23.dp))
                    PlayerSchedule(currentProgramme, nextProgramme, enabled = !locked, onClick = openSchedule)
                }
                if (next != null) {
                    Spacer(Modifier.height(28.dp))
                    Text("NEXT CHANNEL", color = PlayerMuted, fontSize = 10.sp, letterSpacing = 2.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    SwitcherRow(next, index + 2, selected = false, saved = next.id in favorites,
                        programme = schedules[next.id]?.currentProgramme(nowMillis), enabled = !locked,
                        onClick = { tune(next) })
                }
            }
        }
    }

    when (sheet.takeUnless { pictureInPicture }) {
        PlayerSheet.Quality -> QualitySheet(channel, playback) { sheet = null }
        PlayerSheet.Channels -> ChannelSheet(channels, channel, favorites, schedules, nowMillis,
            onDismiss = { sheet = null }, onTune = ::tune)
        PlayerSheet.Timing -> SubtitleTimingDialog(playback) { sheet = null }
        PlayerSheet.Tracks -> TrackSheet(audio, captions, showSubtitleBackground,
            onTiming = if (onDemand && captions.any { it.selected }) ({ sheet = PlayerSheet.Timing }) else null,
            onBackgroundChanged = { show ->
                showSubtitleBackground = show
                preferences.edit { putBoolean(SubtitleBackgroundPreference, show) }
            },
            onDismiss = { sheet = null },
        ) { type, track ->
            playback.selectTrack(type, track)
        }
        null -> Unit
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun TransportButtons(
    status: PlaybackStatus,
    onDemand: Boolean,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onSkip: (Long) -> Unit,
    onToggle: () -> Unit,
    onRetry: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    if (status.error != null) {
        StreamError(status.error, onRetry, onDemand, modifier, compact, onPrevious, onNext)
        return
    }
    val replay = onDemand && status.ended
    val skip = onDemand && status.seekable && !status.loading
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(25.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!onDemand) {
            PlayerIconButton(Glyph.Previous, "Previous channel", glass = true, enabled = onPrevious != null,
                onClick = { onPrevious?.invoke() })
        } else if (skip) {
            SkipButton("−5s", "Rewind 5 seconds") { onSkip(-OnDemandStepMs) }
        }
        if (status.loading) LoadingStream(onDemand) else Box(
            Modifier.size(70.dp).clip(CircleShape).background(PlayerInk)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { contentDescription = if (replay) "Replay" else if (status.playing) "Pause" else "Play" },
            contentAlignment = Alignment.Center,
        ) {
            val glyph = if (replay) Glyph.Refresh else if (status.playing) Glyph.Pause else Glyph.Play
            PlaybackIcon(glyph, PlayerBackground, Modifier.size(30.dp))
        }
        if (!onDemand) {
            PlayerIconButton(Glyph.Next, "Next channel", glass = true, enabled = onNext != null,
                onClick = { onNext?.invoke() })
        } else if (skip) {
            SkipButton("+5s", "Forward 5 seconds") { onSkip(OnDemandStepMs) }
        }
    }
}

@Composable
private fun SkipButton(text: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(50.dp).clip(CircleShape).background(Glass).border(1.dp, PlayerDivider, CircleShape)
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = PlayerInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

@Composable
private fun LoadingStream(onDemand: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(32.dp), color = Gold, strokeWidth = 2.5.dp,
            trackColor = PlayerInk.copy(alpha = .16f))
        Text(if (onDemand) "Loading video…" else "Tuning in…", color = PlayerInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StreamError(
    message: String, retry: () -> Unit, onDemand: Boolean, modifier: Modifier, compact: Boolean,
    onPrevious: (() -> Unit)?, onNext: (() -> Unit)?,
) {
    Column(modifier.widthIn(max = 290.dp).padding(horizontal = 15.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 9.dp)) {
        Text(if (onDemand) "Video unavailable" else "Channel unavailable", color = PlayerInk, fontSize = if (compact) 19.sp else 24.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(message, color = PlayerInk.copy(alpha = .72f), fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onPrevious != null) PlayerIconButton(Glyph.Previous, "Previous channel", glass = true, onClick = onPrevious)
            PlayerAction(Glyph.Refresh, "Try again", filled = true, onClick = retry)
            if (onNext != null) PlayerIconButton(Glyph.Next, "Next channel", glass = true, onClick = onNext)
        }
    }
}

@Composable
private fun TimelineSlider(
    status: PlaybackStatus,
    seek: (Long) -> Unit,
    onDemand: Boolean,
    enabled: Boolean = true,
    onDragging: (Boolean) -> Unit,
) {
    var preview by remember { mutableStateOf<Float?>(null) }
    var dragStart by remember { mutableStateOf<Float?>(null) }
    val end = status.duration.toFloat().coerceAtLeast(1f)
    val shownPosition = preview?.toLong() ?: status.position
    Slider(
        value = (preview ?: status.position.toFloat()).coerceIn(0f, end),
        onValueChange = {
            if (preview == null) {
                onDragging(true)
                val start = status.position.toFloat()
                if (onDemand && kotlin.math.abs(it - start) < end * .1f) dragStart = start
            }
            preview = dragStart?.let { start -> scrubPosition(start, it, end) } ?: it
        },
        onValueChangeFinished = {
            preview?.let { seek(it.toLong()) }
            preview = null
            dragStart = null
            onDragging(false)
        },
        valueRange = 0f..end,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(26.dp).onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            if (!onDemand || !enabled) return@onPreviewKeyEvent false
            val forward = when (key.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> false
                KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> return@onPreviewKeyEvent false
            }
            if (key.action == KeyEvent.ACTION_DOWN) {
                seek(timelineStep(status.position, status.duration, forward))
            }
            true
        }.semantics { contentDescription = "Playback position" },
        colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold,
            inactiveTrackColor = PlayerInk.copy(alpha = .20f)),
    )
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (!status.live || !status.atLiveEdge || preview != null) {
            val position = if (status.live) {
                "−${formatTime((status.livePosition - shownPosition).coerceAtLeast(0))}"
            } else {
                formatTime(shownPosition)
            }
            Text(position, color = PlayerInk.copy(alpha = .67f), fontSize = 11.sp)
            Text(if (status.live) "Live edge" else formatTime(status.duration), color = PlayerInk.copy(alpha = .67f),
                fontWeight = FontWeight.Medium, fontSize = 11.sp)
        }
    }
}

private fun formatTime(milliseconds: Long): String {
    val seconds = milliseconds / 1_000
    return if (seconds >= 3_600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

@Composable
private fun LivePill(atLiveEdge: Boolean, modifier: Modifier = Modifier) {
    val tint = if (atLiveEdge) Gold else PlayerInk.copy(alpha = .82f)
    Row(
        modifier.clip(CircleShape).background(tint.copy(alpha = .16f)).padding(horizontal = 9.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).background(tint, CircleShape))
        Text(if (atLiveEdge) "LIVE" else "TIME SHIFT", color = tint, fontSize = 10.sp, letterSpacing = .75.sp,
            fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LiveAction(atLiveEdge: Boolean, onClick: () -> Unit) {
    if (atLiveEdge) LivePill(true) else PlayerAction(Glyph.Radio, "Go live", onClick = onClick)
}

@Composable
private fun PlayerSchedule(current: Programme?, next: Programme?, enabled: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    val timeFormat = remember(context, LocalConfiguration.current) { DateFormat.getTimeFormat(context) }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(PlayerPanel).border(1.dp, PlayerDivider, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PlaybackIcon(Glyph.Clock, Gold, Modifier.size(17.dp))
            Text("TV schedule", color = PlayerInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
            PlaybackIcon(Glyph.ChevronRight, PlayerMuted, Modifier.size(17.dp))
        }
        if (current != null) SchedulePreviewRow("Now", current.title, current = true)
        if (next != null) {
            val time = if (DateUtils.isToday(next.startMillis)) timeFormat.format(Date(next.startMillis))
                else DateUtils.formatDateTime(context, next.startMillis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
            SchedulePreviewRow("Next", next.title, time = time)
        }
        if (current == null && next == null) {
            Text("No upcoming programmes", color = PlayerMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SchedulePreviewRow(label: String, title: String, current: Boolean = false, time: String? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = if (current) Gold else PlayerMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(31.dp))
        Text(title, color = PlayerInk, fontSize = 13.sp,
            fontWeight = if (current) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (time != null) Text(time, color = PlayerMuted, fontSize = 11.sp, maxLines = 1)
    }
}

@SuppressLint("InflateParams")
@Composable
private fun PlayerCastButton(glass: Boolean = false) {
    AndroidView(
        factory = { context ->
            (LayoutInflater.from(context).inflate(R.layout.player_cast_button, null) as MediaRouteButton).apply {
                CastButtonFactory.setUpMediaRouteButton(context.applicationContext, this)
            }
        },
        modifier = Modifier.size(48.dp).clip(CircleShape).then(
            if (glass) Modifier.background(Glass).border(1.dp, PlayerInk.copy(alpha = .13f), CircleShape) else Modifier,
        ),
    )
}

@Composable
private fun PlayerIconButton(
    glyph: Glyph,
    label: String,
    modifier: Modifier = Modifier,
    glass: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> PlayerInk.copy(alpha = .36f)
        selected -> Gold
        else -> PlayerInk
    }
    Box(
        modifier.size(48.dp).clip(CircleShape).then(
            if (glass) Modifier.background(Glass).border(1.dp, PlayerInk.copy(alpha = .13f), CircleShape) else Modifier,
        ).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        PlaybackIcon(glyph, tint, Modifier.size(22.dp), filled = selected)
    }
}

@Composable
private fun PlayerAction(
    glyph: Glyph,
    label: String,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val background = if (filled && enabled) Gold else Glass
    val foreground = when {
        !enabled -> PlayerInk.copy(alpha = .4f)
        filled -> OnGold
        else -> PlayerInk
    }
    Row(
        modifier.height(48.dp).clip(CircleShape).background(background)
            .border(1.dp, if (filled) Color.Transparent else PlayerInk.copy(alpha = .13f), CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PlaybackIcon(glyph, foreground, Modifier.size(18.dp))
        Text(label, color = foreground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QualitySheet(channel: Channel, playback: Playback, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PlayerPanel, contentColor = PlayerInk) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp)) {
            Text("Stream quality", color = PlayerInk, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("Onda remembers your choice for this channel.", color = PlayerMuted, fontSize = 14.sp)
            channel.sources.forEach { source ->
                TrackOption(source.label, playback.quality == source) {
                    playback.selectQuality(source)
                    close()
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelSheet(
    channels: List<Channel>,
    current: Channel,
    favorites: Set<String>,
    schedules: Map<String, List<Programme>>,
    nowMillis: Long,
    onDismiss: () -> Unit,
    onTune: (Channel) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val lineup = remember(channels) { channels.withIndex().toList() }
    val channelSearch = remember(channels) { ChannelSearch(channels) }
    val matching = remember(lineup, query, channelSearch) {
        val terms = channelSearchTerms(query)
        if (terms.isEmpty()) lineup else lineup.filter { (_, entry) -> channelSearch.matches(entry, terms) }
    }
    val listState = rememberLazyListState((channels.indexOfFirst { it.id == current.id } - 1).coerceAtLeast(0))
    val configuration = LocalConfiguration.current
    val sheetFraction = if (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) .82f else .70f
    val sheetHeight = (configuration.screenHeightDp * sheetFraction).dp
    LaunchedEffect(query) { if (query.isNotEmpty()) listState.scrollToItem(0) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PlayerPanel,
        contentColor = PlayerInk,
        dragHandle = { BottomSheetDefaults.DragHandle(color = PlayerMuted.copy(alpha = .65f)) },
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = sheetHeight).padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Channel lineup", color = PlayerInk, fontWeight = FontWeight.Bold, fontSize = 24.sp,
                    letterSpacing = (-.6).sp, modifier = Modifier.weight(1f))
                Text("${channels.size} channels", color = PlayerMuted, fontSize = 12.sp)
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search channels", color = PlayerMuted) },
                singleLine = true,
                shape = RoundedCornerShape(15.dp),
                leadingIcon = { PlaybackIcon(Glyph.Search, PlayerMuted, Modifier.size(20.dp)) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Gold, unfocusedBorderColor = PlayerDivider,
                    focusedTextColor = PlayerInk, unfocusedTextColor = PlayerInk, cursorColor = Gold,
                ),
            )
            if (matching.isEmpty()) {
                Text("No channels match your search.", color = PlayerMuted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 15.dp))
            } else {
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    itemsIndexed(matching, key = { _, entry -> entry.value.id }) { _, (index, entry) ->
                        val programmes = schedules[entry.id]
                        val programme = remember(programmes, nowMillis) { programmes?.currentProgramme(nowMillis) }
                        SwitcherRow(entry, index + 1, entry.id == current.id, entry.id in favorites, programme) { onTune(entry) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwitcherRow(
    channel: Channel,
    number: Int,
    selected: Boolean,
    saved: Boolean,
    programme: Programme? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(13.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (selected) Gold.copy(alpha = .10f) else PlayerRaised)
            .border(1.dp, if (selected) Gold.copy(alpha = .43f) else PlayerDivider, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(number.toString().padStart(2, '0'), color = if (selected) Gold else PlayerMuted,
            fontSize = 11.sp, modifier = Modifier.widthIn(min = 23.dp))
        Box(Modifier.size(35.dp).background(
            if (selected) Gold.copy(alpha = .19f) else PlayerInk.copy(alpha = .08f), RoundedCornerShape(9.dp),
        ), contentAlignment = Alignment.Center) {
            val initials = channel.name.split(' ').filter(String::isNotBlank).take(2)
                .joinToString("") { it.take(1).uppercase(Locale.ROOT) }
            Text(initials, color = if (selected) Gold else PlayerInk, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(channel.name, color = PlayerInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val subtitle = programme?.let { "Now · ${it.title}" } ?: channel.group
            Text(subtitle, color = PlayerMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (saved) PlaybackIcon(Glyph.Heart, Gold, Modifier.size(15.dp), filled = true)
        PlaybackIcon(if (selected) Glyph.Radio else Glyph.Play,
            if (selected) Gold else PlayerMuted, Modifier.size(21.dp))
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackSheet(
    audio: List<PlaybackTrack>,
    captions: List<PlaybackTrack>,
    showSubtitleBackground: Boolean,
    onTiming: (() -> Unit)?,
    onBackgroundChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onTrack: (Int, PlaybackTrack?) -> Unit,
) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * .70f).dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PlayerPanel,
        contentColor = PlayerInk,
        dragHandle = { BottomSheetDefaults.DragHandle(color = PlayerMuted.copy(alpha = .65f)) },
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxHeight).verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 22.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Audio & subtitles", color = PlayerInk, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp)
            if (onTiming != null) PlayerAction(Glyph.Clock, "Subtitle timing", onClick = onTiming)
            if (audio.isNotEmpty()) {
                TrackHeading("Audio")
                audio.forEach { track -> TrackOption(track.name, track.selected) { onTrack(C.TRACK_TYPE_AUDIO, track) } }
            }
            if (captions.isNotEmpty()) {
                TrackHeading("Subtitles")
                Row(
                    Modifier.fillMaxWidth().toggleable(showSubtitleBackground, role = Role.Switch,
                        onValueChange = onBackgroundChanged).padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Subtitle background", color = PlayerInk, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(checked = showSubtitleBackground, onCheckedChange = null,
                        colors = SwitchDefaults.colors(checkedTrackColor = Gold, checkedThumbColor = OnGold,
                            uncheckedTrackColor = PlayerRaised, uncheckedThumbColor = PlayerMuted))
                }
                TrackOption("Off", captions.none { it.selected }) { onTrack(C.TRACK_TYPE_TEXT, null) }
                captions.forEach { track -> TrackOption(track.name, track.selected) { onTrack(C.TRACK_TYPE_TEXT, track) } }
            }
        }
    }
}

@Composable
private fun TrackHeading(label: String) {
    Text(label, color = PlayerMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun TrackOption(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().height(48.dp).clip(shape)
            .background(if (selected) Gold.copy(alpha = .12f) else PlayerRaised)
            .clickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = if (selected) Gold else PlayerInk, fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (selected) PlaybackIcon(Glyph.Check, Gold, Modifier.size(19.dp))
    }
}

@Composable
private fun PlaybackIcon(glyph: Glyph, tint: Color, modifier: Modifier = Modifier, filled: Boolean = false) {
    OndaIcon(if (filled && glyph == Glyph.Heart) Glyph.HeartFill else glyph, modifier = modifier, tint = tint)
}
