@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.norypt.ashes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.norypt.ashes.R

/**
 * The two official Norypt palettes.
 *
 * Light is norypt.com: page grey `#F5F7FA`, white cards, navy `#0B132B` for text and the
 * brand band, blue `#3A76F0` for actions, green `#2D9E5F`, red `#EF4136`.
 * Dark is the Norypt app token set (DESIGN_TOKENS.md): `#0A0C10` / `#0D1117` / `#141B26`
 * surfaces, `#E2E8F0` text, `#4A9EFF` accent with dark-on-vivid content, and the same
 * semantic hues. Screens read colours only from here, never as literals.
 */
data class NoryptPalette(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val surfaceHigh: Color,
    val border: Color,
    val text: Color,
    val muted: Color,
    val mutedDeep: Color,
    val accent: Color,
    val onAccent: Color,
    val accentDim: Color,
    val onAccentDim: Color,
    val green: Color,
    val greenDim: Color,
    val onGreenDim: Color,
    val red: Color,
    val redDim: Color,
    val onRedDim: Color,
    val amber: Color,
    val amberDim: Color,
    val onAmberDim: Color,
    val band: Color,
    val onBand: Color,
    val onBandMuted: Color,
)

val LightPalette = NoryptPalette(
    isDark = false,
    bg = Color(0xFFF5F7FA),
    surface = Color(0xFFFFFFFF),
    surfaceAlt = Color(0xFFF3F5F8),
    surfaceHigh = Color(0xFFEAEDF2),
    border = Color(0xFFE3E8EF),
    text = Color(0xFF0B132B),
    muted = Color(0xFF5B6B84),
    mutedDeep = Color(0xFF9AA5B8),
    accent = Color(0xFF3A76F0),
    onAccent = Color(0xFFFFFFFF),
    accentDim = Color(0xFFE8F0FE),
    onAccentDim = Color(0xFF1D428A),
    green = Color(0xFF2D9E5F),
    greenDim = Color(0xFFE4F5EA),
    onGreenDim = Color(0xFF1B6B3E),
    red = Color(0xFFEF4136),
    redDim = Color(0xFFFDE8E6),
    onRedDim = Color(0xFFA8281F),
    amber = Color(0xFFD29922),
    amberDim = Color(0xFFFBF1DA),
    onAmberDim = Color(0xFF7A5300),
    band = Color(0xFF0B132B),
    onBand = Color(0xFFFFFFFF),
    onBandMuted = Color(0xFFA9B4C6),
)

val DarkPalette = NoryptPalette(
    isDark = true,
    bg = Color(0xFF0A0C10),
    surface = Color(0xFF0D1117),
    surfaceAlt = Color(0xFF141B26),
    surfaceHigh = Color(0xFF1A2230),
    border = Color(0xFF1E2530),
    text = Color(0xFFE2E8F0),
    muted = Color(0xFF8892A4),
    mutedDeep = Color(0xFF4A5568),
    accent = Color(0xFF4A9EFF),
    onAccent = Color(0xFF0A0C10),
    accentDim = Color(0xFF0F1E36),
    onAccentDim = Color(0xFF9CC7FF),
    green = Color(0xFF22C55E),
    greenDim = Color(0xFF0F2A1B),
    onGreenDim = Color(0xFF7EE2A8),
    red = Color(0xFFEF4444),
    redDim = Color(0xFF3A1416),
    onRedDim = Color(0xFFFCA5A5),
    amber = Color(0xFFD29922),
    amberDim = Color(0xFF2E2410),
    onAmberDim = Color(0xFFF0C060),
    band = Color(0xFF0D1117),
    onBand = Color(0xFFE2E8F0),
    onBandMuted = Color(0xFF8892A4),
)

val LocalNorypt = staticCompositionLocalOf { LightPalette }

/** `Ashes.colors.accent` in screens. */
object Ashes {
    val colors: NoryptPalette
        @Composable @ReadOnlyComposable get() = LocalNorypt.current
}

/** Manrope, the norypt.com typeface, bundled as a variable font (OFL, see docs/licenses). */
private val Manrope = FontFamily(
    Font(R.font.manrope, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.manrope, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.manrope, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.manrope, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(R.font.manrope, FontWeight.ExtraBold, variationSettings = FontVariation.Settings(FontVariation.weight(800))),
)

private val AshesTypography = Typography(
    displayLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = 56.sp, lineHeight = 60.sp, letterSpacing = (-1.5).sp),
    displayMedium = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-1).sp),
    headlineLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.4.sp),
)

private val AshesShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun NoryptPalette.toScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentDim,
        onPrimaryContainer = onAccentDim,
        inversePrimary = accent,
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = surfaceAlt,
        onSecondaryContainer = text,
        tertiary = Color(0xFF229ED9),
        onTertiary = onAccent,
        tertiaryContainer = accentDim,
        onTertiaryContainer = onAccentDim,
        background = bg,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = surfaceAlt,
        onSurfaceVariant = muted,
        surfaceTint = surface,
        inverseSurface = text,
        inverseOnSurface = surface,
        error = red,
        onError = Color.White,
        errorContainer = redDim,
        onErrorContainer = onRedDim,
        outline = border,
        outlineVariant = border,
        scrim = Color(0x990A0C10),
        surfaceBright = surface,
        surfaceDim = bg,
        surfaceContainer = surfaceAlt,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerHighest = surfaceHigh,
        surfaceContainerLow = surface,
        surfaceContainerLowest = surface,
    )
}

@Composable
fun AshesTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    CompositionLocalProvider(LocalNorypt provides palette) {
        MaterialTheme(colorScheme = palette.toScheme(), typography = AshesTypography, shapes = AshesShapes, content = content)
    }
}
