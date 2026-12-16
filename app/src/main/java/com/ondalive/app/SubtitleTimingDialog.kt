package com.ondalive.app

import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import java.util.Locale

@Composable
internal fun SubtitleTimingDialog(playback: Playback, onDismiss: () -> Unit) {
    val sync = playback.sync
    val portrait = LocalConfiguration.current.run { screenHeightDp > screenWidthDp }
    Dialog(onDismissRequest = onDismiss) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val first = remember { FocusRequester() }
        LaunchedEffect(window, portrait) {
            window?.setGravity(if (portrait) Gravity.BOTTOM else Gravity.TOP)
            window?.setDimAmount(.1f)
            first.requestFocus()
        }
        DisposableEffect(sync) {
            onDispose { if (sync.matching) sync.cancel() }
        }
        Column(Modifier.widthIn(max = 374.dp).fillMaxWidth().padding(vertical = 10.dp)
            .background(PlayerPanel, RoundedCornerShape(18.dp)).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Subtitle timing", color = PlayerInk, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                val format = if (sync.delay == 0) "%.1f s" else "%+.1f s"
                Text(String.format(Locale.ROOT, format, sync.delay / 1000f), color = Gold,
                    fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvAction("Earlier −0.1 s", modifier = Modifier.weight(1f).focusRequester(first), player = true) {
                    sync.adjust(sync.delay - 100)
                }
                TvAction("Later +0.1 s", modifier = Modifier.weight(1f), player = true) { sync.adjust(sync.delay + 100) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TvAction(if (sync.matching) "Cancel" else "Auto-sync", player = true,
                    enabled = sync.matching || playback.status.playing) {
                    if (sync.matching) sync.cancel() else sync.start(playback.player.currentPosition)
                }
                TvAction(if (sync.undo != null) "Undo" else "Reset", player = true) { sync.adjust(sync.undo ?: 0) }
                TvAction("Done", player = true, onClick = onDismiss)
            }
            val hint = sync.message.ifEmpty {
                if (playback.status.playing) "Auto-sync works best during dialogue." else "Play the video to use Auto-sync."
            }
            Text(hint, fontSize = 13.sp, lineHeight = 17.sp, color = PlayerMuted)
        }
    }
}
