package com.example.cloudsync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.theme.MintPrimary

/**
 * 书架「本地收藏 / 云端收藏」切换条。
 *
 * 视觉沿用 Saki 的分段胶囊风格（与 FavoritesPanel 的排序胶囊一致）：
 * 选中项用 MintPrimary 淡背景 + 描边，未选中用半透明 surface。
 */
@Composable
fun ShelfSourceSwitch(
    showsCloud: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SwitchChip(
            label = tr("本地收藏"),
            icon = null,
            selected = !showsCloud,
            modifier = Modifier.weight(1f),
            onClick = { if (showsCloud) onToggle() },
        )
        SwitchChip(
            label = tr("云端收藏夹"),
            icon = Icons.Filled.Cloud,
            selected = showsCloud,
            modifier = Modifier.weight(1f),
            onClick = { if (!showsCloud) onToggle() },
        )
    }
}

@Composable
private fun SwitchChip(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(if (selected) MintPrimary.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
            .border(
                if (selected) 0.5.dp else androidx.compose.ui.unit.Dp.Hairline,
                if (selected) MintPrimary.copy(alpha = 0.45f) else androidx.compose.ui.graphics.Color.Transparent,
                RoundedCornerShape(11.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), modifier = Modifier.padding(0.dp))
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            )
        }
    }
}
