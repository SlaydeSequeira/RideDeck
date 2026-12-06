package com.example.myapplication.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.example.myapplication.R

/**
 * One dark, high-contrast palette, taken from the app icon: near-black with an
 * electric-blue accent, like a motorcycle's instrument cluster at night. The
 * app is read at arm's length in daylight, so text is near-white on
 * near-black. Text and icons placed on [Accent], [Good] or [Warn] should be black.
 */
object RideColors {
    val Background = Color(0xFF07090C)

    /** A tile's background. */
    val Surface = Color(0xFF12161C)

    /** Buttons and anything else raised above a tile. */
    val SurfaceHigh = Color(0xFF1F2630)

    /** Hairlines, gauge tracks and other quiet structure. */
    val Outline = Color(0xFF2B3440)

    val OnSurface = Color(0xFFF4F6F8)

    /** Captions and secondary text. */
    val Muted = Color(0xFF93A0B0)

    /** The one brand colour: highlights, the main action, the live reading on a gauge. */
    val Accent = Color(0xFF2E9BFF)

    /** [Accent] as a faint wash, for fills behind accent-coloured content. */
    val AccentDim = Color(0x332E9BFF)

    /** Going, running, connected. */
    val Good = Color(0xFF34D17B)

    /** Take care: amber. */
    val Warn = Color(0xFFFFB23E)

    /** Stop, end, the red zone. */
    val Danger = Color(0xFFFF4D42)

    val Scrim = Color(0xE607090C)
}

/** The app's typefaces. Use these names instead of naming a font directly. */
object RideFonts {
    /**
     * For the big readings on instruments and their captions: Barlow Semi
     * Condensed, a typeface drawn from road signs and number plates. Its
     * licence is in assets/licenses.
     */
    val Display: FontFamily = FontFamily(
        Font(R.font.barlow_semicondensed_medium, FontWeight.Medium),
        Font(R.font.barlow_semicondensed_semibold, FontWeight.SemiBold),
        Font(R.font.barlow_semicondensed_bold, FontWeight.Bold),
    )
}

@Composable
fun RideTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        // Every role is set, so that Material's own components (switches, text
        // selection handles) never fall back to its default purples.
        colorScheme = darkColorScheme(
            primary = RideColors.Accent,
            onPrimary = Color.Black,
            primaryContainer = RideColors.SurfaceHigh,
            onPrimaryContainer = RideColors.OnSurface,
            secondary = RideColors.Accent,
            onSecondary = Color.Black,
            secondaryContainer = RideColors.SurfaceHigh,
            onSecondaryContainer = RideColors.OnSurface,
            tertiary = RideColors.Good,
            onTertiary = Color.Black,
            tertiaryContainer = RideColors.SurfaceHigh,
            onTertiaryContainer = RideColors.OnSurface,
            background = RideColors.Background,
            onBackground = RideColors.OnSurface,
            surface = RideColors.Surface,
            onSurface = RideColors.OnSurface,
            surfaceVariant = RideColors.SurfaceHigh,
            onSurfaceVariant = RideColors.Muted,
            surfaceDim = RideColors.Background,
            surfaceBright = RideColors.SurfaceHigh,
            surfaceContainerLowest = RideColors.Background,
            surfaceContainerLow = RideColors.Surface,
            surfaceContainer = RideColors.Surface,
            surfaceContainerHigh = RideColors.SurfaceHigh,
            surfaceContainerHighest = RideColors.SurfaceHigh,
            outline = RideColors.Outline,
            outlineVariant = RideColors.Outline,
            error = RideColors.Danger,
            onError = Color.Black,
            scrim = Color.Black,
        ),
        content = content,
    )
}
