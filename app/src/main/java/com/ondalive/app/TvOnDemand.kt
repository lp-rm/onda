package com.ondalive.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

@Composable
internal fun TvOnDemand(
    sources: List<Pair<Playlist, XtreamOnDemand>>,
    watched: List<WatchedTitle>,
    onPlay: (Channel, WatchedTitle) -> Unit,
) {
    if (sources.isEmpty()) {
        Text("Add an Xtream playlist in Playlists to browse its movies and shows.", color = Muted, fontSize = 17.sp)
        return
    }

    var playlistId by rememberSaveable { mutableStateOf<String?>(null) }
    var kind by rememberSaveable { mutableStateOf(OnDemandKind.Movies) }
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var chooseSource by remember { mutableStateOf(false) }
    val (playlist, catalog) = sources.firstOrNull { it.first.id == playlistId } ?: sources.first()
    var categoryId by rememberSaveable(playlist.id, kind) { mutableStateOf<String?>(null) }
    var showId by rememberSaveable(playlist.id, kind) { mutableStateOf<String?>(null) }
    var warmSearch by remember(catalog, kind) { mutableStateOf(false) }
    var chooseCategory by remember { mutableStateOf(false) }
    var categoryRetry by remember(catalog, kind) { mutableIntStateOf(0) }
    val searching = query.isNotEmpty()
    val categories = if (searching) null else onDemandRequest(catalog, kind, categoryRetry) { catalog.categories(kind) }

    if (warmSearch) {
        LaunchedEffect(catalog, kind) {
            try {
                catalog.prepareSearch(kind)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                // Submitting a search still shows the normal retry action if loading fails.
            }
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            TvAction("Movies", selected = kind == OnDemandKind.Movies) { kind = OnDemandKind.Movies }
            TvAction("Shows", selected = kind == OnDemandKind.Shows) { kind = OnDemandKind.Shows }
            TvAction("Search titles", Glyph.Search) {
                searchOpen = true
                warmSearch = true
            }
            if (sources.size > 1) {
                TvAction("Source", Glyph.Playlist) { chooseSource = true }
                Text(playlist.name, Modifier.weight(1f), color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (!searching) RecentTitles(watched, playlist.id, kind, catalog, television = true, onPlay)
        when {
            !searching && categories == null -> OnDemandLoading("Loading categories")
            !searching && categories?.isFailure == true -> OnDemandError("Couldn’t load categories.") { categoryRetry++ }
            else -> {
                val choices = categories?.getOrNull().orEmpty()
                val category = choices.firstOrNull { it.id == categoryId } ?: choices.firstOrNull()
                if (searching) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TvAction("Clear search", Glyph.Close) {
                            query = ""
                            showId = null
                        }
                        Text("Results for “$query”", Modifier.weight(1f), color = Muted, fontSize = 17.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else if (category != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TvAction("Categories", Glyph.Filter) { chooseCategory = true }
                        Text(category.name, Modifier.weight(1f), color = Muted, fontSize = 17.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                if (chooseCategory && choices.isNotEmpty()) {
                    TvPicker("Categories", choices.map(OnDemandCategory::name), choices.indexOfFirst { it.id == category?.id },
                        onDismiss = { chooseCategory = false }) { index ->
                        categoryId = choices[index].id
                        showId = null
                        chooseCategory = false
                    }
                }

                var titlesRetry by remember(catalog, kind, query, category?.id) { mutableIntStateOf(0) }
                val cached = if (searching) catalog.cachedSearchTitles(kind, query) else null
                val titles = if (cached != null) {
                    Result.success(cached)
                } else {
                    onDemandRequest(catalog, kind, query, category?.id, titlesRetry) {
                        if (searching) catalog.searchTitles(kind, query) else catalog.titles(kind, category?.id)
                    }
                }
                when {
                    titles == null -> OnDemandLoading(when {
                        searching -> "Searching titles"
                        kind == OnDemandKind.Movies -> "Loading movies"
                        else -> "Loading shows"
                    })
                    titles.isFailure -> OnDemandError(
                        if (searching) "Couldn’t search this catalog." else "Couldn’t load this catalog.",
                    ) { titlesRetry++ }
                    else -> {
                        val items = titles.getOrThrow()
                        if (items.isEmpty()) {
                            Text(
                                when {
                                    searching -> "No matching titles."
                                    category == null -> "No titles are available."
                                    else -> "No titles in this category."
                                },
                                color = Muted, fontSize = 17.sp,
                            )
                        } else {
                            if (searching && items.size >= OnDemandSearchLimit) {
                                Text("Showing $OnDemandSearchLimit matches. Refine your search to narrow the results.",
                                    color = Muted, fontSize = 15.sp)
                            }
                            key(playlist.id, kind, query, category?.id) {
                                val gridState = rememberLazyGridState()
                                var playedMovieId by rememberSaveable { mutableStateOf<String?>(null) }
                                val returnMovieId = remember { playedMovieId }
                                val movieFocus = remember { FocusRequester() }
                                LazyVerticalGrid(
                                    columns = GridCells.Adaptive(218.dp),
                                    state = gridState,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    items(items, key = OnDemandTitle::id) { item ->
                                        TvSurface(
                                            modifier = if (item.id == returnMovieId) Modifier.focusRequester(movieFocus) else Modifier,
                                            onClick = {
                                                if (kind == OnDemandKind.Movies) {
                                                    playedMovieId = item.id
                                                    onPlay(catalog.movie(item), WatchedTitle(playlist.id, kind, item))
                                                } else {
                                                    showId = item.id
                                                }
                                            },
                                        ) {
                                            val cover = remember(item) {
                                                Channel(item.id, item.name, group = "", url = "", logo = item.artwork)
                                            }
                                            ChannelTile(cover, Modifier.size(43.dp, 62.dp))
                                            Text(item.name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                LaunchedEffect(returnMovieId) {
                                    if (returnMovieId != null) {
                                        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
                                        withFrameNanos { }
                                        if (gridState.layoutInfo.visibleItemsInfo.any { it.key == returnMovieId }) {
                                            movieFocus.requestFocus()
                                        }
                                        playedMovieId = null
                                    }
                                }
                            }
                            if (kind == OnDemandKind.Shows && showId != null) {
                                items.firstOrNull { it.id == showId }?.let { show ->
                                    TvShowEpisodes(
                                        catalog, show, onDismiss = { showId = null },
                                        onChoose = { onPlay(catalog.episode(show, it), WatchedTitle(playlist.id, kind, show, it)) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (searchOpen) {
        TvSearchDialog(
            query,
            onDismiss = { searchOpen = false },
            title = if (kind == OnDemandKind.Movies) "Search movies" else "Search shows",
            fieldLabel = "Title",
        ) { submitted ->
            query = submitted.trim()
            showId = null
            searchOpen = false
        }
    }

    if (chooseSource) {
        TvPicker("Playlist source", sources.map { it.first.name }, sources.indexOfFirst { it.first.id == playlist.id },
            onDismiss = { chooseSource = false }) { index ->
            playlistId = sources[index].first.id
            chooseSource = false
        }
    }
}

@Composable
internal fun TvShowEpisodes(
    catalog: XtreamOnDemand,
    show: OnDemandTitle,
    onDismiss: () -> Unit,
    onChoose: (OnDemandEpisode) -> Unit,
) {
    var seasonNumber by rememberSaveable(show.id) { mutableStateOf<Int?>(null) }
    var retry by remember(catalog, show.id) { mutableIntStateOf(0) }
    val result = onDemandRequest(catalog, show.id, retry) { catalog.seasons(show.id) }
    when {
        result == null -> TvDialog(show.name, onDismiss) { OnDemandLoading("Loading episodes") }
        result.isFailure -> TvDialog(show.name, onDismiss) {
            OnDemandError("Couldn’t load episodes.") { retry++ }
        }
        else -> {
            val seasons = result.getOrThrow().filter { it.episodes.isNotEmpty() }
            val records = LocalWatchHistory.current.episodes(catalog.playlistId, show.id)
            val latest = records.values.firstOrNull()?.item?.episode
            val season = seasons.firstOrNull { it.number == seasonNumber }
            when {
                seasons.isEmpty() -> TvDialog(show.name, onDismiss) {
                    Text("No episodes are available.", color = Muted, fontSize = 17.sp)
                }
                season == null -> TvPicker(show.name, seasons.map { seasonLabel(it.number) },
                    selectedIndex = seasons.indexOfFirst { it.number == latest?.season }, onDismiss = onDismiss) {
                    seasonNumber = seasons[it].number
                }
                else -> TvPicker(seasonLabel(season.number), season.episodes.map { it.label(records) },
                    selectedIndex = season.episodes.indexOfFirst { it.id == latest?.id },
                    onDismiss = { seasonNumber = null }) { index ->
                    onChoose(seasons.selected(season.episodes[index]))
                }
            }
        }
    }
}

private fun seasonLabel(number: Int): String = if (number == 0) "Specials" else "Season $number"

@Composable
internal fun <T> onDemandRequest(vararg requestKeys: Any?, load: suspend () -> T): Result<T>? {
    val result = remember(*requestKeys) { mutableStateOf<Result<T>?>(null) }
    LaunchedEffect(*requestKeys) {
        result.value = try {
            Result.success(load())
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }
    return result.value
}

@Composable
private fun OnDemandLoading(label: String) {
    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(24.dp), color = Teal)
        Text(label, color = Muted, fontSize = 17.sp)
    }
}

@Composable
private fun OnDemandError(message: String, onRetry: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, color = Muted, fontSize = 17.sp)
        TvAction("Retry", Glyph.Refresh, onClick = onRetry)
    }
}
