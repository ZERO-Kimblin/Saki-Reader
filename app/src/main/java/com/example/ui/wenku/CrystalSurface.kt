package com.example.ui.wenku

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kashif_e.backdrop.Backdrop

/**
 * Saki Reader 2.0（GitHub Primer 风格）表面：
 * 纯平画布 + 1dp 细描边 + 小圆角，不再使用毛玻璃/模糊/折射。
 * 自定义壁纸模式下保持透明，让用户壁纸透出。
 */
internal fun paperBaseTexture(
    background: Color,
    wallpaper: Boolean,
    decorative: Boolean,
    highContrast: Boolean
): Modifier = Modifier

/**
 * 共享卡片/浮层表面。保留旧参数签名（调用方无需改动），实际渲染为：
 * 画布色背景 + outlineVariant 细边框；对话框与悬浮控件得到统一的 GitHub 卡片观感。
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
    val fill = when {
        access.highContrast -> scheme.surface
        tint.alpha >= 0.999f -> tint
        fallback.alpha >= 0.999f -> fallback
        else -> scheme.surface
    }
    val border = if (access.highContrast) scheme.onSurface else scheme.outlineVariant
    return Modifier
        .clip(shape)
        .background(fill)
        .border(1.dp, border, shape)
}
