package com.ondalive.app

import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import kotlinx.coroutines.flow.first

@Composable
internal fun TvPicker(
    title: String,
    items: List<String>,
    selectedIndex: Int = -1,
    player: Boolean = false,
    onDismiss: () -> Unit,
    onChoose: (Int) -> Unit,
) {
    TvDialog(title, onDismiss, player = player) {
        val first = selectedIndex.coerceAtLeast(0)
        val focus = remember { FocusRequester() }
        val listState = rememberLazyListState((first - 1).coerceAtLeast(0))
        LaunchedEffect(Unit) {
            withFrameNanos { }
            if (items.isNotEmpty()) focus.requestFocus()
        }
        LazyColumn(state = listState, modifier = Modifier.heightIn(max = 325.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(items) { index, item ->
                TvAction(item, if (index == selectedIndex) Glyph.Check else null,
                    modifier = Modifier.fillMaxWidth().then(if (index == first) Modifier.focusRequester(focus) else Modifier),
                    selected = index == selectedIndex,
                    player = player,
                    onClick = { onChoose(index) })
            }
        }
    }
}

@Composable
internal fun TvGroupPicker(
    groups: List<String>,
    choice: GroupChoice,
    onDismiss: () -> Unit,
    onChoose: (GroupChoice) -> Unit,
) {
    val selected = choice.name
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("onda-tv-groups", Context.MODE_PRIVATE) }
    var favorites by remember(preferences) {
        mutableStateOf(preferences.getStringSet("favorites", emptySet()).orEmpty())
    }
    var query by remember { mutableStateOf(choice.query) }
    val names = remember(groups) { groups.associateWith(::normalizeSearchText) }
    // Keep rows under the remote while toggling hearts. Reorder on the next search or open.
    val matches = remember(names, query) { matchingGroups(names, query, favorites) }
    TvDialog("Channel groups", onDismiss) {
        val keyboard = LocalSoftwareKeyboardController.current
        val focusManager = LocalFocusManager.current
        val initialFocus = remember { FocusRequester() }
        val searchFocus = remember { FocusRequester() }
        val (first, offset) = remember { choice.positionIn(matches) }
        val listState = rememberLazyListState(first, offset)
        val initialIndex = remember { matches.indexOf(selected).coerceAtLeast(0) }
        fun search(text: String) {
            query = text
            listState.requestScrollToItem(0)
        }
        val resultDirection = if (query.isNotBlank() && matches.isEmpty()) FocusDirection.Right else FocusDirection.Down
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvTextField("Search groups", query, ::search,
                Modifier.weight(1f).focusRequester(searchFocus).onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    if (key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                    when (key.keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> query.isNotEmpty() && focusManager.moveFocus(FocusDirection.Right)
                        KeyEvent.KEYCODE_DPAD_DOWN -> focusManager.moveFocus(resultDirection)
                        else -> false
                    }
                },
                ime = ImeAction.Search, onSubmit = {
                    keyboard?.hide()
                    focusManager.moveFocus(resultDirection)
                })
            if (query.isNotEmpty()) {
                TvAction("Clear", Glyph.Close) {
                    searchFocus.requestFocus()
                    search("")
                }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.height(262.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (matches.isEmpty()) {
                item { Text("No matching groups", color = Muted, fontSize = 17.sp) }
            }
            itemsIndexed(matches, key = { _, name -> name ?: 0 }) { index, group ->
                val focus = if (index == initialIndex) Modifier.focusRequester(initialFocus) else Modifier
                if (group == null) {
                    TvAction("All groups", if (selected == null) Glyph.Check else Glyph.Filter,
                        modifier = Modifier.fillMaxWidth().then(focus),
                        selected = selected == null, onClick = { onChoose(GroupChoice()) })
                    return@itemsIndexed
                }
                val saved = group in favorites
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvAction(group, if (group == selected) Glyph.Check else null,
                        modifier = Modifier.weight(1f).height(46.dp).then(focus), selected = group == selected,
                        onClick = { onChoose(listState.chooseGroup(group, query, index)) })
                    TvSurface(Modifier.size(46.dp), selected = saved, onClick = {
                        favorites = if (saved) favorites - group else favorites + group
                        preferences.edit { putStringSet("favorites", favorites) }
                    }) {
                        OndaIcon(if (saved) Glyph.HeartFill else Glyph.Heart,
                            if (saved) "Unfavorite group $group" else "Favorite group $group",
                            tint = if (saved) Teal else Muted, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        LaunchedEffect(Unit) {
            if (query != choice.query || initialIndex !in matches.indices) return@LaunchedEffect
            val visible = snapshotFlow { listState.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
            if (query != choice.query) return@LaunchedEffect
            if (visible.none { it.index == initialIndex }) {
                listState.scrollToItem(initialIndex)
            }
            withFrameNanos { }
            if (query == choice.query) initialFocus.requestFocus()
        }
    }
}

@Composable
internal fun TvSearchDialog(
    query: String,
    onDismiss: () -> Unit,
    title: String = "Search channels",
    fieldLabel: String = "Channel name or group",
    onSearch: (String) -> Unit,
) {
    var text by remember { mutableStateOf(query) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val submit = { keyboard?.hide(); onSearch(text) }
    TvDialog(title, onDismiss) {
        TvTextField(fieldLabel, text, { text = it }, Modifier.focusRequester(focus),
            ime = ImeAction.Search, onSubmit = submit)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvAction("Search", Glyph.Search, onClick = submit)
            if (query.isNotBlank()) TvAction("Clear search", Glyph.Close) { onSearch("") }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            focus.requestFocus()
        }
    }
}

@Composable
internal fun TvImportDialog(
    working: Boolean,
    error: String?,
    onEdit: () -> Unit,
    onImportUrl: (String, Boolean) -> Unit,
    onImportXtream: (String, String, String) -> Unit,
    onChooseFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    var xtream by remember { mutableStateOf(false) }
    var liveOnly by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val startFocus = remember { FocusRequester() }
    val canSubmit = !working && (if (xtream) server.isNotBlank() && username.isNotBlank() && password.isNotEmpty() else address.isNotBlank())
    val submit = {
        if (canSubmit) {
            keyboard?.hide()
            if (xtream) onImportXtream(server, username, password) else onImportUrl(address, liveOnly)
        }
    }

    TvDialog("Add a playlist", onDismiss, closable = !working) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvAction("M3U URL", Glyph.Link, Modifier.focusRequester(startFocus), selected = !xtream, enabled = !working) {
                    xtream = false
                    onEdit()
                }
                TvAction("Xtream Codes", Glyph.Playlist, selected = xtream, enabled = !working) {
                    xtream = true
                    onEdit()
                }
                TvAction("Choose M3U file", Glyph.File, enabled = !working, onClick = onChooseFile)
            }
            if (xtream) {
                TvTextField("Server URL", server, { server = it; onEdit() }, type = KeyboardType.Uri,
                    ime = ImeAction.Next, enabled = !working)
                TvTextField("Username", username, { username = it; onEdit() }, ime = ImeAction.Next, enabled = !working)
                TvTextField("Password", password, { password = it; onEdit() }, type = KeyboardType.Password,
                    ime = ImeAction.Go, enabled = !working, onSubmit = submit)
            } else {
                TvTextField("Playlist URL", address, { address = it; onEdit() }, type = KeyboardType.Uri,
                    ime = ImeAction.Go, enabled = !working, onSubmit = submit)
                TvAction("Live TV only", if (liveOnly) Glyph.Check else Glyph.Playlist,
                    selected = liveOnly, enabled = !working) {
                    liveOnly = !liveOnly
                    onEdit()
                }
            }
            if (error != null) Text(error, fontSize = 15.sp, color = GoldInk)
            TvAction(if (working) "Importing…" else "Import playlist", Glyph.Plus, enabled = canSubmit, onClick = submit)
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            if (!working) startFocus.requestFocus()
        }
    }
}

@Composable
private fun TvTextField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    type: KeyboardType = KeyboardType.Text,
    ime: ImeAction = ImeAction.Done,
    enabled: Boolean = true,
    onSubmit: (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value, onValueChange = onValue, modifier = modifier.fillMaxWidth(),
        textStyle = TextStyle(fontSize = 17.sp),
        label = { Text(label, fontSize = 15.sp) },
        singleLine = true, enabled = enabled,
        visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = type, imeAction = ime),
        keyboardActions = if (onSubmit == null) KeyboardActions.Default else KeyboardActions(onGo = { onSubmit() }, onSearch = { onSubmit() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Gold.copy(alpha = .12f),
            unfocusedContainerColor = Sand,
            focusedBorderColor = GoldInk,
            unfocusedBorderColor = Border,
            focusedLabelColor = Ink,
            unfocusedLabelColor = Muted,
        ),
    )
}

@Composable
internal fun TvDialog(
    title: String,
    onDismiss: () -> Unit,
    closable: Boolean = true,
    player: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Box(Modifier.imePadding().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 635.dp).fillMaxWidth()
                    .background(if (player) PlayerPanel else Panel, shape)
                    .border(1.dp, if (player) PlayerRaised else Border, shape).padding(23.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), color = if (player) PlayerInk else Ink,
                        fontSize = 27.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TvAction("Close", Glyph.Close, enabled = closable, player = player, onClick = onDismiss)
                }
                content()
            }
        }
    }
}
