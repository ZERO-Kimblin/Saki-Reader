package com.example.ui.wenku

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import com.example.ui.theme.LocalAppDarkTheme
import com.kashif_e.backdrop.Backdrop

/**
 * Saki Reader 3.0「Aurora」表面：
 * 柔和的上下渐变浮起卡片 + 大圆角 + 轻投影 + 顶部高光细描边（无背景模糊/折射开销）。
 * 自定义壁纸模式下保持透明，让用户壁纸透出。
 */
internal fun paperBaseTexture(
    background: Color,
    wallpaper: Boolean,
    decorative: Boolean,
    highContrast: Boolean
): Modifier = Modifier

/**
 * 共享卡片/浮层表面。保留旧参数签名（调用方无需改动）：
 * 以表面色为基底混入少量主题色形成渐变，叠加轻投影和高光描边，得到统一的现代浮层观感。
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
    val fill = when {
        access.highContrast -> scheme.surface
        tint.alpha >= 0.999f -> tint
        fallback.alpha >= 0.999f -> fallback
        else -> scheme.surface
    }
    val fillBottom = if (access.highContrast) fill else lerp(fill, scheme.primary, if (dark) 0.075f else 0.045f)
    val edge = if (access.highContrast) scheme.onSurface else lerp(scheme.outlineVariant, scheme.primary, if (dark) 0.16f else 0.10f)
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
    surface = surface
        .clip(shape)
        .background(Brush.verticalGradient(listOf(fill, fillBottom)), shape)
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
