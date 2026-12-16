package com.ondalive.app

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

@Composable
internal fun RecentTitles(
    watched: List<WatchedTitle>,
    playlistId: String,
    kind: OnDemandKind,
    catalog: XtreamOnDemand,
    television: Boolean,
    onPlay: (Channel, WatchedTitle) -> Unit,
) {
    val records = LocalWatchHistory.current.recent(playlistId, kind)
    val pending = records.filter { it.canContinue }.take(20)
    val recent = watched.filter { it.playlistId == playlistId && it.kind == kind }
    if (recent.isEmpty() && pending.isEmpty()) return
    var showRecent by rememberSaveable(playlistId, kind) { mutableStateOf(false) }
    val continuing = pending.isNotEmpty() && (!showRecent || recent.isEmpty())
    val entries = if (continuing) pending.map { it.item } else recent
    var next by remember(playlistId, kind) { mutableStateOf<WatchedTitle?>(null) }
    var showId by rememberSaveable(playlistId, kind) { mutableStateOf<String?>(null) }
    val inset = if (television) 0.dp else 20.dp
    val compact = !television && LocalConfiguration.current.screenHeightDp < 500
    Column(Modifier.padding(top = if (television || compact) 0.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (pending.isEmpty()) {
            Text("Recently watched", Modifier.padding(horizontal = inset), color = Ink,
                fontSize = if (television) 18.sp else 16.sp, fontWeight = FontWeight.Bold)
        } else if (television) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvAction("Continue watching", selected = continuing) { showRecent = false }
                if (recent.isNotEmpty()) TvAction("Recently watched", selected = !continuing) { showRecent = true }
            }
        } else {
            Row(Modifier.padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf("Continue watching", "Recently watched").forEachIndexed { index, label ->
                    val active = continuing == (index == 0)
                    if (index == 0 || recent.isNotEmpty()) Text(label, color = if (active) Teal else Muted,
                        fontSize = if (compact) 12.sp else 14.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.selectable(active, role = Role.Tab) { showRecent = index == 1 }
                            .padding(vertical = if (compact) 4.dp else 9.dp))
                }
            }
        }
        key(playlistId, kind, continuing, entries.first().title.id) {
            LazyRow(contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(entries, key = { it.title.id }) { entry ->
                    val title = entry.title
                    val record = records.firstOrNull { it.item.title.id == title.id }
                    val episode = record?.item?.episode
                    TvSurface(Modifier.width(if (television) 232.dp else 192.dp), onClick = {
                        when {
                            kind == OnDemandKind.Movies -> onPlay(catalog.movie(title), entry)
                            !continuing || episode == null -> showId = title.id
                            record.done -> next = entry
                            else -> onPlay(catalog.episode(title, episode), entry)
                        }
                    }) {
                        val cover = Channel(title.id, title.name, "", "", logo = title.artwork)
                        ChannelTile(cover, if (television) Modifier.size(36.dp, 54.dp) else Modifier.size(28.dp, 42.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(title.name, color = Ink, fontSize = if (television) 16.sp else 13.sp,
                                lineHeight = if (television) 21.sp else 17.sp,
                                maxLines = if (record == null) 2 else 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            if (record != null) {
                                val code = episode?.let { "S${it.season} E${it.number ?: "–"} · " }.orEmpty()
                                val label = if (next == entry) "Loading…" else if (continuing && record.done) "Play next" else code + record.remaining
                                Text(label, color = Muted, fontSize = if (television) 13.sp else 11.sp,
                                    lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (!record.done) LinearProgressIndicator(progress = { record.position.toFloat() / record.duration },
                                    modifier = Modifier.fillMaxWidth(), color = Teal, trackColor = Border)
                            }
                        }
                    }
                }
            }
        }
    }
    next?.let { entry ->
        LaunchedEffect(entry) {
            val seasons = runCatching { catalog.seasons(entry.title.id) }.getOrNull()
            currentCoroutineContext().ensureActive()
            next = null
            val episode = seasons?.following(checkNotNull(entry.episode))
            if (episode == null) showId = entry.title.id
            else onPlay(catalog.episode(entry.title, episode), entry.copy(episode = seasons.selected(episode)))
        }
    }
    entries.firstOrNull { it.title.id == showId }?.let { entry ->
        val dismiss = { showId = null }
        val play: (OnDemandEpisode) -> Unit = { onPlay(catalog.episode(entry.title, it), entry.copy(episode = it)) }
        if (television) TvShowEpisodes(catalog, entry.title, dismiss, play)
        else PhoneShowEpisodes(catalog, entry.title, dismiss, play)
    }
}
