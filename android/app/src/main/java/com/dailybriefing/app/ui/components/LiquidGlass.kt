package com.dailybriefing.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dailybriefing.app.ui.theme.BriefingTheme

/**
 * Pure colorless iOS 27 Liquid Glass container:
 * - Translucent optical vertical sheen fill
 * - Dual-sided crystal specular rim (bright top entry + bright bottom internal bounce)
 * - Subtle outer darkened hairline contact rim + wide soft ambient drop shadow
 */
@Composable
fun LiquidGlassContainer(
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    cornerRadiusHint: Dp = 999.dp,
    elevation: Dp = 14.dp,
    onClick: (() -> Unit)? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val p = BriefingTheme.palette

    val fillBrush = Brush.verticalGradient(
        0.0f to p.glassFillTop,
        0.42f to p.glassFillMid,
        0.74f to p.glassFillMid.copy(alpha = (p.glassFillMid.alpha - 0.06f).coerceAtLeast(0.15f)),
        1.0f to p.glassFillBottom,
    )

    val bevelBrush = Brush.linearGradient(
        colors = listOf(
            p.glassInnerTopRim,
            p.glassInnerTopRim.copy(alpha = if (p.isDark) 0.14f else 0.30f),
            if (p.isDark) Color(0x0AFFFFFF) else Color(0x0D000000),
            p.glassInnerBottomRim.copy(alpha = if (p.isDark) 0.16f else 0.36f),
            p.glassInnerBottomRim,
        ),
    )

    val topLipGloss = Brush.verticalGradient(
        colors = listOf(
            if (p.isDark) Color(0x28FFFFFF) else Color(0x70FFFFFF),
            Color.Transparent,
        ),
    )

    Box(
        modifier = modifier
            .shadow(
                elevation = elevation,
                shape = shape,
                ambientColor = p.glassShadow,
                spotColor = p.glassShadow,
            )
            .clip(shape)
            .background(fillBrush)
            .border(width = 0.75.dp, color = p.glassOuterRim, shape = shape)
            .drawWithContent {
                drawContent()
                val inset = 1.dp.toPx()
                val radiusPx = if (cornerRadiusHint >= 500.dp) {
                    minOf(size.width, size.height) / 2f
                } else {
                    cornerRadiusHint.toPx()
                }
                // Inner curved caustic bevel ring (top + bottom specular edges)
                drawRoundRect(
                    brush = bevelBrush,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    cornerRadius = CornerRadius(
                        (radiusPx - inset).coerceAtLeast(0f),
                        (radiusPx - inset).coerceAtLeast(0f),
                    ),
                    style = Stroke(width = 1.35.dp.toPx()),
                )
                // Delicate top optical reflection arc
                val glossHeight = (size.height * 0.28f).coerceAtLeast(4f)
                val horizPad = (size.width * 0.08f)
                drawRoundRect(
                    brush = topLipGloss,
                    topLeft = Offset(horizPad, inset),
                    size = Size((size.width - horizPad * 2f).coerceAtLeast(0f), glossHeight),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                )
            }
            .let { base -> if (onClick != null) base.clickable(onClick = onClick) else base },
        contentAlignment = contentAlignment,
        content = content,
    )
}

/**
 * Gentle iOS 27 Scroll Edge Feathering gradient placed underneath floating Liquid Glass bars
 * to eliminate text-on-text clutter while keeping the floating glass crisp and open.
 */
@Composable
fun ScrollEdgeFeather(
    top: Boolean,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val solid = BriefingTheme.palette.featherSolid
    val brush = if (top) {
        Brush.verticalGradient(
            0.0f to solid.copy(alpha = 0.84f),
            0.55f to solid.copy(alpha = 0.34f),
            1.0f to Color.Transparent,
        )
    } else {
        Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.44f to solid.copy(alpha = 0.36f),
            1.0f to solid.copy(alpha = 0.88f),
        )
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(brush),
    )
}

val LiquidCardShape = RoundedCornerShape(20.dp)
val LiquidSheetShape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp)
