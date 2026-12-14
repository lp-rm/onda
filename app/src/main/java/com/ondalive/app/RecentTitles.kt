package com.ondalive.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun RecentTitles(
    watched: List<WatchedTitle>,
    playlistId: String,
    kind: OnDemandKind,
    catalog: XtreamOnDemand,
    television: Boolean,
    onPlay: (Channel, WatchedTitle) -> Unit,
) {
    val entries = watched.filter { it.playlistId == playlistId && it.kind == kind }
    if (entries.isEmpty()) return
    var showId by rememberSaveable(playlistId, kind) { mutableStateOf<String?>(null) }
    val inset = if (television) 0.dp else 20.dp
    Column(Modifier.padding(top = if (television) 0.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Recently watched", Modifier.padding(horizontal = inset), color = Ink,
            fontSize = if (television) 18.sp else 16.sp, fontWeight = FontWeight.Bold)
        key(playlistId, kind, entries.first().title.id) {
            LazyRow(contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(entries, key = { it.title.id }) { entry ->
                    val title = entry.title
                    TvSurface(Modifier.width(if (television) 218.dp else 164.dp), onClick = {
                        if (kind == OnDemandKind.Movies) onPlay(catalog.movie(title), entry) else showId = title.id
                    }) {
                        val cover = Channel(title.id, title.name, "", "", logo = title.artwork)
                        ChannelTile(cover, if (television) Modifier.size(36.dp, 54.dp) else Modifier.size(28.dp, 42.dp))
                        Text(title.name, color = Ink, fontSize = if (television) 16.sp else 13.sp,
                            lineHeight = if (television) 21.sp else 17.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    entries.firstOrNull { it.title.id == showId }?.let { entry ->
        val dismiss = { showId = null }
        val play: (OnDemandEpisode) -> Unit = { onPlay(catalog.episode(entry.title, it), entry) }
        if (television) TvShowEpisodes(catalog, entry.title, dismiss, play)
        else PhoneShowEpisodes(catalog, entry.title, dismiss, play)
    }
}
