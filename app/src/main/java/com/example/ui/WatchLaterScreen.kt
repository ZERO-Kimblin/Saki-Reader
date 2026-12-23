package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.favorite.FavoriteItem
import com.example.i18n.tr
import com.example.ui.wenku.EditorialCover

/**
 * Saki Reader「稍后再看」（底部 Dock「稍后」）：
 * B 站式列表：每行封面 + 标题 + 进度/来源 + 右侧移除按钮；点击直接打开阅读；顶部一键清空。
 */
@Composable
fun WatchLaterScreen(
    items: List<FavoriteItem>,
    onOpen: (FavoriteItem) -> Unit,
    onRemove: (FavoriteItem) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    extraBottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val colors = MaterialTheme.colorScheme
    val gridState = rememberLazyGridState()
    var manage by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("稍后再看"),
                fontFamily = com.example.ui.theme.AppFonts.Serif,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface,
                maxLines = 1,
            )
            Text(
                text = "  ${items.size}",
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            if (items.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(50))
                        .background(colors.surface.copy(alpha = 0.88f))
                        .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(50))
                        .clickable { manage = !manage }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (manage) tr("完成") else tr("编辑"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                }
            }
            if (manage && items.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(50))
                        .background(colors.errorContainer.copy(alpha = 0.7f))
                        .clickable { onClear(); manage = false }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr("清空"), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.onErrorContainer)
                }
            }
            if (manage) {
                Box(
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable { manage = false },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, tr("完成"), tint = colors.onSurfaceVariant) }
            }
        }
        if (items.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(bottom = 96.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Outlined.WatchLater,
                    contentDescription = null,
                    tint = colors.onSurface.copy(alpha = 0.3f),
                    modifier = Modifier.size(72.dp),
                )
                androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
                Text(tr("还没有稍后再看的内容"), color = colors.onSurface.copy(alpha = 0.55f), fontSize = 15.sp)
                Text(tr("在详情页或书架长按，选择「稍后再看」"), color = colors.onSurfaceVariant.copy(alpha = 0.7f), fontSize = 12.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(1),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = extraBottomPadding + 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(items, key = { _, it -> it.key }) { _, item ->
                    WatchLaterRow(
                        item = item,
                        manage = manage,
                        onClick = { onOpen(item) },
                        onRemove = { onRemove(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchLaterRow(
    item: FavoriteItem,
    manage: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fav = item.favorite
    val cover = fav.localThumbPath?.takeIf { it.isNotBlank() } ?: fav.coverUrl
    val context = androidx.compose.ui.platform.LocalContext.current
    val imageLoader = remember(context) { com.example.library.GenericCoverLoader.get(context) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface.copy(alpha = 0.86f))
            .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
            .clickable(onClick = if (manage) onRemove else onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 54.dp, height = 76.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            if (cover != null) {
                AsyncImage(
                    model = cover,
                    imageLoader = imageLoader,
                    contentDescription = fav.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                EditorialCover(fav.title, fav.author, "BOOK")
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = fav.title,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (fav.author.isNotBlank()) {
                Text(fav.author, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val p = item.progress
            val progressText = when {
                p == null || p.lastChapterIndex < 0 -> tr("尚未开始")
                p.seenChapterCount > 0 -> tr("已读至第 %d / %d 章").format(p.lastChapterIndex + 1, p.seenChapterCount)
                else -> tr("已读至第 %d 章").format(p.lastChapterIndex + 1)
            }
            Text(progressText, fontSize = 11.sp, color = colors.onSurfaceVariant.copy(alpha = 0.8f))
        }
        if (manage) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.errorContainer.copy(alpha = 0.7f))
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.DeleteOutline, tr("移除"), tint = colors.onErrorContainer, modifier = Modifier.size(20.dp))
            }
        }
    }
}
