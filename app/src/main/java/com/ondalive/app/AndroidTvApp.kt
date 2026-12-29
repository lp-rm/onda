package com.ondalive.app

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private enum class TvPage(val label: String, val glyph: Glyph) {
    Live("Live TV", Glyph.Live), Football("Football", Glyph.Football),
    OnDemand("Movies & Shows", Glyph.Play), Favorites("Favorites", Glyph.Heart),
    Playlists("Playlists", Glyph.Playlist), Search("Search", Glyph.Search), // Restored from older versions.
}

@Composable
internal fun AndroidTvApp(model: LibraryViewModel) {
    var savedPage by rememberSaveable { mutableStateOf(TvPage.Live) }
    val page = if (savedPage == TvPage.Search) TvPage.Live else savedPage
    var playlistId by rememberSaveable { mutableStateOf<String?>(null) }
    var groupChoice by rememberSaveable(playlistId) { mutableStateOf(GroupChoice()) }
    var liveQuery by rememberSaveable { mutableStateOf("") }
    var imports by rememberSaveable { mutableStateOf(false) }
    var groupsOpen by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var returnChannel by rememberSaveable { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val browserState = rememberSaveableStateHolder()
    val notices = remember { SnackbarHostState() }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val snapshot = model.display
    val onDemandSources = remember(snapshot.playlists) {
        snapshot.playlists.mapNotNull { playlist -> XtreamOnDemand.from(playlist)?.let { playlist to it } }
    }
    val all = remember(snapshot.playlists) { snapshot.playlists.flatMap(Playlist::channels) }
    val selectedPlaylist = snapshot.playlists.firstOrNull { it.id == playlistId }
    val source = selectedPlaylist?.channels ?: all
    val groups = remember(source) { source.map(Channel::group).distinct().sortedWith(String.CASE_INSENSITIVE_ORDER) }
    val group = remember(groupChoice, groups) { groupChoice.name?.takeIf { it in groups } }
    val schedules = remember(model.guides) {
        buildMap { model.guides.values.forEach { putAll(it.programmes) } }
    }
    val context = LocalContext.current
    val store = remember(context) { TvGuideStore(context.cacheDir.resolve("tv-guide-v1")) }
    val channelGuide = remember(snapshot.playlists, store) { TvChannelGuide(snapshot.playlists, store) }
    val favoriteChannels = remember(all, snapshot.favorites, snapshot.favoriteOrder) {
        snapshot.favoriteChannels(all)
    }
    val pinned = remember(source, favoriteChannels) {
        (if (source === all) favoriteChannels else snapshot.favoriteChannels(source)).take(8)
    }
    val channelSearch = remember(all) { ChannelSearch(all) }
    val query = if (page == TvPage.Live) liveQuery else ""
    val searchTerms = remember(query) { channelSearchTerms(query) }
    val filtered = remember(page, all, source, group, searchTerms, favoriteChannels, channelSearch) {
        when (page) {
            TvPage.Live -> if (group == null && searchTerms.isEmpty()) source else source.filter {
                (group == null || it.group == group) && (searchTerms.isEmpty() || channelSearch.matches(it, searchTerms))
            }
            TvPage.Favorites -> favoriteChannels
            TvPage.Playlists, TvPage.OnDemand, TvPage.Search, TvPage.Football -> emptyList()
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && imports) model.importFile(uri)
    }
    val tuned = model.tuned
    val favoriteActions = remember(model, tuned?.id) { FavoriteActions(model::setFavorite) }

    fun openImport() {
        model.clearImportError()
        imports = true
    }

    LaunchedEffect(model) {
        for (notice in model.notices) notices.showSnackbar(notice)
    }
    LaunchedEffect(active) {
        while (active) {
            now = System.currentTimeMillis()
            model.refreshAgedGuides(now)
            delay(30_000)
        }
    }
    LaunchedEffect(model.importedPlaylist) {
        val imported = model.importedPlaylist ?: return@LaunchedEffect
        imports = false
        playlistId = imported.id
        groupChoice = GroupChoice()
        liveQuery = ""
        savedPage = TvPage.Live
        model.acknowledgeImport()
    }
    BackHandler(
        tuned == null && !imports && !groupsOpen && !searchOpen &&
            (page != TvPage.Live || playlistId != null || group != null || query.isNotBlank()),
    ) {
        when {
            query.isNotBlank() -> liveQuery = ""
            page != TvPage.Live -> savedPage = TvPage.Live
            group != null -> groupChoice = GroupChoice()
            else -> playlistId = null
        }
        returnChannel = null
    }

    Box(Modifier.fillMaxSize().background(if (tuned == null) Sand else PlayerBackground)) {
        if (tuned != null) {
            if (active && page != TvPage.OnDemand && page != TvPage.Football && tuned.id !in schedules) {
                LaunchedEffect(channelGuide, tuned.id, now) {
                    channelGuide.load(listOf(tuned), System.currentTimeMillis())
                }
            }
            TvPlayback(
                channel = tuned,
                channels = model.tuningList,
                favorites = snapshot.favorites,
                schedule = if (page == TvPage.Football) emptyList() else schedules[tuned.id] ?: channelGuide[tuned],
                now = now,
                active = active,
                onDemand = page == TvPage.OnDemand,
                onStarted = model::playbackStarted,
                onTune = {
                    returnChannel = it.id
                    model.tune(it, model.tuningList)
                },
                favoriteActions = favoriteActions,
                onClose = model::closePlayer,
            )
        } else {
            TvBrowser(
                page = page,
                playlists = model.snapshot.playlists,
                qualityMode = model.qualityMode,
                onQuality = model::setQualityMode,
                channels = filtered,
                favorites = snapshot.favorites,
                schedules = schedules,
                channelGuide = channelGuide,
                pinned = pinned,
                browseGuide = active && !groupsOpen && !searchOpen && !imports,
                now = now,
                loading = model.loading,
                working = model.working,
                playlist = selectedPlaylist,
                group = group,
                query = query,
                returnChannel = returnChannel,
                onPage = {
                    savedPage = it
                    returnChannel = null
                },
                onGroups = { groupsOpen = true },
                onSearch = { searchOpen = true },
                onImport = ::openImport,
                onOpenPlaylist = {
                    playlistId = it?.id
                    groupChoice = GroupChoice()
                    liveQuery = ""
                    savedPage = TvPage.Live
                    returnChannel = null
                },
                onRefresh = model::refresh,
                onFullGuide = model::loadFullGuide,
                onReorder = model::reorderFavorites,
                onDemo = model::addDemo,
                footballContent = {
                    browserState.SaveableStateProvider("football") {
                        FootballScreen(source, now, active, television = true, onTune = model::tune)
                    }
                },
                onDemandContent = {
                    browserState.SaveableStateProvider("movies-and-shows") {
                        TvOnDemand(onDemandSources, snapshot.watched, model::playTitle)
                    }
                },
                onTune = {
                    returnChannel = it.id
                    model.tune(it, filtered)
                },
                favoriteActions = favoriteActions,
            )
        }
        SnackbarHost(notices, Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp))
    }

    if (groupsOpen) {
        TvGroupPicker(groups, if (group == null) GroupChoice() else groupChoice, onDismiss = { groupsOpen = false }) { selection ->
            groupChoice = selection
            returnChannel = null
            groupsOpen = false
        }
    }
    if (searchOpen) {
        TvSearchDialog(liveQuery, onDismiss = { searchOpen = false }) {
            liveQuery = it.trim()
            returnChannel = null
            searchOpen = false
        }
    }
    if (imports) {
        var pickerError by remember { mutableStateOf<String?>(null) }
        TvImportDialog(
            working = model.working,
            error = model.importError ?: pickerError,
            onEdit = { pickerError = null; model.clearImportError() },
            onImportUrl = { url, liveOnly -> model.importUrl(url, "", liveOnly) },
            onImportXtream = model::importXtream,
            onChooseFile = {
                try {
                    picker.launch(arrayOf("*/*"))
                } catch (_: ActivityNotFoundException) {
                    pickerError = "This TV has no file picker. Use an M3U URL or Xtream login."
                }
            },
            onDismiss = { if (!model.working) imports = false },
        )
    }
}

@Composable
private fun TvBrowser(
    page: TvPage,
    qualityMode: Int,
    onQuality: (Int) -> Unit,
    playlists: List<Playlist>,
    channels: List<Channel>,
    favorites: Set<String>,
    schedules: Map<String, List<Programme>>,
    channelGuide: TvChannelGuide,
    pinned: List<Channel>,
    browseGuide: Boolean,
    now: Long,
    loading: Boolean,
    working: Boolean,
    playlist: Playlist?,
    group: String?,
    query: String,
    returnChannel: String?,
    onPage: (TvPage) -> Unit,
    onGroups: () -> Unit,
    onSearch: () -> Unit,
    onImport: () -> Unit,
    onOpenPlaylist: (Playlist?) -> Unit,
    onRefresh: (Playlist) -> Unit,
    onFullGuide: (Playlist) -> Unit,
    onReorder: (List<String>) -> Unit,
    onDemo: () -> Unit,
    footballContent: @Composable () -> Unit,
    onDemandContent: @Composable () -> Unit,
    onTune: (Channel) -> Unit,
    favoriteActions: FavoriteActions,
) {
    var qualityOpen by remember { mutableStateOf(false) }
    if (qualityOpen) TvPicker("Channel quality", qualityModes, qualityMode, onDismiss = { qualityOpen = false }) {
        onQuality(it)
        qualityOpen = false
    }
    val navigationFocus = remember { FocusRequester() }
    val channelFocus = remember { FocusRequester() }
    val restored = remember { returnChannel }
    val initialIndex = remember { channels.indexOfFirst { it.id == restored } }
    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = initialIndex.coerceAtLeast(0))
    var reordering by remember(page) { mutableStateOf(false) }
    FavoriteRemovalDialog(favoriteActions, television = true) { navigationFocus.requestFocus() }
    if (reordering) {
        FavoriteOrderDialog(channels, television = true, onDismiss = { reordering = false }) {
            onReorder(it)
            gridState.requestScrollToItem(0)
            reordering = false
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (initialIndex >= 0) channelFocus.requestFocus() else navigationFocus.requestFocus()
    }
    LaunchedEffect(page, playlist?.id, group, query) {
        if (channels.isNotEmpty() && (restored == null || channels.none { it.id == restored })) gridState.scrollToItem(0)
    }
    if (browseGuide && channels.isNotEmpty()) {
        LaunchedEffect(gridState, channels, channelGuide, schedules, pinned, now) {
            snapshotFlow {
                val items = gridState.layoutInfo.visibleItemsInfo
                if (gridState.isScrollInProgress || items.isEmpty() ||
                    items.any { channels.getOrNull(it.index)?.id != it.key }) {
                    emptyList()
                } else {
                    val columns = items.maxOf { it.column } + 1
                    tvGuideBatch(channels, items.first().index..items.last().index, columns, pinned)
                        .filterNot { it.id in schedules }
                }
            }.collectLatest { batch ->
                if (batch.isNotEmpty()) {
                    channelGuide.restore(batch, System.currentTimeMillis())
                    delay(250)
                    channelGuide.load(batch, System.currentTimeMillis())
                }
            }
        }
    }

    Row(
        Modifier.fillMaxSize()
            .background(Brush.horizontalGradient(listOf(Raised, Sand, Sand)))
            .padding(horizontal = 40.dp, vertical = 26.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(Modifier.width(202.dp).fillMaxHeight().focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.padding(start = 8.dp, bottom = 28.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).background(Teal, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    OndaIcon(Glyph.Brand, tint = OnTeal, modifier = Modifier.size(27.dp))
                }
                Text("onda", color = Ink, fontSize = 36.sp, fontWeight = FontWeight.Black, letterSpacing = (-2).sp)
                Text("LIVE", color = Teal, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }
            TvPage.entries.filterNot { it == TvPage.Search }.forEach { destination ->
                TvAction(destination.label, destination.glyph, selected = page == destination,
                    modifier = Modifier.fillMaxWidth().then(if (destination == page) Modifier.focusRequester(navigationFocus) else Modifier),
                    onClick = { onPage(destination) })
            }
            Spacer(Modifier.weight(1f))
            val night = IsNightMode
            TvSurface(
                modifier = Modifier.fillMaxWidth().semantics { toggleableState = ToggleableState(night) },
                onClick = ToggleNightMode,
            ) {
                OndaIcon(Glyph.Moon, tint = if (night) Gold else Teal, modifier = Modifier.size(22.dp))
                Text("Night mode", Modifier.weight(1f), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Box(
                    Modifier.size(34.dp, 20.dp).background(if (night) Teal else Muted, CircleShape).padding(3.dp),
                    contentAlignment = if (night) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Box(Modifier.size(14.dp).background(OnTeal, CircleShape))
                }
            }
        }

        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (page != TvPage.Football) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(page.label, color = Ink, fontSize = 39.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.4).sp)
                    val caption = when {
                        page == TvPage.Playlists -> "${playlists.size} saved"
                        page == TvPage.OnDemand -> null
                        query.isNotBlank() -> "${channels.size} matches for “$query”"
                        playlist != null && page == TvPage.Live -> playlist.name
                        else -> "${channels.size} channels"
                    }
                    if (caption != null) {
                        Text(caption, color = Muted, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                when (page) {
                    TvPage.Live -> {
                        if (playlist != null) TvAction("All playlists", Glyph.Playlist) { onOpenPlaylist(null) }
                        if (playlists.isNotEmpty()) {
                            TvAction(group ?: "All groups", Glyph.Filter,
                                modifier = Modifier.widthIn(max = 218.dp), onClick = onGroups)
                            TvAction(if (query.isBlank()) "Search" else "Edit search", Glyph.Search, onClick = onSearch)
                        }
                    }
                    TvPage.Playlists -> {
                        TvAction("Channel quality", Glyph.Filter) { qualityOpen = true }
                        TvAction("Add playlist", Glyph.Plus, enabled = !working && !loading, onClick = onImport)
                    }
                    TvPage.Favorites -> if (channels.size > 1) {
                        TvAction("Reorder", Glyph.Playlist) { reordering = true }
                    }
                    TvPage.OnDemand, TvPage.Search, TvPage.Football -> Unit
                }
            }
            when {
                loading -> CircularProgressIndicator(Modifier.padding(24.dp).size(38.dp), color = Teal)
                page == TvPage.Football -> footballContent()
                page == TvPage.OnDemand -> onDemandContent()
                page == TvPage.Playlists -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(playlists, key = Playlist::id) { item ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            TvAction(item.name, Glyph.Playlist, modifier = Modifier.weight(1f), onClick = { onOpenPlaylist(item) })
                            if (item.usesChannelGuide()) TvAction("Load full guide", Glyph.Clock) { onFullGuide(item) }
                            if (item.source != null) TvAction("Refresh", Glyph.Refresh, enabled = !working, onClick = { onRefresh(item) })
                        }
                    }
                    if (playlists.isEmpty()) item { TvEmpty("No playlists yet", "Add a playlist to start watching.") }
                }
                channels.isNotEmpty() -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (page == TvPage.Favorites) 264.dp else 196.dp), state = gridState,
                    verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(channels, key = { _, channel -> channel.id }) { _, channel ->
                        val programme = (schedules[channel.id] ?: channelGuide[channel]).currentProgramme(now)
                        val saved = channel.id in favorites
                        Row(Modifier.fillMaxWidth().height(88.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TvSurface(
                                modifier = Modifier.weight(1f).fillMaxHeight().then(
                                    if (channel.id == restored) Modifier.focusRequester(channelFocus) else Modifier,
                                ),
                                onClick = { onTune(channel) },
                            ) {
                                ChannelTile(channel, Modifier.size(49.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(channel.name, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(programme?.title ?: channel.group, color = if (programme == null) Muted else Teal, fontSize = 13.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (channel.sources.isNotEmpty()) Text(channel.qualitySummary, color = Teal, fontSize = 13.sp)
                                if (saved && page != TvPage.Favorites) {
                                    OndaIcon(Glyph.HeartFill, "Favorite", tint = Teal, modifier = Modifier.size(15.dp))
                                }
                            }
                            if (page == TvPage.Favorites) {
                                TvSurface(
                                    modifier = Modifier.width(51.dp).fillMaxHeight(), selected = true,
                                    onClick = { favoriteActions.select(channel, saved) },
                                ) {
                                    OndaIcon(Glyph.HeartFill, "Remove from favorites", tint = Teal, modifier = Modifier.size(22.dp))
                                }
                            }
                        }
                    }
                }
                query.isNotBlank() -> TvEmpty("No matching channels", "Try a different search.")
                page == TvPage.Favorites -> TvEmpty("No favorites yet", "Use the Favorite button while watching a channel.")
                playlists.isEmpty() -> TvWelcome(onImport, onDemo)
                else -> TvEmpty("No channels here", "Choose another channel group or playlist.")
            }
        }
    }
}

@Composable
private fun TvEmpty(title: String, detail: String) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().background(Panel, shape).border(1.dp, Border, shape).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = Ink, fontSize = 27.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, color = Muted, fontSize = 17.sp)
    }
}

@Composable
private fun TvWelcome(onImport: () -> Unit, onDemo: () -> Unit) {
    val shape = RoundedCornerShape(19.dp)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 230.dp).clip(shape).background(Panel)
            .border(1.dp, Border, shape),
        contentAlignment = Alignment.BottomStart,
    ) {
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
            Image(
                painterResource(R.drawable.onda_hero), contentDescription = null,
                modifier = Modifier.fillMaxWidth(.65f).fillMaxHeight(),
                contentScale = ContentScale.Crop,
                alpha = if (IsNightMode) .48f else 1f,
            )
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.horizontalGradient(
                    .57f to Panel,
                    .67f to Panel.copy(alpha = 0f),
                ),
            ),
        )
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(
                "Make it your TV", Modifier.fillMaxWidth(.55f), color = Ink,
                fontSize = 33.sp, fontWeight = FontWeight.Bold,
            )
            Text(
                "Add an M3U playlist or sign in with an Xtream account.",
                Modifier.fillMaxWidth(.55f), color = Muted, fontSize = 16.sp,
            )
            Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvAction("Add playlist", Glyph.Plus, onClick = onImport)
                TvAction("Try demo", Glyph.Play, player = true, onClick = onDemo)
            }
        }
    }
}

@Composable
internal fun TvAction(
    label: String,
    glyph: Glyph? = null,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    player: Boolean = false,
    onClick: () -> Unit,
) {
    val textColor = if (enabled) {
        if (player) PlayerInk else Ink
    } else {
        if (player) PlayerMuted else Muted
    }
    TvSurface(modifier = modifier, selected = selected, enabled = enabled, player = player, onClick = onClick) {
        if (glyph != null) {
            OndaIcon(glyph, tint = if (selected && player) Gold else textColor, modifier = Modifier.size(22.dp))
        }
        Text(label, color = textColor, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun TvSurface(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    player: Boolean = false,
    onClick: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(13.dp)
    val fill = when {
        player && (focused || selected) -> PlayerRaised
        player -> PlayerPanel
        focused -> tvFocusColor(IsNightMode)
        selected -> Raised
        else -> Panel
    }
    val outline = when {
        focused -> if (player) Gold else GoldInk
        selected -> if (player) Gold.copy(alpha = .56f) else Teal
        player -> PlayerMuted.copy(alpha = .30f)
        else -> Border
    }
    Row(
        modifier.onFocusChanged { focused = it.isFocused }.clip(shape)
            .background(fill)
            .border(if (focused) 2.dp else 1.dp, outline, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (selected) this.selected = true }
            .padding(horizontal = 13.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
