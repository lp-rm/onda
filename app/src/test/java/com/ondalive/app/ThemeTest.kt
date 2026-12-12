package com.ondalive.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test
    fun `titles, schedule details and remote focus stay legible in both modes`() {
        for (scheme in listOf(DayColors, NightColors)) {
            val focused = tvFocusColor(scheme === NightColors)
            for (background in listOf(scheme.background, scheme.surface, scheme.surfaceVariant, focused)) {
                readable(scheme.onSurface, background)
                readable(scheme.onSurfaceVariant, background)
                readable(scheme.primary, background)
            }
            readable(scheme.secondary, focused)
            readable(scheme.onPrimary, scheme.primary)
            readable(scheme.onSecondaryContainer, Gold)
        }
    }

    @Test
    fun `night mode keeps large surfaces dark and gold player controls readable`() {
        for (surface in listOf(NightColors.background, NightColors.surface, NightColors.surfaceVariant)) {
            assertTrue(surface.luminance() < .06f)
        }
        readable(OnGold, Gold)
        readable(PlayerInk, PlayerPanel)
        readable(PlayerMuted, PlayerRaised)
        val brightScene = PlayerTitleScrim.compositeOver(Color.White)
        readable(PlayerInk, brightScene)
        readable(PlayerMuted, brightScene)
        readable(Gold, brightScene)
    }

    private fun readable(text: Color, background: Color) {
        val a = text.luminance()
        val b = background.luminance()
        val contrast = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
        assertTrue("Contrast $contrast for $text on $background", contrast >= 4.5f)
    }
}
