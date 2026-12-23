package com.example.ui.shelf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.Book
import com.example.data.favorite.FavoriteItem
import com.example.i18n.AppLocale
import com.example.i18n.tr
import com.example.ui.components.CompactCircleButton
import com.example.ui.wenku.EditorialCover

/**
 * 参考图 3：新版书架页。
 *
 * 顶部一行：大标题「书架」+ 漫画/小说切换胶囊（调色盘 / 书签图标）+ 搜索 + 排序闪电；
 * 第二行：筛选图标、排序图标、状态胶囊（正在读 N / 想读 N / 已读完 N ⌄）；
 * 主体：3 列圆角封面网格，封面下方两行书名（超出省略）；
 * 空态：调色盘图标 +「还没有漫画」+「去详情页加入书架吧」。
 */
@Composable
fun RefShelfScreen(
    books: List<Book>,
    favoriteItems: List<FavoriteItem>,
    initialKind: String = "comic",
    onKindChange: (String) -> Unit = {},
    onOpenBook: (Book) -> Unit,
    onOpenFavorite: (FavoriteItem) -> Unit,
    onOpenSearch: () -> Unit,
    onImport: () -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var kind by rememberSaveable { mutableStateOf(initialKind) }
    var status by rememberSaveable { mutableStateOf("all") }
    val isComic = kind == "comic"

    val kindBooks = remember(books, kind) { books.filter { it.isComic == isComic } }
    val kindFavs = remember(favoriteItems, kind, books) {
        if (kind == "comic") favoriteItems else emptyList()
    }

    fun statusOf(book: Book): String = when {
        book.isFinished -> "finished"
        book.currentChapterIndex > 0 || book.lastReadTime > book.addedTime -> "reading"
        else -> "want"
    }
    val readingCount = remember(kindBooks) { kindBooks.count { statusOf(it) == "reading" } }
    val wantCount = remember(kindBooks) { kindBooks.count { statusOf(it) == "want" } }
    val finishedCount = remember(kindBooks) { kindBooks.count { statusOf(it) == "finished" } }
    val filteredBooks = remember(kindBooks, status) {
        if (status == "all") kindBooks else kindBooks.filter { statusOf(it) == status }
    }
    // 在线的「小说/漫画收藏」也视为书架内容：不再只显示下载到本地的小说
    val filteredFavs = remember(kindFavs, status) {
        if (status == "all") kindFavs else kindFavs.filter { item ->
            val p = item.progress
            when (status) {
                "finished" -> p != null && p.seenChapterCount > 0 && p.lastChapterIndex + 1 >= p.seenChapterCount
                "reading" -> p != null && p.lastChapterIndex >= 0 && !(p.seenChapterCount > 0 && p.lastChapterIndex + 1 >= p.seenChapterCount)
                else -> p == null || p.lastChapterIndex < 0
            }
        }
    }
    val totalCount = filteredBooks.size + filteredFavs.size
    val gridState = rememberLazyGridState()
    var statusMenu by remember { mutableStateOf(false) }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ── 顶部：标题 + 切换胶囊 + 搜索 / 排序 ──
        item(key = "ref_shelf_header", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = tr("书架"),
                    fontFamily = com.example.ui.theme.AppFonts.Serif,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                    maxLines = 1,
                )
                Spacer(Modifier.width(2.dp))
                // 漫画 / 小说 切换胶囊（调色盘 / 书签）
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(colors.surface.copy(alpha = 0.9f))
                        .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(50))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShelfKindButton(Icons.Filled.Palette, !isComic) { kind = "comic"; status = "all"; onKindChange("comic") }
                    ShelfKindButton(Icons.Filled.Bookmark, isComic) { kind = "novel"; status = "all"; onKindChange("novel") }
                }
                Spacer(Modifier.weight(1f))
                CompactCircleButton(Icons.Outlined.Search, tr("搜索书架"), onOpenSearch)
                CompactCircleButton(Icons.Outlined.Bolt, tr("排序与管理"), onManage)
            }
        }
        // ── 第二行：筛选 + 排序 + 状态胶囊 ──
        item(key = "ref_shelf_filters", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactCircleButton(Icons.Outlined.MoreHoriz, tr("管理"), onManage)
                CompactCircleButton(Icons.Outlined.Bolt, tr("排序"), onManage, selected = false)
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShelfStatusPill(tr("正在读") to readingCount, status == "reading") { status = "reading" }
                    ShelfStatusPill(tr("想读") to wantCount, status == "want") { status = "want" }
                    ShelfStatusPill(tr("已读完") to finishedCount, status == "finished") { status = "finished" }
                    Box {
                        Icon(
                            Icons.Outlined.MoreHoriz,
                            tr("更多状态"),
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable { statusMenu = !statusMenu; status = if (status == "all") "reading" else "all" },
                        )
                    }
                }
            }
        }

        if (totalCount == 0) {
            item(key = "ref_shelf_empty", span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 100.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (isComic) Icons.Filled.Palette else Icons.Filled.Bookmark,
                        contentDescription = null,
                        tint = colors.onSurface.copy(alpha = 0.32f),
                        modifier = Modifier.size(72.dp),
                    )
                    Text(if (isComic) tr("还没有漫画") else tr("还没有小说"), color = colors.onSurface.copy(alpha = 0.5f), fontSize = 15.sp)
                    Text(tr("去详情页加入书架吧"), color = colors.onSurface.copy(alpha = 0.4f), fontSize = 12.sp)
                }
            }
        }

        // ── 本地书架 ──
        items(filteredBooks, key = { "b-${it.id}" }) { book ->
            RefShelfCard(
                title = book.title,
                coverModel = rememberShelfCoverModel(book),
                onClick = { onOpenBook(book) },
                progress = if (book.totalChapters > 0 && book.currentChapterIndex > 0) {
                    (book.currentChapterIndex.toFloat() / book.totalChapters).coerceIn(0f, 1f)
                } else null,
                finished = book.isFinished,
            )
        }
        // ── 在线收藏（小说/漫画书架中的在线条目）──
        items(filteredFavs, key = { "f-${it.key}" }) { item ->
            RefShelfCard(
                title = item.favorite.title,
                coverModel = item.favorite.localThumbPath?.takeIf { it.isNotBlank() } ?: item.favorite.coverUrl,
                onClick = { onOpenFavorite(item) },
                progress = item.progress?.let { p ->
                    if (p.seenChapterCount > 0) ((p.lastChapterIndex + 1).toFloat() / p.seenChapterCount).coerceIn(0f, 1f) else null
                },
                finished = item.progress?.let { p -> p.seenChapterCount > 0 && p.lastChapterIndex + 1 >= p.seenChapterCount } == true,
            )
        }
    }
}

@Composable
private fun ShelfKindButton(icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (selected) colors.onSurface else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) colors.surface else colors.onSurface.copy(alpha = 0.45f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun ShelfStatusPill(label: Pair<String, Int>, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) colors.onSurface else colors.surface.copy(alpha = 0.88f))
            .border(0.5.dp, if (selected) Color.Transparent else colors.outlineVariant.copy(alpha = 0.3f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label.first,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) colors.surface else colors.onSurface.copy(alpha = 0.72f),
            maxLines = 1,
        )
        Text(
            text = label.second.toString(),
            fontSize = 11.sp,
            color = if (selected) colors.surface.copy(alpha = 0.8f) else colors.onSurface.copy(alpha = 0.45f),
            maxLines = 1,
        )
    }
}

@Composable
private fun RefShelfCard(
    title: String,
    coverModel: Any?,
    onClick: () -> Unit,
    progress: Float? = null,
    finished: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    val imageLoader = remember(context) { com.example.library.GenericCoverLoader.get(context) }
    Column(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f / 1.4f)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            if (coverModel != null) {
                AsyncImage(
                    model = coverModel,
                    imageLoader = imageLoader,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                EditorialCover(title, "", "BOOK")
            }
            if (finished) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp).clip(CircleShape)
                        .background(Color(0xFFE8B53A)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Bookmark, null, tint = Color.White, modifier = Modifier.size(10.dp)) }
            }
            if (progress != null && !finished) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)
                        .heightIn(min = 3.dp).clip(RoundedCornerShape(2.dp))
                        .background(Color.Black.copy(alpha = 0.25f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(progress.coerceIn(0.04f, 1f)).heightIn(min = 3.dp)
                            .background(colors.primary, RoundedCornerShape(2.dp)),
                    )
                }
            }
        }
        Text(
            text = title,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Medium,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun rememberShelfCoverModel(book: Book): Any? {
    val uri = book.effectiveCoverUri
    return when {
        uri.isNullOrBlank() -> null
        uri.startsWith("content://") -> android.net.Uri.parse(uri)
        book.isCoverValid || book.hasCustomCover -> java.io.File(uri.removePrefix("file://"))
        else -> null
    }
}
