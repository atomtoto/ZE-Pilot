package com.atom.zepilot.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Tones of the blue of the app icon (#0063C9), made the way Material makes a scheme from a color.
// The tertiary color is a green: it always means energy going into the battery.

internal val LightColors = lightColorScheme(
    primary = Color(0xFF005CBC),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD7E2FF),
    onPrimaryContainer = Color(0xFF004590),
    inversePrimary = Color(0xFFABC7FF),
    secondary = Color(0xFF565E71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDAE2F9),
    onSecondaryContainer = Color(0xFF3E4759),
    tertiary = Color(0xFF056D2D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF9BF7A6),
    onTertiaryContainer = Color(0xFF00531F),
    background = Color(0xFFEEEDF3),
    onBackground = Color(0xFF1A1B1F),
    surface = Color(0xFFFAF9FE),
    onSurface = Color(0xFF1A1B1F),
    surfaceVariant = Color(0xFFE0E2EC),
    onSurfaceVariant = Color(0xFF44474E),
    surfaceTint = Color(0xFF005CBC),
    inverseSurface = Color(0xFF2F3034),
    inverseOnSurface = Color(0xFFF1F0F6),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD5),
    onErrorContainer = Color(0xFF930009),
    outline = Color(0xFF74777F),
    outlineVariant = Color(0xFFC4C6D0),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFAF9FE),
    surfaceContainer = Color(0xFFEEEDF3),
    surfaceContainerHigh = Color(0xFFE8E7ED),
    surfaceContainerHighest = Color(0xFFE2E2E7),
    surfaceContainerLow = Color(0xFFF4F3F8),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDAD9DF),
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFABC7FF),
    onPrimary = Color(0xFF002F66),
    primaryContainer = Color(0xFF004590),
    onPrimaryContainer = Color(0xFFD7E2FF),
    inversePrimary = Color(0xFF005CBC),
    secondary = Color(0xFFBEC6DC),
    onSecondary = Color(0xFF283041),
    secondaryContainer = Color(0xFF3E4759),
    onSecondaryContainer = Color(0xFFDAE2F9),
    tertiary = Color(0xFF80DA8C),
    onTertiary = Color(0xFF003913),
    tertiaryContainer = Color(0xFF00531F),
    onTertiaryContainer = Color(0xFF9BF7A6),
    background = Color(0xFF121317),
    onBackground = Color(0xFFE2E2E7),
    surface = Color(0xFF121317),
    onSurface = Color(0xFFE2E2E7),
    surfaceVariant = Color(0xFF44474E),
    onSurfaceVariant = Color(0xFFC4C6D0),
    surfaceTint = Color(0xFFABC7FF),
    inverseSurface = Color(0xFFE2E2E7),
    inverseOnSurface = Color(0xFF2F3034),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690004),
    errorContainer = Color(0xFF930009),
    onErrorContainer = Color(0xFFFFDAD5),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474E),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF38393D),
    surfaceContainer = Color(0xFF1E1F24),
    surfaceContainerHigh = Color(0xFF282A2E),
    surfaceContainerHighest = Color(0xFF333539),
    surfaceContainerLow = Color(0xFF1A1B1F),
    surfaceContainerLowest = Color(0xFF0D0E12),
    surfaceDim = Color(0xFF121317),
)

internal val BrightYellow = Color(0xFFFFC928)

// The yellow of the postal vans. As text it is deeper in the light theme: a bright yellow cannot be read on white.

internal val LightYellowColors = LightColors.copy(
    primary = Color(0xFF8A5B00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDF94),
    onPrimaryContainer = Color(0xFF5B3C00),
    inversePrimary = BrightYellow,
    secondary = Color(0xFF6B5D3F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFE5A8),
    onSecondaryContainer = Color(0xFF4F3F12),
    surfaceTint = Color(0xFF8A5B00),
)

internal val DarkYellowColors = DarkColors.copy(
    primary = BrightYellow,
    onPrimary = Color(0xFF3B2B00),
    primaryContainer = Color(0xFF5B4300),
    onPrimaryContainer = Color(0xFFFFDF94),
    inversePrimary = Color(0xFF8A5B00),
    secondary = Color(0xFFD9C59E),
    onSecondary = Color(0xFF3B2F13),
    secondaryContainer = Color(0xFF534527),
    onSecondaryContainer = Color(0xFFF6E1B8),
    surfaceTint = BrightYellow,
)
