package com.example.ui.theme

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.example.ui.feedback.LocalAppHaptics
import com.example.ui.feedback.rememberSystemHaptics
import com.example.ui.wenku.WenkuTokens as Paper

val LocalAppDarkTheme = staticCompositionLocalOf { false }

internal fun themeTextContrast(ink: Color, paper: Color): Float {
    val a = ink.luminance(); val b = paper.luminance()
    return (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
}

/** Light and dark ink cannot cross through the same grey as the surface. */
internal fun legibleThemeInk(light: Color, dark: Color, paper: Color, progress: Float): Color {
    val candidate = lerp(light, dark, progress)
    if (themeTextContrast(candidate, paper) >= 4.5f) return candidate
    val endpoint = if (themeTextContrast(light, paper) >= themeTextContrast(dark, paper)) light else dark
    if (themeTextContrast(endpoint, paper) >= 4.5f) return endpoint
    return if (themeTextContrast(Color.Black, paper) >= themeTextContrast(Color.White, paper)) Color.Black else Color.White
}

// Keep the persisted blue / violet / jade / rose / orange indices. Day accents carry
// white text; night accents also work as foreground ink on the raised charcoal panel.
val BasePrimaryColors = listOf(
    Color(0xFF3B82F6), Color(0xFF7C5CFF), Color(0xFF0D9488), Color(0xFFE5488A), Color(0xFFEA580C)
)
val BaseSecondaryColors = listOf(
    Color(0xFF06B6D4), Color(0xFFA78BFA), Color(0xFF22C55E), Color(0xFFF472B6), Color(0xFFFB923C)
)
internal val darkPrimaryColors = listOf(
    Color(0xFF60A5FA), Color(0xFFA78BFA), Color(0xFF2DD4BF), Color(0xFFF472B6), Color(0xFFFB923C)
)
internal val darkSecondaryColors = listOf(
    Color(0xFF67E8F9), Color(0xFFC4B5FD), Color(0xFF4ADE80), Color(0xFFF9A8D4), Color(0xFFFDBA74)
)

internal fun paperColorScheme(dark: Boolean, primaryIndex: Int, secondaryIndex: Int): ColorScheme {
    val day = BasePrimaryColors.getOrElse(primaryIndex) { BasePrimaryColors[2] }
    val night = darkPrimaryColors.getOrElse(primaryIndex) { darkPrimaryColors[2] }
    val primary = if (dark) night else day
    val accents = if (dark) darkSecondaryColors else BaseSecondaryColors
    val secondary = accents.getOrElse(secondaryIndex) { accents[2] }
    val gold = if (dark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val error = if (dark) Color(0xFFFB7185) else Color(0xFFE11D48)
    val surface = if (dark) Paper.PanelDark else Paper.PanelLight
    val ink = if (dark) Paper.InkDark else Paper.InkLight
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary, onPrimary = primary.onColor(),
        primaryContainer = lerp(surface, primary, if (dark) .20f else .14f), onPrimaryContainer = ink,
        secondary = secondary, onSecondary = secondary.onColor(),
        secondaryContainer = lerp(surface, secondary, if (dark) .15f else .10f), onSecondaryContainer = ink,
        tertiary = gold, onTertiary = gold.onColor(),
        tertiaryContainer = if (dark) Color(0xFF47381F) else Color(0xFFF9E8BD), onTertiaryContainer = ink,
        error = error, onError = error.onColor(),
        errorContainer = if (dark) Color(0xFF3D1A1A) else Color(0xFFFFEBE9), onErrorContainer = ink,
        inversePrimary = if (dark) day else night,
        inverseSurface = if (dark) Paper.PanelLight else Paper.PanelDark,
        inverseOnSurface = if (dark) Paper.InkLight else Paper.InkDark,
        scrim = Color.Black,
        background = if (dark) Paper.PaperDark else Paper.PaperLight, onBackground = ink,
        surface = surface, onSurface = ink, surfaceTint = Color.Transparent,
        surfaceVariant = if (dark) Paper.RaisedDark else Color(0xFFF0EEFA),
        onSurfaceVariant = if (dark) Paper.InkSecondaryDark else Paper.InkSecondaryLight,
        outline = if (dark) Color(0xFF8B87AD) else Color(0xFFA8A3C2),
        outlineVariant = if (dark) Color(0xFF343050) else Color(0xFFE4E0F3),
        surfaceDim = if (dark) Paper.PaperDark else Color(0xFFECE9F8),
        surfaceBright = if (dark) Color(0xFF26223B) else Paper.MilkLight,
        surfaceContainerLowest = if (dark) Color(0xFF12101E) else Color(0xFFFFFFFF),
        surfaceContainerLow = if (dark) Paper.PanelDark else Color(0xFFFAF9FF),
        surfaceContainer = if (dark) surface else Color(0xFFF5F3FC),
        surfaceContainerHigh = if (dark) Paper.RaisedDark else Color(0xFFEEECF9),
        surfaceContainerHighest = if (dark) Paper.RaisedHighDark else Color(0xFFE6E2F5)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    colorPrimaryIndex: Int = 2,
    colorSecondaryIndex: Int = 2,
    content: @Composable () -> Unit
) {
    val colorScheme = androidx.compose.runtime.remember(darkTheme, colorPrimaryIndex, colorSecondaryIndex) {
        paperColorScheme(darkTheme, colorPrimaryIndex, colorSecondaryIndex)
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography
    ) {
        // 2026-09-21：Android 滚动容器默认带“边缘发光”（overscroll glow），
        // iOS 的 UIScrollView 没有这个效果（它用回弹而非光晕），这是滚动时
        // 一眼能看出的安卓味来源。全局关掉后，长列表/书架的滚动观感明显接近 iOS。
        CompositionLocalProvider(
            LocalOverscrollConfiguration provides null,
            LocalAppDarkTheme provides darkTheme,
            LocalAppHaptics provides rememberSystemHaptics()
        ) {
            content()
        }
    }
}
