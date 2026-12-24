package com.example.discover

import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import com.example.i18n.tr

import com.example.ui.components.PullOutTextButton
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.components.*

/** Discover owns its settings window; shared by the Discover and global Settings entries. */
@Composable
fun DiscoverSettings(partition: DiscoverPartition? = null, onDismissRequest: () -> Unit) {
    var selected by androidx.compose.runtime.saveable.rememberSaveable(partition) {
        mutableStateOf(partition ?: DiscoverPartition.COMIC)
    }
    val (store, revision) = rememberDiscoverStore(selected)
    // The dialog content is a separately skippable composition. Capture the
    // current value, not only the stable store reference, when preferences change.
    val layout = remember(store, revision) { store.layout() }
    val cacheScope = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycleScope
    fun clearCache() { cacheScope.launch(kotlinx.coroutines.Dispatchers.IO) { store.clearCache() } }
    var blockedOpen by remember { mutableStateOf(false) }
    AcrylicDialog(onDismissRequest = onDismissRequest, title = { Text(tr("发现设置"), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (partition == null) {
                    SegmentedPillSelector(
                        DiscoverPartition.entries.map { it.ordinal to it.label }, selected.ordinal,
                        { selected = DiscoverPartition.entries[it] }
                    )
                }
                GlassCard(contentPadding = PaddingValues(16.dp)) {
                    Text(tr("浏览布局"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    SegmentedPillSelector(DiscoverLayout.entries.map { it.ordinal to it.label },
                        layout.ordinal,
                        { store.put("layout", DiscoverLayout.entries[it].name) })
                }
                GlassCard(contentPadding = PaddingValues(16.dp)) {
                    DiscoverSettingToggle(tr("个性化推荐"), tr("结合喜欢的作品与阅读记录"), store.flag("personalization")) { store.put("personalization", it) }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                    DiscoverSettingToggle(tr("绿涨红跌"), tr("关闭时为红涨绿跌"), store.flag("green_rise", false)) { store.put("green_rise", it) }
                }
                GlassCard(contentPadding = PaddingValues(16.dp)) {
                    DiscoverSettingToggle(tr("离线缓存"), tr("下次打开立即显示上次内容"), store.flag("cache")) { store.put("cache", it); if (!it) clearCache() }
                    if (store.flag("cache")) {
                        Spacer(Modifier.height(12.dp))
                        SegmentedPillSelector(listOf(6 to tr("6小时"), 24 to tr("24小时"), 72 to tr("72小时")),
                            store.string("cache_hours", "24").toIntOrNull() ?: 24, { store.put("cache_hours", it.toString()) })
                    }
                    PullOutTextButton(onClick = { clearCache() }) { Text(tr("清除离线缓存")) }
                }
                AppActionButton(tr("屏蔽管理"), { blockedOpen = true }, variant = AppButtonVariant.Secondary, fullWidth = true)
            }
        }, confirmButton = { val close = LocalOverlayClose.current
            AppActionButton(tr("完成"), { close {} }, variant = AppButtonVariant.Primary) })
    if (blockedOpen) AcrylicDialog(onDismissRequest = { blockedOpen = false }, title = { Text(tr("屏蔽管理")) },
        text = {
            val blocked = store.blockedWorks()
            val blockedTags = store.blockedTags()
            val blockedKeywords = store.blockedKeywords()
            val blockedAuthors = store.blockedAuthors()
            var tagInput by remember { mutableStateOf("") }
            var keywordInput by remember { mutableStateOf("") }
            var authorInput by remember { mutableStateOf("") }
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("屏蔽作品"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (blocked.isEmpty()) Text(tr("还没有屏蔽作品"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                blocked.forEach { (key, title) ->
                    PullOutTextButton(onClick = { store.unblock(key) }) {
                        Text("解除 · $title")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                Text(tr("屏蔽作者"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = authorInput, onValueChange = { authorInput = it },
                        modifier = Modifier.weight(1f), singleLine = true,
                        label = { Text(tr("输入要屏蔽的作者")) },
                    )
                    AppActionButton(tr("添加"), {
                        val value = authorInput.trim()
                        if (value.isNotEmpty()) { store.addBlockedAuthor(value); authorInput = "" }
                    }, variant = AppButtonVariant.Primary)
                }
                if (blockedAuthors.isEmpty()) Text(tr("还没有屏蔽作者"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else blockedAuthors.forEach { author ->
                    PullOutTextButton(onClick = { store.removeBlockedAuthor(author) }) {
                        Text("解除 · $author")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                Text(tr("屏蔽标签"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = tagInput, onValueChange = { tagInput = it },
                        modifier = Modifier.weight(1f), singleLine = true,
                        label = { Text(tr("输入要屏蔽的标签")) },
                    )
                    AppActionButton(tr("添加"), {
                        val value = tagInput.trim()
                        if (value.isNotEmpty()) { store.addBlockedTag(value); tagInput = "" }
                    }, variant = AppButtonVariant.Primary)
                }
                if (blockedTags.isEmpty()) Text(tr("还没有屏蔽标签"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else blockedTags.forEach { tag ->
                    PullOutTextButton(onClick = { store.removeBlockedTag(tag) }) {
                        Text("解除 · $tag")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                Text(tr("屏蔽关键词"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = keywordInput, onValueChange = { keywordInput = it },
                        modifier = Modifier.weight(1f), singleLine = true,
                        label = { Text(tr("输入要屏蔽的关键词")) },
                    )
                    AppActionButton(tr("添加"), {
                        val value = keywordInput.trim()
                        if (value.isNotEmpty()) { store.addBlockedKeyword(value); keywordInput = "" }
                    }, variant = AppButtonVariant.Primary)
                }
                if (blockedKeywords.isEmpty()) Text(tr("还没有屏蔽关键词"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else blockedKeywords.forEach { keyword ->
                    PullOutTextButton(onClick = { store.removeBlockedKeyword(keyword) }) {
                        Text("解除 · $keyword")
                    }
                }
            }
        }, confirmButton = { val close = LocalOverlayClose.current
            AppActionButton(tr("全部解除"), { store.clearBlocked(); close {} }) })
}

@Composable
private fun DiscoverSettingToggle(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AppSwitch(checked, onChange)
    }
}
