package com.example.ui.source

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.source.SourceViewModel
import com.example.source.js.BreezeSourceApi
import com.example.source.js.JsComicSource
import com.example.ui.components.AppSwitch
import com.example.ui.components.SourceAvatar

/** Breeze 源仓库条目：把 Breeze 的插件能力对应到本应用内置/已移植的书源。 */
data class BreezeRepoEntry(
    val key: String,
    val sourceId: String,
    val name: String,
    val description: String,
    val badge: String,
    /** 对应 Breeze 官方插件仓库（用于匹配 plugins_data.json 的版本信息）。 */
    val repoHint: String,
    /** 用于独立下载/更新/删除的兼容书源脚本标识。 */
    val scriptKey: String,
)

val BREEZE_REPO_ENTRIES: List<BreezeRepoEntry> = listOf(
    BreezeRepoEntry("jm", "js_jm", "禁漫天堂", "云端收藏夹双向同步 · 登录后可读账号收藏与章节", "Breeze 插件 · 官方源", "deretame/Breeze-plugin-JmComic", "jm"),
    BreezeRepoEntry("copy_manga", "js_copy_manga", "拷贝漫画", "云端收藏同步 · 多线路自动切换（210 限流自动换线）", "Breeze 插件 · 官方源", "deretame/Breeze-plugin-copyComic", "copy_manga"),
    BreezeRepoEntry("copy_manga_multi_accounts", "js_copy_manga_multi_accounts", "拷贝漫画（多账号）", "多账号轮换，单账号受限时可用", "Breeze 插件 · 官方源", "k623615746/Breeze-plugin-copy4000", "copy_manga_multi_accounts"),
    BreezeRepoEntry("goda", "js_goda", "G站漫画", "与 Breeze 插件同源的站点适配", "Breeze 插件 · 官方源", "deretame/Breeze-plugin-godamh", "goda"),
    BreezeRepoEntry("zaimanhua", "js_zaimanhua", "再漫画", "云端收藏同步 · 账号登录后可读收藏与 VIP 章节", "Breeze 插件 · 本地移植", "deretame/Breeze-plugin-zaiManHuan", "zaimanhua"),
    BreezeRepoEntry("noyacg", "js_noyacg", "NoyAcg", "云端收藏同步 · Cookie 会话登录", "Breeze 插件 · 本地移植", "deretame/Breeze-plugin-NoyAcg", "noyacg"),
    BreezeRepoEntry("xipi", "js_xipi", "嬉皮漫画", "嬉皮漫畫（hipmh.com）公开目录与章节阅读", "Breeze 插件 · 本地移植", "Rico957/Breeze-plugin-hipmh", "xipi"),
)

/** Breeze 源仓库收录的本地书源 id 集合（用于入口卡显示数量）。 */
val BREEZE_SOURCE_IDS: Set<String> = BREEZE_REPO_ENTRIES.map { it.sourceId }.toSet()

/** 紧凑型操作胶囊：仓库卡片里一行可容纳开关 + 登录/下载/删除多个按钮。 */
@Composable
private fun BreezeActionButton(
    text: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    val color = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .height(32.dp)
            .widthIn(min = 56.dp)
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = if (primary) 0.85f else 0.10f))
            .padding(horizontal = 12.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (primary) MaterialTheme.colorScheme.onPrimary else color,
        )
    }
}

/**
 * Breeze 源仓库二级页面：展示每个 Breeze 来源的启用状态、云端插件版本、测速结果，
 * 并提供独立「下载」（安装/更新）与「删除」（移除脚本并清理配置/缓存/登录态）以及登录入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BreezeSourceRepoScreen(
    sources: List<BookSource>,
    enabledStates: Map<String, Boolean>,
    speedResults: Map<String, SourceViewModel.SourceSpeed>,
    downloadedKeys: Set<String> = emptySet(),
    busyKeys: Set<String> = emptySet(),
    statusText: String = "",
    cloudPlugins: List<BreezeSourceApi.BreezeCloudPlugin> = emptyList(),
    onBack: () -> Unit,
    onToggleEnable: (BookSource, Boolean) -> Unit,
    onOpenLogin: (BookSource) -> Unit,
    onDownload: (BreezeRepoEntry) -> Unit,
    onDelete: (BreezeRepoEntry) -> Unit,
    onRefreshCatalog: () -> Unit,
) {
    val byId = sources.associateBy { it.id }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(tr("Breeze 源仓库"), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        Text(
                            tr("精选自 Breeze 开源插件的书源集合"),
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 顶部说明卡
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                    .padding(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        tr("这里集中管理 Breeze 来源的漫画与小说书源"),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        tr("每项可单独下载/更新或删除；下载会拉取最新兼容脚本并启用，删除会同时清除该源的配置与登录态。"),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val catalogText = if (cloudPlugins.isEmpty()) tr("刷新云端插件目录") else
                            tr("Breeze 官方目录：%d 个插件").format(cloudPlugins.size)
                        BreezeActionButton(text = catalogText, onClick = onRefreshCatalog)
                        if (statusText.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Text(statusText, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            BREEZE_REPO_ENTRIES.forEach { entry ->
                val source = byId[entry.sourceId]
                val installed = source != null
                val downloaded = entry.scriptKey in downloadedKeys
                val busy = entry.scriptKey in busyKeys
                val enabled = installed && (enabledStates[entry.sourceId] ?: true)
                val speed = speedResults[entry.sourceId]
                val js = source as? JsComicSource
                val needsLogin = installed && (
                    source!!.capabilities.requiresLogin ||
                        (js?.supportsImportedLogin == true) ||
                        source.id in setOf("js_mycomic", "js_bilimanga", "xbookcn", "alicesw", "js_noyacg", "js_zaimanhua")
                    )
                val cloudPlugin = BreezeSourceApi.matchPlugin(cloudPlugins, entry.repoHint, entry.name)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
                        .padding(14.dp),
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (installed) {
                                SourceAvatar(sourceId = source.id, sourceName = source.name, size = 40.dp)
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(entry.name.take(1), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = entry.name,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    if (speed != null) SourceSpeedBadge(speed)
                                    if (!installed) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = tr("未安装"),
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = entry.description,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.70f),
                                )
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = entry.badge,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                    if (cloudPlugin != null) {
                                        Text(
                                            text = "Breeze v${cloudPlugin.version}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                                        )
                                    }
                                    if (downloaded) {
                                        Text(
                                            text = tr("已下载"),
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (installed) {
                                AppSwitch(
                                    checked = enabled,
                                    onCheckedChange = { onToggleEnable(source!!, it) },
                                    containerWidth = 44,
                                    containerHeight = 26,
                                    circleSize = 20,
                                    padding = 3,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (installed && needsLogin && enabled) {
                                BreezeActionButton(
                                    text = tr("登录"),
                                    onClick = { onOpenLogin(source!!) },
                                    enabled = !busy,
                                )
                            }
                            BreezeActionButton(
                                text = when {
                                    busy -> tr("处理中…")
                                    downloaded -> tr("更新")
                                    else -> tr("下载")
                                },
                                onClick = { onDownload(entry) },
                                primary = !installed,
                                enabled = !busy,
                            )
                            BreezeActionButton(
                                text = tr("删除"),
                                onClick = { onDelete(entry) },
                                enabled = !busy && (installed || downloaded),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                tr("提示：云端收藏里的作品会按对应软件的本地书源打开，请保持书源为启用状态并登录同名账号。"),
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }
    }
}
