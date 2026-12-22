package com.example.discover

import com.example.i18n.tr

import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutVisibility
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.pullOutSelectable
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.example.ui.components.GlassCard
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuReflowScope
import com.example.ui.wenku.WenkuReflowItem
import com.example.ui.wenku.rememberWenkuReflowState
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton

/** Only presentation: callers own every query and selection. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverFilters(tabs: List<Pair<String, Boolean>>, onTab: (Int) -> Unit,
    source: String, onSource: () -> Unit, selected: Set<String>, onCategory: () -> Unit,
    onRemove: (String) -> Unit, onClear: () -> Unit, refreshing: Boolean, onRefresh: () -> Unit,
    sorts: List<Pair<String, Boolean>>, onSort: (Int) -> Unit, statuses: List<SerialStatus>,
    status: SerialStatus, statusHint: String? = null, dimensionPhase: State<Float>? = null,
    sidebar: Boolean = false,
    onStatus: (SerialStatus) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var directoryOpen by remember { mutableStateOf(false) }
    var openGroup by rememberSaveable { mutableStateOf("source") }
    GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel, contentPadding = PaddingValues(start = 10.dp, top = 6.dp, end = 10.dp, bottom = 6.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DiscoverMotionRail(
                    DiscoverRail.Dimension, tabs.map { it.first }, tabs.indexOfFirst { it.second },
                    Modifier.weight(1f).testTag("discover_dimension_tabs"), dimensionPhase, onTab,
                )
                WenkuTextButton(tr("更多"), { directoryOpen = !directoryOpen }, Modifier.heightIn(min = 48.dp),
                    selected = directoryOpen, compact = true, wenkuSymbol = WenkuSymbol.Contents,
                    glassBlur = com.example.ui.components.LocalCardTweaks.current.blurRadiusDp.dp)
                PullOutIconButton(icon = Icons.Outlined.Refresh, contentDescription = tr("刷新发现"),
                    onClick = onRefresh, enabled = !refreshing, glyphSize = 18.dp,
                    tint = if (refreshing) colors.primary else colors.onSurfaceVariant)
            }
            AnimatedVisibility(visible = directoryOpen, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DiscoverDirectoryGroup(tr("书源"), source, openGroup == "source", { openGroup = "source" }) {
                        WenkuTextButton(source, onSource, Modifier.fillMaxWidth().heightIn(min = 48.dp), wenkuSymbol = WenkuSymbol.Folder)
                    }
                    DiscoverDirectoryGroup(tr("分类"),
                        if (selected.isEmpty()) tr("全部") else tr("已选 %d 项").format(selected.size),
                        openGroup == "category", { openGroup = "category" }) {
                        WenkuTextButton(tr("打开分类目录"), onCategory, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            wenkuSymbol = WenkuSymbol.Filter)
                        if (selected.isNotEmpty()) {
                            DiscoverFilterChips(selected, onRemove, Modifier.fillMaxWidth())
                            WenkuTextButton(tr("清除分类"), onClear, compact = true, wenkuSymbol = WenkuSymbol.CloseCircle)
                        }
                    }
                    DiscoverDirectoryGroup(tr("排序"),
                        sorts.firstOrNull { it.second }?.first ?: sorts.firstOrNull()?.first ?: tr("默认"),
                        openGroup == "sort", { openGroup = "sort" }) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            sorts.forEachIndexed { index, sort ->
                                DiscoverChip(sort.first, sort.second, { onSort(index) }, modifier = Modifier.heightIn(min = 48.dp))
                            }
                        }
                    }
                    if (statuses.isNotEmpty()) DiscoverDirectoryGroup(tr("状态"),
                        if (status == SerialStatus.ALL) tr("全部") else status.label,
                        openGroup == "status", { openGroup = "status" }) {
                        FlowRow(Modifier.testTag("discover_status_filters"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            statuses.forEach { choice ->
                                DiscoverChip(if (choice == SerialStatus.UNKNOWN) tr("未标注") else choice.label,
                                    choice == status, { onStatus(choice) }, modifier = Modifier.heightIn(min = 48.dp))
                            }
                        }
                    }
                }
            }
        }
        PullOutVisibility(selected.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                DiscoverFilterChips(selected, onRemove, Modifier.weight(1f))
                VerticalDivider(Modifier.padding(horizontal = 8.dp).height(16.dp), thickness = .5.dp, color = colors.outline.copy(alpha = .24f))
                WenkuTextButton(tr("清除"), onClear, compact = true, wenkuSymbol = WenkuSymbol.CloseCircle)
            }
        }
        statusHint?.let { Text(it, Modifier.padding(top = 4.dp, bottom = 2.dp).testTag("discover_status_hint"),
            fontSize = 12.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant) }
    }
}

/** 二级展开的玻璃目录组：标题常驻，内容用纵向展开/淡入的扁平动效呈现。 */
@Composable
private fun DiscoverDirectoryGroup(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, tween(220), label = "discoverDirectoryArrow")
    GlassCard(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(0.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .pullOutSelectable(expanded, remember { MutableInteractionSource() }, indication = null,
                    role = Role.Button, onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(summary, fontSize = 11.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Filled.KeyboardArrowDown, null,
                modifier = androidx.compose.ui.Modifier.graphicsLayer { rotationZ = rotation },
                tint = colors.onSurfaceVariant)
        }
        AnimatedVisibility(visible = expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
        }
    }
}

@Composable
internal fun Modifier.discoverPressSelect(
    checked: Boolean,
    role: Role = Role.Tab,
    onClick: () -> Unit
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val access = com.example.ui.wenku.rememberWenkuAccessibility()
    val reduce = access.reduceMotion || access.highContrast
    val scale = animateFloatAsState(
        targetValue = if (pressed && !reduce) .97f else 1f,
        animationSpec = if (reduce) snap() else if (pressed) WenkuMotion.contactSpec() else WenkuMotion.settleSpec(),
        label = "discoverPress"
    )
    return pullOutSelectable(checked, interactionSource = source, indication = null, role = role, onClick = onClick)
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** One identity per category in both the draft tray and the applied-filter strip. */
@Composable
internal fun DiscoverFilterChips(selected: Set<String>, onRemove: (String) -> Unit, modifier: Modifier) {
    val reflow = rememberWenkuReflowState()
    val categories = remember(selected) { DiscoverTaxonomy.all.filter { it.id in selected } }
    val colors = MaterialTheme.colorScheme
    WenkuReflowScope(state = reflow, modifier = modifier, trigger = selected) {
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(categories, key = { _, category -> category.id }) { index, category ->
                WenkuReflowItem(category.id, reflow, order = index) {
                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                        Text(
                            tr(category.label),
                            Modifier.clip(PaperCrystal.Pill).background(colors.primary.copy(alpha = .09f))
                                .padding(start = 12.dp, end = 40.dp, top = 5.dp, bottom = 5.dp),
                            fontSize = 13.sp, lineHeight = 18.sp, color = colors.onSurface,
                        )
                        PullOutIconButton(
                            icon = Icons.Outlined.Close,
                            contentDescription = if (com.example.i18n.AppLocale.language == com.example.i18n.AppLanguage.EN)
                                tr("移除") + " " + tr(category.label) else tr("取消") + tr(category.label),
                            onClick = { onRemove(category.id) },
                            modifier = Modifier.align(Alignment.CenterEnd).size(48.dp),
                            tint = colors.onSurfaceVariant, glyphSize = 14.dp,
                        )
                    }
                }
            }
        }
    }
}
