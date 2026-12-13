// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Colors taken straight from stpaulmesh.com's stylesheet (light and dark modes).
 * The old palette (navy #1D3557, forest #1B4332) didn't match the site.
 */
object StPaulMeshPalette {
    // Light (site :root)
    val Cream = Color(0xFFFDF6EC)      // --bg
    val Ink = Color(0xFF243320)        // --fg
    val Moss = Color(0xFF5A6650)       // --muted
    val Card = Color(0xFFFFFBF3)       // --card
    val Line = Color(0xFFE8DCC3)       // --line
    val Green = Color(0xFF2D6A2E)      // --accent
    val Bronze = Color(0xFF98600F)     // --accent2
    val Gold = Color(0xFFF0A030)       // --gold (rules, highlights, focus)
    val Wave = Color(0xFF4A8F4A)       // --wave (signal graphics)

    // Dark (site prefers-color-scheme: dark)
    val NightBg = Color(0xFF111912)
    val NightFg = Color(0xFFF1EAD8)
    val NightMuted = Color(0xFFA9B79F)
    val NightCard = Color(0xFF1A251B)
    val NightLine = Color(0xFF2D3B2E)
    val NightGreen = Color(0xFF86C986)
    val NightAmber = Color(0xFFF0B048)
    val NightWave = Color(0xFF6FB36F)

    // One color per protocol, chosen to sit inside the site palette and stay apart for color-blind users.
    val Meshtastic = Color(0xFF2D6A2E)   // site green
    val MeshCore = Color(0xFF2B6F8C)     // river blue (Mississippi)
    val Aprs = Color(0xFF7A4E9B)         // lilac purple (APRS, ham radio)
    val AprsDark = Color(0xFFC3A3DD)
    val Reticulum = Color(0xFF98600F)    // bronze
    val MeshtasticDark = Color(0xFF86C986)
    val MeshCoreDark = Color(0xFF7CC3E0)
    val ReticulumDark = Color(0xFFF0B048)
    val Danger = Color(0xFFB3261E)       // site .warn border (SOS, wipe)

    // West 7th accents used in illustrations (Highbridge design canvas).
    val SchmidtBrick = Color(0xFF8E3B2B)
    val BrickLight = Color(0xFFC48B7E)
    val River = Color(0xFFBCD9E4)
    val Parchment = Color(0xFFF4EAD8)
    val Stone = Color(0xFFC9BFA8)
    val GreenSoft = Color(0xFFDCEBD5)
}

private val Light = lightColorScheme(
    primary = StPaulMeshPalette.Green, onPrimary = StPaulMeshPalette.Cream,
    primaryContainer = Color(0xFFDCEBD5), onPrimaryContainer = StPaulMeshPalette.Ink,
    secondaryContainer = Color(0xFFDCEBD5), onSecondaryContainer = StPaulMeshPalette.Ink,
    secondary = StPaulMeshPalette.Bronze, onSecondary = Color.White,
    tertiary = StPaulMeshPalette.Gold, onTertiary = StPaulMeshPalette.Ink,
    background = StPaulMeshPalette.Cream, onBackground = StPaulMeshPalette.Ink,
    surface = StPaulMeshPalette.Card, onSurface = StPaulMeshPalette.Ink,
    surfaceVariant = Color(0xFFF4EAD8), onSurfaceVariant = StPaulMeshPalette.Moss,
    outline = StPaulMeshPalette.Line, outlineVariant = StPaulMeshPalette.Line, error = StPaulMeshPalette.Danger,
    // Warm paper tones for cards and panels, so nothing falls back to Material's default lavender.
    surfaceContainerLowest = Color(0xFFFFFDF8), surfaceContainerLow = Color(0xFFFAF2E5), surfaceContainer = Color(0xFFF6EDDD),
    surfaceContainerHigh = Color(0xFFF2E8D6), surfaceContainerHighest = Color(0xFFEDE2CD),
    surfaceBright = StPaulMeshPalette.Card, surfaceDim = Color(0xFFE9DFCB),
)

private val Dark = darkColorScheme(
    primary = StPaulMeshPalette.NightGreen, onPrimary = StPaulMeshPalette.NightBg,
    primaryContainer = Color(0xFF24402A), onPrimaryContainer = StPaulMeshPalette.NightFg,
    secondaryContainer = Color(0xFF24402A), onSecondaryContainer = StPaulMeshPalette.NightFg,
    secondary = StPaulMeshPalette.NightAmber, onSecondary = StPaulMeshPalette.NightBg,
    tertiary = StPaulMeshPalette.Gold, onTertiary = StPaulMeshPalette.NightBg,
    background = StPaulMeshPalette.NightBg, onBackground = StPaulMeshPalette.NightFg,
    surface = StPaulMeshPalette.NightCard, onSurface = StPaulMeshPalette.NightFg,
    surfaceVariant = Color(0xFF223024), onSurfaceVariant = StPaulMeshPalette.NightMuted,
    outline = StPaulMeshPalette.NightLine, outlineVariant = StPaulMeshPalette.NightLine, error = Color(0xFFF2B8B5),
    surfaceContainerLowest = Color(0xFF0C130D), surfaceContainerLow = Color(0xFF162018), surfaceContainer = Color(0xFF1A251B),
    surfaceContainerHigh = Color(0xFF202C21), surfaceContainerHighest = Color(0xFF273528),
    surfaceBright = Color(0xFF2C3A2D), surfaceDim = StPaulMeshPalette.NightBg,
)

/**
 * Pure black for OLED screens: the night palette with every background and card on true black, so dark pixels
 * switch off. Cards stay a hair lighter and keep their outlines, so panels still read as panels.
 */
private val Oled = Dark.copy(
    background = Color.Black, surface = Color.Black, surfaceDim = Color.Black, surfaceVariant = Color(0xFF0E140F),
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF060906), surfaceContainer = Color(0xFF0A0F0B),
    surfaceContainerHigh = Color(0xFF101711), surfaceContainerHighest = Color(0xFF162017), surfaceBright = Color(0xFF1D281E),
    primaryContainer = Color(0xFF16301B), secondaryContainer = Color(0xFF16301B), outline = Color(0xFF34463A), outlineVariant = Color(0xFF243026),
    inverseSurface = StPaulMeshPalette.NightFg, inverseOnSurface = Color.Black,
)

/** True while a dark theme (night or pure black) is showing. Read this rather than comparing background colours. */
val LocalHbDark = androidx.compose.runtime.staticCompositionLocalOf { false }

/** True while the pure-black (OLED) theme is showing. */
val LocalHbOled = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Headings use the site's italic serif (Georgia on the web, the system serif on Android). */
val DisplayFont = androidx.compose.ui.text.font.FontFamily.Serif

private val HbTypography = androidx.compose.material3.Typography().let { t ->
    val serif = androidx.compose.ui.text.TextStyle(fontFamily = DisplayFont, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    t.copy(
        displaySmall = t.displaySmall.merge(serif), headlineLarge = t.headlineLarge.merge(serif),
        headlineMedium = t.headlineMedium.merge(serif), headlineSmall = t.headlineSmall.merge(serif), titleLarge = t.titleLarge.merge(serif),
    )
}

/**
 * The Highbridge theme. [oled] swaps the night palette for pure black whenever the theme is dark (it has no effect
 * in the light theme), for OLED screens.
 */
@Composable
fun StPaulMeshTheme(darkTheme: Boolean = isSystemInDarkTheme(), accent: Accent = Accent.COMO, oled: Boolean = false, content: @Composable () -> Unit) {
    // Dynamic (wallpaper) color is deliberately off so the app always looks like stpaulmesh.com; the accent is the user's pick.
    val black = darkTheme && oled
    val base = hbColorScheme(darkTheme, oled)
    val scheme = if (accent == Accent.COMO) base else base.copy(
        primary = if (darkTheme) accent.dark else accent.light,
        // On black, the accent's container is darkened a little more so selected rows don't glow.
        primaryContainer = if (black) accent.darkContainer.dim() else if (darkTheme) accent.darkContainer else accent.lightContainer,
        secondaryContainer = if (black) accent.darkContainer.dim() else if (darkTheme) accent.darkContainer else accent.lightContainer,
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalHbDark provides darkTheme, LocalHbOled provides black) {
        MaterialTheme(colorScheme = scheme, typography = HbTypography, content = content)
    }
}

/** The colour scheme for a theme choice, before the accent is applied. */
fun hbColorScheme(darkTheme: Boolean, oled: Boolean) = when {
    darkTheme && oled -> Oled
    darkTheme -> Dark
    else -> Light
}

private fun Color.dim(f: Float = 0.7f) = Color(red * f, green * f, blue * f, alpha)

/** Background behind full-bleed drawings (the skyline, terminals): night green, pure black, or parchment. */
val hbCanvasBackground: Color @Composable get() = when {
    LocalHbOled.current -> Color.Black
    LocalHbDark.current -> StPaulMeshPalette.NightBg
    else -> StPaulMeshPalette.Parchment
}

/** Twelve accent colours, named for Saint Paul. Como green is the stpaulmesh.com default. */
enum class Accent(val label: String, val light: Color, val lightContainer: Color, val dark: Color, val darkContainer: Color) {
    COMO("Como green", Color(0xFF2D6A2E), Color(0xFFDCEBD5), Color(0xFF86C986), Color(0xFF24402A)),
    MISSISSIPPI("Mississippi blue", Color(0xFF2B6F8C), Color(0xFFD5E8F0), Color(0xFF7CC3E0), Color(0xFF173A49)),
    CATHEDRAL("Cathedral copper", Color(0xFF8A5A2B), Color(0xFFF1E1CF), Color(0xFFE0B07E), Color(0xFF43301B)),
    SUMMIT("Summit slate", Color(0xFF4A5A6A), Color(0xFFDDE3EA), Color(0xFFAEC0D2), Color(0xFF28323C)),
    HARRIET("Harriet Island teal", Color(0xFF16736B), Color(0xFFD1ECE8), Color(0xFF74CFC4), Color(0xFF113D39)),
    LILAC("Lilac Way purple", Color(0xFF6B4A92), Color(0xFFE7DDF3), Color(0xFFC5A9E6), Color(0xFF35284A)),
    WINTER("Winter Carnival red", Color(0xFFA32F2F), Color(0xFFF5D9D6), Color(0xFFF09A92), Color(0xFF4C1E1C)),
    FORT_SNELLING("Fort Snelling sandstone", Color(0xFF8C6D1F), Color(0xFFF2E6C4), Color(0xFFE2C46E), Color(0xFF3F3413)),
    PHALEN("Phalen lake blue", Color(0xFF1F5FA8), Color(0xFFD6E3F5), Color(0xFF8DB7EE), Color(0xFF16304F)),
    MEARS("Mears Park magenta", Color(0xFF9B2F6A), Color(0xFFF4D7E6), Color(0xFFEC97C3), Color(0xFF481C33)),
    LANDMARK("Landmark Center brick", Color(0xFF8E3B2B), Color(0xFFF1D8D1), Color(0xFFE39C8C), Color(0xFF45211A)),
    IRVINE("Irvine Park olive", Color(0xFF5C6B1E), Color(0xFFE6EBCB), Color(0xFFC1D178), Color(0xFF2E3512)),
}

/** Light-theme protocol color by stored protocol name ("MESHTASTIC", …); for maps and canvases. */
fun protocolColorOf(name: String): Color = when (name) {
    "MESHTASTIC" -> StPaulMeshPalette.Meshtastic
    "MESHCORE" -> StPaulMeshPalette.MeshCore
    "APRS" -> StPaulMeshPalette.Aprs
    else -> StPaulMeshPalette.Reticulum
}

/** Colour for each protocol, light or dark. */
@Composable
fun protocolColor(p: org.highbridge.core.protocol.ProtocolType): Color {
    val dark = LocalHbDark.current
    return when (p) {
        org.highbridge.core.protocol.ProtocolType.MESHTASTIC -> if (dark) StPaulMeshPalette.MeshtasticDark else StPaulMeshPalette.Meshtastic
        org.highbridge.core.protocol.ProtocolType.MESHCORE -> if (dark) StPaulMeshPalette.MeshCoreDark else StPaulMeshPalette.MeshCore
        org.highbridge.core.protocol.ProtocolType.RETICULUM -> if (dark) StPaulMeshPalette.ReticulumDark else StPaulMeshPalette.Reticulum
        org.highbridge.core.protocol.ProtocolType.APRS -> if (dark) StPaulMeshPalette.AprsDark else StPaulMeshPalette.Aprs
    }
}
