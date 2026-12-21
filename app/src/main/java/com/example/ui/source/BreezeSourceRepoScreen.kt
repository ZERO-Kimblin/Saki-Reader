package com.example.ui.source

import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.source.SourceViewModel
import com.example.source.js.JsComicSource
import com.example.ui.components.AppSwitch
import com.example.ui.components.SourceAvatar
import com.example.ui.wenku.WenkuPillButton

/** Breeze 源仓库条目：把 Breeze 的插件能力对应到本应用内置/已移植的书源。 */
data class BreezeRepoEntry(
    val key: String,
    val sourceId: String,
    val name: String,
    val description: String,
    val badge: String,
)

val BREEZE_REPO_ENTRIES: List<BreezeRepoEntry> = listOf(
    BreezeRepoEntry("jm", "js_jm", "禁漫天堂", "云端收藏夹双向同步 · 登录后可读账号收藏与章节", "Breeze 插件 · 官方源"),
    BreezeRepoEntry("copy_manga", "js_copy_manga", "拷贝漫画", "云端收藏同步 · 自动线路", "Breeze 插件 · 官方源"),
    BreezeRepoEntry("copy_manga_multi_accounts", "js_copy_manga_multi_accounts", "拷贝漫画（多账号）", "多账号轮换，单账号受限时可用", "Breeze 插件 · 官方源"),
    BreezeRepoEntry("goda", "js_goda", "GoDa 漫画", "与 Breeze 插件同源的站点适配", "官方源"),
    BreezeRepoEntry("zaimanhua", "zaimanhua", "再漫画", "已按 Breeze 协议本地移植，离线内置脚本", "本地移植"),
    BreezeRepoEntry("noyacg", "noyacg", "NoyAcg", "已按 Breeze 协议本地移植，需登录账号", "本地移植"),
    BreezeRepoEntry("lightnovel", "lightnovel", "轻书架", "lightnovel.love 在线阅读源，需邮箱账号登录", "新增源"),
)

/** Breeze 源仓库收录的本地书源 id 集合（用于入口卡显示数量）。 */
val BREEZE_SOURCE_IDS: Set<String> = BREEZE_REPO_ENTRIES.map { it.sourceId }.toSet()

/**
 * Breeze 源仓库二级页面：展示每个 Breeze 相关书源的说明、安装/启用状态、测速结果，
 * 并提供启用开关与登录入口。替换了原先书源管理页上的 Z-Library 磁贴。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BreezeSourceRepoScreen(
    sources: List<BookSource>,
    enabledStates: Map<String, Boolean>,
    speedResults: Map<String, SourceViewModel.SourceSpeed>,
    onBack: () -> Unit,
    onToggleEnable: (BookSource, Boolean) -> Unit,
    onOpenLogin: (BookSource) -> Unit,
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
                        tr("开启后即可在书库中搜索、阅读并参与云端收藏夹同步；测速结果与书源管理页实时同步。"),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                }
            }

            BREEZE_REPO_ENTRIES.forEach { entry ->
                val source = byId[entry.sourceId]
                val installed = source != null
                val enabled = installed && (enabledStates[entry.sourceId] ?: true)
                val speed = speedResults[entry.sourceId]
                val js = source as? JsComicSource
                val needsLogin = installed && (
                    source!!.capabilities.requiresLogin ||
                        (js?.supportsImportedLogin == true) ||
                        source.id in setOf("js_mycomic", "js_bilimanga", "xbookcn", "alicesw", "noyacg", "lightnovel")
                    )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
                        .padding(14.dp),
                ) {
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
                                if (installed) {
                                    Text(
                                        text = entry.sourceId,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            if (installed && needsLogin && enabled) {
                                WenkuPillButton(
                                    text = tr("登录"),
                                    onClick = { onOpenLogin(source!!) },
                                    primary = false,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                tr("提示：云端收藏里的作品会按禁漫 / 拷贝漫源的本地书源打开，请保持对应书源为启用状态。"),
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }
    }
}
