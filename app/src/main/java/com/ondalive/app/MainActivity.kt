package com.ondalive.app

import android.app.Application
import android.app.PictureInPictureUiState
import android.app.UiModeManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.Log as Media3Log
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel as CoroutineChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val libraryModel: LibraryViewModel by viewModels()
    private var phonePictureInPicture: PhonePictureInPicture? = null

    @androidx.annotation.OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Media3Log.setLogLevel(Media3Log.LOG_LEVEL_OFF)
        val television = libraryModel.television
        if (!television && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            phonePictureInPicture = PhonePictureInPicture(this)
            phonePictureInPicture?.onModeChanged(isInPictureInPictureMode)
        }
        val transparent = android.graphics.Color.TRANSPARENT
        val barStyle = if (television) SystemBarStyle.dark(transparent)
            else SystemBarStyle.light(transparent, android.graphics.Color.rgb(21, 61, 55))
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle,
        )
        setContent {
            CompositionLocalProvider(LocalWatchHistory provides libraryModel.history) {
                OndaTheme {
                    if (television) {
                        AndroidTvApp(libraryModel)
                    } else {
                        val lightBars = libraryModel.tuned == null && !IsNightMode
                        SideEffect {
                            WindowCompat.getInsetsController(window, window.decorView).apply {
                                isAppearanceLightStatusBars = lightBars
                                isAppearanceLightNavigationBars = lightBars
                            }
                        }
                        OndaApp(libraryModel, phonePictureInPicture)
                    }
                    AppUpdates(libraryModel)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        phonePictureInPicture?.setVisible(true)
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isInPictureInPictureMode &&
            phonePictureInPicture?.videoOnly == true
        ) {
            phonePictureInPicture?.onModeChanged(false)
        }
    }

    override fun onStop() {
        phonePictureInPicture?.setVisible(false)
        super.onStop()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        phonePictureInPicture?.enterOnLeave()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        phonePictureInPicture?.onModeChanged(isInPictureInPictureMode)
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onPictureInPictureUiStateChanged(pipState: PictureInPictureUiState) {
        super.onPictureInPictureUiStateChanged(pipState)
        if (pipState.isTransitioningToPip) phonePictureInPicture?.onTransitionToPip()
    }
}

@Composable
private fun OndaApp(model: LibraryViewModel, phonePictureInPicture: PhonePictureInPicture?) {
    var tab by rememberSaveable { mutableStateOf(GuideTab.Live) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    var playlistId by rememberSaveable { mutableStateOf<String?>(null) }
    var guideSettingsId by rememberSaveable { mutableStateOf<String?>(null) }
    var scheduleChannelId by rememberSaveable { mutableStateOf<String?>(null) }
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    val guideState = rememberSaveableStateHolder()
    val notices = remember { SnackbarHostState() }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val pictureInPicture = phonePictureInPicture?.videoOnly == true
    val playbackLifecycle = if (phonePictureInPicture == null) Lifecycle.State.RESUMED else Lifecycle.State.STARTED
    val snapshot = model.display
    val channels = remember(snapshot.playlists) { snapshot.playlists.flatMap(Playlist::channels) }
    val allSchedules = remember(model.guides) {
        buildMap { model.guides.values.forEach { putAll(it.programmes) } }
    }
    val scheduleChannel = channels.firstOrNull { it.id == scheduleChannelId }
    val scheduleOwner = scheduleChannel?.let { channel ->
        snapshot.playlists.firstOrNull { playlist -> playlist.channels.any { it.id == channel.id } }
    }
    val guideSettings = snapshot.playlists.firstOrNull { it.id == guideSettingsId }
    val selectedPlaylist = snapshot.playlists.firstOrNull { it.id == playlistId }
    val onDemandSources = remember(snapshot.playlists) {
        snapshot.playlists.mapNotNull { playlist -> XtreamOnDemand.from(playlist)?.let { playlist to it } }
    }
    val visibleChannels = if ((tab == GuideTab.Live || tab == GuideTab.Search || tab == GuideTab.Football) && selectedPlaylist != null) {
        selectedPlaylist.channels
    } else {
        channels
    }
    val favoriteChannels = remember(tab, channels, snapshot.favorites, snapshot.favoriteOrder) {
        if (tab == GuideTab.Favorites) snapshot.favoriteChannels(channels) else emptyList()
    }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && showImport) model.importFile(uri)
    }

    LaunchedEffect(model) {
        for (notice in model.notices) notices.showSnackbar(notice)
    }
    LaunchedEffect(lifecycleState) {
        while (lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) {
            nowMillis = System.currentTimeMillis()
            model.refreshAgedGuides(nowMillis)
            delay(30_000)
        }
    }
    LaunchedEffect(model.importedPlaylist) {
        val imported = model.importedPlaylist ?: return@LaunchedEffect
        if (showImport) {
            showImport = false
            playlistId = imported.id.takeIf { imported.xtream || imported.liveOnly }
            tab = GuideTab.Live
            notices.showSnackbar("${imported.name} is ready")
        }
        model.acknowledgeImport()
    }

    val tuned = model.tuned
    val favoriteActions = remember(model, tuned?.id) { FavoriteActions(model::setFavorite) }
    BackHandler(tuned == null && !showImport && (tab != GuideTab.Live || selectedPlaylist != null)) {
        if (tab == GuideTab.Live) playlistId = null
        tab = GuideTab.Live
    }
    Box(Modifier.fillMaxSize().background(Sand)) {
        if (tuned != null) {
            PlayerScreen(
                channel = tuned,
                channels = model.tuningList,
                favorites = snapshot.favorites,
                active = lifecycleState.isAtLeast(playbackLifecycle),
                pictureInPicture = pictureInPicture,
                onDemand = tab == GuideTab.OnDemand,
                onStarted = model::playbackStarted,
                xtreamChannel = tab != GuideTab.OnDemand &&
                    snapshot.playlists.any { it.xtream && it.channels.any { channel -> channel.id == tuned.id } },
                onPipPlayerChanged = { phonePictureInPicture?.setPlayback(it) },
                onPipViewChanged = { phonePictureInPicture?.setVideoView(it) },
                onTune = { model.tune(it, model.tuningList) },
                favoriteActions = favoriteActions,
                onBack = model::closePlayer,
                schedules = if (tab == GuideTab.Football) emptyMap() else allSchedules,
                nowMillis = nowMillis,
                onSchedule = { scheduleChannelId = it.id },
            )
        } else {
            guideState.SaveableStateProvider("guide") {
                GuideScreen(
                    tab = tab,
                    onTab = { tab = it },
                    playlists = snapshot.playlists,
                    channels = visibleChannels,
                    favorites = snapshot.favorites,
                    favoriteChannels = favoriteChannels,
                    onReorder = model::reorderFavorites,
                    recent = snapshot.recent,
                    loading = model.loading,
                    onTune = { model.tune(it, if (tab == GuideTab.Favorites) favoriteChannels else visibleChannels) },
                    onFavorite = { favoriteActions.select(it, it.id in snapshot.favorites) },
                    onImport = {
                        model.clearImportError()
                        showImport = true
                    },
                    onDemo = model::addDemo,
                    activePlaylist = selectedPlaylist?.name,
                    activePlaylistId = selectedPlaylist?.id,
                    onClearPlaylist = { playlistId = null },
                    schedules = allSchedules,
                    nowMillis = nowMillis,
                    onSchedule = { scheduleChannelId = it.id },
                    footballContent = {
                        FootballScreen(visibleChannels, nowMillis, lifecycleState.isAtLeast(Lifecycle.State.RESUMED),
                            television = false, onTune = model::tune)
                    },
                    onDemandContent = {
                        val sources = remember(onDemandSources, playlistId) {
                            onDemandSources.sortedByDescending { it.first.id == playlistId }
                        }
                        PhoneOnDemand(sources, snapshot.watched, model::playTitle)
                    },
                    playlistContent = {
                        PlaylistPanel(
                            playlists = model.snapshot.playlists,
                            qualityMode = model.qualityMode,
                            onQuality = model::setQualityMode,
                            busy = model.working,
                            onImport = {
                                model.clearImportError()
                                showImport = true
                            },
                            onOpen = {
                                playlistId = it.id
                                tab = GuideTab.Live
                            },
                            onRefresh = model::refresh,
                            onProgramGuide = { guideSettingsId = it.id },
                            onRemove = {
                                if (playlistId == it.id) playlistId = null
                                model.remove(it)
                            }
                        )
                    }
                )
            }
            SnackbarHost(
                hostState = notices,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 16.dp, vertical = 74.dp)
            )
        }

        if (!pictureInPicture) FavoriteRemovalDialog(favoriteActions, television = false)
        if (showImport && tuned == null) {
            ImportSheet(
                working = model.working,
                readingFile = model.readingFile,
                error = model.importError,
                onClearError = model::clearImportError,
                onImportUrl = model::importUrl,
                onImportXtream = model::importXtream,
                onChooseFile = { documentPicker.launch(arrayOf("*/*")) },
                onDismiss = { if (!model.working) showImport = false }
            )
        }
        if (!pictureInPicture && scheduleChannel != null && scheduleOwner != null) {
            val state = model.guides[scheduleOwner.id]
            ProgramGuideSheet(
                channel = scheduleChannel,
                programmes = allSchedules[scheduleChannel.id].orEmpty(),
                nowMillis = nowMillis,
                loading = state?.loading == true,
                error = state?.error,
                onDismiss = { scheduleChannelId = null },
                onManage = {
                    scheduleChannelId = null
                    guideSettingsId = scheduleOwner.id
                },
            )
        }
        if (!pictureInPicture && guideSettings != null) {
            GuideSettingsSheet(
                playlist = guideSettings,
                guide = model.guides[guideSettings.id],
                onDismiss = { guideSettingsId = null },
                onApply = { address -> model.configureGuide(guideSettings, address) },
            )
        }
    }
}

internal data class GuideState(
    val programmes: Map<String, List<Programme>> = emptyMap(),
    val loading: Boolean = false,
    val error: String? = null,
    val requestedAt: Long = 0,
)

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    internal val television = application.getSystemService(UiModeManager::class.java).currentModeType ==
        Configuration.UI_MODE_TYPE_TELEVISION || application.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    private val library = Library(application)
    internal val history = WatchHistory(application)
    private val saves = CoroutineChannel<LibrarySnapshot>(CoroutineChannel.CONFLATED)
    private val guideJobs = mutableMapOf<String, Job>()
    val notices = CoroutineChannel<String>(CoroutineChannel.BUFFERED)

    internal var guides by mutableStateOf<Map<String, GuideState>>(emptyMap())
        private set
    var snapshot by mutableStateOf(LibrarySnapshot())
        private set
    private val qualityPrefs = application.getSharedPreferences(QualityPrefs, 0)
    internal var qualityMode by mutableStateOf(qualityPrefs.getInt("mode", 0))
        private set
    private var groups = ChannelGroups(emptyList())
    internal var display by mutableStateOf(snapshot)
        private set

    internal fun setQualityMode(mode: Int) {
        qualityPrefs.edit().putInt("mode", mode).apply()
        qualityMode = mode
        updateDisplay()
    }

    private fun updateDisplay() {
        display = if (qualityMode == qualityModes.lastIndex) snapshot else groups.display(snapshot)
    }

    var loading by mutableStateOf(true)
        private set
    var working by mutableStateOf(false)
        private set
    var readingFile by mutableStateOf(false)
        private set
    var importError by mutableStateOf<String?>(null)
        private set
    var importedPlaylist by mutableStateOf<Playlist?>(null)
        private set
    var tuned by mutableStateOf<Channel?>(null)
        private set
    var tuningList by mutableStateOf<List<Channel>>(emptyList())
        private set

    init {
        viewModelScope.launch {
            try {
                val loaded = library.load()
                groups = withContext(Dispatchers.Default) { ChannelGroups(loaded.playlists) }
                snapshot = loaded
                updateDisplay()
                history.load(snapshot.playlists.map { it.id }.toSet())
                snapshot.playlists.forEach { updateGuide(it) }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                notices.trySend("Couldn’t open the saved library")
            } finally {
                loading = false
            }
            for (next in saves) {
                try {
                    library.save(next)
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    notices.trySend("Couldn’t save changes to the library")
                }
            }
        }
    }

    fun importUrl(url: String, name: String, liveOnly: Boolean = false) =
        importPlaylist(false) { library.importUrl(url, name, liveOnly) }

    fun importXtream(server: String, username: String, password: String) =
        importPlaylist(false) { library.importXtream(server, username, password) }

    fun importFile(uri: Uri) = importPlaylist(true) { library.importFile(uri, "") }

    private fun importPlaylist(file: Boolean, read: suspend () -> Playlist) {
        if (loading || working) return
        working = true
        readingFile = file
        importError = null
        viewModelScope.launch {
            try {
                val playlist = read()
                withContext(Dispatchers.Default) { playlist.groupedChannels }
                put(playlist)
                importedPlaylist = playlist
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                importError = (failure as? PlaylistException)?.message ?: "Couldn’t import this playlist."
            } finally {
                working = false
                readingFile = false
            }
        }
    }

    fun clearImportError() {
        importError = null
    }

    fun acknowledgeImport() {
        importedPlaylist = null
    }

    fun addDemo() {
        if (loading || working || snapshot.playlists.any { it.id == DemoPlaylist.id }) return
        put(DemoPlaylist)
    }

    fun refresh(playlist: Playlist) {
        if (loading || working) return
        working = true
        viewModelScope.launch {
            try {
                val refreshed = library.refresh(playlist)
                withContext(Dispatchers.Default) { refreshed.groupedChannels }
                put(refreshed)
                notices.trySend("${playlist.name} was refreshed")
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                notices.trySend((failure as? PlaylistException)?.message ?: "Couldn’t refresh this playlist")
            } finally {
                working = false
            }
        }
    }

    fun remove(playlist: Playlist) {
        if (loading || working) return
        guideJobs.remove(playlist.id)?.cancel()
        guides = guides - playlist.id
        history.remove(playlist.id)
        replacePlaylists(snapshot.playlists.filterNot { it.id == playlist.id })
        notices.trySend("${playlist.name} was removed")
    }

    fun configureGuide(playlist: Playlist, address: String): Boolean {
        val current = snapshot.playlists.firstOrNull { it.id == playlist.id } ?: return false
        val url = if (address.isBlank()) null else webUri(address)?.toASCIIString() ?: return false
        put(current.copy(epgOverride = url), preserveGuideOverride = false)
        return true
    }

    fun refreshAgedGuides(now: Long) {
        snapshot.playlists.forEach { playlist ->
            val state = guides[playlist.id] ?: return@forEach
            if (!state.loading && now - state.requestedAt >= 4 * 60 * 60 * 1000L) {
                updateGuide(playlist)
            }
        }
    }

    fun loadFullGuide(playlist: Playlist) {
        if (guides[playlist.id]?.loading == true) return
        notices.trySend("Loading the full guide…")
        snapshot.playlists.find { it.id == playlist.id }?.let { updateGuide(it, manual = true) }
    }

    private var pendingTitle: WatchedTitle? = null

    fun tune(channel: Channel, lineup: List<Channel>) {
        pendingTitle = null
        tuningList = lineup
        tuned = channel
        change(snapshot.copy(recent = (listOf(channel.id) + snapshot.recent.filterNot { it == channel.id }).take(24)))
    }

    internal fun playTitle(channel: Channel, item: WatchedTitle) {
        history.current = item
        pendingTitle = item.copy(episode = null)
        tuningList = emptyList()
        tuned = channel
    }

    internal fun playbackStarted() {
        val item = pendingTitle ?: return
        pendingTitle = null
        change(snapshot.copy(watched = snapshot.watched.withWatched(item)))
    }

    fun closePlayer() {
        pendingTitle = null
        history.current = null
        tuned = null
        tuningList = emptyList()
    }

    fun setFavorite(channel: Channel, saved: Boolean) {
        val favorites = snapshot.favorites
        change(snapshot.withFavorites(if (saved) favorites + channel.id
            else favorites - channel.id - channel.sources.map { it.channel.id }.toSet()))
    }

    fun reorderFavorites(ids: List<String>) {
        if (ids.size != display.favorites.size || ids.toSet() != display.favorites) return
        val order = if (qualityMode == qualityModes.lastIndex) ids else groups.reordered(snapshot, ids)
        if (order.size == snapshot.favorites.size && order.toSet() == snapshot.favorites) {
            change(snapshot.copy(favoriteOrder = order))
        }
    }

    private fun put(playlist: Playlist, preserveGuideOverride: Boolean = true) {
        val playlists = snapshot.playlists
        val existing = playlists.firstOrNull { it.id == playlist.id }
        val replacement = if (preserveGuideOverride && existing?.epgOverride != null) {
            playlist.copy(epgOverride = existing.epgOverride)
        } else {
            playlist
        }
        val updated = if (existing != null) {
            playlists.map { if (it.id == playlist.id) replacement else it }
        } else {
            playlists + replacement
        }
        replacePlaylists(updated)
        updateGuide(replacement, keepPrevious = existing?.guideUrl == replacement.guideUrl)
    }

    private fun updateGuide(playlist: Playlist, keepPrevious: Boolean = true, manual: Boolean = false) {
        guideJobs.remove(playlist.id)?.cancel()
        val url = playlist.guideUrl
        if (url == null || (television && !manual && playlist.usesChannelGuide())) {
            guides = guides - playlist.id
            return
        }
        val previous = if (keepPrevious) guides[playlist.id]?.programmes.orEmpty() else emptyMap()
        val requestedAt = System.currentTimeMillis()
        guides = guides + (playlist.id to GuideState(previous, loading = true, requestedAt = requestedAt))
        guideJobs[playlist.id] = viewModelScope.launch {
            val state = try {
                GuideState(loadProgramGuide(url, playlist.channels), requestedAt = requestedAt)
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                val message = (failure as? PlaylistException)?.message ?: "Couldn’t load the program guide."
                GuideState(previous, error = message, requestedAt = requestedAt)
            }
            guides = guides + (playlist.id to state)
            if (manual) notices.trySend(state.error ?: "Schedules loaded for ${state.programmes.size} channels.")
        }
    }

    private fun replacePlaylists(playlists: List<Playlist>) {
        val channelIds = playlists.flatMapTo(mutableSetOf()) { playlist -> playlist.channels.map(Channel::id) }
        change(
            snapshot.withFavorites(snapshot.favorites.intersect(channelIds)).copy(
                playlists = playlists,
                recent = snapshot.recent.filter { it in channelIds },
                watched = snapshot.watched.filter { item -> playlists.any { it.id == item.playlistId } },
            )
        )
    }

    private fun change(next: LibrarySnapshot) {
        if (next == snapshot) return
        if (next.playlists !== snapshot.playlists) groups = ChannelGroups(next.playlists)
        snapshot = next
        updateDisplay()
        saves.trySend(next)
    }
}
