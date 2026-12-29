package com.ondalive.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class GuideTab(val label: String, val glyph: Glyph) {
    Live("Live TV", Glyph.Live),
    Football("Football", Glyph.Football),
    OnDemand("On demand", Glyph.Play),
    Search("Search", Glyph.Search),
    Favorites("Favorites", Glyph.Heart),
    Playlists("Playlists", Glyph.Playlist),
}

@Composable
fun GuideScreen(
    tab: GuideTab,
    onTab: (GuideTab) -> Unit,
    playlists: List<Playlist>,
    channels: List<Channel>,
    favorites: Set<String>,
    favoriteChannels: List<Channel>,
    onReorder: (List<String>) -> Unit,
    recent: List<String>,
    loading: Boolean,
    onTune: (Channel) -> Unit,
    onFavorite: (Channel) -> Unit,
    onImport: () -> Unit,
    onDemo: () -> Unit,
    activePlaylist: String? = null,
    activePlaylistId: String? = activePlaylist,
    onClearPlaylist: () -> Unit = {},
    schedules: Map<String, List<Programme>> = emptyMap(),
    nowMillis: Long = System.currentTimeMillis(),
    onSchedule: (Channel) -> Unit = {},
    footballContent: @Composable () -> Unit,
    onDemandContent: @Composable () -> Unit,
    playlistContent: @Composable () -> Unit,
) {
    var groupChoice by rememberSaveable(activePlaylistId) { mutableStateOf(GroupChoice()) }
    var query by rememberSaveable(activePlaylistId, groupChoice.name) { mutableStateOf("") }
    val tabState = rememberSaveableStateHolder()
    var reordering by remember(tab) { mutableStateOf(false) }
    val numberById = remember(channels) {
        channels.mapIndexed { index, channel -> channel.id to index + 1 }.toMap()
    }
    val recentlyWatched = remember(channels, recent) {
        val byId = channels.associateBy { it.id }
        recent.distinct().mapNotNull { byId[it] }.take(8)
    }
    val groupNames = remember(channels) {
        channels.map { it.group }.filter { it.isNotBlank() }.distinct()
    }
    val selectedGroup = groupChoice.name?.takeIf { it in groupNames }
    val searchTerm = query.trim()
    val searchTerms = remember(searchTerm) { channelSearchTerms(searchTerm) }
    val channelSearch = remember(channels) { ChannelSearch(channels) }
    val lineup = remember(channels, selectedGroup) {
        if (selectedGroup == null) channels else channels.filter { it.group == selectedGroup }
    }
    val visible = remember(tab, channels, lineup, searchTerm, favoriteChannels, numberById, channelSearch) {
        when (tab) {
            GuideTab.Live -> lineup
            GuideTab.Search -> {
                val number = searchTerm.toIntOrNull()
                if (searchTerms.isEmpty()) lineup else lineup.filter { channel ->
                    (number != null && numberById[channel.id] == number) || channelSearch.matches(channel, searchTerms)
                }
            }
            GuideTab.Favorites -> favoriteChannels
            GuideTab.Playlists, GuideTab.OnDemand, GuideTab.Football -> emptyList()
        }
    }

    Column(
        Modifier.fillMaxSize().background(Sand).windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        GuideHeader(onImport, onCloseSearch = if (tab == GuideTab.Search) ({ onTab(GuideTab.Live) }) else null)
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Teal, trackColor = Raised)
        }
        Column(Modifier.weight(1f)) {
            if (tab == GuideTab.Search) {
                SearchBox(query, channels.isNotEmpty(), selectedGroup?.let { "Search in $it" } ?: "Channel, group or number") { query = it }
            }
            tabState.SaveableStateProvider(tab.name) {
                if (tab == GuideTab.Football) {
                    footballContent()
                } else if (tab == GuideTab.OnDemand) {
                    onDemandContent()
                } else if (tab == GuideTab.Playlists) {
                    playlistContent()
                } else {
                    val listState = key(if (tab == GuideTab.Live) activePlaylistId else null) {
                        rememberLazyListState()
                    }
                    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                        when (tab) {
                            GuideTab.Live -> {
                                item(key = "hero") {
                                    val featured = recentlyWatched.firstOrNull() ?: channels.firstOrNull()
                                    val current = featured?.let { schedules[it.id]?.currentProgramme(nowMillis) }
                                    GuideHero(featured, recentlyWatched.isNotEmpty(), current) {
                                        if (featured == null) onImport() else onTune(featured)
                                    }
                                }
                                if (channels.isEmpty() && playlists.none { it.id == "onda-demo" } && !loading) {
                                    item(key = "demo") { DemoCard(onDemo) }
                                }
                                if (activePlaylist != null) {
                                    item(key = "playlist-scope") { ActivePlaylist(activePlaylist, onClearPlaylist) }
                                }
                                if (recentlyWatched.isNotEmpty()) {
                                    item(key = "recent") { RecentChannels(recentlyWatched, onTune) }
                                }
                                if (channels.isNotEmpty()) {
                                    item(key = "lineup-title") { GuideTitle("Channels", visible.size) }
                                    item(key = "groups") {
                                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 5.dp),
                                            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                            if (groupNames.size > 1) {
                                                GroupPicker(groupNames, if (selectedGroup == null) GroupChoice() else groupChoice,
                                                    Modifier.weight(1f)) { groupChoice = it }
                                            }
                                            val shape = RoundedCornerShape(15.dp)
                                            Row(
                                                Modifier.heightIn(min = 48.dp).clip(shape).background(Raised)
                                                    .clickable(role = Role.Button) { onTab(GuideTab.Search) }
                                                    .padding(horizontal = 15.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                OndaIcon(Glyph.Search, modifier = Modifier.size(18.dp), tint = Teal)
                                                Text("Search", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                            GuideTab.Search -> {
                                item(key = "search-title") {
                                    GuideTitle(if (searchTerms.isEmpty()) selectedGroup ?: "All channels" else "Results", visible.size)
                                }
                                if (visible.isEmpty()) {
                                    item(key = "search-empty") {
                                        if (channels.isEmpty()) {
                                            GuideEmpty(Glyph.Search, "No channels yet", "Add a playlist to search its channels.")
                                        } else {
                                            GuideEmpty(Glyph.Search, "No matches", "Try a channel name, category or number.")
                                        }
                                    }
                                }
                            }
                            GuideTab.Favorites -> {
                                item(key = "saved-title") {
                                    GuideTitle("Favorites", visible.size, if (visible.size > 1) ({ reordering = true }) else null)
                                }
                                if (visible.isEmpty()) {
                                    item(key = "saved-empty") {
                                        GuideEmpty(Glyph.Heart, "No saved channels", "Tap the heart next to a channel to save it here.")
                                    }
                                }
                            }
                            GuideTab.Playlists, GuideTab.OnDemand, GuideTab.Football -> Unit
                        }
                        items(visible, key = { "channel:" + it.id }) { channel ->
                            val programmes = schedules[channel.id].orEmpty()
                            val current = programmes.currentProgramme(nowMillis)
                            ChannelRow(
                                channel = channel,
                                number = numberById.getValue(channel.id),
                                isFavorite = channel.id in favorites,
                                current = current,
                                next = if (current == null) programmes.nextProgramme(nowMillis) else null,
                                nowMillis = nowMillis,
                                onTune = { onTune(channel) },
                                onFavorite = { onFavorite(channel) },
                                onSchedule = if (programmes.isEmpty()) null else { { onSchedule(channel) } },
                            )
                        }
                    }
                }
            }
        }
        GuideNavigation(tab, onTab)
    }
    if (reordering) {
        FavoriteOrderDialog(visible, television = false, onDismiss = { reordering = false }) {
            onReorder(it)
            reordering = false
        }
    }
}

@Composable
private fun GuideHeader(onImport: () -> Unit, onCloseSearch: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(start = 20.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onCloseSearch != null) {
            IconButton(onClick = onCloseSearch) { OndaIcon(Glyph.Back, "Back to Live TV", tint = Ink) }
        } else {
            Box(
                Modifier.size(31.dp).clip(RoundedCornerShape(10.dp)).background(Teal),
                contentAlignment = Alignment.Center,
            ) {
                OndaIcon(Glyph.Brand, modifier = Modifier.size(21.dp), tint = OnTeal)
            }
        }
        Text(
            if (onCloseSearch != null) "Search" else "onda", Modifier.padding(start = 8.dp, bottom = 3.dp).weight(1f),
            color = Ink, fontSize = 32.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.7).sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val night = IsNightMode
        GuideHeaderAction(
            if (night) Glyph.Sun else Glyph.Moon,
            if (night) "Switch to light mode" else "Switch to night mode",
            ToggleNightMode,
        )
        GuideHeaderAction(Glyph.Plus, "Add playlist", onImport)
    }
}

@Composable
private fun GuideHeaderAction(glyph: Glyph, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(Raised).border(1.dp, Border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            OndaIcon(glyph, description, Modifier.size(19.dp), Teal)
        }
    }
}

@Composable
private fun GuideHero(featured: Channel?, isRecent: Boolean, current: Programme?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(23.dp)
    BoxWithConstraints(
        Modifier.padding(horizontal = 20.dp).padding(top = 5.dp, bottom = 6.dp)
            .fillMaxWidth().clip(shape).background(Panel).border(1.dp, Border, shape),
    ) {
        val artHeight = if (featured == null) (maxWidth * .47f).coerceIn(116.dp, 182.dp)
            else (maxWidth * .32f).coerceIn(96.dp, 138.dp)
        Column {
            Box(Modifier.fillMaxWidth().height(artHeight)) {
                Image(
                    painterResource(R.drawable.onda_hero), null, Modifier.matchParentSize(),
                    alignment = Alignment.Center, contentScale = ContentScale.Crop,
                    alpha = if (IsNightMode) .48f else 1f,
                )
                Box(Modifier.matchParentSize().background(
                    Brush.verticalGradient(0f to Color.Transparent, .73f to Color.Transparent, 1f to Panel),
                ))
            }
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 18.dp)) {
                if (featured != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(GoldInk, CircleShape))
                        Text(
                            if (isRecent) "Last watched" else "From your lineup",
                            Modifier.padding(start = 7.dp), color = Teal, fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Text(
                    featured?.name ?: "Live TV",
                    Modifier.padding(top = 3.dp).semantics { heading() },
                    color = Ink, fontSize = if (featured == null) 48.sp else 33.sp,
                    lineHeight = if (featured == null) 49.sp else 34.sp, fontWeight = FontWeight.Black,
                    letterSpacing = (-1.25).sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                val detail = if (featured == null) "Import an M3U playlist to start watching." else current?.title ?: featured.group
                if (detail.isNotBlank()) {
                    Text(
                        detail, Modifier.padding(top = 3.dp), color = Muted,
                        fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp)).background(Gold)
                        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OndaIcon(if (featured == null) Glyph.Plus else Glyph.Play, modifier = Modifier.size(17.dp), tint = OnGold)
                    Text(
                        if (featured == null) "Add playlist" else "Watch channel",
                        color = OnGold, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun DemoCard(onDemo: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 12.dp).fillMaxWidth().clip(shape)
            .background(Panel).border(1.dp, Border, shape).clickable(role = Role.Button, onClick = onDemo)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(43.dp).clip(RoundedCornerShape(13.dp)).background(Raised),
            contentAlignment = Alignment.Center,
        ) {
            OndaIcon(Glyph.Radio, modifier = Modifier.size(22.dp), tint = Teal)
        }
        Column(Modifier.weight(1f)) {
            Text("Try the demo", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("Explore a sample lineup", color = Muted, fontSize = 13.sp)
        }
        OndaIcon(Glyph.ChevronRight, modifier = Modifier.size(18.dp), tint = Muted)
    }
}

@Composable
private fun ActivePlaylist(name: String, onClear: () -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 4.dp).fillMaxWidth()
            .clip(shape).background(Raised).border(1.dp, Border, shape).padding(start = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OndaIcon(Glyph.Playlist, modifier = Modifier.size(18.dp), tint = Teal)
        Text(
            name, Modifier.weight(1f).padding(vertical = 6.dp),
            color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClear),
            contentAlignment = Alignment.Center,
        ) {
            OndaIcon(Glyph.Close, "Show channels from all playlists", Modifier.size(17.dp), Muted)
        }
    }
}

@Composable
private fun GuideTitle(title: String, count: Int? = null, onReorder: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 15.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title, Modifier.semantics { heading() },
                color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.55).sp,
            )
            if (onReorder != null) Text("$count channels", color = Muted, fontSize = 12.sp)
        }
        if (onReorder != null) {
            Text("Reorder", Modifier.clip(RoundedCornerShape(14.dp)).background(Raised)
                .clickable(role = Role.Button, onClick = onReorder).padding(horizontal = 16.dp, vertical = 13.dp),
                color = Teal, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        } else if (count != null && count > 0) {
            Text(if (count == 1) "1 channel" else "$count channels", color = Muted, fontSize = 12.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupPicker(
    groups: List<String>,
    choice: GroupChoice,
    modifier: Modifier = Modifier,
    onSelect: (GroupChoice) -> Unit,
) {
    val selected = choice.name
    var open by rememberSaveable { mutableStateOf(false) }
    val shape = RoundedCornerShape(15.dp)
    Row(
        modifier.heightIn(min = 48.dp).clip(shape).background(if (selected == null) Panel else Raised)
            .border(1.dp, if (selected == null) Border else Teal, shape)
            .clickable(role = Role.Button) { open = true }.padding(horizontal = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OndaIcon(Glyph.Filter, modifier = Modifier.size(18.dp), tint = Teal)
        Text(selected ?: "All groups", Modifier.weight(1f), color = Ink, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        OndaIcon(Glyph.Down, modifier = Modifier.size(16.dp), tint = Muted)
    }
    if (!open) return

    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("onda-tv-groups", Context.MODE_PRIVATE) }
    var favorites by remember(preferences) {
        mutableStateOf(preferences.getStringSet("favorites", emptySet()).orEmpty())
    }
    var query by rememberSaveable { mutableStateOf(choice.query) }
    val names = remember(groups) { groups.sortedWith(String.CASE_INSENSITIVE_ORDER).associateWith(::normalizeSearchText) }
    // Keep the list still while hearts are tapped. Reorder on the next search or open.
    val matches = remember(names, query) { matchingGroups(names, query, favorites) }
    ModalBottomSheet(
        onDismissRequest = { open = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        containerColor = Panel,
        contentColor = Ink,
        scrimColor = Color.Black.copy(alpha = .68f),
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.83f)) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Channel groups", Modifier.weight(1f).semantics { heading() }, color = Ink,
                    fontSize = 27.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.7).sp)
                IconButton(onClick = { open = false }) { OndaIcon(Glyph.Close, "Close groups") }
            }
            val (first, offset) = remember { choice.positionIn(matches) }
            val listState = rememberLazyListState(first, offset)
            SearchBox(query, autoFocus = false, placeholder = "Search groups") {
                query = it
                listState.requestScrollToItem(0)
            }
            LazyColumn(
                Modifier.fillMaxSize().selectableGroup(), state = listState,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (matches.isEmpty()) item {
                    Text("No matching groups", Modifier.padding(vertical = 12.dp), color = Muted, fontSize = 15.sp)
                }
                itemsIndexed(matches, key = { _, name -> name.orEmpty() }) { index, group ->
                    val active = group == selected
                    Row(
                        Modifier.fillMaxWidth().clip(shape).background(if (active) Raised else Panel),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.weight(1f).heightIn(min = 52.dp).selectable(selected = active, role = Role.RadioButton) {
                                open = false
                                onSelect(listState.chooseGroup(group, query, index))
                            }.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(group ?: "All groups", Modifier.weight(1f), color = if (active) Teal else Ink,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, fontSize = 15.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (active) OndaIcon(Glyph.Check, modifier = Modifier.size(18.dp), tint = Teal)
                        }
                        if (group != null) {
                            val saved = group in favorites
                            IconButton(onClick = {
                                favorites = if (saved) favorites - group else favorites + group
                                preferences.edit { putStringSet("favorites", favorites) }
                            }) {
                                OndaIcon(if (saved) Glyph.HeartFill else Glyph.Heart,
                                    if (saved) "Unfavorite group $group" else "Favorite group $group",
                                    Modifier.size(20.dp), if (saved) GoldInk else Muted)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentChannels(channels: List<Channel>, onTune: (Channel) -> Unit) {
    GuideTitle("Recently watched")
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(channels, key = { it.id }) { channel ->
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.width(152.dp).heightIn(min = 57.dp).clip(shape).background(Panel)
                    .border(1.dp, Border, shape).clickable(role = Role.Button) { onTune(channel) }
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChannelTile(channel, Modifier.size(34.dp), compact = true)
                Text(
                    channel.name, Modifier.weight(1f), color = Ink, fontSize = 12.sp, lineHeight = 15.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun ChannelRow(
    channel: Channel,
    number: Int,
    isFavorite: Boolean,
    current: Programme?,
    next: Programme?,
    nowMillis: Long,
    onTune: () -> Unit,
    onFavorite: () -> Unit,
    onSchedule: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 3.dp).fillMaxWidth().heightIn(min = 65.dp)
            .clip(shape).background(Panel).border(1.dp, Border, shape).clickable(role = Role.Button, onClick = onTune)
            .padding(start = 10.dp, end = 5.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            number.toString().padStart(2, '0'), Modifier.widthIn(min = 26.dp).padding(end = 4.dp),
            color = Muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1,
        )
        ChannelTile(channel, Modifier.size(44.dp))
        Column(Modifier.padding(start = 11.dp).weight(1f)) {
            Text(
                channel.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val detail = when {
                current != null -> current.title
                next != null -> "Next · " + next.title
                else -> channel.group
            }
            if (detail.isNotBlank()) {
                val prefix = if (channel.sources.isEmpty()) "" else channel.qualitySummary + "  ·  "
                Text(prefix + detail, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (current != null) {
                ProgrammeProgress(current, nowMillis, Modifier.padding(top = 5.dp))
            }
        }
        if (onSchedule != null) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onSchedule),
                contentAlignment = Alignment.Center,
            ) {
                OndaIcon(Glyph.Clock, "Program guide for " + channel.name, Modifier.size(19.dp), Muted)
            }
        }
        Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onFavorite),
            contentAlignment = Alignment.Center,
        ) {
            OndaIcon(
                if (isFavorite) Glyph.HeartFill else Glyph.Heart,
                description = if (isFavorite) "Remove from favorites" else "Save to favorites",
                modifier = Modifier.size(20.dp), tint = if (isFavorite) GoldInk else Muted,
            )
        }
    }
}

@Composable
internal fun ProgrammeProgress(programme: Programme, nowMillis: Long, modifier: Modifier = Modifier) {
    val fraction = ((nowMillis - programme.startMillis).toDouble() /
        (programme.endMillis - programme.startMillis).coerceAtLeast(1)).coerceIn(0.0, 1.0).toFloat()
    Box(
        modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Border).progressSemantics(fraction),
    ) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Teal))
    }
}

private val lightLogoColors = listOf(
    DayColors.primary, DayColors.secondary, Color(0xFF52664B), Color(0xFF486A74), Color(0xFF89583C),
)
private val darkLogoColors = listOf(
    Color(0xFFA5D3C0), Gold, Color(0xFFC8D7AA), Color(0xFFA3CDD4), Color(0xFFF4BE95),
)
private val logoCache = LruCache<String, Bitmap>(64)

@Composable
internal fun ChannelTile(channel: Channel, modifier: Modifier, compact: Boolean = false, light: Boolean = true) {
    val colors = if (light && !IsNightMode) lightLogoColors else darkLogoColors
    val tint = colors[(channel.name.hashCode() and Int.MAX_VALUE) % colors.size]
    val initials = remember(channel.name) {
        channel.name.split(' ', '-', '_').asSequence().filter { it.isNotBlank() }
            .take(2).map { it.first().uppercaseChar() }.joinToString("").ifBlank { "•" }
    }
    val logo = rememberLogo(channel.logo)
    val shape = RoundedCornerShape(if (compact) 9.dp else 11.dp)
    Box(
        modifier.clip(shape).background(tint.copy(alpha = .12f)).border(1.dp, tint.copy(alpha = .18f), shape),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = logo
        if (bitmap == null) {
            Text(initials, color = tint, fontSize = if (compact) 12.sp else 15.sp, fontWeight = FontWeight.Black)
        } else {
            Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize().padding(5.dp), contentScale = ContentScale.Fit)
        }
    }
}

@Composable
internal fun rememberLogo(address: String?): Bitmap? {
    if (address == null) return null
    return key(address) {
        produceState(logoCache.get(address)) {
            if (value == null) {
                value = withContext(Dispatchers.IO) { downloadLogo(address) }?.also { logoCache.put(address, it) }
            }
        }.value
    }
}

private fun downloadLogo(address: String): Bitmap? {
    val url = webUri(address)?.toURL() ?: return null
    return try {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_500
            val image = connection.inputStream.use { input ->
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var read = input.read(buffer)
                while (read > 0) {
                    if (bytes.size() + read > 2 * 1024 * 1024) return null
                    bytes.write(buffer, 0, read)
                    read = input.read(buffer)
                }
                bytes.toByteArray()
            }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(image, 0, image.size, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 160) {
                options.inSampleSize *= 2
            }
            BitmapFactory.decodeByteArray(image, 0, image.size, options)
        } finally {
            connection.disconnect()
        }
    } catch (_: IOException) {
        null
    }
}

@Composable
internal fun SearchBox(
    query: String,
    autoFocus: Boolean,
    placeholder: String = "Channel, group or number",
    onQuery: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val shape = RoundedCornerShape(15.dp)
    BasicTextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp).fillMaxWidth().focusRequester(focusRequester),
        singleLine = true,
        textStyle = TextStyle(color = Ink, fontSize = 15.sp),
        cursorBrush = SolidColor(Teal),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).background(Panel)
                    .border(1.dp, Border, shape).padding(start = 14.dp, end = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OndaIcon(Glyph.Search, modifier = Modifier.size(19.dp), tint = Teal)
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(placeholder, color = Muted, fontSize = 15.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
                if (query.isNotEmpty()) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onQuery("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        OndaIcon(Glyph.Close, "Clear search", Modifier.size(18.dp), Muted)
                    }
                }
            }
        },
    )
    LaunchedEffect(focusRequester) {
        if (autoFocus && query.isEmpty()) focusRequester.requestFocus()
    }
}

@Composable
private fun GuideEmpty(icon: Glyph, title: String, description: String) {
    val shape = RoundedCornerShape(17.dp)
    Column(
        Modifier.padding(horizontal = 20.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
            .background(Panel).border(1.dp, Border, shape).padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OndaIcon(icon, modifier = Modifier.size(22.dp), tint = Teal)
        Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(description, color = Muted, fontSize = 14.sp)
    }
}

@Composable
private fun GuideNavigation(tab: GuideTab, onTab: (GuideTab) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Sand)) {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(Border))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            GuideTab.entries.filterNot { it == GuideTab.Search }.forEach { destination ->
                val active = tab == destination || (tab == GuideTab.Search && destination == GuideTab.Live)
                Column(
                    Modifier.weight(1f).heightIn(min = 57.dp).clip(RoundedCornerShape(14.dp))
                        .selectable(selected = active, onClick = { onTab(destination) }, role = Role.Tab),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier.size(width = 51.dp, height = 27.dp)
                            .background(if (active) Raised else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        OndaIcon(destination.glyph, modifier = Modifier.size(19.dp), tint = if (active) Teal else Muted)
                    }
                    Text(
                        destination.label, Modifier.padding(top = 1.dp), color = if (active) Ink else Muted,
                        fontSize = 11.sp, lineHeight = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}
