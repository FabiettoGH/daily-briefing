package com.dailybriefing.app.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.dailybriefing.app.ui.theme.BriefingTheme

@Stable
class LiquidGlassBackdropSource {
    var contentView: View? = null
    var scrollProvider: (() -> Int)? = null
    var contentVersion: Int = 0
}

val LocalLiquidGlassBackdrop = compositionLocalOf<LiquidGlassBackdropSource?> { null }

/**
 * Pure colorless iOS 27 Liquid Glass container backed by real GPU hardware backdrop blur
 * (Android 12+ RenderNode + RenderEffect.createBlurEffect) and AGSL RuntimeShader
 * convex edge refraction (Android 13+ API 33+).
 */
@Composable
fun LiquidGlassContainer(
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    cornerRadiusHint: Dp = 999.dp,
    elevation: Dp = 14.dp,
    enableLiveBackdrop: Boolean = true,
    onClick: (() -> Unit)? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val p = BriefingTheme.palette
    val backdropSource = LocalLiquidGlassBackdrop.current
    val hasLiveHardwareBlur = enableLiveBackdrop &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        backdropSource?.contentView != null

    val density = LocalDensity.current
    val cornerRadiusPx = with(density) {
        if (cornerRadiusHint >= 500.dp) -1f else cornerRadiusHint.toPx()
    }
    val blurRadiusPx = with(density) { 16.dp.toPx() }

    // When real hardware blur is active, use ultra-clear translucent glass tint so the
    // blurred & edge-refracted content underneath gleams cleanly like crystal water.
    // Otherwise fall back to a higher-opacity refined frosted fill.
    val fillBrush = if (hasLiveHardwareBlur) {
        if (p.isDark) {
            Brush.verticalGradient(
                0.0f to Color(0x5230323A),
                0.45f to Color(0x42181A20),
                0.78f to Color(0x3B12141A),
                1.0f to Color(0x4D2A2C34),
            )
        } else {
            Brush.verticalGradient(
                0.0f to Color(0x78FFFFFF),
                0.42f to Color(0x4AFFFFFF),
                0.76f to Color(0x3DFFFFFF),
                1.0f to Color(0x6BFFFFFF),
            )
        }
    } else {
        Brush.verticalGradient(
            0.0f to p.glassFillTop,
            0.45f to p.glassFillMid,
            1.0f to p.glassFillBottom,
        )
    }

    val bevelBrush = Brush.linearGradient(
        colors = listOf(
            p.glassInnerTopRim,
            p.glassInnerTopRim.copy(alpha = if (p.isDark) 0.16f else 0.36f),
            if (p.isDark) Color(0x0AFFFFFF) else Color(0x0E000000),
            p.glassInnerBottomRim.copy(alpha = if (p.isDark) 0.18f else 0.42f),
            p.glassInnerBottomRim,
        ),
    )

    val topLipGloss = Brush.verticalGradient(
        colors = listOf(
            if (p.isDark) Color(0x2EFFFFFF) else Color(0x80FFFFFF),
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
            .let { base -> if (onClick != null) base.clickable(onClick = onClick) else base },
        contentAlignment = contentAlignment,
    ) {
        // Real GPU backdrop blur + AGSL edge lensing layer (API 31+ / 33+)
        if (hasLiveHardwareBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AndroidView(
                modifier = Modifier.matchParentSize(),
                factory = { ctx ->
                    RealBackdropBlurView(ctx).apply {
                        configure(
                            source = backdropSource,
                            blurRadiusPx = blurRadiusPx,
                            cornerRadiusPx = cornerRadiusPx,
                            isDark = p.isDark,
                        )
                    }
                },
                update = { view ->
                    view.configure(
                        source = backdropSource,
                        blurRadiusPx = blurRadiusPx,
                        cornerRadiusPx = cornerRadiusPx,
                        isDark = p.isDark,
                    )
                },
            )
        }

        // Specular glass tint + dual caustic bevel rim + child controls
        Box(
            modifier = Modifier
                .fillMaxSize()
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
                        style = Stroke(width = 1.4.dp.toPx()),
                    )
                    // Crisp top convex light-entry sheen
                    val glossHeight = (size.height * 0.28f).coerceAtLeast(4f)
                    val horizPad = size.width * 0.08f
                    drawRoundRect(
                        brush = topLipGloss,
                        topLeft = Offset(horizPad, inset),
                        size = Size((size.width - horizPad * 2f).coerceAtLeast(0f), glossHeight),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                    )
                },
            contentAlignment = contentAlignment,
            content = content,
        )
    }
}

/**
 * Hardware-accelerated live backdrop blur + AGSL Liquid Glass refraction view.
 * Draws the sibling contentView (SwipeRefreshLayout/WebView) into a private RenderNode
 * with chained RenderEffects (Gaussian blur + AGSL rounded-pill optical lensing on API 33+).
 * Uses scroll/position/version dirty tracking so idle CPU/GPU cost is zero.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressLint("ViewConstructor")
private class RealBackdropBlurView(context: Context) : View(context) {

    private val blurNode = RenderNode("DailyBriefingLiquidGlass")
    private val selfLoc = IntArray(2)
    private val srcLoc = IntArray(2)

    private var source: LiquidGlassBackdropSource? = null
    private var blurRadiusPx: Float = 36f
    private var cornerRadiusPx: Float = -1f
    private var isDark: Boolean = false

    private var lastScrollY: Int = Int.MIN_VALUE
    private var lastVersion: Int = Int.MIN_VALUE
    private var lastSelfX: Int = Int.MIN_VALUE
    private var lastSelfY: Int = Int.MIN_VALUE
    private var lastEffectWidth: Int = -1
    private var lastEffectHeight: Int = -1
    private var lastEffectDark: Boolean = false
    private var isRecording: Boolean = false
    private var forceNextCapture: Boolean = true

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        val src = source ?: return@OnPreDrawListener true
        val content = src.contentView ?: return@OnPreDrawListener true
        if (!isAttachedToWindow || !content.isAttachedToWindow || width <= 0 || height <= 0) {
            return@OnPreDrawListener true
        }
        val currentScroll = src.scrollProvider?.invoke() ?: content.scrollY
        getLocationInWindow(selfLoc)
        val dirty = forceNextCapture ||
            currentScroll != lastScrollY ||
            src.contentVersion != lastVersion ||
            selfLoc[0] != lastSelfX ||
            selfLoc[1] != lastSelfY
        if (dirty) {
            lastScrollY = currentScroll
            lastVersion = src.contentVersion
            lastSelfX = selfLoc[0]
            lastSelfY = selfLoc[1]
            forceNextCapture = false
            invalidate()
        }
        true
    }

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = if (cornerRadiusPx < 0f) {
                    minOf(view.width, view.height) / 2f
                } else {
                    cornerRadiusPx.coerceAtMost(minOf(view.width, view.height) / 2f)
                }
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
    }

    fun configure(
        source: LiquidGlassBackdropSource?,
        blurRadiusPx: Float,
        cornerRadiusPx: Float,
        isDark: Boolean,
    ) {
        val changed = this.source != source ||
            this.blurRadiusPx != blurRadiusPx ||
            this.cornerRadiusPx != cornerRadiusPx ||
            this.isDark != isDark
        this.source = source
        this.blurRadiusPx = blurRadiusPx
        this.cornerRadiusPx = cornerRadiusPx
        this.isDark = isDark
        if (changed) {
            lastEffectWidth = -1
            forceNextCapture = true
            invalidateOutline()
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        forceNextCapture = true
        viewTreeObserver.addOnPreDrawListener(preDrawListener)
        // Capture once after initial WebView paint finishes
        postDelayed({
            forceNextCapture = true
            invalidate()
        }, 180L)
    }

    override fun onDetachedFromWindow() {
        if (viewTreeObserver.isAlive) {
            viewTreeObserver.removeOnPreDrawListener(preDrawListener)
        }
        blurNode.discardDisplayList()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        lastEffectWidth = -1
        forceNextCapture = true
        invalidateOutline()
    }

    override fun onDraw(canvas: Canvas) {
        if (!canvas.isHardwareAccelerated || isRecording) return
        val content = source?.contentView ?: return
        if (!content.isAttachedToWindow || width <= 0 || height <= 0) return
        if (content.windowId != windowId) return

        getLocationInWindow(selfLoc)
        content.getLocationInWindow(srcLoc)
        val dx = (selfLoc[0] - srcLoc[0]).toFloat()
        val dy = (selfLoc[1] - srcLoc[1]).toFloat()

        ensureRenderEffect()

        isRecording = true
        try {
            blurNode.setPosition(0, 0, width, height)
            val rc = blurNode.beginRecording(width, height)
            try {
                rc.translate(-dx, -dy)
                content.draw(rc)
            } finally {
                blurNode.endRecording()
            }
            canvas.drawRenderNode(blurNode)
        } catch (_: Throwable) {
            // Gracefully fall back to translucent tint layer on rare OEM canvas quirks
        } finally {
            isRecording = false
        }
    }

    private fun ensureRenderEffect() {
        if (lastEffectWidth == width && lastEffectHeight == height && lastEffectDark == isDark) {
            return
        }
        lastEffectWidth = width
        lastEffectHeight = height
        lastEffectDark = isDark

        val blur = RenderEffect.createBlurEffect(
            blurRadiusPx,
            blurRadiusPx,
            Shader.TileMode.MIRROR,
        )

        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                buildLiquidGlassAgslEffect(
                    width = width.toFloat(),
                    height = height.toFloat(),
                    cornerRadius = if (cornerRadiusPx < 0f) {
                        minOf(width, height) / 2f
                    } else {
                        cornerRadiusPx.coerceAtMost(minOf(width, height) / 2f)
                    },
                    isDark = isDark,
                    baseBlur = blur,
                )
            }.getOrElse {
                buildColorBoostedBlur(blur)
            }
        } else {
            buildColorBoostedBlur(blur)
        }

        blurNode.setRenderEffect(effect)
    }

    private fun buildColorBoostedBlur(blur: RenderEffect): RenderEffect {
        val cm = ColorMatrix().apply { setSaturation(1.38f) }
        val colorEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
        return RenderEffect.createChainEffect(colorEffect, blur)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun buildLiquidGlassAgslEffect(
        width: Float,
        height: Float,
        cornerRadius: Float,
        isDark: Boolean,
        baseBlur: RenderEffect,
    ): RenderEffect {
        val shader = RuntimeShader(LIQUID_GLASS_AGSL)
        shader.setFloatUniform("uSize", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        shader.setFloatUniform("uRadius", cornerRadius.coerceAtLeast(1f))
        shader.setFloatUniform("uRefractPx", (minOf(width, height) * 0.14f).coerceIn(6f, 20f))
        shader.setFloatUniform("uIsDark", if (isDark) 1.0f else 0.0f)
        val refractEffect = RenderEffect.createRuntimeShaderEffect(shader, "uContent")
        return RenderEffect.createChainEffect(refractEffect, baseBlur)
    }

    companion object {
        // Pure colorless optical Liquid Glass AGSL shader:
        // - Exact rounded-box SDF for pill/circle geometry
        // - Snell-inspired convex edge refraction pulling & magnifying background pixels near bevel
        // - Subtle colorless optical clarity & saturation lift + soft top/bottom internal reflection
        private const val LIQUID_GLASS_AGSL = """
            uniform shader uContent;
            uniform float2 uSize;
            uniform float uRadius;
            uniform float uRefractPx;
            uniform float uIsDark;

            float sdRoundBox(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + float2(r);
                return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
            }

            half4 main(float2 fragCoord) {
                float2 halfSize = uSize * 0.5;
                float2 p = fragCoord - halfSize;
                float r = min(uRadius, min(halfSize.x, halfSize.y));
                float d = sdRoundBox(p, halfSize, r);

                float bevelWidth = max(min(uSize.x, uSize.y) * 0.34, 8.0);
                float t = clamp(1.0 - (-d / bevelWidth), 0.0, 1.0);
                float lens = t * t * (3.0 - 2.0 * t);

                // Compute analytic outward normal via finite difference on SDF
                float eps = 1.5;
                float gx = sdRoundBox(p + float2(eps, 0.0), halfSize, r) - sdRoundBox(p - float2(eps, 0.0), halfSize, r);
                float gy = sdRoundBox(p + float2(0.0, eps), halfSize, r) - sdRoundBox(p - float2(0.0, eps), halfSize, r);
                float2 grad = float2(gx, gy);
                float gLen = max(length(grad), 0.0001);
                float2 normal = grad / gLen;

                // Convex glass lensing: bend coordinates slightly inward along the curved bevel
                float2 sampleCoord = fragCoord - normal * (lens * uRefractPx);
                sampleCoord = clamp(sampleCoord, float2(0.5), uSize - float2(0.5));

                // Whisper-subtle optical dispersion along the very outer bevel (colorless crystal sparkle)
                float disp = lens * 1.1;
                half rCh = uContent.eval(clamp(sampleCoord - normal * disp, float2(0.5), uSize - float2(0.5))).r;
                half gCh = uContent.eval(sampleCoord).g;
                half bCh = uContent.eval(clamp(sampleCoord + normal * disp, float2(0.5), uSize - float2(0.5))).b;
                half3 rgb = half3(rCh, gCh, bCh);

                // Optical contrast & gentle saturation lift so glass feels crisp, never muddy
                half luma = dot(rgb, half3(0.299, 0.587, 0.114));
                rgb = mix(half3(luma), rgb, half(1.22));
                if (uIsDark > 0.5) {
                    rgb = clamp(rgb * half(1.06) + half3(0.025), half3(0.0), half3(1.0));
                } else {
                    rgb = clamp(rgb * half(1.04) + half3(0.03), half3(0.0), half3(1.0));
                }

                // Vertical Fresnel specular reflection concentrated along curved top & bottom edges
                float topGlow = pow(clamp(-normal.y, 0.0, 1.0), 2.0) * lens;
                float botGlow = pow(clamp(normal.y, 0.0, 1.0), 2.0) * lens;
                float specAmt = (uIsDark > 0.5) ? (topGlow * 0.24 + botGlow * 0.12) : (topGlow * 0.30 + botGlow * 0.18);
                rgb = clamp(rgb + half3(specAmt), half3(0.0), half3(1.0));

                return half4(rgb, half(1.0));
            }
        """
    }
}

/**
 * Ultra-subtle iOS 27 Scroll Edge Feathering gradient placed right behind the status bar
 * and bottom gesture handle so system icons stay readable while floating Liquid Glass stays vivid.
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
            0.0f to solid.copy(alpha = 0.86f),
            0.48f to solid.copy(alpha = 0.36f),
            1.0f to Color.Transparent,
        )
    } else {
        Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.52f to solid.copy(alpha = 0.24f),
            1.0f to solid.copy(alpha = 0.72f),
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
