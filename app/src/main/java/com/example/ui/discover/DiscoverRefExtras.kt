package com.example.discover

import com.example.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 参考图 4：发现页「搜索胶囊」+ 过滤按钮；输入后交给上层打开书库搜索（发现页本身不做关键词搜索）。 */
@Composable
internal fun DiscoverSearchRow(
    enabled: Map<String, Boolean>,
    sourceId: String,
    onSelectSource: (String) -> Unit,
    onManage: () -> Unit,
    onSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.example.ui.components.CompactSearchPill(
            value = query,
            onValueChange = { query = it },
            hint = tr("搜索漫画 / 小说"),
            modifier = Modifier.weight(1f),
            onSubmit = { if (query.isNotBlank()) onSearch(query.trim()) },
        )
        com.example.ui.components.CompactCircleButton(
            icon = Icons.Outlined.Tune,
            contentDescription = tr("筛选与书源"),
            onClick = onManage,
        )
    }
}
