package com.atom.zepilot.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import com.atom.zepilot.model.Accent

/** Colors that Material has no name for. */
class AppColors internal constructor(accent: Accent, isDark: Boolean) {
    internal val scheme: ColorScheme = when (accent) {
        Accent.BLUE -> if (isDark) DarkColors else LightColors
        Accent.YELLOW -> if (isDark) DarkYellowColors else LightYellowColors
    }

    /** Cards stand out of the background: white in the light theme, lighter than black in the dark one. */
    val card: Color = if (isDark) scheme.surfaceContainer else scheme.surfaceBright

    /** The bars at the top and at the bottom, apart from the cards that scroll under them. */
    val bar: Color = scheme.surfaceContainerHigh

    /** The sky of the app icon, softened so that text stays readable on it. */
    val hero: Brush = Brush.verticalGradient(
        when (accent) {
            Accent.BLUE if isDark -> listOf(Color(0xFF0F2952), Color(0xFF07152F))
            Accent.YELLOW if isDark -> listOf(Color(0xFF38352F), Color(0xFF1B1916))
            Accent.BLUE -> listOf(Color(0xFF3AABF3).copy(alpha = 0.42f), Color(0xFF0063C9).copy(alpha = 0.12f))
            Accent.YELLOW -> listOf(Color(0xFFFFCF3A).copy(alpha = 0.62f), Color(0xFFFABD1A).copy(alpha = 0.18f))
        }.map { it.compositeOver(scheme.surfaceBright) },
    )

    /** Bars and charts, brighter than a text. */
    val line: Color = if (accent == Accent.YELLOW && !isDark) Color(0xFFC08400) else scheme.primary

    /** The main button of a screen, and its text. */
    val button: Color = if (accent == Accent.YELLOW) BrightYellow else scheme.primary
    val onButton: Color = if (accent == Accent.YELLOW) Color.Black else scheme.onPrimary

    // Cells: two opposite colors around a neutral one, told apart by every kind of color vision.
    val below: Color = if (isDark) Color(0xFF338CED) else Color(0xFF257DE0)
    val above: Color = if (isDark) Color(0xFFE76624) else Color(0xFFF47230)
    val average: Color = scheme.surfaceContainerHighest

    /** Readable on the strongest of both. */
    val onCell: Color = if (isDark) Color.White else Color(0xFF1A1B1F)
}

private val LocalAppColors = staticCompositionLocalOf { AppColors(Accent.BLUE, isDark = false) }

val MaterialTheme.appColors: AppColors
    @Composable get() = LocalAppColors.current

/** Digits of equal width: a number that changes does not make its neighbours move. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

@Composable
fun AppTheme(accent: Accent, isDark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = remember(accent, isDark) { AppColors(accent, isDark) }
    CompositionLocalProvider(LocalAppColors provides colors) {
        MaterialTheme(colorScheme = colors.scheme, typography = Typography(), content = content)
    }
}
