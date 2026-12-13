package com.ondalive.app

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties

internal fun favoritePosition(input: String, count: Int): Int? =
    input.toIntOrNull()?.takeIf { it in 1..count && input.all { digit -> digit in '0'..'9' } }

internal fun MutableList<Channel>.moveFavorite(channel: Channel, step: Int): Int? {
    val from = indexOf(channel)
    val to = from + step
    if (from < 0 || to !in indices) return null
    add(to, removeAt(from))
    return to
}

internal fun MutableList<Channel>.moveFavoritesTo(selected: Set<Channel>, position: Int) {
    val block = filter { it in selected }
    if (position !in 1..(size - block.size + 1)) return
    removeAll(selected)
    addAll(position - 1, block)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteOrderDialog(
    channels: List<Channel>,
    television: Boolean,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    val order = remember(channels) { channels.toMutableStateList() }
    val state = rememberLazyListState()
    var selected by remember(channels) { mutableStateOf(emptySet<Channel>()) }
    var positioning by remember(channels) { mutableStateOf(false) }
    val save = { onSave(order.map(Channel::id)) }
    fun moveOneStep(channel: Channel, step: Int) {
        val target = order.moveFavorite(channel, step) ?: return
        val viewport = state.layoutInfo
        val visible = viewport.visibleItemsInfo.filter {
            it.offset >= viewport.viewportStartOffset && it.offset + it.size <= viewport.viewportEndOffset
        }
        when {
            visible.isEmpty() || target < visible.first().index -> state.requestScrollToItem(target)
            target > visible.last().index -> state.requestScrollToItem(target - visible.size + 1)
        }
    }

    if (television) {
        TvDialog("Reorder favorites", onDismiss) {
            var moving by remember { mutableStateOf<String?>(null) }
            val first = remember { FocusRequester() }
            val saveFocus = remember { FocusRequester() }
            BackHandler(enabled = selected.isNotEmpty() && !positioning) { selected = emptySet() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        moving != null -> "↑ ↓ to move  ·  OK to place  ·  → Save"
                        selected.isNotEmpty() -> "${selected.size} selected  ·  ← Toggle  ·  OK to move  ·  Back to clear"
                        else -> "← Select  ·  OK to pick up  ·  → Save"
                    },
                    Modifier.weight(1f), color = Muted, fontSize = 16.sp,
                )
                TvAction("Save", Glyph.Check, Modifier.focusRequester(saveFocus).onFocusChanged {
                    if (it.isFocused) moving = null
                }, onClick = save)
            }
            LazyColumn(state = state, modifier = Modifier.height(274.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Keep focus on the numbered slot unless the remote is moving a picked-up channel.
                itemsIndexed(order) { index, channel ->
                    val picked = moving == channel.id
                    val marked = channel in selected
                    val focus = if (index == 0) first else remember { FocusRequester() }
                    if (picked) LaunchedEffect(Unit) { focus.requestFocus() }
                    TvSurface(
                        Modifier.fillMaxWidth().height(50.dp).focusRequester(focus)
                            .focusProperties { right = saveFocus }
                            .onPreviewKeyEvent { event ->
                                val key = event.nativeKeyEvent
                                if (key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                                    if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
                                        moving = null
                                        selected = if (marked) selected - channel else selected + channel
                                    }
                                    return@onPreviewKeyEvent true
                                }
                                if (!picked) return@onPreviewKeyEvent false
                                val step = when (key.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_UP -> -1
                                    KeyEvent.KEYCODE_DPAD_DOWN -> 1
                                    else -> return@onPreviewKeyEvent false
                                }
                                if (key.action == KeyEvent.ACTION_DOWN) moveOneStep(channel, step)
                                true
                            },
                        selected = picked || marked,
                        onClick = {
                            if (selected.isNotEmpty()) positioning = true
                            else moving = if (picked) null else channel.id
                        },
                    ) {
                        FavoriteLabel(index, channel, Modifier.weight(1f))
                        if (marked) OndaIcon(Glyph.Check, "Selected", Modifier.size(22.dp), Teal)
                        if (picked) Text("↑  Moving  ↓", color = GoldInk, fontWeight = FontWeight.Bold)
                    }
                }
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                if (order.isNotEmpty()) first.requestFocus()
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Panel, contentColor = Ink,
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { OndaIcon(Glyph.Close, "Cancel reordering") }
                Text("Reorder favorites", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Button(onClick = save) { Text("Save") }
            }
            Text("Tap a channel to choose its position.", Modifier.padding(horizontal = 20.dp),
                color = Muted, fontSize = 14.sp)
            LazyColumn(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), state = state) {
                itemsIndexed(order) { index, channel ->
                    Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
                        FavoriteLabel(index, channel, Modifier.weight(1f).height(52.dp)
                            .clickable(role = Role.Button, onClickLabel = "Move to position") {
                                selected = setOf(channel)
                                positioning = true
                            })
                        for (step in listOf(-1, 1)) {
                            val enabled = index + step in order.indices
                            val up = step < 0
                            IconButton(enabled = enabled, onClick = { moveOneStep(channel, step) }) {
                                OndaIcon(Glyph.Down, "Move ${channel.name} ${if (up) "up" else "down"}",
                                    Modifier.rotate(if (up) 180f else 0f), if (enabled) Teal else Border)
                            }
                        }
                    }
                }
            }
        }
    }
    if (positioning) {
        MoveToPosition(order, selected, television, onDismiss = { positioning = false }) { position ->
            order.moveFavoritesTo(selected, position)
            positioning = false
            selected = emptySet()
        }
    }
}

@Composable
private fun MoveToPosition(
    order: List<Channel>, selected: Set<Channel>, television: Boolean,
    onDismiss: () -> Unit, onMove: (Int) -> Unit,
) {
    val single = selected.singleOrNull()
    val count = order.size - selected.size + 1
    val label = if (single == null) "Starting position" else "Position"
    var input by remember { mutableStateOf("") }
    val position = favoritePosition(input, count)
    val focus = remember { FocusRequester() }
    val moveFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val submit = { if (position != null) onMove(position) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 20.dp).widthIn(max = 400.dp),
        title = { Text("Move to position") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (single == null) "${selected.size} channels will move together in list order."
                    else "${order.indexOf(single) + 1} · ${single.name}",
                    color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                OutlinedTextField(
                    value = input, onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        if (!television || key.keyCode != KeyEvent.KEYCODE_DPAD_DOWN) return@onPreviewKeyEvent false
                        if (key.action == KeyEvent.ACTION_DOWN) {
                            (if (position == null) cancelFocus else moveFocus).requestFocus()
                        }
                        true
                    },
                    label = { Text("$label (1–$count)") },
                    singleLine = true, isError = input.isNotEmpty() && position == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                focus.requestFocus()
            }
        },
        dismissButton = {
            if (television) TvAction("Cancel", modifier = Modifier.focusRequester(cancelFocus), onClick = onDismiss)
            else TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        confirmButton = {
            if (television) TvAction("Move", modifier = Modifier.focusRequester(moveFocus), enabled = position != null, onClick = submit)
            else Button(enabled = position != null, onClick = submit) { Text("Move") }
        },
    )
}

@Composable
private fun FavoriteLabel(index: Int, channel: Channel, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((index + 1).toString(), Modifier.background(Raised, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp), color = Teal, fontSize = 14.sp)
        ChannelTile(channel, Modifier.size(28.dp), compact = true)
        Text(channel.name, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
    }
}
