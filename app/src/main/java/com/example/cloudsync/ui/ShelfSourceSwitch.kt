package com.example.cloudsync.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.theme.MintPrimary

/**
 * 书架「本地收藏 / 云端收藏」切换条（Saki Reader 焕新版）。
 *
 * 大圆角分段胶囊 + 带图标的选中态 + 选中指示点，触控高度更友好。
 */
@Composable
fun ShelfSourceSwitch(
    showsCloud: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f))
            .border(0.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SwitchChip(
            label = tr("本地收藏"),
            icon = Icons.Filled.Star,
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
    val bg by animateColorAsState(
        targetValue = if (selected) MintPrimary.copy(alpha = 0.18f) else Color.Transparent,
        animationSpec = tween(220), label = "switchChipBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
        animationSpec = tween(220), label = "switchChipFg",
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(
                if (selected) 0.75.dp else 0.dp,
                if (selected) MintPrimary.copy(alpha = 0.45f) else Color.Transparent,
                RoundedCornerShape(16.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = fg,
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MintPrimary)
                )
            }
        }
    }
}
