package com.ondalive.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Document
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class FootballFilter { All, Live, Portugal }

@Composable
internal fun FootballScreen(
    channels: List<Channel>,
    nowMillis: Long,
    active: Boolean,
    television: Boolean,
    onTune: (Channel, List<Channel>) -> Unit,
    fetch: (String) -> Document = ::whichChannel,
    loadGuide: () -> Map<FixtureKey, Set<String>> = ::loadPortugalBroadcasts,
    loadCrests: (LocalDate) -> Map<FixtureKey, Pair<String, String>> = ::footballCrests,
) {
    val day = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDate()
    var matches by remember(day) { mutableStateOf<List<FootballMatch>?>(null) }
    var selected by rememberSaveable(day) { mutableStateOf<String?>(null) }
    var filter by rememberSaveable(day) { mutableStateOf(FootballFilter.All) }
    var failed by remember(day) { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }

    val badges by produceState(emptyMap<FixtureKey, Pair<String, String>>(), day, refresh) {
        value = withContext(Dispatchers.IO) { loadCrests(day) }
    }
    val guide by produceState<Map<FixtureKey, Set<String>>?>(null, day, nowMillis / 900_000, refresh) {
        value = try {
            withContext(Dispatchers.IO) { loadGuide() }
        } catch (_: IOException) { emptyMap() }
    }
    LaunchedEffect(day, active, nowMillis / 60_000, refresh) {
        if (!active) return@LaunchedEffect
        try {
            matches = withContext(Dispatchers.IO) { footballDay(day.toString(), fetch) }
            failed = false
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            failed = true
        }
    }

    val games = matches.orEmpty()
    val groups = remember(games, filter) {
        when (filter) {
            FootballFilter.All -> games
            FootballFilter.Live -> games.filter { it.live }
            FootballFilter.Portugal -> games.filter { it.portugal }
        }.groupBy { it.competition }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = if (television) 0.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Football", color = Ink, fontWeight = FontWeight.Bold,
                    fontSize = if (television) 30.sp else 25.sp, letterSpacing = (-1).sp)
                Text(if (failed) "Couldn’t update matches" else "Today · ${day.format(DateTimeFormatter.ofPattern("EEE d MMM"))}",
                    color = if (failed) GoldInk else Muted, fontSize = 14.sp)
            }
            if (television) MatchFilters(games, filter) { filter = it }
            if (matches == null && !failed) {
                CircularProgressIndicator(Modifier.size(26.dp), color = Teal)
            } else {
                TvSurface(onClick = { failed = false; refresh++ }) {
                    OndaIcon(Glyph.Refresh, if (failed) "Retry" else "Refresh", Modifier.size(20.dp), Teal)
                }
            }
        }
        if (!television) MatchFilters(games, filter) { filter = it }
        if (matches == null) return@Column
        if (groups.isEmpty()) Text(when (filter) {
            FootballFilter.All -> "No football matches listed for today."
            FootballFilter.Live -> "No matches are live right now."
            FootballFilter.Portugal -> "No Portuguese fixtures today."
        }, color = Muted)
        key(filter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val gap = if (television) 10.dp else 8.dp
                val height = if (television) ((maxHeight - 48.dp - gap * 3) / 2).coerceIn(148.dp, 205.dp) else 144.dp
                val columns = if (television && maxWidth >= 600.dp) 3 else if (maxWidth >= 312.dp) 2 else 1
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (columns == 3) 6 else columns),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalArrangement = Arrangement.spacedBy(gap),
                    contentPadding = PaddingValues(bottom = gap),
                ) {
                    for ((competition, matches) in groups) {
                        item(key = "league/$competition", span = { GridItemSpan(maxLineSpan) }) {
                            LeagueHeading(matches.first().league)
                        }
                        val perRow = minOf(matches.size, columns)
                        items(matches, key = FootballMatch::path, span = { GridItemSpan(maxLineSpan / perRow) }) { match ->
                            val confirmed = guide?.get(match.fixture).orEmpty()
                            val station = match.portugalTv.firstOrNull { confirmed.isEmpty() || footballStationKey(it) in confirmed }
                            MatchCard(match, badges.crestsFor(match.fixture), station, height, television) { selected = match.path }
                        }
                    }
                }
            }
        }
    }
    games.find { it.path == selected }?.let { match ->
        MatchChannels(match, badges.crestsFor(match.fixture), guide?.let { it[match.fixture].orEmpty() }, channels,
            television, fetch, onDismiss = { selected = null }, onTune = onTune)
    }
}

@Composable
private fun LeagueHeading(league: String) {
    Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(league.substringAfter(": "), Modifier.widthIn(max = 235.dp), color = Ink, fontSize = 17.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f).height(1.dp).background(Border))
        Text(league.substringBefore(": ", ""), color = Muted, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun MatchFilters(games: List<FootballMatch>, current: FootballFilter, choose: (FootballFilter) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        for (filter in FootballFilter.entries) {
            val count = when (filter) {
                FootballFilter.All -> games.size
                FootballFilter.Live -> games.count { it.live }
                FootballFilter.Portugal -> games.count { it.portugal }
            }
            val selected = filter == current
            var focused by remember { mutableStateOf(false) }
            val tint = when { focused -> OnGold; selected -> OnTeal; else -> Muted }
            Row(Modifier.onFocusChanged { focused = it.isFocused }.clip(CircleShape)
                .background(when { focused -> Gold; selected -> Teal; else -> Color.Transparent })
                .selectable(selected, role = Role.Tab) { choose(filter) }
                .padding(horizontal = 13.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (filter == FootballFilter.Live && count > 0) {
                    Box(Modifier.size(7.dp).background(Color(0xFFE55142), CircleShape))
                }
                Text(filter.name, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(count.toString(), color = tint, fontSize = 13.sp)
            }
        }
    }
}

private val pitch = Brush.linearGradient(listOf(Color(0xFF1E6253), PlayerPanel))

@Composable
private fun FootballTile(modifier: Modifier, onClick: () -> Unit, content: @Composable (Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(15.dp)
    Box(modifier.onFocusChanged { focused = it.isFocused }
        .clip(shape).then(if (focused) Modifier.background(pitch) else Modifier.background(Panel))
        .border(if (focused) 3.dp else 1.dp, if (focused) Gold else Border, shape)
        .clickable(role = Role.Button, onClick = onClick)) {
        content(focused)
    }
}

@Composable
private fun MatchCard(
    match: FootballMatch,
    crests: Pair<String, String>?,
    station: String?,
    height: Dp,
    television: Boolean,
    onClick: () -> Unit,
) = FootballTile(Modifier.height(height).semantics { contentDescription = match.name }, onClick) { focused ->
    val title = if (focused) PlayerInk else Ink
    val accent = if (focused) Gold else Teal
    val detail = if (focused) PlayerMuted else Muted
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val size = if (television) 48.dp else 34.dp
            val font = if (television) 14 else 12
            Column(Modifier.widthIn(max = 354.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                        Box(Modifier.offset(x = (-6).dp)) { ClubBadge(match.home, crests?.first, size, focused) }
                        Box(Modifier.offset(x = 6.dp)) { ClubBadge(match.away, crests?.second, size, focused) }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (match.live) {
                            Text("LIVE", Modifier.background(Color(0xFFBD352C), CircleShape)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                        val score = match.finished && match.status.isNotBlank()
                        Text(if (score) match.status else match.time, color = if (match.live) detail else title,
                            fontWeight = FontWeight.Bold, fontSize = if (match.live) 12.sp else (font + 3).sp)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp).height((font * 2 + 8).dp)) {
                    for (name in listOf(match.home, match.away)) {
                        Text(name, Modifier.weight(1f).padding(horizontal = 4.dp), textAlign = TextAlign.Center,
                            color = title, fontWeight = FontWeight.SemiBold, fontSize = font.sp, lineHeight = (font + 2).sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(if (focused) Color.Black.copy(alpha = .14f) else Teal.copy(alpha = .055f))
            .height(if (television) 38.dp else 34.dp).padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val label = when {
                match.finished -> "Full time"
                !match.live && match.status.isNotBlank() -> match.status
                !match.hasListing -> "No TV listing"
                station != null -> when (val key = footballStationKey(station)) {
                    "btv" -> "BTV"
                    else -> if (key.startsWith("sporttv")) "Sport TV " + key.removePrefix("sporttv") else station
                }
                else -> "Channels"
            }
            val color = if (match.hasListing) accent else detail
            if (match.hasListing) OndaIcon(Glyph.Live, modifier = Modifier.size(17.dp), tint = color)
            Text(label, Modifier.weight(1f), color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (match.hasListing) OndaIcon(Glyph.ChevronRight, tint = color, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun ClubBadge(team: String, url: String?, size: Dp, dark: Boolean) {
    val logo = rememberLogo(url)
    if (logo != null) {
        val backdrop = if (dark || IsNightMode) Modifier.background(Color.White, CircleShape).padding(5.dp) else Modifier
        Image(logo.asImageBitmap(), null, Modifier.size(size).then(backdrop))
    } else {
        val initials = team.split(' ').take(2).joinToString("") { it.take(1) }.uppercase()
        Box(Modifier.size(size).background(if (dark) PlayerRaised else Raised, CircleShape),
            contentAlignment = Alignment.Center) {
            Text(initials, color = if (dark) PlayerInk else Teal, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}

private val FootballMatch.resultLabel: String
    get() = when {
        finished -> if (status.isBlank()) "Finished" else "Finished · $status"
        live -> "Live now"
        status.isBlank() -> "Kickoff · $time"
        else -> status
    }

@Composable
private fun MatchChannels(
    match: FootballMatch,
    crests: Pair<String, String>?,
    guide: Set<String>?,
    channels: List<Channel>,
    television: Boolean,
    fetch: (String) -> Document,
    onDismiss: () -> Unit,
    onTune: (Channel, List<Channel>) -> Unit,
) {
    var retry by remember { mutableIntStateOf(0) }
    val result by produceState<Result<List<Channel>>?>(null, match.path, match.hasListing, guide, channels, retry) {
        value = null
        if (channels.isEmpty() || !match.hasListing || guide == null) return@produceState
        value = try {
            val stations = withContext(Dispatchers.IO) { footballStations(fetch(match.path), guide) }
            Result.success(withContext(Dispatchers.Default) { footballChannels(channels, stations, match.competition) })
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }
    val lineup = result?.getOrNull().orEmpty()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(16.dp).widthIn(max = 630.dp).fillMaxWidth()
            .clip(RoundedCornerShape(22.dp)).background(Panel)) {
            Row(Modifier.fillMaxWidth().background(pitch).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (television) {
                    ClubBadge(match.home, crests?.first, 46.dp, dark = true)
                    ClubBadge(match.away, crests?.second, 46.dp, dark = true)
                }
                Column(Modifier.weight(1f)) {
                    Text(match.name, color = PlayerInk, fontWeight = FontWeight.Bold,
                        fontSize = if (television) 22.sp else 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(match.league.substringAfter(": ") + "   ·   " + match.resultLabel,
                        color = PlayerMuted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TvSurface(player = true, onClick = onDismiss) {
                    OndaIcon(Glyph.Close, "Close", Modifier.size(20.dp), PlayerInk)
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!match.hasListing) {
                    Text("No broadcaster listed for this match yet.", color = Muted)
                } else if (channels.isEmpty()) {
                    Text("Add a playlist to find channels for this match.", color = Muted)
                } else if (result == null) {
                    CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).size(28.dp), color = Teal)
                } else if (result?.isFailure == true) {
                    Text("Couldn’t load the broadcasters.", color = Muted)
                    TvAction("Retry", Glyph.Refresh) { retry++ }
                } else if (lineup.isEmpty()) {
                    Text("No matching channels in your playlist.", color = Muted)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (lineup.size == 1) "1 channel" else "${lineup.size} channels", Modifier.weight(1f),
                            color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        if (television && lineup.size > 1) {
                            Text("CH+ / CH−  to switch during playback", color = Muted, fontSize = 13.sp)
                        }
                    }
                    if (!television && lineup.size > 1) {
                        Text("Use Previous and Next in the player to switch channels.", color = Muted, fontSize = 13.sp)
                    }
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        if (television) {
                            withFrameNanos { }
                            focus.requestFocus()
                        }
                    }
                    LazyVerticalGrid(columns = GridCells.Adaptive(238.dp), modifier = Modifier.heightIn(max = 296.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(lineup, key = { _, channel -> channel.id }) { index, channel ->
                            ChannelChoice(channel, if (index == 0) Modifier.focusRequester(focus) else Modifier) {
                                onTune(channel, lineup)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelChoice(channel: Channel, modifier: Modifier, onClick: () -> Unit) {
    val (title, detail, quality) = remember(channel) { channel.footballLabel() }
    FootballTile(modifier.height(68.dp), onClick) { focused ->
        val tint = if (focused) Gold else Teal
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (channel.logo != null) ChannelTile(channel.copy(name = title), Modifier.size(34.dp), compact = true)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, Modifier.weight(1f, fill = false), color = if (focused) PlayerInk else Ink,
                        fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (quality.isNotEmpty()) {
                        Text(quality, Modifier.background(tint.copy(alpha = .14f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 5.dp, vertical = 2.dp), color = tint,
                            fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(detail, color = if (focused) PlayerMuted else Muted, fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            OndaIcon(Glyph.Play, tint = tint, modifier = Modifier.size(18.dp))
        }
    }
}
