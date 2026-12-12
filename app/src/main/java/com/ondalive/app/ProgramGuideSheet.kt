package com.ondalive.app

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgramGuideSheet(
    channel: Channel,
    programmes: List<Programme>,
    nowMillis: Long,
    loading: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onManage: () -> Unit,
) {
    val context = LocalContext.current
    val timeFormat = remember(context) { DateFormat.getTimeFormat(context) }
    val today = remember(nowMillis) { localDayStart(nowMillis) }
    val tomorrow = remember(today) { localDayStart(today, nextDay = true) }
    val days = remember(programmes, nowMillis, today) {
        programmes.filter { it.endMillis > nowMillis }.groupBy {
            localDayStart(it.startMillis.coerceAtLeast(today))
        }
    }
    val current = programmes.currentProgramme(nowMillis)
    val next = programmes.nextProgramme(nowMillis)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        containerColor = Panel,
        contentColor = Ink,
        scrimColor = Color.Black.copy(alpha = .68f),
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.83f)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Program guide", Modifier.weight(1f).semantics { heading() },
                    color = Ink, fontSize = 27.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.7).sp,
                )
                IconButton(onClick = onDismiss) { OndaIcon(Glyph.Close, "Close program guide") }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    channel.name, Modifier.weight(1f), color = Muted, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onManage) {
                    Text("Guide settings", color = Teal, fontWeight = FontWeight.SemiBold)
                }
            }
            if (loading && days.isNotEmpty()) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Teal, trackColor = Raised)
            }
            if (days.isEmpty()) {
                GuideSheetEmpty(loading, error)
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (error != null) {
                        item(key = "error") {
                            Text(error, Modifier.padding(vertical = 3.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                        }
                    }
                    days.forEach { (day, entries) ->
                        item(key = "day:$day") {
                            Text(
                                when (day) {
                                    today -> "Today"
                                    tomorrow -> "Tomorrow"
                                    else -> DateUtils.formatDateTime(
                                        context, day,
                                        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_NO_YEAR,
                                    )
                                },
                                Modifier.padding(top = 11.dp, bottom = 1.dp).semantics { heading() },
                                color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                        items(entries, key = { "program:" + it.startMillis }) { programme ->
                            val start = timeFormat.format(Date(programme.startMillis))
                            val end = timeFormat.format(Date(programme.endMillis))
                            ProgrammeCard(
                                programme = programme,
                                time = "$start – $end",
                                current = programme == current,
                                next = programme == next,
                                nowMillis = nowMillis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideSheetEmpty(loading: Boolean, error: String?) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Sand).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(24.dp), color = Teal, strokeWidth = 2.dp)
                Text("Loading program guide…", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            } else {
                OndaIcon(Glyph.Clock, modifier = Modifier.size(24.dp), tint = Teal)
                Text("No upcoming programs", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    error ?: "Add or refresh an XMLTV source in Guide settings.",
                    color = Muted, fontSize = 14.sp, lineHeight = 20.sp,
                )
            }
        }
    }
}

@Composable
private fun ProgrammeCard(
    programme: Programme,
    time: String,
    current: Boolean,
    next: Boolean,
    nowMillis: Long,
) {
    var expanded by rememberSaveable(programme.startMillis, programme.title) { mutableStateOf(false) }
    val description = programme.description?.takeIf { it.isNotBlank() }
    val shape = RoundedCornerShape(15.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(if (current) Raised else Sand)
            .border(1.dp, if (current) Teal.copy(alpha = .38f) else Border, shape)
            .then(
                if (description == null) Modifier else Modifier.clickable(
                    onClickLabel = if (expanded) "Collapse program details" else "Expand program details",
                    role = Role.Button,
                ) { expanded = !expanded },
            )
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(time, Modifier.weight(1f), color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            if (current || next) {
                val tint = if (current) Teal else Ink
                Text(
                    if (current) "On now" else "Up next",
                    Modifier.background(tint.copy(alpha = .13f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                    color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(programme.title, color = Ink, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
        if (current) ProgrammeProgress(programme, nowMillis, Modifier.padding(vertical = 2.dp))
        if (description != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                Text(
                    description, Modifier.weight(1f), color = Muted, fontSize = 13.sp, lineHeight = 18.sp,
                    maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                )
                OndaIcon(Glyph.Down, modifier = Modifier.size(15.dp).rotate(if (expanded) 180f else 0f), tint = Muted)
            }
        }
    }
}

private fun localDayStart(milliseconds: Long, nextDay: Boolean = false): Long =
    Calendar.getInstance().apply {
        timeInMillis = milliseconds
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (nextDay) add(Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis
