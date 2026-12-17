package com.musehelm.app.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.musehelm.app.model.ThemeMode

@Immutable
data class ExpressivePalette(
    val isDark: Boolean,
    val bgTop: Color,
    val bgMid: Color,
    val bgBottom: Color,
    val cardSurface: Color,
    val cardBorder: Color,
    val pillTrack: Color,
    val pillActiveBg: Color,
    val pillActiveText: Color,
    val inkPrimary: Color,
    val inkMuted: Color,
    val accentPrimary: Color,
    val accentSecondary: Color,
    val accentMint: Color,
    val accentCoral: Color,
    val accentDanger: Color,
    val tilePrimaryBg: Color,
    val tilePrimaryInk: Color,
    val tileSecondaryBg: Color,
    val tileSecondaryInk: Color,
    val tileTertiaryBg: Color,
    val tileTertiaryInk: Color,
    val tileDangerBg: Color,
    val tileDangerInk: Color,
    val tileNeutralBg: Color,
    val tileNeutralInk: Color,
    val voiceGradStart: Color,
    val voiceGradEnd: Color,
    val voiceRecStart: Color,
    val voiceRecEnd: Color,
)

val LightExpressivePalette = ExpressivePalette(
    isDark = false,
    bgTop = Color(0xFFF3EEFF),       // Soft Lavender Cloud
    bgMid = Color(0xFFEAFBFF),       // Airy Sky Mist
    bgBottom = Color(0xFFEDFDF3),    // Fresh Mint Dew
    cardSurface = Color(0xDEFFFFFF), // Luminous Frosted White
    cardBorder = Color(0x387C3AED),  // Delicate Lavender Rim
    pillTrack = Color(0x1A6366F1),
    pillActiveBg = Color(0xFF6366F1),
    pillActiveText = Color(0xFFFFFFFF),
    inkPrimary = Color(0xFF1E1B4B),
    inkMuted = Color(0xFF5B618A),
    accentPrimary = Color(0xFF6366F1),
    accentSecondary = Color(0xFF06B6D4),
    accentMint = Color(0xFF10B981),
    accentCoral = Color(0xFFF97316),
    accentDanger = Color(0xFFE11D48),
    tilePrimaryBg = Color(0xFFE0E7FF),
    tilePrimaryInk = Color(0xFF3730A3),
    tileSecondaryBg = Color(0xFFE0F2FE),
    tileSecondaryInk = Color(0xFF075985),
    tileTertiaryBg = Color(0xFFDCFCE7),
    tileTertiaryInk = Color(0xFF166534),
    tileDangerBg = Color(0xFFFFE4E6),
    tileDangerInk = Color(0xFF9F1239),
    tileNeutralBg = Color(0xFFF8FAFC),
    tileNeutralInk = Color(0xFF1E293B),
    voiceGradStart = Color(0xFF6366F1),
    voiceGradEnd = Color(0xFF06B6D4),
    voiceRecStart = Color(0xFFEC4899),
    voiceRecEnd = Color(0xFFF59E0B),
)

// Airy velvet indigo-slate dark mode (never gloomy pure black; OLED pure black is strictly for idle standby)
val DarkExpressivePalette = ExpressivePalette(
    isDark = true,
    bgTop = Color(0xFF1E1B33),
    bgMid = Color(0xFF162438),
    bgBottom = Color(0xFF162C29),
    cardSurface = Color(0xD4272440),
    cardBorder = Color(0x38A78BFA),
    pillTrack = Color(0x1FFFFFFF),
    pillActiveBg = Color(0xFF818CF8),
    pillActiveText = Color(0xFF0F172A),
    inkPrimary = Color(0xFFEEF2FF),
    inkMuted = Color(0xFFA5B4FC),
    accentPrimary = Color(0xFF818CF8),
    accentSecondary = Color(0xFF22D3EE),
    accentMint = Color(0xFF34D399),
    accentCoral = Color(0xFFFB923C),
    accentDanger = Color(0xFFFB7185),
    tilePrimaryBg = Color(0xFF312E81),
    tilePrimaryInk = Color(0xFFE0E7FF),
    tileSecondaryBg = Color(0xFF164E63),
    tileSecondaryInk = Color(0xFFCFFAFE),
    tileTertiaryBg = Color(0xFF14532D),
    tileTertiaryInk = Color(0xFFDCFCE7),
    tileDangerBg = Color(0xFF4C0519),
    tileDangerInk = Color(0xFFFFE4E6),
    tileNeutralBg = Color(0xFF322E4D),
    tileNeutralInk = Color(0xFFF1F5F9),
    voiceGradStart = Color(0xFF818CF8),
    voiceGradEnd = Color(0xFF22D3EE),
    voiceRecStart = Color(0xFFF472B6),
    voiceRecEnd = Color(0xFFFBBF24),
)

val LocalExpressivePalette = staticCompositionLocalOf { LightExpressivePalette }

object ExpressiveMotion {
    fun <T> snappy() = spring<T>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMedium,
    )

    fun <T> bouncy() = spring<T>(
        dampingRatio = 0.62f,
        stiffness = Spring.StiffnessMediumLow,
    )

    fun <T> gentle() = spring<T>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessLow,
    )
}

@Composable
fun MuseHelmTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val palette = if (useDark) DarkExpressivePalette else LightExpressivePalette
    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.accentPrimary,
            secondary = palette.accentSecondary,
            tertiary = palette.accentMint,
            background = palette.bgTop,
            surface = palette.cardSurface,
            onBackground = palette.inkPrimary,
            onSurface = palette.inkPrimary,
        )
    } else {
        lightColorScheme(
            primary = palette.accentPrimary,
            secondary = palette.accentSecondary,
            tertiary = palette.accentMint,
            background = palette.bgTop,
            surface = palette.cardSurface,
            onBackground = palette.inkPrimary,
            onSurface = palette.inkPrimary,
        )
    }

    CompositionLocalProvider(LocalExpressivePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}
