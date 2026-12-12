package com.ondalive.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File

private fun Context.canInstallUpdate() =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()

@Composable
internal fun AppUpdates(model: LibraryViewModel) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val idle = model.tuned == null && !model.loading && !model.working
    val check = idle && lifecycle == Lifecycle.State.RESUMED && LocalWindowInfo.current.isWindowFocused
    var nextCheck by rememberSaveable { mutableLongStateOf(0L) }
    var ready by rememberSaveable { mutableStateOf<OndaRelease?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(check) {
        if (!check || ready != null || SystemClock.elapsedRealtime() < nextCheck) return@LaunchedEffect
        delay(2000)
        try {
            ready = context.applicationContext.checkForUpdate()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // An offline or incomplete release must never block the library.
        }
        nextCheck = SystemClock.elapsedRealtime() + 5 * 60_000L
    }

    val release = ready ?: return
    if (!idle) return
    fun later() {
        ready = null
        message = null
        nextCheck = SystemClock.elapsedRealtime() + 6 * 60 * 60_000L
    }
    fun install() {
        try {
            val file = File(context.updateDirectory(), "Onda.apk")
            check(file.length() == release.sizeBytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
            ready = null
            message = null
            nextCheck = SystemClock.elapsedRealtime() + 60_000
        } catch (_: Exception) {
            message = "Couldn’t open the installer. Reopen Onda to try again."
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.canInstallUpdate() && model.tuned == null) install()
        else message = "Allow installs from Onda Live in Android settings, then try again."
    }
    fun update() {
        if (context.canInstallUpdate()) return install()
        try {
            permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()))
        } catch (_: Exception) {
            message = "Open Android settings and allow Onda Live under Install unknown apps."
        }
    }
    Dialog(onDismissRequest = ::later, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(24.dp).widthIn(max = 480.dp).fillMaxWidth()
                .background(Panel, RoundedCornerShape(22.dp)).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Onda ${release.versionName} is ready", color = Ink, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            if (release.notes.isNotBlank()) Text(release.notes, color = Muted, fontSize = 16.sp)
            val detail = message ?: if (!context.canInstallUpdate())
                "Android will ask you to allow installs from Onda Live." else "Confirm the update in Android to finish."
            Text(detail, color = Teal, fontSize = 14.sp)
            if (model.television) {
                val focus = remember { FocusRequester() }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvAction("Update now", Glyph.Check, onClick = ::update)
                    TvAction("Later", modifier = Modifier.focusRequester(focus), onClick = ::later)
                }
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    focus.requestFocus()
                }
            } else {
                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = ::later) { Text("Later") }
                    Button(onClick = ::update) { Text("Update now") }
                }
            }
        }
    }
}
