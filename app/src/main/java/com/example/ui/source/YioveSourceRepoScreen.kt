package com.example.ui.source

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.source.SourceNotice
import com.example.source.yiove.YioveCompatibility
import com.example.source.yiove.YioveImportPreview
import com.example.source.yiove.YioveSourceApi
import com.example.source.yiove.YioveSourceItem
import com.example.ui.components.GlassCard
import com.example.ui.wenku.WenkuPillButton
import kotlinx.coroutines.launch

/**
 * 阅读（Legado）书源仓库二级页面：浏览 / 搜索 shuyuan.yiove.com 的公开书源并批量或单个导入。
 * 导入走现有的 Legado 规则转换器（HTML / JSONPath / 纯规则源），导入后即可搜索并在线阅读。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YioveSourceRepoScreen(
    onBack: () -> Unit,
    onImport: suspend (String) -> SourceNotice,
    onImportJson: suspend (String) -> SourceNotice,
) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var activeQuery by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var reload by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<YioveSourceItem>>(emptyList()) }
    var preview by remember { mutableStateOf<YioveImportPreview?>(null) }
    var pages by remember { mutableIntStateOf(1) }
    var total by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<SourceNotice?>(null) }
    var busyIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var batchBusy by remember { mutableStateOf(false) }

    LaunchedEffect(activeQuery, page, reload) {
        loading = true
        error = null
        preview = null
        val result = if (activeQuery.isBlank()) YioveSourceApi.page(page) else YioveSourceApi.search(activeQuery, page)
        result.onSuccess {
            items = it.items
            pages = it.pages
            total = it.total
        }.onFailure {
            items = emptyList()
            error = it.message ?: tr("书源仓库连接失败")
        }
        val pageItems = result.getOrNull()?.items.orEmpty()
        if (pageItems.isNotEmpty()) {
            // Align by source URL: the bulk import endpoint drops unavailable sources and
            // shifts the page, so index alignment would show the wrong compatibility and
            // auto-import sources that are not even on this page.
            preview = YioveSourceApi.preview(page, YioveSourceApi.PAGE_SIZE, activeQuery.ifBlank { null }, pageItems).getOrNull()
        } else {
            preview = null
        }
        loading = false
    }

    fun submitSearch() {
        activeQuery = query.trim()
        page = 1
        reload++
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(tr("阅读书源仓库"), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        Text(
                            tr("Yiove 开源阅读书源 · 可导入后在线阅读"),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("返回"))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(tr("搜索书名 / 站点 / 关键词"), fontSize = 13.sp) },
                    shape = RoundedCornerShape(14.dp),
                )
                WenkuPillButton(
                    text = tr("搜索"),
                    onClick = { submitSearch() },
                    primary = true,
                    enabled = !loading && !batchBusy,
                    icon = Icons.Default.Search,
                )
            }
            notice?.let { n ->
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (n.failed) MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                            else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        n.message,
                        fontSize = 12.sp,
                        color = if (n.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (activeQuery.isBlank()) tr("最新书源") + " · " + tr("共 %d 个").format(total)
                    else tr("搜索") + " “$activeQuery” · " + tr("共 %d 个").format(total),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                WenkuPillButton(
                    text = if (batchBusy) tr("导入中…") else
                        tr("导入可在线阅读 (%d)").format(preview?.compatibleCount ?: 0),
                    onClick = {
                        val json = preview?.compatibleJson?.takeIf { it.isNotBlank() } ?: return@WenkuPillButton
                        batchBusy = true
                        scope.launch {
                            notice = onImportJson(json)
                            batchBusy = false
                        }
                    },
                    primary = true,
                    enabled = !batchBusy && !loading && (preview?.compatibleCount ?: 0) > 0,
                )
            }
            when {
                loading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null && items.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(tr("书源仓库连接失败"), fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(error.orEmpty(), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    WenkuPillButton(text = tr("重试"), onClick = { reload++ }, primary = true)
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(items, key = { index, item -> "${item.id}#$index" }) { index, item ->
                        val compatibility = preview?.items?.getOrNull(index)
                            ?: preview?.items?.firstOrNull {
                                it.normalizedUrl.isNotBlank() &&
                                    it.normalizedUrl == YioveSourceApi.normalizeUrl(item.url)
                            }
                        YioveSourceCard(
                            item = item,
                            compatibility = compatibility,
                            busy = item.id in busyIds,
                            enabled = !batchBusy && !loading && compatibility?.compatible != false,
                            onImport = {
                                if (item.id in busyIds) return@YioveSourceCard
                                busyIds = busyIds + item.id
                                scope.launch {
                                    notice = onImport(YioveSourceApi.singleImportUrl(item.id))
                                    busyIds = busyIds - item.id
                                }
                            },
                        )
                    }
                    item(key = "pager") {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            WenkuPillButton(
                                text = tr("上一页"),
                                onClick = { if (page > 1) page-- },
                                primary = false,
                                enabled = page > 1 && !loading && !batchBusy,
                            )
                            Text(
                                "$page / $pages",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            WenkuPillButton(
                                text = tr("下一页"),
                                onClick = { if (page < pages) page++ },
                                primary = false,
                                enabled = page < pages && !loading && !batchBusy,
                            )
                        }
                    }
                    item(key = "hint") {
                        Text(
                            tr("提示：支持 HTML / JSONPath / @js 脚本规则（JS 在受限沙箱运行）；含 WebView 或媒体嗅探的源会被跳过并标注原因。导入后在书源管理页启用即可搜索并在线阅读。"),
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun YioveSourceCard(
    item: YioveSourceItem,
    compatibility: YioveCompatibility?,
    busy: Boolean,
    enabled: Boolean,
    onImport: () -> Unit,
) {
    GlassCard(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        contentPadding = PaddingValues(14.dp),
        onClick = if (enabled && !busy) onImport else null,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(item.name.take(1), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item.url.removePrefix("https://").removePrefix("http://").trimEnd('/'),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            WenkuPillButton(
                text = when {
                    busy -> tr("导入中…")
                    compatibility?.compatible == false -> tr("暂不支持")
                    else -> tr("导入")
                },
                onClick = onImport,
                primary = true,
                enabled = enabled && !busy,
            )
        }
        if (item.description.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                item.description,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            tr("浏览 %d 次").format(item.viewTotal),
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
        )
        if (compatibility?.compatible == false) {
            Spacer(Modifier.height(2.dp))
            Text(
                compatibility.reason.orEmpty(),
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 书源管理页中的入口卡：打开阅读（Legado）书源仓库。 */
@Composable
fun YioveRepoEntryCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    GlassCard(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp), onClick = onClick) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(tr("阅读书源仓库（Yiove）"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(
                tr("来自开源阅读的社区书源，在线搜索并一键导入，支持在线阅读"),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(tr("进入"), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
      }
    }
}
