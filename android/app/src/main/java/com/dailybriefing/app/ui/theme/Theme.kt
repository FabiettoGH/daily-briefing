package com.dailybriefing.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object BriefingColors {
    val Canvas = Color(0xFFF8FAFC)
    val Surface = Color.White
    val SurfaceMuted = Color(0xFFF1F5F9)
    val SurfaceSelected = Color(0xFFEFF6FF)

    val InkPrimary = Color(0xFF0F172A)
    val InkSecondary = Color(0xFF334155)
    val InkMuted = Color(0xFF64748B)
    val InkSubtle = Color(0xFF94A3B8)

    val Accent = Color(0xFF2563EB)
    val AccentDark = Color(0xFF1D4ED8)
    val AccentSoft = Color(0xFFDBEAFE)
    val AccentTint = Color(0xFFEFF6FF)

    val Hairline = Color(0xFFE2E8F0)
    val HairlineSubtle = Color(0xFFF1F5F9)

    val MorningBg = Color(0xFFDBEAFE)
    val MorningFg = Color(0xFF1D4ED8)
    val EveningBg = Color(0xFFEDE9FE)
    val EveningFg = Color(0xFF6D28D9)

    val SuccessBg = Color(0xFFDCFCE7)
    val SuccessFg = Color(0xFF166534)

    val WarningBg = Color(0xFFFEF3C7)
    val WarningBorder = Color(0xFFFDE68A)
    val WarningFg = Color(0xFF92400E)
    val WarningAction = Color(0xFFB45309)

    val ErrorFg = Color(0xFFDC2626)
}

private val LightBriefingColors = lightColorScheme(
    primary = BriefingColors.Accent,
    onPrimary = Color.White,
    primaryContainer = BriefingColors.AccentSoft,
    onPrimaryContainer = BriefingColors.AccentDark,
    secondary = Color(0xFF475569),
    onSecondary = Color.White,
    background = BriefingColors.Canvas,
    onBackground = BriefingColors.InkPrimary,
    surface = BriefingColors.Surface,
    onSurface = BriefingColors.InkPrimary,
    surfaceVariant = BriefingColors.SurfaceMuted,
    onSurfaceVariant = BriefingColors.InkSecondary,
    outline = BriefingColors.Hairline,
)

private val BriefingTypography = Typography(
    titleMedium = TextStyle(
        fontSize = 17.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
        color = BriefingColors.InkPrimary,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
        color = BriefingColors.InkSecondary,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = BriefingColors.InkMuted,
    ),
)

@Composable
fun DailyBriefingTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightBriefingColors,
        typography = BriefingTypography,
        content = content,
    )
}
