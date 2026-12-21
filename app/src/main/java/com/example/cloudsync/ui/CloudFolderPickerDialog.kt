package com.example.cloudsync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.cloudsync.data.CloudFolderEntity
import com.example.cloudsync.data.CloudSource
import com.example.i18n.tr
import com.example.ui.theme.MintPrimary

/**
 * 收藏夹选择/新建对话框 —— 对齐 Breeze 的 FavoriteWorkflowInput(select + allowCreate)。
 *
 * 用户点"收藏云端"时：
 * - 禁漫：弹出已有收藏夹 + 新建输入框，选中后收藏并移动。
 * - 拷贝：无收藏夹概念，宿主可直接收藏（此对话框仍显示一个"默认收藏"）。
 */
@Composable
fun CloudFolderPickerDialog(
    source: CloudSource,
    folders: List<CloudFolderEntity>,
    onDismiss: () -> Unit,
    onConfirm: (folderId: String) -> Unit,
    onCreate: (name: String) -> Unit,
    busy: Boolean = false,
) {
    var selected by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    val canCreate = source == CloudSource.JM

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = tr("收藏到云端"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = tr("选择 ${source.displayName} 的收藏夹"),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
                Spacer(modifier = Modifier.height(10.dp))

                // 默认收藏夹
                FolderOption(
                    name = tr("默认收藏夹"),
                    selected = selected.isEmpty(),
                    onClick = { selected = "" },
                )
                folders.filter { it.deletedAt == 0L }.forEach { folder ->
                    FolderOption(
                        name = folder.name,
                        selected = selected == folder.remoteId,
                        onClick = { selected = folder.remoteId },
                    )
                }

                if (canCreate) {
                    Spacer(modifier = Modifier.height(10.dp))
                    if (!creating) {
                        TextButton(onClick = { creating = true }) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.height(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = tr("新建收藏夹"), color = MintPrimary)
                        }
                    } else {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text(tr("新收藏夹名称")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(onClick = {
                            if (newName.isNotBlank()) {
                                onCreate(newName.trim())
                                creating = false
                                newName = ""
                            }
                        }) {
                            Text(text = tr("创建"), color = MintPrimary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }, enabled = !busy) {
                Text(text = if (busy) tr("处理中…") else tr("收藏"), color = MintPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消")) }
        },
    )
}

@Composable
private fun FolderOption(name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MintPrimary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.4f))
            .border(
                0.5.dp,
                if (selected) MintPrimary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = name, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = MintPrimary)
    }
}
