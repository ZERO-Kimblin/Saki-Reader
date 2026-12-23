package com.example.ui.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.discover.DiscoverCategory
import com.example.discover.DiscoverPartition
import com.example.discover.DiscoverTaxonomy
import com.example.discover.DiscoverWork
import com.example.i18n.tr
import com.example.library.GenericCoverLoader
import com.example.source.BookSource
import com.example.ui.components.CompactSearchPill
import com.example.ui.theme.AppFonts
import coil.compose.AsyncImage

/**
 * 参考图 4：漫画 / 小说 切换胶囊（白底圆角胶囊，选中为深色实心）。
 */
@Composable
fun DiscoverPartitionSwitch(
    selected: DiscoverPartition,
    onPartition: (DiscoverPartition) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(colors.surface.copy(alpha = 0.88f))
            .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(50))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DiscoverPartition.entries.forEach { part ->
            val active = part == selected
            Row(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (active) colors.primary else Color.Transparent)
                    .clickable(role = Role.Tab) { onPartition(part) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (part == DiscoverPartition.COMIC) Icons.Filled.Palette else Icons.Filled.Bookmark,
                    contentDescription = null,
                    tint = if (active) colors.onPrimary else colors.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = part.label,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) colors.onPrimary else colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 参考图 4：分类胶囊行 —— 全部 / 热门题材 / 题材… 末尾「展开」。
 */
@Composable
fun DiscoverCategoryChips(
    selected: Set<String>,
    onPick: (Set<String>) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val top = remember(selected) { DiscoverTaxonomy.roots }
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val allSelected = selected.isEmpty()
        DiscoverPillChip(tr("全部"), allSelected) { onPick(emptySet()) }
        // 已选的其他叶子全部做成可点掉的胶囊
        val others = DiscoverTaxonomy.all.filter { it.id in selected && top.none { r -> r.id == it.id } }
        others.forEach { cat ->
            DiscoverPillChip(tr(cat.label), true) { onPick(selected - cat.id) }
        }
        top.forEach { root ->
            val active = root.id in selected
            DiscoverPillChip(tr(root.label), active) {
                onPick(if (active) selected - root.id else selected + root.id)
            }
        }
        Row(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(CircleShape)
                .background(colors.surface.copy(alpha = 0.85f))
                .clickable(onClick = onMore)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.ExpandMore, tr("更多分类"), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun DiscoverPillChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) colors.primary else colors.surface.copy(alpha = 0.85f))
            .border(0.5.dp, if (selected) Color.Transparent else colors.outlineVariant.copy(alpha = 0.3f), RoundedCornerShape(50))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * 参考图 4：来源胶囊（聚搜 / 再漫画 / 漫画人 / 瓜子漫画 …），作为发现页一级筛选。
 */
@Composable
fun DiscoverSourcePills(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selectedIndex
            Box(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surface.copy(alpha = 0.82f))
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 参考图 4：发现页网格卡片 —— 圆角封面（4dp）+ 封面左上来源小标签 + 右上爱心 + 下方两行书名（超出省略）。
 * 与原 DiscoverCard 并存：仅网格布局（GRID）走这套紧凑样式。
 */
@Composable
fun DiscoverCompactGridCard(
    work: DiscoverWork,
    followed: Boolean,
    sourceName: String,
    coverSource: BookSource?,
    onClick: () -> Unit,
    onFollow: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val coverUrl = work.book.cover?.takeIf { it.isNotBlank() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val imageLoader = remember(context, work.book.sourceId) {
        if (work.book.sourceId == "zlibrary") com.example.library.ZLibraryCoverLoader.get(context)
        else GenericCoverLoader.get(context)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4.15f)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            if (coverUrl != null) {
                AsyncImage(
                    model = coil.request.ImageRequest.Builder(context)
                        .data(coverUrl)
                        .crossfade(true)
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = work.book.title,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                com.example.ui.wenku.EditorialCover(work.book.title, work.book.author, if (work.book.novelInfo != null) "NOVEL" else "COMIC")
            }
            // 左上来源标签
            Text(
                text = sourceName,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 右上「稍后再看」
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (followed) colors.primary else Color.Black.copy(alpha = 0.55f))
                    .clickable(role = Role.Button) { onFollow(!followed) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (followed) Icons.Filled.WatchLater else Icons.Outlined.WatchLater,
                    contentDescription = if (followed) tr("移出稍后再看") else tr("加入稍后再看"),
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Text(
            text = work.book.title,
            fontFamily = AppFonts.Serif,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
