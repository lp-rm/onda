package com.ondalive.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
internal fun PhoneOnDemand(
    sources: List<Pair<Playlist, XtreamOnDemand>>,
    watched: List<WatchedTitle>,
    onPlay: (Channel, WatchedTitle) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sources.isEmpty()) {
        Text("Add an Xtream playlist in Playlists to browse movies and shows.", modifier.padding(20.dp), color = Muted)
        return
    }
    var sourceId by rememberSaveable { mutableStateOf<String?>(null) }
    val (playlist, catalog) = sources.firstOrNull { it.first.id == sourceId } ?: sources.first()
    var kind by rememberSaveable { mutableStateOf(OnDemandKind.Movies) }
    var input by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable(playlist.id, kind) { mutableStateOf<String?>(null) }
    var chooseSource by remember { mutableStateOf(false) }
    var chooseCategory by remember { mutableStateOf(false) }
    val query = input.trim()
    val play: (Channel, OnDemandTitle, OnDemandEpisode?) -> Unit = { channel, title, episode ->
        onPlay(channel, WatchedTitle(playlist.id, kind, title, episode))
    }
    val focus = LocalFocusManager.current
    BackHandler(query.isNotEmpty()) { input = ""; focus.clearFocus() }

    val controls: @Composable () -> Unit = {
        val shape = RoundedCornerShape(16.dp)
        Row(
            Modifier.padding(horizontal = 20.dp).fillMaxWidth().background(Panel, shape)
                .border(1.dp, Border, shape).padding(4.dp).selectableGroup(),
        ) {
            OnDemandKind.entries.forEach { option ->
                val active = option == kind
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (active) Raised else Panel)
                        .selectable(active, role = Role.Tab) { kind = option; focus.clearFocus() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(option.name, color = if (active) Teal else Muted, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (sources.size > 1) {
                IconButton(onClick = { chooseSource = true }) {
                    OndaIcon(Glyph.Playlist, "Change source, currently ${playlist.name}", tint = Teal)
                }
            }
        }
        SearchBox(input, autoFocus = false, placeholder = if (kind == OnDemandKind.Movies) "Search movies" else "Search shows") {
            input = it
        }
        if (query.isEmpty()) RecentTitles(watched, playlist.id, kind, catalog, television = false, onPlay)
    }

    val results: @Composable () -> Unit = {
        if (query.isNotEmpty()) {
            // Typing more characters must not restart a large catalog download.
            CatalogLoad(catalog, kind, label = "search index", load = { catalog.prepareSearch(kind) }) {
                CatalogTitles(catalog, kind, null, query, play)
            }
        } else {
            CatalogLoad(catalog, kind, label = "categories", load = { catalog.categories(kind) }) { categories ->
                val category = categories.firstOrNull { it.id == categoryId } ?: categories.firstOrNull()
                if (category != null) {
                    Row(
                        Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { chooseCategory = true }
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OndaIcon(Glyph.Filter, "Choose category", Modifier.size(18.dp), Teal)
                        Text(category.name, Modifier.weight(1f), color = Teal, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        OndaIcon(Glyph.Down, modifier = Modifier.size(17.dp), tint = Teal)
                    }
                    if (chooseCategory) {
                        CatalogSheet("Categories", { chooseCategory = false }) {
                            CatalogChoices(categories.map { it.name }, categories.indexOf(category)) {
                                categoryId = categories[it].id
                                chooseCategory = false
                            }
                        }
                    }
                }
                CatalogTitles(catalog, kind, category?.id, "", play)
            }
        }
    }
    val screen = LocalConfiguration.current
    if (screen.screenHeightDp < 500 && screen.screenWidthDp > screen.screenHeightDp) {
        Row(modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth(.42f).verticalScroll(rememberScrollState())) { controls() }
            Column(Modifier.weight(1f)) { results() }
        }
    } else {
        Column(modifier.fillMaxSize()) {
            controls()
            results()
        }
    }
    if (chooseSource) {
        CatalogSheet("Playlist source", { chooseSource = false }) {
            CatalogChoices(sources.map { it.first.name }, sources.indexOfFirst { it.first.id == playlist.id }) {
                sourceId = sources[it].first.id
                chooseSource = false
            }
        }
    }
}

@Composable
private fun CatalogTitles(
    catalog: XtreamOnDemand,
    kind: OnDemandKind,
    category: String?,
    query: String,
    onPlay: (Channel, OnDemandTitle, OnDemandEpisode?) -> Unit,
) {
    val focus = LocalFocusManager.current
    val searching = query.isNotEmpty()
    CatalogLoad(catalog, kind, category, query, label = if (searching) "search results" else "titles", load = {
        if (searching) {
            if (catalog.cachedSearchTitles(kind, query) == null) delay(250)
            catalog.searchTitles(kind, query)
        } else {
            catalog.titles(kind, category)
        }
    }) { titles ->
        if (titles.isEmpty()) {
            Text(if (searching) "No matching titles." else "No titles in this category.", Modifier.padding(20.dp), color = Muted)
            return@CatalogLoad
        }
        if (searching && titles.size >= OnDemandSearchLimit) {
            Text("Showing $OnDemandSearchLimit matches. Refine your search to see fewer.",
                Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = Muted, fontSize = 13.sp)
        }
        var showId by rememberSaveable { mutableStateOf<String?>(null) }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(98.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(titles, key = OnDemandTitle::id) { title ->
                Column(
                    Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                        focus.clearFocus()
                        if (kind == OnDemandKind.Movies) onPlay(catalog.movie(title), title, null) else showId = title.id
                    },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val cover = remember(title) { Channel(title.id, title.name, "", "", logo = title.artwork) }
                    ChannelTile(cover, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                    Text(title.name, color = Ink, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (showId != null) {
            titles.firstOrNull { it.id == showId }?.let { show ->
                PhoneShowEpisodes(catalog, show, { showId = null }) { onPlay(catalog.episode(show, it), show, it) }
            }
        }
    }
}

@Composable
internal fun PhoneShowEpisodes(
    catalog: XtreamOnDemand,
    show: OnDemandTitle,
    onDismiss: () -> Unit,
    onChoose: (OnDemandEpisode) -> Unit,
) {
    CatalogSheet(show.name, onDismiss) {
        CatalogLoad(catalog, show.id, label = "episodes", load = { catalog.seasons(show.id) }) { seasons ->
            PhoneEpisodes(seasons, LocalWatchHistory.current.episodes(catalog.playlistId, show.id), onChoose)
        }
    }
}

@Composable
private fun PhoneEpisodes(seasons: List<OnDemandSeason>, records: Map<String, WatchRecord>, onChoose: (OnDemandEpisode) -> Unit) {
    if (seasons.isEmpty()) {
        Text("No episodes available.", Modifier.padding(20.dp), color = Muted)
        return
    }
    val latest = records.values.firstOrNull()?.item?.episode
    var seasonNumber by rememberSaveable { mutableIntStateOf(latest?.season ?: seasons.first().number) }
    val season = seasons.firstOrNull { it.number == seasonNumber } ?: seasons.first()
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(seasons) { _, choice ->
            FilterChip(selected = season.number == choice.number, onClick = { seasonNumber = choice.number },
                label = { Text(if (choice.number == 0) "Specials" else "Season ${choice.number}") })
        }
    }
    key(season.number) {
        CatalogChoices(season.episodes.map { it.label(records) }) { onChoose(seasons.selected(season.episodes[it])) }
    }
}

@Composable
private fun <T> CatalogLoad(vararg keys: Any?, label: String, load: suspend () -> T, content: @Composable (T) -> Unit) {
    var retry by remember(*keys) { mutableIntStateOf(0) }
    val result = onDemandRequest(*keys, retry, load = load)
    if (result != null && result.isSuccess) {
        content(result.getOrThrow())
    } else {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (result == null) {
                CircularProgressIndicator(Modifier.size(20.dp), color = Teal, strokeWidth = 2.dp)
                Text("Loading $label…", color = Muted)
            } else {
                Text("Couldn’t load $label.", Modifier.weight(1f), color = Muted)
                TextButton(onClick = { retry++ }) { Text("Retry") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel, contentColor = Ink,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 23.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = onDismiss) { OndaIcon(Glyph.Close, "Close") }
        }
        content()
    }
}

@Composable
private fun CatalogChoices(labels: List<String>, selected: Int = -1, onChoose: (Int) -> Unit) {
    val state = rememberLazyListState((selected - 1).coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), state = state, contentPadding = PaddingValues(bottom = 16.dp)) {
        itemsIndexed(labels) { index, label ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { onChoose(index) }
                    .padding(horizontal = 20.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, Modifier.weight(1f), color = if (selected == index) Teal else Ink, fontWeight = FontWeight.SemiBold)
                if (selected == index) OndaIcon(Glyph.Check, "Selected", Modifier.size(18.dp), Teal)
            }
        }
    }
}
