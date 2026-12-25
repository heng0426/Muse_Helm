package com.musehelm.app.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.musehelm.app.model.ThemeMode

@Immutable
data class KeycapTone(
    val face: Color,
    val facePressed: Color,
    val lip: Color,
    val rim: Color,
    val iconBg: Color,
    val ink: Color,
    val badgeBg: Color,
)

@Immutable
data class ExpressivePalette(
    val isDark: Boolean,
    val bgTop: Color,
    val bgMid: Color,
    val bgBottom: Color,
    val auroraA: Color,
    val auroraB: Color,
    val auroraC: Color,
    val deckSurface: Color,
    val deckElevated: Color,
    val deckRecessed: Color,
    val deckBorder: Color,
    val specularRim: Color,
    val pillTrack: Color,
    val pillIndicator: Color,
    val pillActiveInk: Color,
    val pillIdleInk: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val accentPrimary: Color,
    val accentSecondary: Color,
    val accentMint: Color,
    val accentCoral: Color,
    val accentDanger: Color,
    val keyPrimary: KeycapTone,
    val keySecondary: KeycapTone,
    val keyTertiary: KeycapTone,
    val keyDanger: KeycapTone,
    val keyNeutral: KeycapTone,
    val voiceIdleStart: Color,
    val voiceIdleEnd: Color,
    val voiceRecStart: Color,
    val voiceRecEnd: Color,
    val voiceBusyStart: Color,
    val voiceBusyEnd: Color,
    val padSurface: Color,
    val padDot: Color,
    val padGlowCursor: Color,
    val padGlowMouse: Color,
    val standbyClockInk: Color,
    val standbySubInk: Color,
)

/**
 * Luminous Pastel Studio — bright, clean, airy Material 3 Expressive light theme
 * with distinct 3D physical keycap depth lips and >=4.5:1 text contrast.
 */
val LightExpressivePalette = ExpressivePalette(
    isDark = false,
    bgTop = Color(0xFFF3F0FF),
    bgMid = Color(0xFFEDF7FF),
    bgBottom = Color(0xFFEEFBF5),
    auroraA = Color(0xFF818CF8),
    auroraB = Color(0xFF38BDF8),
    auroraC = Color(0xFF34D399),
    deckSurface = Color(0xEBFFFFFF),
    deckElevated = Color(0xFFFFFFFF),
    deckRecessed = Color(0xFFEAEFF8),
    deckBorder = Color(0x285B5CE6),
    specularRim = Color(0xCCFFFFFF),
    pillTrack = Color(0x184F46E5),
    pillIndicator = Color(0xFFFFFFFF),
    pillActiveInk = Color(0xFF4338CA),
    pillIdleInk = Color(0xFF5B6280),
    inkPrimary = Color(0xFF16162E),
    inkSecondary = Color(0xFF484E6B),
    inkMuted = Color(0xFF6B7290),
    accentPrimary = Color(0xFF5B5CE6),
    accentSecondary = Color(0xFF0EA5E9),
    accentMint = Color(0xFF10B981),
    accentCoral = Color(0xFFF97316),
    accentDanger = Color(0xFFE11D48),
    keyPrimary = KeycapTone(
        face = Color(0xFFE6E9FF),
        facePressed = Color(0xFFD5DBFF),
        lip = Color(0xFFB5BFF9),
        rim = Color(0x88FFFFFF),
        iconBg = Color(0xFF5B5CE6),
        ink = Color(0xFF231F6B),
        badgeBg = Color(0x225B5CE6),
    ),
    keySecondary = KeycapTone(
        face = Color(0xFFE0F4FE),
        facePressed = Color(0xFFC9EBFC),
        lip = Color(0xFF9DD7F5),
        rim = Color(0x88FFFFFF),
        iconBg = Color(0xFF0284C7),
        ink = Color(0xFF0C4A6E),
        badgeBg = Color(0x220284C7),
    ),
    keyTertiary = KeycapTone(
        face = Color(0xFFDDFCEB),
        facePressed = Color(0xFFC2F7DB),
        lip = Color(0xFF8FE5B9),
        rim = Color(0x88FFFFFF),
        iconBg = Color(0xFF059669),
        ink = Color(0xFF064E3B),
        badgeBg = Color(0x22059669),
    ),
    keyDanger = KeycapTone(
        face = Color(0xFFFFE5EA),
        facePressed = Color(0xFFFFCDD8),
        lip = Color(0xFFF7A8BA),
        rim = Color(0x88FFFFFF),
        iconBg = Color(0xFFE11D48),
        ink = Color(0xFF881337),
        badgeBg = Color(0x22E11D48),
    ),
    keyNeutral = KeycapTone(
        face = Color(0xFFFAFBFF),
        facePressed = Color(0xFFEDEFFA),
        lip = Color(0xFFD6DCF0),
        rim = Color(0xCCFFFFFF),
        iconBg = Color(0xFF475569),
        ink = Color(0xFF1E243B),
        badgeBg = Color(0x16334155),
    ),
    voiceIdleStart = Color(0xFF5B5CE6),
    voiceIdleEnd = Color(0xFF0EA5E9),
    voiceRecStart = Color(0xFFF43F5E),
    voiceRecEnd = Color(0xFFF97316),
    voiceBusyStart = Color(0xFF6366F1),
    voiceBusyEnd = Color(0xFF10B981),
    padSurface = Color(0xFFF7F8FF),
    padDot = Color(0xFF6366F1),
    padGlowCursor = Color(0xFF5B5CE6),
    padGlowMouse = Color(0xFFF97316),
    standbyClockInk = Color(0xFF64748B),
    standbySubInk = Color(0xFF475569),
)

/**
 * Velvet Indigo Studio — airy, refined twilight dark mode (never gloomy black;
 * pure #000000 is reserved strictly for AMOLED idle burn-in standby).
 */
val DarkExpressivePalette = ExpressivePalette(
    isDark = true,
    bgTop = Color(0xFF18172E),
    bgMid = Color(0xFF142136),
    bgBottom = Color(0xFF122726),
    auroraA = Color(0xFF818CF8),
    auroraB = Color(0xFF22D3EE),
    auroraC = Color(0xFF34D399),
    deckSurface = Color(0xDE22213C),
    deckElevated = Color(0xFF2A2949),
    deckRecessed = Color(0xFF16152B),
    deckBorder = Color(0x36A5B4FC),
    specularRim = Color(0x22FFFFFF),
    pillTrack = Color(0x260E0D1F),
    pillIndicator = Color(0xFF363560),
    pillActiveInk = Color(0xFFEEF2FF),
    pillIdleInk = Color(0xFFA5B0D6),
    inkPrimary = Color(0xFFF1F4FF),
    inkSecondary = Color(0xFFC5CEEE),
    inkMuted = Color(0xFF9AA6CE),
    accentPrimary = Color(0xFF818CF8),
    accentSecondary = Color(0xFF38BDF8),
    accentMint = Color(0xFF34D399),
    accentCoral = Color(0xFFFB923C),
    accentDanger = Color(0xFFFB7185),
    keyPrimary = KeycapTone(
        face = Color(0xFF333075),
        facePressed = Color(0xFF3E3A8A),
        lip = Color(0xFF1E1B4B),
        rim = Color(0x2EFFFFFF),
        iconBg = Color(0xFF818CF8),
        ink = Color(0xFFEEF2FF),
        badgeBg = Color(0x33A5B4FC),
    ),
    keySecondary = KeycapTone(
        face = Color(0xFF1B4561),
        facePressed = Color(0xFF225575),
        lip = Color(0xFF0E293D),
        rim = Color(0x2EFFFFFF),
        iconBg = Color(0xFF38BDF8),
        ink = Color(0xFFE0F2FE),
        badgeBg = Color(0x3338BDF8),
    ),
    keyTertiary = KeycapTone(
        face = Color(0xFF194B3A),
        facePressed = Color(0xFF205E49),
        lip = Color(0xFF0D2D22),
        rim = Color(0x2EFFFFFF),
        iconBg = Color(0xFF34D399),
        ink = Color(0xFFDCFCE7),
        badgeBg = Color(0x3334D399),
    ),
    keyDanger = KeycapTone(
        face = Color(0xFF5A1D35),
        facePressed = Color(0xFF6E2442),
        lip = Color(0xFF380F20),
        rim = Color(0x2EFFFFFF),
        iconBg = Color(0xFFFB7185),
        ink = Color(0xFFFFE4E6),
        badgeBg = Color(0x33FB7185),
    ),
    keyNeutral = KeycapTone(
        face = Color(0xFF2C2B4B),
        facePressed = Color(0xFF36355B),
        lip = Color(0xFF191831),
        rim = Color(0x24FFFFFF),
        iconBg = Color(0xFF64748B),
        ink = Color(0xFFF1F5F9),
        badgeBg = Color(0x26FFFFFF),
    ),
    voiceIdleStart = Color(0xFF7C83FA),
    voiceIdleEnd = Color(0xFF22D3EE),
    voiceRecStart = Color(0xFFFB7185),
    voiceRecEnd = Color(0xFFFB923C),
    voiceBusyStart = Color(0xFF818CF8),
    voiceBusyEnd = Color(0xFF34D399),
    padSurface = Color(0xFF191830),
    padDot = Color(0xFF818CF8),
    padGlowCursor = Color(0xFF818CF8),
    padGlowMouse = Color(0xFFFB923C),
    standbyClockInk = Color(0xFF64748B),
    standbySubInk = Color(0xFF475569),
)

val LocalExpressivePalette = staticCompositionLocalOf { LightExpressivePalette }
val LocalReducedMotion = staticCompositionLocalOf { false }

val MuseHelmTypography = Typography(
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Bold,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Bold,
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Bold,
    ),
    bodyLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
    ),
    labelLarge = TextStyle(
        fontSize = 13.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Bold,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
    ),
)

/**
 * Shared physics-based Material 3 Expressive spring tokens tuned for 120Hz displays.
 */
object ExpressiveMotion {
    fun <T> keyPress() = spring<T>(
        dampingRatio = 0.74f,
        stiffness = 950f,
    )

    fun <T> keyRebound() = spring<T>(
        dampingRatio = 0.48f,
        stiffness = 440f,
    )

    fun <T> pillSlide() = spring<T>(
        dampingRatio = 0.90f,
        stiffness = 520f,
    )

    /** Non-overshooting smooth curve for layout expand/shrink and size transitions (zero negative-clamp stall). */
    fun <T> layoutSmooth(durationMs: Int = 210): TweenSpec<T> = tween(
        durationMillis = durationMs,
        easing = FastOutSlowInEasing,
    )

    fun <T> layoutExit(durationMs: Int = 170): TweenSpec<T> = tween(
        durationMillis = durationMs,
        easing = FastOutSlowInEasing,
    )

    fun <T> morph() = spring<T>(
        dampingRatio = 0.66f,
        stiffness = 480f,
    )

    fun <T> snappy() = spring<T>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMedium,
    )

    fun <T> bouncy() = spring<T>(
        dampingRatio = 0.58f,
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
            surface = palette.deckElevated,
            surfaceVariant = palette.deckRecessed,
            onBackground = palette.inkPrimary,
            onSurface = palette.inkPrimary,
            onSurfaceVariant = palette.inkSecondary,
        )
    } else {
        lightColorScheme(
            primary = palette.accentPrimary,
            secondary = palette.accentSecondary,
            tertiary = palette.accentMint,
            background = palette.bgTop,
            surface = palette.deckElevated,
            surfaceVariant = palette.deckRecessed,
            onBackground = palette.inkPrimary,
            onSurface = palette.inkPrimary,
            onSurfaceVariant = palette.inkSecondary,
        )
    }

    val context = LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }

    CompositionLocalProvider(
        LocalExpressivePalette provides palette,
        LocalReducedMotion provides reducedMotion,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MuseHelmTypography,
            content = content,
        )
    }
}
