package com.example.cloudsync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.i18n.tr
import com.example.source.SearchBook

/**
 * Saki Reader：独立的「云同步书架」页面。
 *
 * 云端收藏（禁漫 / 拷贝账号）不再和本地书架混在一起 —— 只从设置里的「云同步」进入。
 */
@Composable
fun CloudSyncScreen(
    cloudViewModel: CloudViewModel,
    onBack: () -> Unit,
    onOpenFavorite: (SearchBook) -> Unit,
) {
    val accounts by cloudViewModel.accounts.collectAsStateWithLifecycle(initialValue = emptyList())
    val folders by cloudViewModel.folders.collectAsStateWithLifecycle(initialValue = emptyList())
    val favorites by cloudViewModel.favorites.collectAsStateWithLifecycle(initialValue = emptyList())
    val source by cloudViewModel.source.collectAsStateWithLifecycle()
    val selectedFolder by cloudViewModel.selectedFolder.collectAsStateWithLifecycle()
    val syncing by cloudViewModel.syncing.collectAsStateWithLifecycle()
    var showLogin by remember { mutableStateOf(false) }
    val loginBusy by cloudViewModel.busy.collectAsStateWithLifecycle()
    val loginError by cloudViewModel.loginError.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("返回"), tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(Modifier.weight(1f)) {
                Text(tr("云同步书架"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    tr("云端收藏单独放在这里，不会和本地书架混在一起"),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.66f),
                )
            }
        }
        CloudShelfPanel(
            source = source,
            account = accounts.firstOrNull { it.source == source.id },
            folders = folders,
            favorites = favorites,
            selectedFolder = selectedFolder,
            syncing = syncing,
            onSourceChanged = { cloudViewModel.setSource(it) },
            onFolderSelected = { cloudViewModel.selectFolder(it) },
            onLoginClick = { showLogin = true },
            onSyncClick = { cloudViewModel.syncNow() },
            onItemClick = { fav ->
                val localSource = com.example.cloudsync.data.CloudSource.of(fav.source)?.localSourceId ?: fav.source
                onOpenFavorite(
                    SearchBook(
                        id = fav.comicId,
                        sourceId = localSource,
                        title = fav.title,
                        author = "",
                        cover = fav.coverUrl,
                    )
                )
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
    if (showLogin) {
        CloudLoginDialog(
            source = source,
            onDismiss = { showLogin = false },
            onLogin = { u, p -> cloudViewModel.login(u, p) },
            busy = loginBusy,
            error = loginError,
        )
    }
}
