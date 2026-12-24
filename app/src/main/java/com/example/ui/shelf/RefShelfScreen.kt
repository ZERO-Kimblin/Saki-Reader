package com.example.ui.shelf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewModule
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.Book
import com.example.data.favorite.FavoriteItem
import com.example.i18n.tr
import com.example.ui.components.CompactCircleButton
import com.example.ui.wenku.EditorialCover

/**
 * 参考图：新版书架页。
 *
 * 顶部：大标题「书架」+ 本地/云端切换胶囊（调色盘=漫画，书签=小说，云=云端收藏夹）
 *       + 搜索 + 加号（导入本地书）；
 * 第二行：筛选、排序闪电、状态胶囊（正在读 N / 想读 N / 已读完 N ⌄）；
 * 分类行：分类横滑，最右侧为 3D 书架 / 平面书架切换按钮；
 * 主体：3 列圆角封面网格（3D 模式下为立体书架网格），封面下方两行书名（超出省略）；
 * 空态：调色盘图标 +「还没有漫画」+「去详情页加入书架吧」。
 *
 * 选中规则：点哪边哪边变黑（selected = 深色实心 + 反白图标；未选中 = 透明底 + 浅灰）。
 */
@Composable
fun RefShelfScreen(
    books: List<Book>,
    favoriteItems: List<FavoriteItem>,
    /** 小说书源 id 集合：收藏条目的 favorite.sourceId 在其中则归到「小说」，否则归到「漫画」 */
    novelSourceIds: Set<String> = emptySet(),
    initialKind: String = "comic",
    /** 分类名（本地书架分类；空列表表示不显示分类行） */
    categories: List<String> = emptyList(),
    selectedCategory: String? = null,
    onCategoryClick: (String) -> Unit = {},
    onAddCategory: () -> Unit = {},
    /** 当前是否显示云端收藏夹 */
    cloudMode: Boolean = false,
    onCloudModeChange: (Boolean) -> Unit = {},
    cloudSlot: (@Composable () -> Unit)? = null,
    onKindChange: (String) -> Unit = {},
    onOpenBook: (Book) -> Unit,
    onOpenFavorite: (FavoriteItem) -> Unit,
    onOpenSearch: () -> Unit,
    onImport: () -> Unit,
    onManage: () -> Unit,
    /** 3D 书架开关（分类行最右按钮切换） */
    use3d: Boolean = false,
    onToggle3d: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var kind by rememberSaveable { mutableStateOf(initialKind) }
    var status by rememberSaveable { mutableStateOf("all") }
    val isComic = kind == "comic"

    // 云端模式：只显示云端收藏（按软件：禁漫 / 拷贝 / 再漫画 / NoyAcg…），不把云端条目混进本地网格
    if (cloudMode && cloudSlot != null) {
        Column(modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 2.dp),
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
                ShelfSwitcher(
                    isComic = isComic,
                    cloudMode = cloudMode,
                    onPickLocalComic = { kind = "comic"; onKindChange("comic"); onCloudModeChange(false) },
                    onPickLocalNovel = { kind = "novel"; onKindChange("novel"); onCloudModeChange(false) },
                    onPickCloud = { onCloudModeChange(!cloudMode) },
                )
                Spacer(Modifier.weight(1f))
                CompactCircleButton(Icons.Filled.Add, tr("导入本地书"), onImport)
            }
            Text(
                text = tr("云端收藏夹 · 按软件分开"),
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
            Box(Modifier.fillMaxWidth().weight(1f)) { cloudSlot() }
        }
        return
    }

    // 本地书架：漫画 = 本地漫画（book.isComic）；小说 = 本地导入的小说（!book.isComic）
    val kindBooks = remember(books, kind) { books.filter { it.isComic == isComic } }
    val filteredByCategory = remember(kindBooks, selectedCategory) {
        if (selectedCategory.isNullOrBlank()) kindBooks
        else kindBooks.filter { book -> book.category == selectedCategory }
    }
    // 在线收藏：与小说书架一致 —— 漫画书架 = 本地漫画 + 漫画源收藏；小说书架 = 本地导入小说 + 小说源收藏
    // （按收藏条目的来源是否小说源归类：不在 novelSourceIds 里的就是漫画源收藏）
    val kindFavs = remember(favoriteItems, kind, novelSourceIds) {
        if (kind == "comic") favoriteItems.filter { it.favorite.sourceId !in novelSourceIds }
        else favoriteItems.filter { it.favorite.sourceId in novelSourceIds }
    }

    fun statusOf(book: Book): String = when {
        book.isFinished -> "finished"
        book.currentChapterIndex > 0 || book.lastReadTime > book.addedTime -> "reading"
        else -> "want"
    }
    fun favStatus(item: FavoriteItem): String {
        val p = item.progress
        val finished = p != null && p.seenChapterCount > 0 && p.lastChapterIndex + 1 >= p.seenChapterCount
        return when {
            finished -> "finished"
            p != null && p.lastChapterIndex >= 0 -> "reading"
            else -> "want"
        }
    }
    val readingCount = remember(kindBooks, kindFavs) { kindBooks.count { statusOf(it) == "reading" } + kindFavs.count { favStatus(it) == "reading" } }
    val wantCount = remember(kindBooks, kindFavs) { kindBooks.count { statusOf(it) == "want" } + kindFavs.count { favStatus(it) == "want" } }
    val finishedCount = remember(kindBooks, kindFavs) { kindBooks.count { statusOf(it) == "finished" } + kindFavs.count { favStatus(it) == "finished" } }
    val filteredBooks = remember(filteredByCategory, status) {
        if (status == "all") filteredByCategory else filteredByCategory.filter { statusOf(it) == status }
    }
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

    // ── 3D 书架需要把「在线收藏」也合成 Book 一起呈现 ──
    // 收藏条目没有 Int id，用负数 id 编码（-1, -2, …），并维护 id → FavoriteItem 反查表，
    // 点击时据此路由到 onOpenFavorite 而非 onOpenBook。
    val favBookById: Map<Int, FavoriteItem> = remember(filteredFavs) {
        filteredFavs.mapIndexed { i, item -> (-(i + 1)) to item }.toMap()
    }
    val favBooks: List<Book> = remember(filteredFavs, isComic) {
        filteredFavs.mapIndexed { i, item ->
            val f = item.favorite
            Book(
                id = -(i + 1),
                title = f.title,
                author = f.author,
                filePath = "",
                coverUri = f.effectiveCoverPath,
                contentType = if (isComic) "COMIC" else "NOVEL",
                sourceId = f.sourceId,
                comicId = f.comicId,
                addedTime = f.favoritedAt,
                lastReadTime = item.progress?.lastReadAt ?: f.favoritedAt,
            )
        }
    }
    val shelf3dBooks: List<Book> = remember(filteredBooks, favBooks) { filteredBooks + favBooks }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ── 顶部：标题 + 本地/云端切换胶囊 + 搜索 / 加号（导入本地书）──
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
                ShelfSwitcher(
                    isComic = isComic,
                    cloudMode = cloudMode,
                    onPickLocalComic = {
                        kind = "comic"; status = "all"; onKindChange("comic")
                        if (cloudMode) onCloudModeChange(false)
                    },
                    onPickLocalNovel = {
                        kind = "novel"; status = "all"; onKindChange("novel")
                        if (cloudMode) onCloudModeChange(false)
                    },
                    onPickCloud = { onCloudModeChange(!cloudMode) },
                )
                Spacer(Modifier.weight(1f))
                CompactCircleButton(Icons.Outlined.Search, tr("搜索书架"), onOpenSearch)
                // 右上角：加号 = 导入本地书（替换原来的闪电）
                CompactCircleButton(Icons.Filled.Add, tr("导入本地书"), onImport)
            }
        }

        // ── 第二行：筛选 + 排序 + 状态胶囊 ──
        item(key = "ref_shelf_filters", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactCircleButton(Icons.Outlined.FilterList, tr("管理"), onManage)
                CompactCircleButton(Icons.Outlined.Bolt, tr("排序"), onManage, selected = false)
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 选中状态反色：点哪边哪边黑；再点一次取消
                    ShelfStatusPill(tr("正在读") to readingCount, status == "reading") { status = if (status == "reading") "all" else "reading" }
                    ShelfStatusPill(tr("想读") to wantCount, status == "want") { status = if (status == "want") "all" else "want" }
                    ShelfStatusPill(tr("已读完") to finishedCount, status == "finished") { status = if (status == "finished") "all" else "finished" }
                    Box {
                        Icon(
                            Icons.Outlined.MoreHoriz,
                            tr("更多状态"),
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable { status = if (status == "all") "reading" else "all" },
                        )
                    }
                }
            }
        }

        // ── 分类行（横滑）+ 最右侧 3D/平面书架切换 ──
        if (categories.isNotEmpty()) {
            item(key = "ref_shelf_categories", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        categories.forEach { cat ->
                            val selected = cat == selectedCategory
                            Text(
                                text = cat,
                                modifier = Modifier
                                    .heightIn(min = 32.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (selected) colors.primary else colors.surface.copy(alpha = 0.85f))
                                    .border(0.5.dp, if (selected) Color.Transparent else colors.outlineVariant.copy(alpha = 0.3f), RoundedCornerShape(50))
                                    .clickable { onCategoryClick(cat) }
                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = tr("新建"),
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .clip(RoundedCornerShape(50))
                                .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(50))
                                .clickable(onClick = onAddCategory)
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    // 最右侧：3D 书架 / 平面书架 切换按钮（与云端收藏无关）
                    Box(
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (use3d) colors.primary else colors.surface.copy(alpha = 0.85f))
                            .border(0.5.dp, if (use3d) Color.Transparent else colors.outlineVariant.copy(alpha = 0.3f), CircleShape)
                            .clickable { onToggle3d(!use3d) }
                            .semantics {
                                contentDescription = if (use3d) tr("当前3D书架，点击切换为平面书架") else tr("当前平面书架，点击切换为3D书架")
                            }
                            .testTag("shelf_toggle_3d"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (use3d) Icons.Outlined.ViewAgenda else Icons.Outlined.ViewModule,
                            contentDescription = null,
                            tint = if (use3d) colors.onPrimary else colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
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
                        tint = colors.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(72.dp),
                    )
                    Text(if (isComic) tr("还没有漫画") else tr("还没有小说"), color = colors.onSurfaceVariant, fontSize = 15.sp)
                    Text(tr("去详情页加入书架吧"), color = colors.onSurfaceVariant.copy(alpha = 0.7f), fontSize = 12.sp)
                }
            }
        }

        // ── 3D 书架：分类行最右按钮开启后，本地书 + 在线收藏一起以立体书架（ArchiveShelf）呈现 ──
        if (use3d && shelf3dBooks.isNotEmpty()) {
            item(key = "ref_shelf_3d", span = { GridItemSpan(maxLineSpan) }) {
                com.example.ui.wenku.ArchiveShelf(
                    books = shelf3dBooks,
                    onBookClick = { book ->
                        val fav = if (book.id < 0) favBookById[book.id] else null
                        if (fav != null) onOpenFavorite(fav) else onOpenBook(book)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    scopeKey = "ref_shelf:$selectedCategory:$kind",
                    onShowAll = { onToggle3d(false) },
                )
            }
        }
        // ── 本地书架（平面网格）──
        if (!use3d) items(filteredBooks, key = { "b-${it.id}" }) { book ->
            RefShelfCard(
                title = book.title,
                coverModel = rememberShelfCoverModel(book),
                onClick = { onOpenBook(book) },
                progress = if (book.totalChapters > 0 && book.currentChapterIndex > 0) {
                    (book.currentChapterIndex.toFloat() / book.totalChapters).coerceIn(0f, 1f)
                } else null,
                finished = book.isFinished,
                index = 0,
                badge = if (book.sourceId.isNullOrBlank()) tr("本地") else tr("本地"),
            )
        }
        // ── 在线收藏（书架中的在线条目；封面下方两行书名；3D 模式下已并入立体书架，此处隐藏避免重复）──
        if (!use3d) items(filteredFavs, key = { "f-${it.key}" }) { item ->
            RefShelfCard(
                title = item.favorite.title,
                coverModel = item.favorite.localThumbPath?.takeIf { it.isNotBlank() } ?: item.favorite.coverUrl,
                onClick = { onOpenFavorite(item) },
                progress = item.progress?.let { p ->
                    if (p.seenChapterCount > 0) ((p.lastChapterIndex + 1).toFloat() / p.seenChapterCount).coerceIn(0f, 1f) else null
                },
                finished = item.progress?.let { p -> p.seenChapterCount > 0 && p.lastChapterIndex + 1 >= p.seenChapterCount } == true,
                index = 1,
                badge = tr("收藏"),
            )
        }
    }
}

/** 本地(漫画/小说) + 云端 三态切换胶囊；点哪边哪边变黑（selected = 主题色实心）。 */
@Composable
private fun ShelfSwitcher(
    isComic: Boolean,
    cloudMode: Boolean,
    onPickLocalComic: () -> Unit,
    onPickLocalNovel: () -> Unit,
    onPickCloud: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(colors.surface.copy(alpha = 0.9f))
            .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(50))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShelfSwitcherButton(
            icon = Icons.Filled.Palette,
            label = tr("漫画"),
            selected = !cloudMode && isComic,
            contentDescription = tr("漫画书架"),
            onClick = onPickLocalComic,
            testTag = "shelf_switch_comic",
        )
        ShelfSwitcherButton(
            icon = Icons.Filled.Bookmark,
            label = tr("小说"),
            selected = !cloudMode && !isComic,
            contentDescription = tr("小说书架"),
            onClick = onPickLocalNovel,
            testTag = "shelf_switch_novel",
        )
        ShelfSwitcherButton(
            icon = Icons.Outlined.Cloud,
            label = tr("云"),
            selected = cloudMode,
            contentDescription = tr("云端收藏夹"),
            onClick = onPickCloud,
            testTag = "shelf_switch_cloud",
        )
    }
}

@Composable
private fun ShelfSwitcherButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String = "",
) {
    val colors = MaterialTheme.colorScheme
    // 选中 = 深色实心 + 反白图标/文字；未选中 = 透明 + 浅灰
    Row(
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) colors.primary else Color.Transparent)
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) colors.onPrimary else colors.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
            maxLines = 1,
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
            .background(if (selected) colors.primary else colors.surface.copy(alpha = 0.88f))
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
            color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = label.second.toString(),
            fontSize = 11.sp,
            color = if (selected) colors.onPrimary.copy(alpha = 0.85f) else colors.onSurfaceVariant,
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
    ebook3d: Boolean = false,
    index: Int = 0,
    badge: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    val imageLoader = remember(context) { com.example.library.GenericCoverLoader.get(context) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f / 1.4f)
                .graphicsLayer {
                    if (ebook3d) {
                        // 3D 书架：封面立起来，带透视与轻微倾角，模拟书架立体感
                        cameraDistance = 12f * density
                        rotationX = -8f
                        rotationY = if (index % 2 == 0) -6f else 6f
                        translationY = 2f
                    }
                }
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceVariant.copy(alpha = 0.5f))
                .clickable(role = Role.Button, onClick = onClick),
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
            if (ebook3d) {
                // 3D 模式下的书脊高光
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.horizontalGradient(
                            listOf(Color.Black.copy(alpha = 0.26f), Color.Transparent, Color.White.copy(alpha = 0.10f))
                        )
                    )
                )
            }
            if (!badge.isNullOrBlank()) {
                Text(
                    text = badge,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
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
            modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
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
