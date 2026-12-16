package com.ondalive.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class ImportMode(val label: String) {
    Xtream("Xtream Codes"),
    M3u("M3U")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportSheet(
    working: Boolean,
    readingFile: Boolean,
    error: String?,
    onClearError: () -> Unit,
    onImportUrl: (url: String, name: String, liveOnly: Boolean) -> Unit,
    onImportXtream: (server: String, username: String, password: String) -> Unit,
    onChooseFile: () -> Unit,
    onDismiss: () -> Unit
) {
    var mode by rememberSaveable { mutableStateOf(ImportMode.Xtream) }
    var url by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var liveOnly by rememberSaveable { mutableStateOf(false) }
    var server by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val isXtream = mode == ImportMode.Xtream
    val canSubmit = !working && if (isXtream) {
        server.isNotBlank() && username.isNotBlank() && password.isNotEmpty()
    } else {
        url.isNotBlank()
    }
    val isWorking by rememberUpdatedState(working)
    val canMoveSheet = remember { { value: SheetValue -> value != SheetValue.Hidden || !isWorking } }
    val submit = {
        if (canSubmit) {
            keyboard?.hide()
            if (isXtream) onImportXtream(server, username, password) else onImportUrl(url, name, liveOnly)
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = canMoveSheet
        ),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = Panel,
        contentColor = Ink,
        scrimColor = Color.Black.copy(alpha = 0.66f)
    ) {
        Column(
            Modifier.fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("Add a playlist", fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.9).sp)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        if (isXtream) "Enter the login details from your TV provider."
                        else "Paste a playlist link or choose a file.",
                        color = Muted, fontSize = 14.sp
                    )
                }
                IconButton(onClick = onDismiss, enabled = !working) {
                    OndaIcon(Glyph.Close, "Close")
                }
            }
            ImportModePicker(mode, enabled = !working) {
                mode = it
                onClearError()
            }
            if (isXtream) {
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it; onClearError() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Server URL") },
                    placeholder = { Text("https://tv.example.com:8443") },
                    leadingIcon = { OndaIcon(Glyph.Link, tint = Muted, modifier = Modifier.size(20.dp)) },
                    singleLine = true,
                    enabled = !working,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it; onClearError() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Username") },
                    singleLine = true,
                    enabled = !working,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; onClearError() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Password") },
                    leadingIcon = { OndaIcon(Glyph.Lock, tint = Muted, modifier = Modifier.size(20.dp)) },
                    singleLine = true,
                    enabled = !working,
                    shape = RoundedCornerShape(16.dp),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() })
                )
            } else {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; onClearError() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Playlist URL") },
                    placeholder = { Text("https://…") },
                    leadingIcon = { OndaIcon(Glyph.Link, tint = Muted, modifier = Modifier.size(20.dp)) },
                    singleLine = true,
                    enabled = !working,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Playlist name (optional)") },
                    singleLine = true,
                    enabled = !working,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() })
                )
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(Raised)
                        .toggleable(value = liveOnly, enabled = !working, role = Role.Checkbox) {
                            liveOnly = it
                            onClearError()
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = liveOnly,
                        onCheckedChange = null,
                        enabled = !working,
                        colors = CheckboxDefaults.colors(checkedColor = Teal, checkmarkColor = Panel),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Live TV only", fontWeight = FontWeight.SemiBold)
                        Text("Skip movies and shows in the linked playlist.", color = Muted, fontSize = 12.sp)
                    }
                }
            }
            if (error != null) {
                Text(
                    error,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp
                )
            }
            Button(
                onClick = submit,
                enabled = canSubmit,
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Gold,
                    contentColor = OnGold,
                    disabledContainerColor = Raised,
                    disabledContentColor = Muted
                )
            ) {
                if (working && !readingFile) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Muted, strokeWidth = 2.dp)
                } else {
                    OndaIcon(
                        if (isXtream) Glyph.Link else Glyph.Plus,
                        modifier = Modifier.size(19.dp),
                        tint = if (canSubmit) OnGold else Muted
                    )
                }
                Spacer(Modifier.width(7.dp))
                Text(
                    when {
                        isXtream -> if (working) "Connecting…" else "Connect"
                        working && !readingFile -> "Importing…"
                        else -> "Import playlist"
                    },
                    fontWeight = FontWeight.Bold
                )
            }
            if (!isXtream) {
                Surface(
                    shape = RoundedCornerShape(17.dp),
                    color = Raised,
                    border = BorderStroke(1.dp, Border),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp))
                        .clickable(enabled = !working, role = Role.Button, onClick = onChooseFile)
                ) {
                    Row(
                        Modifier.heightIn(min = 64.dp).padding(horizontal = 15.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OndaIcon(Glyph.File, tint = Teal, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (working && readingFile) "Reading file…" else "Choose an M3U file", fontWeight = FontWeight.SemiBold)
                            Text(".m3u or .m3u8", color = Muted, fontSize = 12.sp)
                        }
                        if (working && readingFile) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = Teal, strokeWidth = 2.dp)
                        } else {
                            OndaIcon(Glyph.ChevronRight, tint = Muted, modifier = Modifier.size(19.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportModePicker(selected: ImportMode, enabled: Boolean, onSelect: (ImportMode) -> Unit) {
    val track = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(track).background(Sand).border(1.dp, Border, track)
            .padding(4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (mode in ImportMode.entries) {
            val active = mode == selected
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp))
                    .background(if (active) Raised else Color.Transparent)
                    .selectable(selected = active, enabled = enabled, role = Role.Tab) { onSelect(mode) }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(mode.label, color = if (active) Teal else Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun PlaylistPanel(
    qualityMode: Int,
    onQuality: (Int) -> Unit,
    playlists: List<Playlist>,
    busy: Boolean,
    onImport: () -> Unit,
    onOpen: (Playlist) -> Unit,
    onRefresh: (Playlist) -> Unit,
    onProgramGuide: (Playlist) -> Unit,
    onRemove: (Playlist) -> Unit
) {
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    val removing = playlists.firstOrNull { it.id == removingId }
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Playlists", fontSize = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.3).sp)
            Spacer(Modifier.height(4.dp))
            var qualityMenu by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { qualityMenu = true }) {
                    Text("Channel quality · " + qualityModes[qualityMode])
                    OndaIcon(Glyph.Down, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = qualityMenu, onDismissRequest = { qualityMenu = false }) {
                    qualityModes.forEachIndexed { index, label ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { onQuality(index); qualityMenu = false })
                    }
                }
            }
            Spacer(Modifier.height(9.dp))
        }
        items(playlists, key = { it.id }) { playlist ->
            var openMenu by rememberSaveable { mutableStateOf(false) }
            val shape = RoundedCornerShape(19.dp)
            Surface(
                modifier = Modifier.fillMaxWidth().clip(shape).clickable { onOpen(playlist) },
                shape = shape,
                color = Panel,
                border = BorderStroke(1.dp, Border.copy(alpha = 0.8f))
            ) {
                Row(
                    Modifier.heightIn(min = 76.dp).padding(start = 14.dp, end = 5.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(13.dp)).background(Raised),
                        contentAlignment = Alignment.Center
                    ) {
                        OndaIcon(Glyph.Playlist, tint = Teal, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(playlist.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val count = playlist.channels.size
                        val channelLabel = if (count == 1) "channel" else "channels"
                        Text("$count $channelLabel", color = Muted, fontSize = 13.sp)
                    }
                    Box {
                        IconButton(onClick = { openMenu = true }, enabled = !busy) {
                            OndaIcon(Glyph.More, "Options for ${playlist.name}", tint = Muted)
                        }
                        DropdownMenu(expanded = openMenu, onDismissRequest = { openMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Program guide (EPG)") },
                                leadingIcon = { OndaIcon(Glyph.Clock, tint = Teal) },
                                onClick = {
                                    openMenu = false
                                    onProgramGuide(playlist)
                                }
                            )
                            if (playlist.source != null) {
                                DropdownMenuItem(
                                    text = { Text("Refresh playlist") },
                                    leadingIcon = { OndaIcon(Glyph.Refresh, tint = Muted) },
                                    onClick = { openMenu = false; onRefresh(playlist) }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Remove playlist") },
                                leadingIcon = { OndaIcon(Glyph.Trash, tint = MaterialTheme.colorScheme.error) },
                                onClick = { openMenu = false; removingId = playlist.id }
                            )
                        }
                    }
                }
            }
        }
        item {
            Button(
                onClick = onImport,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = OnGold,
                    disabledContainerColor = Raised, disabledContentColor = Muted),
            ) {
                OndaIcon(Glyph.Plus, tint = if (busy) Muted else OnGold, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text("Add playlist", fontWeight = FontWeight.Bold)
            }
        }
    }
    if (removing != null) {
        AlertDialog(
            onDismissRequest = { removingId = null },
            title = { Text("Remove playlist?") },
            text = { Text("${removing.name} and its channels will be removed from this device.") },
            dismissButton = { TextButton(onClick = { removingId = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = { removingId = null; onRemove(removing) }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            }
        )
    }
}
