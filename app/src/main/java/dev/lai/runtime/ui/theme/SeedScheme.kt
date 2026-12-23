package dev.lai.runtime.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Builds a complete Material 3 colour scheme from one colour.
 *
 * Tones are derived in HSL from the seed's hue. Readability is enforced rather than hoped for:
 * text colours on accent fills are chosen by measured contrast, and the accent itself is darkened
 * (light theme) or lightened (dark theme) until text on it reaches [MIN_CONTRAST], the WCAG AA
 * level for normal text. Body text always sits on near-neutral surfaces.
 */
internal object SeedScheme {
    private const val MIN_CONTRAST = 4.5

    fun scheme(seedArgb: Long, dark: Boolean, tinted: Boolean): ColorScheme {
        val (hue, saturation) = hueAndSaturation(Color(seedArgb.toInt()))
        val accentSat = saturation.coerceIn(0.35f, 0.85f)
        val mutedSat = (accentSat * 0.35f).coerceIn(0.12f, 0.4f)
        val tertiaryHue = (hue + 60f) % 360f
        val surfaceSat = if (tinted) 0.18f else 0.05f
        return if (!dark) {
            val primary = readableAccent(hue, accentSat, startLightness = 0.40f, darken = true)
            lightColorScheme(
                primary = primary,
                onPrimary = bestText(primary),
                primaryContainer = tone(hue, accentSat, 0.88f),
                onPrimaryContainer = tone(hue, accentSat, 0.12f),
                secondary = tone(hue, mutedSat, 0.38f),
                onSecondary = Color.White,
                secondaryContainer = tone(hue, mutedSat, 0.88f),
                onSecondaryContainer = tone(hue, mutedSat, 0.12f),
                tertiary = tone(tertiaryHue, mutedSat + 0.2f, 0.38f),
                onTertiary = Color.White,
                tertiaryContainer = tone(tertiaryHue, mutedSat + 0.2f, 0.88f),
                onTertiaryContainer = tone(tertiaryHue, mutedSat + 0.2f, 0.12f),
                background = tone(hue, surfaceSat, 0.975f),
                onBackground = tone(hue, 0.08f, 0.10f),
                surface = tone(hue, surfaceSat, 0.975f),
                onSurface = tone(hue, 0.08f, 0.10f),
                surfaceVariant = tone(hue, surfaceSat + 0.05f, 0.88f),
                onSurfaceVariant = tone(hue, 0.08f, 0.28f),
                surfaceContainerLowest = Color.White,
                surfaceContainerLow = tone(hue, surfaceSat, 0.955f),
                surfaceContainer = tone(hue, surfaceSat, 0.935f),
                surfaceContainerHigh = tone(hue, surfaceSat, 0.915f),
                surfaceContainerHighest = tone(hue, surfaceSat, 0.895f),
                outline = tone(hue, 0.06f, 0.46f),
                outlineVariant = tone(hue, 0.08f, 0.78f),
                error = Color(0xFFBA1A1A),
                errorContainer = Color(0xFFFFDAD6),
                onErrorContainer = Color(0xFF410002),
            )
        } else {
            val primary = readableAccent(hue, accentSat, startLightness = 0.72f, darken = false)
            darkColorScheme(
                primary = primary,
                onPrimary = bestText(primary),
                primaryContainer = tone(hue, accentSat, 0.28f),
                onPrimaryContainer = tone(hue, accentSat, 0.90f),
                secondary = tone(hue, mutedSat, 0.76f),
                onSecondary = tone(hue, mutedSat, 0.15f),
                secondaryContainer = tone(hue, mutedSat, 0.28f),
                onSecondaryContainer = tone(hue, mutedSat, 0.90f),
                tertiary = tone(tertiaryHue, mutedSat + 0.2f, 0.76f),
                onTertiary = tone(tertiaryHue, mutedSat + 0.2f, 0.15f),
                tertiaryContainer = tone(tertiaryHue, mutedSat + 0.2f, 0.28f),
                onTertiaryContainer = tone(tertiaryHue, mutedSat + 0.2f, 0.90f),
                background = tone(hue, surfaceSat, 0.07f),
                onBackground = tone(hue, 0.08f, 0.90f),
                surface = tone(hue, surfaceSat, 0.07f),
                onSurface = tone(hue, 0.08f, 0.90f),
                surfaceVariant = tone(hue, surfaceSat, 0.26f),
                onSurfaceVariant = tone(hue, 0.08f, 0.78f),
                surfaceContainerLowest = tone(hue, surfaceSat, 0.045f),
                surfaceContainerLow = tone(hue, surfaceSat, 0.10f),
                surfaceContainer = tone(hue, surfaceSat, 0.12f),
                surfaceContainerHigh = tone(hue, surfaceSat, 0.155f),
                surfaceContainerHighest = tone(hue, surfaceSat, 0.19f),
                outline = tone(hue, 0.06f, 0.56f),
                outlineVariant = tone(hue, 0.08f, 0.26f),
                error = Color(0xFFFFB4AB),
                errorContainer = Color(0xFF93000A),
                onErrorContainer = Color(0xFFFFDAD6),
            )
        }
    }

    private fun readableAccent(hue: Float, saturation: Float, startLightness: Float, darken: Boolean): Color {
        var lightness = startLightness
        var color = tone(hue, saturation, lightness)
        repeat(30) {
            if (contrast(color, bestText(color)) >= MIN_CONTRAST) return color
            lightness = if (darken) lightness - 0.02f else lightness + 0.02f
            color = tone(hue, saturation, lightness.coerceIn(0.05f, 0.95f))
        }
        return color
    }

    fun bestText(background: Color): Color =
        if (contrast(background, Color.White) >= contrast(background, Color.Black)) Color.White else Color.Black

    fun contrast(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return max(la, lb) / min(la, lb)
    }

    private fun tone(hue: Float, saturation: Float, lightness: Float): Color =
        Color.hsl(hue, saturation.coerceIn(0f, 1f), lightness.coerceIn(0f, 1f))

    private fun hueAndSaturation(color: Color): Pair<Float, Float> {
        val r = color.red
        val g = color.green
        val b = color.blue
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        if (delta == 0f) return 0f to 0f
        val lightness = (maxC + minC) / 2f
        val saturation = delta / (1f - abs(2f * lightness - 1f))
        val hue = when (maxC) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        return ((hue + 360f) % 360f) to saturation.coerceIn(0f, 1f)
    }
}
