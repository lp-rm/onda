package com.ondalive.app

import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun MutableList<Channel>.moveFavorite(channel: Channel, step: Int): Int? {
    val from = indexOf(channel)
    val to = from + step
    if (from < 0 || to !in indices) return null
    add(to, removeAt(from))
    return to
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
    val save = { onSave(order.map(Channel::id)) }
    fun move(channel: Channel, step: Int) {
        val target = order.moveFavorite(channel, step) ?: return
        val viewport = state.layoutInfo
        val visible = viewport.visibleItemsInfo.filter {
            it.offset >= viewport.viewportStartOffset && it.offset + it.size <= viewport.viewportEndOffset
        }
        // Anchor the viewport by position so moving the first visible channel doesn't scroll the list with it.
        when {
            visible.isEmpty() || target < visible.first().index -> state.requestScrollToItem(target)
            target > visible.last().index -> state.requestScrollToItem(target - visible.size + 1)
            else -> state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }
    }

    if (television) {
        TvDialog("Reorder favorites", onDismiss) {
            var moving by remember { mutableStateOf<String?>(null) }
            val first = remember { FocusRequester() }
            val saveFocus = remember { FocusRequester() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (moving == null) "OK to pick up a channel  ·  → to save" else "↑ ↓ to move  ·  OK to place  ·  → to save",
                    Modifier.weight(1f), color = Muted, fontSize = 16.sp,
                )
                TvAction("Save", Glyph.Check, Modifier.focusRequester(saveFocus).onFocusChanged {
                    if (it.isFocused) moving = null
                }, onClick = save)
            }
            LazyColumn(state = state, modifier = Modifier.height(274.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(order, key = { _, channel -> channel.id }) { index, channel ->
                    val picked = moving == channel.id
                    TvSurface(
                        Modifier.fillMaxWidth().height(50.dp)
                            .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                            .focusProperties { right = saveFocus }
                            .onPreviewKeyEvent { event ->
                                if (!picked) return@onPreviewKeyEvent false
                                val key = event.nativeKeyEvent
                                val step = when (key.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_UP -> -1
                                    KeyEvent.KEYCODE_DPAD_DOWN -> 1
                                    else -> return@onPreviewKeyEvent false
                                }
                                if (key.action == KeyEvent.ACTION_DOWN) move(channel, step)
                                true
                            },
                        selected = picked, onClick = { moving = if (picked) null else channel.id },
                    ) {
                        FavoriteLabel(index, channel, Modifier.weight(1f))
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
            LazyColumn(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), state = state) {
                itemsIndexed(order, key = { _, channel -> channel.id }) { index, channel ->
                    Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
                        FavoriteLabel(index, channel, Modifier.weight(1f))
                        for (step in listOf(-1, 1)) {
                            val enabled = index + step in order.indices
                            val up = step < 0
                            IconButton(enabled = enabled, onClick = { move(channel, step) }) {
                                OndaIcon(Glyph.Down, "Move ${channel.name} ${if (up) "up" else "down"}",
                                    Modifier.rotate(if (up) 180f else 0f), if (enabled) Teal else Border)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteLabel(index: Int, channel: Channel, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((index + 1).toString(), color = Muted, fontSize = 14.sp)
        ChannelTile(channel, Modifier.size(28.dp), compact = true)
        Text(channel.name, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
    }
}
