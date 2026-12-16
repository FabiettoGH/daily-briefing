package com.dailybriefing.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class BriefingPalette(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val surfaceElevated: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val inkSubtle: Color,
    val hairline: Color,
    val hairlineSubtle: Color,
    val accent: Color,
    val accentOn: Color,
    val accentSoft: Color,
    val positive: Color,
    val negative: Color,
    val warningBg: Color,
    val warningBorder: Color,
    val warningFg: Color,
    val warningAction: Color,
    val glassFillTop: Color,
    val glassFillMid: Color,
    val glassFillBottom: Color,
    val glassOuterRim: Color,
    val glassInnerTopRim: Color,
    val glassInnerBottomRim: Color,
    val glassShadow: Color,
    val featherSolid: Color,
)

private val LightEditorialPalette = BriefingPalette(
    isDark = false,
    canvas = Color(0xFFF2F2F5),
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFECECF0),
    surfaceElevated = Color(0xFFFFFFFF),
    inkPrimary = Color(0xFF1D1D1F),
    inkSecondary = Color(0xFF3A3A3C),
    inkMuted = Color(0xFF6E6E73),
    inkSubtle = Color(0xFF86868B),
    hairline = Color(0x14000000),
    hairlineSubtle = Color(0x0D000000),
    accent = Color(0xFF1D1D1F),
    accentOn = Color(0xFFFFFFFF),
    accentSoft = Color(0x12000000),
    positive = Color(0xFF1D7F3C),
    negative = Color(0xFFD70015),
    warningBg = Color(0xFFFEF3C7),
    warningBorder = Color(0xFFFDE68A),
    warningFg = Color(0xFF92400E),
    warningAction = Color(0xFFB45309),
    glassFillTop = Color(0xDCFFFFFF),
    glassFillMid = Color(0xB8FFFFFF),
    glassFillBottom = Color(0xD2FFFFFF),
    glassOuterRim = Color(0x21000000),
    glassInnerTopRim = Color(0xFAFFFFFF),
    glassInnerBottomRim = Color(0xCCFFFFFF),
    glassShadow = Color(0x1F000000),
    featherSolid = Color(0xFFF2F2F5),
)

private val DarkEditorialPalette = BriefingPalette(
    isDark = true,
    canvas = Color(0xFF000000),
    surface = Color(0xFF151517),
    surfaceMuted = Color(0xFF232326),
    surfaceElevated = Color(0xFF1C1C1E),
    inkPrimary = Color(0xFFF5F5F7),
    inkSecondary = Color(0xFFD1D1D6),
    inkMuted = Color(0xFF98989D),
    inkSubtle = Color(0xFF6E6E73),
    hairline = Color(0x1AFFFFFF),
    hairlineSubtle = Color(0x12FFFFFF),
    accent = Color(0xFFF5F5F7),
    accentOn = Color(0xFF0A0A0C),
    accentSoft = Color(0x1EFFFFFF),
    positive = Color(0xFF30D158),
    negative = Color(0xFFFF453A),
    warningBg = Color(0xFF33260C),
    warningBorder = Color(0xFF5C4312),
    warningFg = Color(0xFFFDE68A),
    warningAction = Color(0xFFFBBF24),
    glassFillTop = Color(0xD228282D),
    glassFillMid = Color(0xBA1A1A1F),
    glassFillBottom = Color(0xCC222227),
    glassOuterRim = Color(0xB3000000),
    glassInnerTopRim = Color(0x52FFFFFF),
    glassInnerBottomRim = Color(0x24FFFFFF),
    glassShadow = Color(0x8A000000),
    featherSolid = Color(0xFF000000),
)

val LocalBriefingPalette = staticCompositionLocalOf { LightEditorialPalette }

object BriefingTheme {
    val palette: BriefingPalette
        @Composable
        get() = LocalBriefingPalette.current
}

/** Legacy alias retained for backwards compatibility with any external references. */
object BriefingColors {
    val Canvas = LightEditorialPalette.canvas
    val Surface = LightEditorialPalette.surface
    val SurfaceMuted = LightEditorialPalette.surfaceMuted
    val InkPrimary = LightEditorialPalette.inkPrimary
    val InkSecondary = LightEditorialPalette.inkSecondary
    val InkMuted = LightEditorialPalette.inkMuted
    val InkSubtle = LightEditorialPalette.inkSubtle
    val Accent = LightEditorialPalette.accent
    val Hairline = LightEditorialPalette.hairline
}

private val LightBriefingColorScheme = lightColorScheme(
    primary = LightEditorialPalette.accent,
    onPrimary = LightEditorialPalette.accentOn,
    primaryContainer = LightEditorialPalette.surfaceMuted,
    onPrimaryContainer = LightEditorialPalette.inkPrimary,
    secondary = LightEditorialPalette.inkMuted,
    onSecondary = Color.White,
    background = LightEditorialPalette.canvas,
    onBackground = LightEditorialPalette.inkPrimary,
    surface = LightEditorialPalette.surface,
    onSurface = LightEditorialPalette.inkPrimary,
    surfaceVariant = LightEditorialPalette.surfaceMuted,
    onSurfaceVariant = LightEditorialPalette.inkSecondary,
    outline = LightEditorialPalette.hairline,
)

private val DarkBriefingColorScheme = darkColorScheme(
    primary = DarkEditorialPalette.accent,
    onPrimary = DarkEditorialPalette.accentOn,
    primaryContainer = DarkEditorialPalette.surfaceMuted,
    onPrimaryContainer = DarkEditorialPalette.inkPrimary,
    secondary = DarkEditorialPalette.inkMuted,
    onSecondary = Color.Black,
    background = DarkEditorialPalette.canvas,
    onBackground = DarkEditorialPalette.inkPrimary,
    surface = DarkEditorialPalette.surface,
    onSurface = DarkEditorialPalette.inkPrimary,
    surfaceVariant = DarkEditorialPalette.surfaceMuted,
    onSurfaceVariant = DarkEditorialPalette.inkSecondary,
    outline = DarkEditorialPalette.hairline,
)

private fun editorialTypography(palette: BriefingPalette) = Typography(
    titleMedium = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
        color = palette.inkPrimary,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal,
        color = palette.inkSecondary,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = palette.inkMuted,
    ),
)

@Composable
fun DailyBriefingTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkEditorialPalette else LightEditorialPalette
    CompositionLocalProvider(LocalBriefingPalette provides palette) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkBriefingColorScheme else LightBriefingColorScheme,
            typography = editorialTypography(palette),
            content = content,
        )
    }
}
