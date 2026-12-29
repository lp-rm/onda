package com.ondalive.app

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

val Sand: Color @Composable get() = MaterialTheme.colorScheme.background
val Panel: Color @Composable get() = MaterialTheme.colorScheme.surface
val Raised: Color @Composable get() = MaterialTheme.colorScheme.surfaceVariant
val Ink: Color @Composable get() = MaterialTheme.colorScheme.onSurface
val Muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Teal: Color @Composable get() = MaterialTheme.colorScheme.primary
val OnTeal: Color @Composable get() = MaterialTheme.colorScheme.onPrimary
val GoldInk: Color @Composable get() = MaterialTheme.colorScheme.secondary
val Border: Color @Composable get() = MaterialTheme.colorScheme.outlineVariant
val Gold = Color(0xFFE8B749)
val OnGold = Color(0xFF153D37)

val PlayerBackground = Color(0xFF071A18)
internal val PlayerTitleScrim = PlayerBackground.copy(alpha = .80f)
val PlayerPanel = Color(0xFF102D29)
val PlayerRaised = Color(0xFF1D423D)
val PlayerInk = Color(0xFFF6F1E5)
val PlayerMuted = Color(0xFFB4CCC3)

private val DayPanel = Color(0xFFFFFCF5)
private val DayRaised = Color(0xFFD9E9E2)
private val DayMuted = Color(0xFF4B665F)
internal val DayColors = lightColorScheme(
    primary = Color(0xFF25665B), onPrimary = DayPanel,
    primaryContainer = DayRaised, onPrimaryContainer = OnGold,
    secondary = Color(0xFF745016), onSecondary = DayPanel,
    secondaryContainer = Gold, onSecondaryContainer = OnGold,
    background = PlayerInk, onBackground = OnGold,
    surface = DayPanel, surfaceVariant = DayRaised,
    surfaceContainerLowest = DayPanel, surfaceContainerLow = DayPanel,
    surfaceContainer = PlayerInk, surfaceContainerHigh = DayRaised, surfaceContainerHighest = DayRaised,
    onSurface = OnGold, onSurfaceVariant = DayMuted,
    outline = DayMuted, outlineVariant = Color(0xFFC8D6CC),
    inverseSurface = PlayerPanel, inverseOnSurface = PlayerInk, inversePrimary = Gold,
)

private val NightPanel = Color(0xFF102522)
private val NightRaised = Color(0xFF193732)
internal val NightColors = darkColorScheme(
    primary = Color(0xFF87DAC2), onPrimary = PlayerBackground,
    primaryContainer = NightRaised, onPrimaryContainer = PlayerInk,
    secondary = Color(0xFFF3C766), onSecondary = OnGold,
    secondaryContainer = Gold, onSecondaryContainer = OnGold,
    background = PlayerBackground, onBackground = PlayerInk,
    surface = NightPanel, surfaceVariant = NightRaised,
    surfaceContainerLowest = PlayerBackground, surfaceContainerLow = NightPanel,
    surfaceContainer = NightPanel, surfaceContainerHigh = NightRaised, surfaceContainerHighest = PlayerRaised,
    onSurface = PlayerInk, onSurfaceVariant = PlayerMuted,
    outline = PlayerMuted, outlineVariant = Color(0xFF31504A),
    inverseSurface = PlayerInk, inverseOnSurface = OnGold, inversePrimary = DayColors.primary,
)

private val LocalToggleNightMode = staticCompositionLocalOf<() -> Unit> { {} }
internal val IsNightMode: Boolean @Composable get() = Sand == NightColors.background
internal val ToggleNightMode: () -> Unit @Composable get() = LocalToggleNightMode.current

internal fun tvFocusColor(night: Boolean): Color =
    Gold.copy(alpha = if (night) .14f else .44f).compositeOver(if (night) NightPanel else DayPanel)

@Composable
fun OndaTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("onda-appearance", Context.MODE_PRIVATE) }
    var night by remember(prefs) { mutableStateOf(prefs.getBoolean("night", false)) }
    val toggle = remember(prefs) {
        {
            night = !night
            prefs.edit { putBoolean("night", night) }
        }
    }
    CompositionLocalProvider(LocalToggleNightMode provides toggle) {
        MaterialTheme(colorScheme = if (night) NightColors else DayColors, content = content)
    }
}

enum class Glyph {
    Brand, Live, Search, Heart, HeartFill, Playlist, Plus, ArrowRight, ChevronRight,
    Down, Play, Close, Link, File, Refresh, Trash, Check, More, Back, Radio, Clock,
    Filter, Expand, Pause, Volume, Captions, Lock, Unlock, Previous, Next, Moon, Sun, Football
}

@Composable
fun OndaIcon(
    name: Glyph,
    description: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = Ink
) {
    val accessibility = if (description == null) Modifier else Modifier.semantics {
        role = Role.Image
        contentDescription = description
    }
    Canvas(modifier.size(24.dp).then(accessibility)) {
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            val weight = 1.7f
            val stroke = Stroke(width = weight, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
                drawLine(tint, Offset(x1, y1), Offset(x2, y2), weight, StrokeCap.Round)
            }
            fun circle(x: Float, y: Float, radius: Float, fill: Boolean = false) {
                if (fill) drawCircle(tint, radius, Offset(x, y))
                else drawCircle(tint, radius, Offset(x, y), style = stroke)
            }
            fun figure(fill: Boolean = false, build: Path.() -> Unit) {
                val path = Path().apply(build)
                if (fill) drawPath(path, tint) else drawPath(path, tint, style = stroke)
            }
            fun rectangle(x: Float, y: Float, width: Float, height: Float) {
                drawRoundRect(
                    tint, Offset(x, y), Size(width, height),
                    androidx.compose.ui.geometry.CornerRadius(2.5f), style = stroke
                )
            }
            when (name) {
                Glyph.Moon -> figure {
                    moveTo(20.8f, 14f)
                    cubicTo(19.6f, 19.7f, 13.1f, 22.6f, 8f, 19.9f)
                    cubicTo(.6f, 16f, 2.4f, 5.2f, 10.1f, 3.2f)
                    cubicTo(7.5f, 10.1f, 13.8f, 16.7f, 20.8f, 14f)
                    close()
                }
                Glyph.Sun -> {
                    circle(12f, 12f, 4.2f)
                    line(12f, 2f, 12f, 4.2f); line(12f, 19.8f, 12f, 22f)
                    line(2f, 12f, 4.2f, 12f); line(19.8f, 12f, 22f, 12f)
                    line(5f, 5f, 6.5f, 6.5f); line(17.5f, 17.5f, 19f, 19f)
                    line(5f, 19f, 6.5f, 17.5f); line(17.5f, 6.5f, 19f, 5f)
                }
                Glyph.Brand -> figure {
                    moveTo(3.5f, 12f)
                    cubicTo(7f, 12f, 6.7f, 7.5f, 9.6f, 7.5f)
                    cubicTo(13f, 7.5f, 12.2f, 16.5f, 15.6f, 16.5f)
                    cubicTo(18.4f, 16.5f, 18.3f, 12f, 20.5f, 12f)
                }
                Glyph.Live -> {
                    rectangle(3f, 6f, 18f, 13f)
                    figure(true) { moveTo(10f, 9f); lineTo(16f, 12.5f); lineTo(10f, 16f); close() }
                }
                Glyph.Football -> {
                    circle(12f, 12f, 9.5f)
                    figure(true) {
                        moveTo(12f, 7f); lineTo(17f, 10.5f); lineTo(15f, 16f)
                        lineTo(9f, 16f); lineTo(7f, 10.5f); close()
                    }
                    line(12f, 7f, 12f, 3f)
                    line(7f, 10.5f, 3f, 9f); line(17f, 10.5f, 21f, 9f)
                    line(9f, 16f, 6.5f, 19.5f); line(15f, 16f, 17.5f, 19.5f)
                }
                Glyph.Search -> {
                    circle(10.7f, 10.7f, 5.9f)
                    line(15f, 15f, 20f, 20f)
                }
                Glyph.Heart, Glyph.HeartFill -> figure(name == Glyph.HeartFill) {
                    moveTo(12f, 20.2f)
                    cubicTo(8.5f, 17.7f, 3.3f, 14.2f, 3.3f, 9.6f)
                    cubicTo(3.3f, 5.2f, 8.5f, 4f, 12f, 8f)
                    cubicTo(15.5f, 4f, 20.7f, 5.2f, 20.7f, 9.6f)
                    cubicTo(20.7f, 14.2f, 15.5f, 17.7f, 12f, 20.2f)
                    close()
                }
                Glyph.Playlist -> {
                    line(4f, 6f, 20f, 6f)
                    line(4f, 11f, 20f, 11f)
                    line(4f, 16f, 11f, 16f)
                    figure(true) { moveTo(15f, 14f); lineTo(21f, 17.5f); lineTo(15f, 21f); close() }
                }
                Glyph.Plus -> {
                    line(5f, 12f, 19f, 12f); line(12f, 5f, 12f, 19f)
                }
                Glyph.ArrowRight, Glyph.Back -> {
                    line(4f, 12f, 20f, 12f)
                    if (name == Glyph.Back) {
                        line(4f, 12f, 10f, 6f); line(4f, 12f, 10f, 18f)
                    } else {
                        line(20f, 12f, 14f, 6f); line(20f, 12f, 14f, 18f)
                    }
                }
                Glyph.ChevronRight -> {
                    line(9f, 6f, 15f, 12f); line(15f, 12f, 9f, 18f)
                }
                Glyph.Down -> {
                    line(6f, 9f, 12f, 15f); line(12f, 15f, 18f, 9f)
                }
                Glyph.Play -> figure(true) {
                    moveTo(8f, 4.5f); lineTo(20f, 12f); lineTo(8f, 19.5f); close()
                }
                Glyph.Close -> {
                    line(6f, 6f, 18f, 18f); line(6f, 18f, 18f, 6f)
                }
                Glyph.Link -> {
                    figure {
                        moveTo(10f, 7f); lineTo(12.5f, 4.5f)
                        cubicTo(16.6f, 0.4f, 23.5f, 7.3f, 19.4f, 11.4f)
                        lineTo(17f, 14f)
                        moveTo(14f, 17f); lineTo(11.5f, 19.5f)
                        cubicTo(7.4f, 23.6f, 0.5f, 16.7f, 4.6f, 12.6f)
                        lineTo(7f, 10f)
                    }
                    line(8f, 16f, 16f, 8f)
                }
                Glyph.File -> figure {
                    moveTo(6f, 3f); lineTo(14f, 3f); lineTo(19f, 8f)
                    lineTo(19f, 21f); lineTo(6f, 21f); close()
                    moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
                    moveTo(9f, 13f); lineTo(16f, 13f)
                    moveTo(9f, 17f); lineTo(14f, 17f)
                }
                Glyph.Refresh -> {
                    drawArc(tint, -45f, 292f, false, Offset(4.5f, 4.5f), Size(15f, 15f), style = stroke)
                    figure { moveTo(19.5f, 4f); lineTo(19.5f, 10f); lineTo(14f, 10f) }
                }
                Glyph.Trash -> figure {
                    moveTo(4f, 6f); lineTo(20f, 6f)
                    moveTo(8f, 6f); lineTo(8f, 3f); lineTo(16f, 3f); lineTo(16f, 6f)
                    moveTo(6f, 6f); lineTo(7f, 21f); lineTo(17f, 21f); lineTo(18f, 6f)
                    moveTo(10f, 10f); lineTo(10f, 17f)
                    moveTo(14f, 10f); lineTo(14f, 17f)
                }
                Glyph.Check -> figure { moveTo(5f, 12f); lineTo(10f, 17f); lineTo(19f, 7f) }
                Glyph.More -> {
                    circle(5f, 12f, 1.6f, true); circle(12f, 12f, 1.6f, true); circle(19f, 12f, 1.6f, true)
                }
                Glyph.Radio -> {
                    circle(12f, 12f, 2.3f, true)
                    for (radius in listOf(5.5f, 9f)) {
                        val bounds = Size(radius * 2, radius * 2)
                        val origin = Offset(12f - radius, 12f - radius)
                        drawArc(tint, 132f, 96f, false, origin, bounds, style = stroke)
                        drawArc(tint, -48f, 96f, false, origin, bounds, style = stroke)
                    }
                }
                Glyph.Clock -> {
                    circle(12f, 12f, 8f)
                    line(12f, 7f, 12f, 12f); line(12f, 12f, 16f, 14f)
                }
                Glyph.Filter -> figure {
                    moveTo(4f, 6f); lineTo(20f, 6f)
                    moveTo(7f, 12f); lineTo(17f, 12f)
                    moveTo(10f, 18f); lineTo(14f, 18f)
                }
                Glyph.Expand -> figure {
                    moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f)
                    moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
                    moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f)
                    moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
                }
                Glyph.Pause -> {
                    line(9f, 5f, 9f, 19f); line(15f, 5f, 15f, 19f)
                }
                Glyph.Volume -> {
                    figure {
                        moveTo(4f, 9f); lineTo(8f, 9f); lineTo(12f, 5f)
                        lineTo(12f, 19f); lineTo(8f, 15f); lineTo(4f, 15f); close()
                    }
                    drawArc(tint, -47f, 94f, false, Offset(6f, 5f), Size(14f, 14f), style = stroke)
                }
                Glyph.Captions -> {
                    rectangle(3f, 5f, 18f, 14f)
                    line(7f, 11f, 12f, 11f); line(15f, 11f, 17f, 11f)
                    line(7f, 15f, 9f, 15f); line(12f, 15f, 17f, 15f)
                }
                Glyph.Lock, Glyph.Unlock -> {
                    rectangle(6f, 11f, 12f, 9f)
                    figure {
                        moveTo(9f, 11f); lineTo(9f, 7f)
                        cubicTo(9f, 3f, 15f, 3f, 15f, 7f)
                        if (name == Glyph.Lock) lineTo(15f, 11f)
                    }
                }
                Glyph.Previous, Glyph.Next -> figure {
                    if (name == Glyph.Previous) {
                        moveTo(18f, 6f); lineTo(8f, 12f); lineTo(18f, 18f); close()
                        moveTo(5f, 6f); lineTo(5f, 18f)
                    } else {
                        moveTo(6f, 6f); lineTo(16f, 12f); lineTo(6f, 18f); close()
                        moveTo(19f, 6f); lineTo(19f, 18f)
                    }
                }
            }
        }
    }
}
