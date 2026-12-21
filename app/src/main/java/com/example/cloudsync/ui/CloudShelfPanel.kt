package com.example.cloudsync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.cloudsync.api.JmCloudApi
import com.example.cloudsync.data.CloudAccountEntity
import com.example.cloudsync.data.CloudFavoriteEntity
import com.example.cloudsync.data.CloudFolderEntity
import com.example.cloudsync.data.CloudSource
import com.example.i18n.tr
import com.example.library.GenericCoverLoader
import com.example.ui.theme.MintPrimary

/**
 * 云端收藏面板（书架"云端收藏夹"Tab 的内容）。
 *
 * 对齐 Breeze 的云收藏页：
 * - 顶部切换漫画源（禁漫 / 拷贝）
 * - 收藏夹 Chip 行（可选夹筛选）
 * - 云端作品网格
 * - 未登录时显示引导登录
 *
 * 视觉沿用 Saki 的 Material 3 风格：胶囊 Chip + MintPrimary 强调色 + 卡片网格。
 */
@Composable
fun CloudShelfPanel(
    source: CloudSource,
    account: CloudAccountEntity?,
    folders: List<CloudFolderEntity>,
    favorites: List<CloudFavoriteEntity>,
    selectedFolder: String,
    syncing: Boolean,
    onSourceChanged: (CloudSource) -> Unit,
    onFolderSelected: (String) -> Unit,
    onLoginClick: () -> Unit,
    onSyncClick: () -> Unit,
    onItemClick: (CloudFavoriteEntity) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 3,
) {
    Column(modifier = modifier.fillMaxSize()) {
        // 源切换（胶囊）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CloudSource.entries.forEach { s ->
                val selected = s == source
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) MintPrimary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
                        .border(
                            0.5.dp,
                            if (selected) MintPrimary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                            RoundedCornerShape(14.dp),
                        )
                        .clickable { onSourceChanged(s) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = s.displayName,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    )
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
                    .clickable { onSyncClick() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = tr("同步"),
                    tint = MintPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (account == null || !account.loggedIn) {
            CloudLoginPrompt(source = source, onLoginClick = onLoginClick)
            return@Column
        }

        // 收藏夹 Chip 行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CloudFolderChip(
                name = tr("全部"),
                selected = selectedFolder.isEmpty(),
                onClick = { onFolderSelected("") },
            )
            folders.filter { it.deletedAt == 0L }.forEach { folder ->
                CloudFolderChip(
                    name = folder.name,
                    selected = selectedFolder == folder.syncId,
                    onClick = { onFolderSelected(folder.syncId) },
                )
            }
        }

        val shown = if (selectedFolder.isEmpty()) favorites
        else favorites.filter { it.folderSyncId == selectedFolder }

        if (shown.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Filled.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
                        modifier = Modifier.size(56.dp),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (syncing) tr("正在同步…") else tr("云端收藏夹是空的"),
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = tr("点右上角刷新，拉取账号收藏"),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp, ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items = shown, key = { "${it.source}::${it.comicId}" }) { item ->
                    CloudFavoriteCard(
                        item = item,
                        onClick = { onItemClick(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CloudFolderChip(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) MintPrimary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
            .border(
                0.5.dp,
                if (selected) MintPrimary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = name,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
        )
    }
}

@Composable
private fun CloudLoginPrompt(source: CloudSource, onLoginClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
            Icon(
                Icons.Filled.Cloud,
                contentDescription = null,
                tint = MintPrimary,
                modifier = Modifier.size(64.dp),
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = tr("登录 ${source.displayName} 账号"),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = tr("登录后可以把账号里的云端收藏夹同步到书架，也能把本地收藏推回云端。"),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
            Spacer(modifier = Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(MintPrimary)
                    .clickable(onClick = onLoginClick)
                    .padding(horizontal = 28.dp, vertical = 12.dp),
            ) {
                Text(text = tr("去登录"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

@Composable
private fun CloudFavoriteCard(item: CloudFavoriteEntity, onClick: () -> Unit) {
    val context = LocalContext.current
    val candidates = remember(item.source, item.comicId, item.coverUrl) {
        cloudCoverCandidates(item.source, item.comicId, item.coverUrl)
    }
    var index by remember(item.source, item.comicId, item.coverUrl) { mutableIntStateOf(0) }
    val cover = candidates.getOrNull(index)
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
            .clickable(onClick = onClick)
            .padding(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f)
                .clip(RoundedCornerShape(10.dp))
                .background(MintPrimary.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            // 加载中/失败时的占位（首字）
            Text(text = item.title.take(1), fontSize = 28.sp, color = MintPrimary.copy(alpha = 0.6f))
            if (cover != null) {
                AsyncImage(
                    model = ImageRequest.Builder(context).data(cover).crossfade(true).build(),
                    imageLoader = GenericCoverLoader.get(context),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onError = {
                        // 图床失败时自动切换备用域名
                        if (index < candidates.lastIndex) index += 1
                    },
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = item.title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
        )
    }
}

/**
 * 云端作品封面候选地址：
 * - 禁漫：收藏接口的 image 字段经常为空，按 id 拼 `{图床}/media/albums/{id}_3x4.jpg`，
 *   并准备好备用图床，加载失败时依次回退；
 * - 拷贝：直接使用接口返回的封面地址。
 */
private fun cloudCoverCandidates(source: String, comicId: String, coverUrl: String?): List<String> {
    val primary = coverUrl?.trim().orEmpty()
    if (source != CloudSource.JM.id) {
        return if (primary.isBlank()) emptyList() else listOf(primary)
    }
    val relative = when {
        primary.startsWith("/") -> primary
        primary.contains("/media/") -> primary.substring(primary.indexOf("/media/"))
        else -> if (comicId.isNotBlank()) "/media/albums/${comicId}_3x4.jpg" else null
    } ?: return if (primary.isBlank()) emptyList() else listOf(primary)
    val ordered = ArrayList<String>()
    if (primary.startsWith("http://") || primary.startsWith("https://")) ordered += primary
    JmCloudApi.IMAGE_BASES.forEach { base ->
        val url = base + relative
        if (url !in ordered) ordered += url
    }
    return ordered
}
