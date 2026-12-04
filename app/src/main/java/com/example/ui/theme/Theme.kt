package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.model.AccentPalette
import com.example.model.ThemeMode

val StudioShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun buildDarkColorScheme(accent: AccentPalette): ColorScheme {
    val (primary, container, secondary) = when (accent) {
        AccentPalette.SAPPHIRE -> Triple(SapphireDarkPrimary, SapphireDarkContainer, Color(0xFF7CE0FF))
        AccentPalette.EMERALD -> Triple(EmeraldDarkPrimary, EmeraldDarkContainer, Color(0xFFA8E6CF))
        AccentPalette.AMETHYST -> Triple(AmethystDarkPrimary, AmethystDarkContainer, Color(0xFF8AB4F8))
        AccentPalette.AMBER -> Triple(AmberDarkPrimary, AmberDarkContainer, Color(0xFFF6AE65))
    }
    return darkColorScheme(
        primary = primary,
        onPrimary = StudioObsidian,
        primaryContainer = container,
        onPrimaryContainer = StudioDarkText,
        secondary = secondary,
        onSecondary = StudioObsidian,
        secondaryContainer = StudioDarkSurfaceHigh,
        onSecondaryContainer = StudioDarkText,
        background = StudioObsidian,
        onBackground = StudioDarkText,
        surface = StudioDarkSurface,
        onSurface = StudioDarkText,
        surfaceVariant = StudioDarkSurfaceElevated,
        onSurfaceVariant = StudioDarkTextMuted,
        surfaceContainerLow = StudioDarkSurface,
        surfaceContainer = StudioDarkSurfaceElevated,
        surfaceContainerHigh = StudioDarkSurfaceHigh,
        outline = StudioDarkOutline,
        outlineVariant = StudioDarkOutline.copy(alpha = 0.6f),
        error = StudioErrorDark,
        onError = StudioObsidian,
    )
}

private fun buildLightColorScheme(accent: AccentPalette): ColorScheme {
    val (primary, container, secondary) = when (accent) {
        AccentPalette.SAPPHIRE -> Triple(SapphireLightPrimary, SapphireLightContainer, Color(0xFF00639B))
        AccentPalette.EMERALD -> Triple(EmeraldLightPrimary, EmeraldLightContainer, Color(0xFF006C51))
        AccentPalette.AMETHYST -> Triple(AmethystLightPrimary, AmethystLightContainer, Color(0xFF4F46E5))
        AccentPalette.AMBER -> Triple(AmberLightPrimary, AmberLightContainer, Color(0xFF8A5300))
    }
    return lightColorScheme(
        primary = primary,
        onPrimary = Color.White,
        primaryContainer = container,
        onPrimaryContainer = StudioLightText,
        secondary = secondary,
        onSecondary = Color.White,
        secondaryContainer = StudioLightSurfaceHigh,
        onSecondaryContainer = StudioLightText,
        background = StudioPorcelain,
        onBackground = StudioLightText,
        surface = StudioLightSurface,
        onSurface = StudioLightText,
        surfaceVariant = StudioLightSurfaceElevated,
        onSurfaceVariant = StudioLightTextMuted,
        surfaceContainerLow = StudioLightSurface,
        surfaceContainer = StudioLightSurfaceElevated,
        surfaceContainerHigh = StudioLightSurfaceHigh,
        outline = StudioLightOutline,
        outlineVariant = StudioLightOutline.copy(alpha = 0.7f),
        error = StudioErrorLight,
        onError = Color.White,
    )
}

@Composable
fun SmartCodeStudioTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    accentPalette: AccentPalette = AccentPalette.SAPPHIRE,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (darkTheme) {
        buildDarkColorScheme(accentPalette)
    } else {
        buildLightColorScheme(accentPalette)
    }

    // Arabic RTL-first layout direction across the entire app
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = StudioShapes,
            content = content,
        )
    }
}
