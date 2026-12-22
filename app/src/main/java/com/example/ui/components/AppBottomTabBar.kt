package com.example.ui.components

import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberCrystalSurface
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.animation.core.snap
import com.example.ui.feedback.LocalHapticsEnabled
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuPlaneDrag
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuColors
import com.kashif_e.backdrop.Backdrop
import com.kashif_e.backdrop.backdrops.LayerBackdrop
import com.kashif_e.backdrop.backdrops.rememberCombinedBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import com.kashif_e.backdrop.drawBackdrop
import com.kashif_e.backdrop.effects.colorControls
import com.kashif_e.backdrop.effects.vibrancy
import com.example.ui.wenku.wenkuGlassBlur
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private val DockSurfaceHeight = 66.dp
private val DockVerticalPadding = 8.dp
private val DockBlur = 20.dp
private val DockRefraction = 12.dp
internal val AppDockHeight = 82.dp

internal class HomeDockBackdrop(val scene: LayerBackdrop, val sample: Backdrop)

/** Keep scroll capture separate from the raw wallpaper so each source uses its own coordinates. */
@Composable
internal fun rememberHomeDockBackdrop(
    rail: Boolean,
    measuredHeightPx: Int,
    navigationBottom: Dp,
    wallpaper: LayerBackdrop?
): HomeDockBackdrop? {
    val access = rememberWenkuAccessibility()
    if (rail || !access.blurEnabled || access.highContrast || android.os.Build.VERSION.SDK_INT < 31) return null

    val scene = rememberLayerBackdrop()
    val stripPx = with(LocalDensity.current) {
        // Measurement already includes system navigation. Also cover the first frame after an inset change.
        maxOf(measuredHeightPx, (AppDockHeight + navigationBottom).roundToPx()) +
            (DockBlur + DockRefraction).roundToPx()
    }
    SideEffect { scene.captureStripHeightPx = stripPx }
    // Only the consumer blurs this composite; using the prefiltered card layer would blur twice.
    val sample = if (wallpaper != null) {
        // A static wallpaper may have lost the last display-list reference while the dock
        // was hidden. Refresh only when this source is (re)attached, never while scrolling.
        DisposableEffect(wallpaper) {
            wallpaper.refreshCapture()
            onDispose { }
        }
        rememberCombinedBackdrop(wallpaper, scene)
    } else scene
    return remember(scene, sample) { HomeDockBackdrop(scene, sample) }
}

data class AppTabItem(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val selectedIcon: androidx.compose.ui.graphics.vector.ImageVector = icon,
    val badgeCount: Int? = null,
    /** Wenku ArchiveSymbol：非空时 Dock 用参考仓库的手绘纸张图标（自带入场致意 + 按压手势）。 */
    val wenkuSymbol: com.example.ui.wenku.WenkuSymbol? = null,
    val wenkuSelectedSymbol: com.example.ui.wenku.WenkuSymbol? = wenkuSymbol
)

/** 滚动收缩状态：由外部列表的 NestedScrollConnection 驱动，多个 Tab 页共享一份。 */
class TabBarCollapseState {
    var collapsed by mutableStateOf(false)
        private set
    fun connection(): NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(
            available: Offset,
            source: NestedScrollSource
        ): Offset {
            if (available.y < -4f) collapsed = true
            if (available.y > 4f) collapsed = false
            return Offset.Zero
        }
    }
}

@Composable
fun rememberTabBarCollapseState(): TabBarCollapseState = remember { TabBarCollapseState() }

/**
 * Wenku8 玻璃 Dock。
 *
 * 文档 §5.3 的交互全部落在这里：
 * - 按下立即响应（120ms）；
 * - 跨越触摸阈值后，手指、晶块中心与切面进度共用同一逻辑槽位；
 * - 形变 `speed * .028` clamp ±24，lerp .55，100ms 无输入回 0；
 * - 松手投射 `velocity * .055` clamp ±.22；
 * - 胶囊 `translate(flow*.16, -pressure*.6)`，`scaleX = 1 + p*.022 + |flow|*.00125`；
 * - 前后沿共用 LiquidSegment 双弹簧，晶块横向拉伸时纵向等面积收窄。
 *
 * 连续值只在晶块自己的布局、绘制或图层中读取，不重建 Tab 内容。
 */
@Composable
fun AppBottomTabBar(
    items: List<AppTabItem>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    collapseState: TabBarCollapseState = rememberTabBarCollapseState(),
    backdrop: Backdrop? = null,
    planeDrag: WenkuPlaneDrag<Int>? = null,
) {
    // Saki 3.1 Liquid Glass：悬浮胶囊导航栏 —— 真实背景采样 + 高斯模糊 + 半透明着色 +
    // 单向暖白描边。此前这里画的是 0.98 alpha 的白色渐变，盖住了传入的 backdrop，
    // 所以底栏永远是一块不透明的白板；现在优先走 drawBackdrop 玻璃路径。
    val colors = wenkuColors()
    val scheme = MaterialTheme.colorScheme
    val tablet = com.example.ui.adaptive.rememberWindowPosture().isTablet
    val dockCap = if (tablet) 460.dp else 520.dp
    val dark = colors.isDark
    val access = rememberWenkuAccessibility()
    val glassTint = if (dark) Color(0xFF1B1830).copy(alpha = 0.58f) else Color.White.copy(alpha = 0.56f)
    val glassActive = backdrop != null && access.blurEnabled && !access.highContrast &&
        supportsRealtimeBlur && !LocalRenderQuality.current.minimal
    val dockSurface: Modifier = if (glassActive) {
        Modifier.drawBackdrop(
            backdrop = backdrop!!,
            shape = { PaperCrystal.Floating },
            effects = {
                colorControls(
                    brightness = if (dark) 0.02f else 0.04f,
                    contrast = 1.02f,
                    saturation = if (dark) 1.18f else 1.28f
                )
                vibrancy()
                wenkuGlassBlur(DockBlur.toPx())
            },
            highlight = null,
            shadow = null,
            onDrawSurface = { drawRect(glassTint) }
        )
    } else {
        // 无实时模糊能力时的磨砂降级：半透明主题底，不再是死白面板。
        Modifier.background(
            Brush.verticalGradient(
                listOf(
                    if (dark) Color(0xFF27233C).copy(alpha = 0.88f) else Color.White.copy(alpha = 0.82f),
                    if (dark) Color(0xFF1B1830).copy(alpha = 0.92f) else Color(0xFFF1EEFC).copy(alpha = 0.86f),
                )
            )
        )
    }
    val dockRim = Brush.verticalGradient(
        listOf(
            if (dark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.95f),
            scheme.outlineVariant.copy(alpha = if (dark) 0.55f else 0.80f),
        )
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = dockCap)
                .fillMaxWidth()
                .testTag("app_tab_bar_surface")
                .shadow(
                    elevation = 18.dp,
                    shape = PaperCrystal.Floating,
                    clip = false,
                    ambientColor = scheme.primary.copy(alpha = if (dark) 0.30f else 0.22f),
                    spotColor = scheme.primary.copy(alpha = if (dark) 0.34f else 0.26f),
                )
                .clip(PaperCrystal.Floating)
                .then(dockSurface)
                .border(1.dp, dockRim, PaperCrystal.Floating)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val tint = if (selected) scheme.primary else colors.inkSecondary
                val pill = Brush.verticalGradient(
                    listOf(
                        scheme.primary.copy(alpha = if (dark) 0.34f else 0.18f),
                        scheme.primary.copy(alpha = if (dark) 0.18f else 0.08f),
                    )
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .clip(PaperCrystal.Panel)
                        .then(if (selected) Modifier.background(pill, PaperCrystal.Panel) else Modifier)
                        .semantics(mergeDescendants = true) {
                            role = Role.Tab
                            this.selected = selected
                            contentDescription = item.label
                        }
                        .pullOutClickable(role = Role.Tab) { onTabSelected(index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val wenkuSymbol = if (selected) item.wenkuSelectedSymbol else item.wenkuSymbol
                        if (wenkuSymbol != null) {
                            com.example.ui.wenku.WenkuIcon(
                                symbol = wenkuSymbol,
                                size = 21.dp,
                                tint = tint,
                                active = selected,
                                entrance = false,
                            )
                        } else {
                            Icon(
                                imageVector = if (selected) item.selectedIcon else item.icon,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                        item.badgeCount?.takeIf { it > 0 }?.let { count ->
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 8.dp, y = (-4).dp)
                                    .defaultMinSize(minWidth = 14.dp, minHeight = 14.dp)
                                    .background(scheme.error, CircleShape)
                                    .padding(horizontal = 3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (count > 99) "99+" else count.toString(),
                                    color = scheme.onError,
                                    fontSize = 8.5.sp, lineHeight = 11.sp, maxLines = 1,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.label,
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                        color = tint,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

internal val AppRailWidth = 84.dp

@Composable
internal fun AppNavigationRail(
    items: List<AppTabItem>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
) {
    val colors = wenkuColors()
    val scheme = MaterialTheme.colorScheme
    val dark = colors.isDark
    val access = rememberWenkuAccessibility()
    val railBackdrop = LocalGlassBackdrop.current
    val glassActive = railBackdrop != null && access.blurEnabled && !access.highContrast &&
        supportsRealtimeBlur && !LocalRenderQuality.current.minimal
    val railTint = if (dark) Color(0xFF1B1830).copy(alpha = 0.58f) else Color.White.copy(alpha = 0.56f)
    val railSurface: Modifier = if (glassActive) {
        Modifier.drawBackdrop(
            backdrop = railBackdrop!!,
            shape = { PaperCrystal.Floating },
            effects = {
                colorControls(
                    brightness = if (dark) 0.02f else 0.04f,
                    contrast = 1.02f,
                    saturation = if (dark) 1.18f else 1.28f
                )
                vibrancy()
                wenkuGlassBlur(DockBlur.toPx())
            },
            highlight = null,
            shadow = null,
            onDrawSurface = { drawRect(railTint) }
        )
    } else {
        Modifier.background(
            Brush.verticalGradient(
                listOf(
                    if (dark) Color(0xFF27233C).copy(alpha = 0.90f) else Color.White.copy(alpha = 0.84f),
                    if (dark) Color(0xFF1B1830).copy(alpha = 0.94f) else Color(0xFFF1EEFC).copy(alpha = 0.88f),
                )
            )
        )
    }
    Column(
        modifier = Modifier
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .width(AppRailWidth - 16.dp)
            .shadow(
                elevation = 16.dp,
                shape = PaperCrystal.Floating,
                clip = false,
                ambientColor = scheme.primary.copy(alpha = if (dark) 0.30f else 0.20f),
                spotColor = scheme.primary.copy(alpha = if (dark) 0.34f else 0.24f),
            )
            .clip(PaperCrystal.Floating)
            .then(railSurface)
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(
                        if (dark) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.94f),
                        scheme.outlineVariant.copy(alpha = if (dark) 0.55f else 0.82f),
                    )
                ),
                PaperCrystal.Floating,
            )
            .padding(6.dp)
            .testTag("app_tab_rail")
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEachIndexed { index, item ->
            val selected = index == selectedIndex
            val tint = if (selected) scheme.primary else colors.inkSecondary
            val pill = Brush.verticalGradient(
                listOf(
                    scheme.primary.copy(alpha = if (dark) 0.34f else 0.18f),
                    scheme.primary.copy(alpha = if (dark) 0.18f else 0.08f),
                )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(PaperCrystal.Panel)
                    .then(if (selected) Modifier.background(pill, PaperCrystal.Panel) else Modifier)
                    .semantics(mergeDescendants = true) {
                        role = Role.Tab
                        this.selected = selected
                        contentDescription = item.label
                    }
                    .pullOutClickable(role = Role.Tab) { onTabSelected(index) },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(
                        imageVector = if (selected) item.selectedIcon else item.icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(21.dp),
                    )
                    Text(
                        text = item.label,
                        fontSize = 10.5.sp,
                        color = tint,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun DockTab(
    item: AppTabItem,
    selected: Boolean,
    labelFraction: () -> Float,
    ink: Color,
    onClick: () -> Unit
) {
    val colors = wenkuColors()
    val reduced = rememberWenkuAccessibility().reduceMotion
    val tactile = LocalHapticsEnabled.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val iconScale by animateFloatAsState(
        targetValue = if (selected && !reduced) 1.10f else 1f,
        animationSpec = WenkuMotion.spring(),
        label = "dockIconScale"
    )
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reduced) .97f else 1f,
        animationSpec = if (pressed) tween(120, easing = WenkuMotion.ease) else WenkuMotion.spring(),
        label = "dockPress"
    )
    var activation by remember { mutableIntStateOf(0) }
    LaunchedEffect(pressed) {
        if (pressed && tactile) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    // 颜色变化改成 alpha 动画，并且在 graphicsLayer 里读：换 Tab 时 DockTab 不再逐帧重组
    // （颜色动画走 composition，一帧一次重组 × 5 个 Tab 是点按卡顿的另一半原因）。
    val iconAlpha = animateFloatAsState(
        targetValue = if (selected) 1f else .72f,
        animationSpec = tween(220, easing = WenkuMotion.ease),
        label = "dockIconAlpha"
    )
    val labelAlpha = animateFloatAsState(
        targetValue = if (selected) 1f else .74f,
        animationSpec = tween(220, easing = WenkuMotion.ease),
        label = "dockLabelAlpha"
    )
    val labelHeight = 14.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                this.selected = selected
                contentDescription = item.label
            }
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = { activation++; onClick() }
            )
            .padding(top = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.graphicsLayer {
                translationY = (labelHeight.toPx() / 2f) * (1f - labelFraction())
                scaleX = if (reduced) 1f else pressScale * iconScale
                scaleY = scaleX
                alpha = iconAlpha.value
            },
            contentAlignment = Alignment.Center
        ) {
            val wenkuSymbol = if (selected) item.wenkuSelectedSymbol else item.wenkuSymbol
            if (wenkuSymbol != null) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.example.ui.wenku.LocalWenkuIconContact provides com.example.ui.wenku.WenkuIconContact(pressed, activation)
                ) {
                    com.example.ui.wenku.WenkuIcon(
                        symbol = wenkuSymbol,
                        size = 21.dp,
                        tint = ink,
                        active = selected,
                        entrance = false
                    )
                }
            } else {
                Icon(
                    imageVector = if (selected) item.selectedIcon else item.icon,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(21.dp)
                )
            }
            item.badgeCount?.takeIf { it > 0 }?.let { count ->
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 8.dp, y = (-4).dp)
                        .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                        .background(MaterialTheme.colorScheme.error, CircleShape)
                        .padding(horizontal = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (count > 99) "99+" else count.toString(),
                        color = MaterialTheme.colorScheme.onError,
                        fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Box(
            Modifier
                .height(labelHeight)
                .clipToBounds()
                .graphicsLayer { alpha = labelFraction() * labelAlpha.value },
            contentAlignment = Alignment.TopCenter
        ) {
            Text(
                text = item.label,
                fontSize = 10.5.sp,
                lineHeight = 12.sp,
                color = ink,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.wrapContentHeight(unbounded = true).padding(top = 1.dp)
            )
        }
    }
}

private fun Float.roundToIntCompat(): Int = kotlin.math.round(this).toInt()

/** Keep the last real impulse on a fresh release; a held finger must not fling later. */
internal fun dockReleaseSpeed(tracked: Float, recent: Float, idleMillis: Long): Float {
    if (idleMillis >= WenkuMotion.DOCK_IDLE_MS || !recent.isFinite()) return 0f
    val speed = if (!tracked.isFinite() || tracked * recent <= 0f) recent else tracked
    val decay = ((WenkuMotion.DOCK_IDLE_MS - idleMillis) / 60f).coerceIn(0f, 1f)
    return speed * decay
}

internal fun dockFingerSlot(x: Float, slotWidth: Float, count: Int, direction: LayoutDirection): Float {
    if (!x.isFinite() || !slotWidth.isFinite() || slotWidth <= 0f || count < 2) return 0f
    val slot = x / slotWidth - .5f
    return (if (direction == LayoutDirection.Rtl) count - 1f - slot else slot).coerceIn(0f, count - 1f)
}

internal fun dockSlotVelocity(pxPerSecond: Float, width: Float, direction: LayoutDirection): Float {
    if (!pxPerSecond.isFinite() || !width.isFinite() || width <= 0f) return 0f
    val velocity = pxPerSecond / width * if (direction == LayoutDirection.Rtl) -1f else 1f
    return velocity.coerceIn(-WenkuMotion.DOCK_VELOCITY_CLAMP, WenkuMotion.DOCK_VELOCITY_CLAMP)
}
