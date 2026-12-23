package dev.lai.runtime.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** User-selectable appearance. SYSTEM follows Android's dark-theme setting. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

// A calm teal/indigo palette: high contrast for long reading sessions in Bangla, with one accent
// colour for primary actions and a separate warning colour that is reserved for risk.
private val LightColors = lightColorScheme(
    primary = Color(0xFF0B6B63),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB6EFE5),
    onPrimaryContainer = Color(0xFF00201C),
    secondary = Color(0xFF4A5C92),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE1FF),
    onSecondaryContainer = Color(0xFF02174B),
    tertiary = Color(0xFF8A5100),
    tertiaryContainer = Color(0xFFFFDCBE),
    onTertiaryContainer = Color(0xFF2C1600),
    error = Color(0xFFBA1A1A),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF6FAF8),
    onBackground = Color(0xFF171D1B),
    surface = Color(0xFFF6FAF8),
    onSurface = Color(0xFF171D1B),
    surfaceVariant = Color(0xFFDAE5E1),
    onSurfaceVariant = Color(0xFF3F4946),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F5F2),
    surfaceContainer = Color(0xFFEAEFEC),
    surfaceContainerHigh = Color(0xFFE4EAE7),
    surfaceContainerHighest = Color(0xFFDFE4E1),
    outline = Color(0xFF6F7976),
    outlineVariant = Color(0xFFBEC9C5),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF82D5C9),
    onPrimary = Color(0xFF003732),
    primaryContainer = Color(0xFF00504A),
    onPrimaryContainer = Color(0xFF9FF2E5),
    secondary = Color(0xFFB5C4FF),
    onSecondary = Color(0xFF1A2D60),
    secondaryContainer = Color(0xFF324478),
    onSecondaryContainer = Color(0xFFDCE1FF),
    tertiary = Color(0xFFFFB871),
    tertiaryContainer = Color(0xFF693C00),
    onTertiaryContainer = Color(0xFFFFDCBE),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0F1513),
    onBackground = Color(0xFFDEE4E1),
    surface = Color(0xFF0F1513),
    onSurface = Color(0xFFDEE4E1),
    surfaceVariant = Color(0xFF3F4946),
    onSurfaceVariant = Color(0xFFBEC9C5),
    surfaceContainerLowest = Color(0xFF0A0F0E),
    surfaceContainerLow = Color(0xFF171D1B),
    surfaceContainer = Color(0xFF1B211F),
    surfaceContainerHigh = Color(0xFF252B29),
    surfaceContainerHighest = Color(0xFF303634),
    outline = Color(0xFF899390),
    outlineVariant = Color(0xFF3F4946),
)

// Bangla script needs more line height than Latin for its matras and conjuncts to stay legible.
private val LaiTypography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, lineHeight = 34.sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, lineHeight = 30.sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, lineHeight = 26.sp),
        bodyLarge = base.bodyLarge.copy(lineHeight = 26.sp),
        bodyMedium = base.bodyMedium.copy(lineHeight = 22.sp),
        bodySmall = base.bodySmall.copy(lineHeight = 19.sp),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Medium),
    )
}

private fun laiShapes(corners: CornerStyle): Shapes {
    val scale = when (corners) {
        CornerStyle.COMPACT -> 0.5f
        CornerStyle.STANDARD -> 1f
        CornerStyle.ROUND -> 1.4f
    }
    return Shapes(
        extraSmall = RoundedCornerShape((8 * scale).dp),
        small = RoundedCornerShape((12 * scale).dp),
        medium = RoundedCornerShape((16 * scale).dp),
        large = RoundedCornerShape((24 * scale).dp),
        extraLarge = RoundedCornerShape((28 * scale).dp),
    )
}

/** The active appearance, for parts that read it directly (chat bubbles, chat background). */
val LocalAppearance = staticCompositionLocalOf { Appearance() }

/** Whether the resolved theme is dark, for parts that need it beyond the colour scheme. */
val LocalDarkTheme = staticCompositionLocalOf { false }

@Composable
fun LaiTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    appearance: Appearance = Appearance(),
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val look = appearance.sanitized()
    val context = LocalContext.current
    val colors = when (look.palette) {
        PaletteSource.LAI -> if (look.background == BackgroundStyle.TINTED) {
            SeedScheme.scheme(Appearance.DEFAULT_SEED, dark, tinted = true)
        } else if (dark) DarkColors else LightColors
        PaletteSource.WALLPAPER -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else if (dark) DarkColors else LightColors
        PaletteSource.CUSTOM -> SeedScheme.scheme(look.seedArgb, dark, look.background == BackgroundStyle.TINTED)
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalAppearance provides look,
        LocalDarkTheme provides dark,
        // Text size is applied as an extra font scale on top of the phone's own setting, so the
        // user's accessibility choice is kept and LAI's own choice multiplies it.
        LocalDensity provides Density(density.density, density.fontScale * look.textScale),
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = LaiTypography,
            shapes = laiShapes(look.corners),
            content = content,
        )
    }
}
