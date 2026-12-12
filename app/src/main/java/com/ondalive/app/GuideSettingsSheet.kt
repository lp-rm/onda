package com.ondalive.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GuideSettingsSheet(
    playlist: Playlist,
    guide: GuideState?,
    onDismiss: () -> Unit,
    onApply: (String) -> Boolean,
) {
    var address by rememberSaveable(playlist.id) { mutableStateOf(playlist.epgOverride.orEmpty()) }
    var invalid by rememberSaveable(playlist.id) { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val canSubmit = guide?.loading != true && (address.isNotBlank() || playlist.guideUrl != null)
    val submit = {
        if (canSubmit) {
            invalid = !onApply(address.trim())
            if (!invalid) keyboard?.hide()
        }
    }
    val detected = playlist.epgUrl != null
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Panel,
        contentColor = Ink,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("Program guide", fontSize = 29.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.8).sp)
                    Text(playlist.name, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onDismiss) { OndaIcon(Glyph.Close, "Close") }
            }
            Text(
                if (detected) "This playlist has a guide source. Enter an XMLTV URL to override it."
                else "Enter the XMLTV URL from your provider to see what’s on now and next.",
                color = Muted,
                fontSize = 14.sp,
            )
            OutlinedTextField(
                value = address,
                onValueChange = {
                    address = it
                    invalid = false
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("XMLTV URL") },
                placeholder = { Text("https://…") },
                leadingIcon = { OndaIcon(Glyph.Link, tint = Muted, modifier = Modifier.size(20.dp)) },
                supportingText = {
                    Text(if (invalid) "Enter a valid HTTP or HTTPS URL." else "Supports XMLTV and compressed XMLTV files")
                },
                singleLine = true,
                isError = invalid,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
            )
            if (guide?.loading == true) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(17.dp), color = Teal, strokeWidth = 2.dp)
                    Text("Loading the program guide…", color = Muted, fontSize = 14.sp)
                }
            } else if (guide?.error != null) {
                Text(guide.error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
            } else if (guide != null) {
                val count = guide.programmes.size
                val status = when (count) {
                    0 -> "No upcoming programs matched this playlist."
                    1 -> "Schedule available for 1 channel."
                    else -> "Schedules available for $count channels."
                }
                Text(status, color = Muted, fontSize = 14.sp)
            }
            Button(
                onClick = submit,
                enabled = canSubmit,
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = OnGold,
                    disabledContainerColor = Raised, disabledContentColor = Muted),
            ) {
                val label = when {
                    address.trim() == playlist.epgOverride.orEmpty() -> "Refresh guide"
                    address.isBlank() && detected -> "Use detected guide"
                    address.isBlank() -> "Remove guide"
                    else -> "Load guide"
                }
                Text(label, fontWeight = FontWeight.Bold)
            }
        }
    }
}
