package com.example.library

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.ui.components.CompletionGlyph
import com.example.ui.components.LocalOverlayClose
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.SourceAvatar
import com.example.ui.components.paperOpen
import com.example.ui.components.paperOverscroll
import com.example.ui.components.pullOutSelectable
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuLoadedContentSequence
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuReveal

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SourcePickerSheet(
    aggregateMode: Boolean,
    aggregateKind: String,
    currentSource: BookSource?,
    comicSources: List<BookSource>,
    novelSources: List<BookSource>,
    multiLanguageSearch: Boolean,
    onToggleMultiLanguageSearch: (Boolean) -> Unit,
    onlineKeywordLookup: Boolean,
    onToggleOnlineKeywordLookup: (Boolean) -> Unit,
    onSelectAggregate: (String) -> Unit,
    onSelectSource: (String) -> Unit,
    onManageSources: () -> Unit,
    onDismiss: () -> Unit
) {
    // Saki 4：参考图 4 的书源选择浮层 —— 顶部圆角搜索框 + 流式胶囊网格（聚搜 / 书源…）。
    val close = LocalOverlayClose.current
    val current = if (aggregateMode) "aggregate:$aggregateKind" else currentSource?.id?.let { "source:$it" }
    var picked by remember(current) { mutableStateOf(current) }
    var query by remember { mutableStateOf("") }
    fun pick(key: String, commit: () -> Unit) {
        picked = key
        close { commit() }
    }
    val colors = MaterialTheme.colorScheme
    PullOutBottomSheet(onDismissRequest = onDismiss) {
        val sheetShape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(sheetShape)
                .background(colors.surface)
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("library_source_options"),
        ) {
            // 搜索框
            Row(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                    .background(colors.surfaceVariant.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Search, tr("搜索源"), tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                androidx.compose.foundation.text.BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = androidx.compose.material3.LocalTextStyle.current.copy(color = colors.onSurface, fontSize = 14.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) Text(tr("搜索源"), color = colors.onSurface.copy(alpha = 0.45f), fontSize = 14.sp)
                            inner()
                        }
                    },
                )
                if (query.isNotEmpty()) {
                    Icon(
                        Icons.Default.Close, tr("清空"),
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable { query = "" },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            val q = query.trim()
            val matches = { name: String -> q.isEmpty() || name.contains(q, ignoreCase = true) }
            Column(
                Modifier.fillMaxWidth().heightIn(max = 430.dp).paperOverscroll()
                    .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val aggComic = picked == "aggregate:comic"
                    if (matches(tr("聚搜")) || matches(tr("聚合漫画"))) {
                        SourceFlowChip(tr("聚搜"), aggComic) {
                            pick("aggregate:comic") { onSelectAggregate("comic") }
                        }
                    }
                    val aggNovel = picked == "aggregate:novel"
                    if (matches(tr("聚搜")) || matches(tr("聚合小说"))) {
                        SourceFlowChip(tr("聚搜·小说"), aggNovel) {
                            pick("aggregate:novel") { onSelectAggregate("novel") }
                        }
                    }
                    (comicSources + novelSources).distinctBy { it.id }.forEach { source ->
                        if (!matches(source.name)) return@forEach
                        SourceFlowChip(source.name, picked == "source:${source.id}") {
                            pick("source:${source.id}") { onSelectSource(source.id) }
                        }
                    }
                }
                if ((comicSources + novelSources).none { matches(it.name) } && q.isNotEmpty()) {
                    Text(tr("没有匹配的书源"), color = colors.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WenkuTextButton(
                    text = tr("管理书源"),
                    onClick = paperOpen(onManageSources),
                    wenkuSymbol = WenkuSymbol.Settings,
                    compact = true,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    tr("多语言搜索"),
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Switch(checked = multiLanguageSearch, onCheckedChange = onToggleMultiLanguageSearch, modifier = Modifier.scale(0.75f))
            }
        }
    }
}

/** 参考图 4：书源浮层里的小胶囊（未选中的为透明底灰字，选中的为深色实心）。 */
@Composable
private fun SourceFlowChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .background(if (selected) colors.onSurface else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) colors.surface else colors.onSurface.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SourceSheetDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
    )
}

@Composable
private fun SourceSectionLabel(text: String, order: Int) {
    Text(
        text, Modifier.wenkuReveal(order).padding(start = 20.dp, top = 10.dp, bottom = 4.dp),
        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .48.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Keep the trailing slot measured while the old glyph retracts, even during rapid reselection. */
@Composable
internal fun LibrarySourceOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    order: Int,
    sourceId: String? = null,
    symbol: WenkuSymbol = WenkuSymbol.Book,
    onClick: () -> Unit,
) {
    val reduce = !rememberWenkuAccessibility().decorativeMotion
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(
        if (pressed && !reduce) .977f else 1f,
        if (reduce) snap() else spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
        label = "sourceOptionPress",
    )
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        if (selected) colors.primary.copy(alpha = .12f) else colors.primary.copy(alpha = 0f),
        if (reduce) snap() else tween(180), label = "sourceChoiceTint",
    )
    Row(
        Modifier.fillMaxWidth().wenkuReveal(order)
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clip(PaperCrystal.Small).background(fill)
            .pullOutSelectable(selected, interaction, null, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (sourceId != null) {
            SourceAvatar(sourceId = sourceId, sourceName = title, size = 32.dp)
        } else {
            Box(Modifier.size(32.dp).background(colors.primary.copy(alpha = .09f), PaperCrystal.Small),
                contentAlignment = Alignment.Center) {
                WenkuIcon(symbol, size = 21.dp, tint = colors.primary, entrance = false)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.onSurface, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold)
            Text(subtitle, fontSize = if (sourceId == null) 12.sp else 11.sp,
                fontFamily = if (sourceId == null) null else FontFamily.Monospace,
                color = colors.onSurfaceVariant,
                maxLines = if (sourceId == null) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            androidx.compose.animation.AnimatedVisibility(
                visible = selected,
                enter = if (reduce) EnterTransition.None else fadeIn(tween(100)) + scaleIn(
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 510f), initialScale = .65f),
                exit = if (reduce) ExitTransition.None else fadeOut(tween(160)) + scaleOut(tween(160), targetScale = .52f),
            ) {
                CompletionGlyph(colors.primary, Modifier.size(21.dp).testTag("library_source_check"))
            }
        }
    }
}
