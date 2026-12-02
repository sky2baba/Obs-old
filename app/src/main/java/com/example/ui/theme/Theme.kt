package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

val LocalObsPalette = staticCompositionLocalOf { ObsPalette() }

@Composable
fun ObsStudioTheme(
    themeName: String = "Neon Blue",
    content: @Composable () -> Unit
) {
    val palette = paletteForThemeName(themeName)
    val colorScheme = if (palette.isLight) {
        lightColorScheme(
            primary = palette.neonBorder,
            onPrimary = Color.White,
            secondary = palette.neonGlow,
            onSecondary = Color.White,
            background = palette.bgTop,
            onBackground = palette.textPrimary,
            surface = palette.panelBg,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.panelInnerBg,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.neonBorder,
            error = palette.liveRed,
            onError = Color.White
        )
    } else {
        darkColorScheme(
            primary = palette.neonBorder,
            onPrimary = Color.White,
            secondary = palette.neonGlow,
            onSecondary = Color.White,
            background = palette.bgTop,
            onBackground = palette.textPrimary,
            surface = palette.panelBg,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.panelInnerBg,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.neonBorder,
            error = palette.liveRed,
            onError = Color.White
        )
    }

    CompositionLocalProvider(LocalObsPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ObsTypography,
            content = content
        )
    }
}
