package com.example.ui.source

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.source.SourceViewModel
import com.example.ui.glasskit.GlassCardShape
import com.example.ui.glasskit.GlassKitCard
import com.example.ui.wenku.WenkuPillButton

/** 按延迟分级的测速颜色：绿（快）/ 橙（一般）/ 红（慢或不可用）。 */
private fun speedColor(latencyMs: Long?, failed: Boolean): Color = when {
    failed || latencyMs == null -> Color(0xFFD9534F)
    latencyMs <= 400 -> Color(0xFF2E9E6B)
    latencyMs <= 1200 -> Color(0xFFE08A1E)
    else -> Color(0xFFD9534F)
}

/** 书源行旁的测速徽标：例如「128 ms」/「超时」。 */
@Composable
internal fun SourceSpeedBadge(speed: SourceViewModel.SourceSpeed) {
    val failed = speed.latencyMs == null
    val color = speedColor(speed.latencyMs, failed)
    val text = when {
        speed.checkedReadable && speed.unreadable != null -> speed.unreadable
        speed.checkedReadable && speed.latencyMs == 1L -> tr("可读")
        failed -> (speed.error ?: tr("不可用"))
        else -> "${speed.latencyMs} ms"
    }
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
        )
    }
}

/** 书源管理页顶部的测速卡片：开始测速 / 进度 / 按测速排序 / 可读性检测。 */
@Composable
internal fun SourceSpeedTestCard(
    testing: Boolean,
    progress: Pair<Int, Int>,
    doneCount: Int,
    sortBySpeed: Boolean,
    onTestAll: () -> Unit,
    onToggleSort: () -> Unit,
    thresholdMs: Long? = null,
    slowCount: Int = 0,
    blockedCount: Int = 0,
    onBlockSlow: () -> Unit = {},
    onCheckReadability: () -> Unit = {},
    unreadableCount: Int = 0,
    modifier: Modifier = Modifier,
) {
    GlassKitCard(shape = GlassCardShape, modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr("书源测速"),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = when {
                            testing -> tr("正在测速 ") + "${progress.first}/${progress.second}"
                            doneCount > 0 -> tr("已测速 $doneCount 个书源 · 结果见每个源右侧")
                            else -> tr("一次真实搜索测出每个源的响应速度")
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    )
                }
                WenkuPillButton(
                    text = when {
                        testing -> tr("测速中…")
                        doneCount > 0 -> tr("重新测速")
                        else -> tr("开始测速")
                    },
                    onClick = onTestAll,
                    primary = true,
                    enabled = !testing,
                )
            }
            if (testing && progress.second > 0) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { progress.first.toFloat() / progress.second.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (sortBySpeed) tr("当前：按测速从快到慢排序") else tr("当前：按默认顺序排列"),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    modifier = Modifier.weight(1f),
                )
                WenkuPillButton(
                    text = if (sortBySpeed) tr("恢复默认排序") else tr("按测速排序"),
                    onClick = onToggleSort,
                    primary = sortBySpeed,
                    enabled = doneCount > 0 || sortBySpeed,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (unreadableCount > 0) tr("可读性检测：$unreadableCount 个源不可读") else tr("检测搜索 → 详情 → 目录 → 正文是否都能读到"),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    modifier = Modifier.weight(1f),
                )
                WenkuPillButton(
                    text = if (testing) tr("检测中…") else tr("检测可读性"),
                    onClick = onCheckReadability,
                    primary = false,
                    enabled = !testing,
                )
            }
            if (doneCount > 0 && !testing) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = when {
                            blockedCount > 0 -> tr("已屏蔽 $blockedCount 个低于正常值的书源")
                            thresholdMs != null -> tr("正常值 ≤ ${thresholdMs} ms · 异常 ${slowCount} 个")
                            else -> tr("正常值按响应速度中位数计算")
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    )
                    WenkuPillButton(
                        text = if (slowCount > 0) tr("一键屏蔽慢源 ($slowCount)") else tr("全部正常"),
                        onClick = onBlockSlow,
                        primary = false,
                        enabled = slowCount > 0,
                    )
                }
            }
        }
    }
}
