package com.example.ui.wenku

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.supportsRealtimeBlur
import com.example.ui.theme.LocalAppDarkTheme
import com.kashif_e.backdrop.Backdrop
import com.kashif_e.backdrop.drawBackdrop
import com.kashif_e.backdrop.effects.colorControls
import com.kashif_e.backdrop.effects.lens
import com.kashif_e.backdrop.effects.vibrancy

/**
 * 纸质底纹（保留旧接口；Aurora/Liquid Glass 下为无操作，背景由 MainActivity 的极光底绘制）。
 */
internal fun paperBaseTexture(
    background: Color,
    wallpaper: Boolean,
    decorative: Boolean,
    highContrast: Boolean
): Modifier = Modifier

/**
 * Saki Reader 3.1「Liquid Glass」表面。
 * 1. 材质真实：有采样源且系统支持 RenderEffect 时，用 KMPLiquidGlass 的 drawBackdrop
 *    做真实背景采样 + 高斯模糊 + 提饱和，再叠一层半透明 tint；没有采样源才退化为实色渐变。
 * 2. 玻璃不是白板：tint 的 alpha 直接来自调用方（卡片不透明度滑条），只钳在
 *    0.06–0.96 的安全区间内，低不透明度仍能透出模糊背景。
 * 3. 单向暖白描边 + 柔和投影，给浮层明确的层级；高对比度模式回退为不透明表面。
 * 4. 卡片外观滑条（模糊半径 / 圆角 / 着色 / 透明度）全部从这里生效。
 */
@Composable
internal fun rememberCrystalSurface(
    shape: Shape,
    source: Backdrop?,
    tint: Color,
    fallback: Color,
    blur: Dp,
    elevation: Dp = 5.dp,
    lightweight: Boolean = false,
    lensHeight: Dp = 12.dp,
    lensAmount: Dp = 0.dp,
    rimEnabled: Boolean = true
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val access = rememberWenkuAccessibility()
    val dark = LocalAppDarkTheme.current
    val quality = LocalRenderQuality.current
    val edge = if (access.highContrast) scheme.onSurface
        else lerp(scheme.outlineVariant, scheme.primary, if (dark) 0.16f else 0.10f)
    val shadowElevation = if (access.highContrast || lightweight) 0.dp else elevation.coerceIn(0.dp, 10.dp)

    var surface: Modifier = Modifier
    if (shadowElevation > 0.dp) {
        surface = surface.shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = scheme.primary.copy(alpha = if (dark) 0.22f else 0.14f),
            spotColor = scheme.primary.copy(alpha = if (dark) 0.26f else 0.16f),
        )
    }

    val rimBrush = Brush.verticalGradient(
        listOf(
            if (dark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.95f),
            edge,
        )
    )

    // ── 真玻璃路径 ─────────────────────────────────────────────
    // 需要：有采样源、API 31+（RenderEffect）、画质允许实时玻璃、模糊半径 > 0、非高对比度。
    val blurFraction = ((blur.value - 8f) / 32f).coerceIn(0f, 1f)
    val canBlur = source != null && supportsRealtimeBlur && blur > 0.dp &&
        access.blurEnabled && !access.highContrast && !quality.minimal
    if (canBlur) {
        // 玻璃底：保留调用方给出的透明度（卡片不透明度滑条 40%–100% 直接映射到
        // 这里的 alpha），只做安全边界钳制；不再压到 0.68 让高不透明度区间失效。
        val glassTint = tint.copy(alpha = tint.alpha.coerceIn(0.06f, 0.96f))
        // 模糊半径越大，磨砂散射越明显：用一层极淡的乳白霜层让半径变化肉眼可辨。
        val frost = Color.White.copy(
            alpha = (if (dark) 0.018f else 0.032f) + (if (dark) 0.032f else 0.075f) * blurFraction
        )
        val lensActive = lensAmount > 0.dp && shape is CornerBasedShape && Build.VERSION.SDK_INT >= 33
        val glass = Modifier.drawBackdrop(
            backdrop = source!!,
            shape = { shape },
            effects = {
                colorControls(
                    brightness = if (dark) 0.02f else 0.04f,
                    contrast = 1.02f,
                    saturation = if (dark) 1.18f else 1.30f
                )
                vibrancy()
                wenkuGlassBlur(blur.toPx())
                if (lensActive) {
                    lens(
                        refractionHeight = lensHeight.toPx(),
                        refractionAmount = lensAmount.toPx(),
                        depthEffect = true,
                        chromaticAberration = false
                    )
                }
            },
            highlight = null,
            shadow = null,
            onDrawSurface = {
                drawRect(glassTint)
                if (frost.alpha > 0f) drawRect(frost)
            }
        )
        surface = surface
            .clip(shape)
            .then(glass)
            .then(
                if (rimEnabled) Modifier.border(1.dp, rimBrush, shape)
                else Modifier.border(1.dp, edge, shape)
            )
        return surface
    }

    // ── 降级路径（无采样源 / 低版本 / 低画质 / 高对比度）────────────────
    // 保持纸感：实色表面 + 轻投影 + 顶部高光描边。tint 的颜色与 alpha 仍然生效，
    // 这样主题色叠加、卡片不透明度、模糊霜层在降级路径也能随滑条变化。
    val fill = when {
        access.highContrast -> scheme.surface
        tint.alpha >= 0.999f -> tint
        tint.alpha > 0f -> tint
        fallback.alpha > 0f -> fallback
        else -> scheme.surface
    }
    val fillBottom = if (access.highContrast) fill else
        lerp(fill.copy(alpha = 1f), scheme.primary, if (dark) 0.075f else 0.045f).copy(alpha = fill.alpha)
    surface = surface
        .clip(shape)
        .background(Brush.verticalGradient(listOf(fill, fillBottom)), shape)
    if (!access.highContrast && blurFraction > 0f) {
        surface = surface.background(
            Color.White.copy(alpha = (if (dark) 0.028f else 0.045f) + (if (dark) 0.03f else 0.06f) * blurFraction),
            shape
        )
    }
    if (rimEnabled) {
        surface = surface.border(
            width = 1.dp,
            brush = Brush.verticalGradient(
                listOf(
                    if (dark) Color.White.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.92f),
                    edge,
                )
            ),
            shape = shape,
        )
    } else {
        surface = surface.border(1.dp, edge, shape)
    }
    return surface
}
