package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Layered Dark Navy Glassmorphism Palette
val ObsBgTop = Color(0xFF030712)
val ObsBgBottom = Color(0xFF071024)
val ObsPanelBg = Color(0xCC0C1730)
val ObsPanelInnerBg = Color(0xB8142447)
val ObsPanelRowDivider = Color(0x385AA7FF)
val ObsHeaderBg = Color(0xD9071024)

val ObsNeonBlue = Color(0xFF1E88FF)
val ObsElectricCyan = Color(0xFF22E1FF)
val ObsGlowBlue = Color(0xFF0F6FFF)

val ObsActiveBlueStart = Color(0xFF0F7BFF)
val ObsActiveBlueEnd = Color(0xFF00D4FF)

val ObsLiveRed = Color(0xFFFF334B)
val ObsOnAirBg = Color(0xBF08291A)
val ObsOnAirBorder = Color(0xFF1CE06B)
val ObsOnAirDot = Color(0xFF2EFF80)

val ObsTextPrimary = Color(0xFFF4F8FF)
val ObsTextSecondary = Color(0xFFB3C7E6)
val ObsTextMuted = Color(0xFF6E86AD)

val ObsVuGreen = Color(0xFF00E664)
val ObsVuYellow = Color(0xFFFFD833)
val ObsVuOrange = Color(0xFFFF7A1A)
val ObsVuRed = Color(0xFFFF2452)
val ObsVuUnlit = Color(0x661C2B47)

val ObsBadgeBg = Color(0xBD061126)
val ObsButtonDarkBg = Color(0x9E0E1D3B)
val ObsButtonDarkBorder = Color(0x523E82FF)
val ObsSliderTrackDark = Color(0x80213559)
val ObsYoutubeRed = Color(0xFFFF1A1A)
val ObsFacebookBlue = Color(0xFF1877F2)
val ObsTwitchPurple = Color(0xFF9146FF)
val ObsCustomSlate = Color(0xFF0091FF)
val ObsReconnectOrange = Color(0xFFFF9F1C)

@Immutable
data class ObsPalette(
    val isLight: Boolean = false,
    val bgTop: Color = ObsBgTop,
    val bgBottom: Color = ObsBgBottom,
    val panelBg: Color = ObsPanelBg,
    val panelInnerBg: Color = ObsPanelInnerBg,
    val divider: Color = ObsPanelRowDivider,
    val headerBg: Color = ObsHeaderBg,
    val neonBorder: Color = ObsNeonBlue,
    val neonGlow: Color = ObsElectricCyan,
    val activeGradientStart: Color = ObsActiveBlueStart,
    val activeGradientEnd: Color = ObsActiveBlueEnd,
    val textPrimary: Color = ObsTextPrimary,
    val textSecondary: Color = ObsTextSecondary,
    val textMuted: Color = ObsTextMuted,
    val liveRed: Color = ObsLiveRed,
    val warningOrange: Color = ObsReconnectOrange,
    val onAirBg: Color = ObsOnAirBg,
    val onAirBorder: Color = ObsOnAirBorder,
    val onAirDot: Color = ObsOnAirDot,
    val buttonNeutralBg: Color = ObsButtonDarkBg,
    val buttonNeutralBorder: Color = ObsButtonDarkBorder,
    val sliderInactiveTrack: Color = ObsSliderTrackDark,
    val vuUnlit: Color = ObsVuUnlit
)

fun paletteForThemeName(themeName: String): ObsPalette = when (themeName) {
    "Cyber Cyan" -> ObsPalette(
        bgTop = Color(0xFF020914),
        bgBottom = Color(0xFF051426),
        neonBorder = Color(0xFF00C4FF),
        neonGlow = Color(0xFF47F0FF),
        activeGradientStart = Color(0xFF008FD9),
        activeGradientEnd = Color(0xFF00E5FF)
    )
    "Deep Indigo" -> ObsPalette(
        bgTop = Color(0xFF050614),
        bgBottom = Color(0xFF0C102B),
        neonBorder = Color(0xFF5472FF),
        neonGlow = Color(0xFF7FA3FF),
        activeGradientStart = Color(0xFF4260FF),
        activeGradientEnd = Color(0xFF6E9BFF)
    )
    "Light Theme" -> ObsPalette(
        isLight = true,
        bgTop = Color(0xFFF1F6FD),
        bgBottom = Color(0xFFE2ECF9),
        panelBg = Color(0xE6FFFFFF),
        panelInnerBg = Color(0xCCEFF5FF),
        divider = Color(0x66B5CCE8),
        headerBg = Color(0xF0FFFFFF),
        neonBorder = Color(0xFF0072F5),
        neonGlow = Color(0xFF00A3FF),
        activeGradientStart = Color(0xFF006EE6),
        activeGradientEnd = Color(0xFF00B4FF),
        textPrimary = Color(0xFF0A162B),
        textSecondary = Color(0xFF43597D),
        textMuted = Color(0xFF7489AA),
        liveRed = Color(0xFFE51932),
        warningOrange = Color(0xFFE67E00),
        onAirBg = Color(0xE0E4FAEE),
        onAirBorder = Color(0xFF14AE52),
        onAirDot = Color(0xFF0F9C48),
        buttonNeutralBg = Color(0xCCEAF2FC),
        buttonNeutralBorder = Color(0x99AEC6E8),
        sliderInactiveTrack = Color(0xFFC8D8EE),
        vuUnlit = Color(0xFFD3DFEE)
    )
    else -> ObsPalette()
}
