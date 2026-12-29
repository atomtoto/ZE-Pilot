package com.atom.zepilot.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.atom.zepilot.model.Accent
import com.atom.zepilot.ui.theme.AppColors
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentTest {
    private fun contrast(one: Color, other: Color): Float {
        val (dark, light) = listOf(one.luminance(), other.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test
    fun staysReadable() {
        for (accent in Accent.entries) for (isDark in listOf(false, true)) {
            val colors = AppColors(accent, isDark)
            val scheme = colors.scheme
            val pairs = listOf(
                scheme.primary to scheme.background, scheme.primary to colors.card, scheme.primary to colors.bar,
                scheme.onPrimary to scheme.primary, scheme.onPrimaryContainer to scheme.primaryContainer,
                scheme.onSecondary to scheme.secondary, scheme.onSecondaryContainer to scheme.secondaryContainer,
                colors.onButton to colors.button,
            )
            for ((text, background) in pairs) {
                assertTrue("$accent, dark $isDark: $text on $background", contrast(text, background) >= 4.5f)
            }
            assertTrue("$accent, dark $isDark: bars", contrast(colors.line, colors.card) >= 3f)
        }
    }
}
