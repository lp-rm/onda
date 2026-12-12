package com.ondalive.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal class FavoriteActions(private val setFavorite: (Channel, Boolean) -> Unit) {
    var pendingRemoval by mutableStateOf<Channel?>(null)
        private set

    fun select(channel: Channel, saved: Boolean) {
        if (saved) pendingRemoval = channel else setFavorite(channel, true)
    }

    fun cancel() {
        pendingRemoval = null
    }

    fun confirm() {
        val channel = pendingRemoval ?: return
        pendingRemoval = null
        setFavorite(channel, false)
    }
}

@Composable
internal fun FavoriteRemovalDialog(
    actions: FavoriteActions,
    television: Boolean,
    player: Boolean = false,
    beforeRemove: () -> Unit = {},
) {
    val channel = actions.pendingRemoval ?: return
    val title = "Remove from Favorites?"
    val remove = { beforeRemove(); actions.confirm() }
    if (television) {
        TvDialog(title, actions::cancel, player = player) {
            val cancel = remember { FocusRequester() }
            Text(channel.name, color = if (player) PlayerInk else Ink, fontSize = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvAction("Cancel", modifier = Modifier.focusRequester(cancel), player = player, onClick = actions::cancel)
                TvAction("Remove", player = player, onClick = remove)
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                cancel.requestFocus()
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = actions::cancel,
            title = { Text(title) },
            text = { Text(channel.name) },
            dismissButton = { TextButton(onClick = actions::cancel) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = remove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
}
