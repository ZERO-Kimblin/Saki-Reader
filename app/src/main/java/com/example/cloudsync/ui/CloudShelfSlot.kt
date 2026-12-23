package com.example.cloudsync.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.source.SearchBook

/**
 * 书架页「云端收藏夹」直接嵌入用的面板：包装 CloudShelfPanel + CloudLoginDialog。
 * 点 Dock 上的书架 → 书架页顶部胶囊切到「云」时展示这里。
 */
@Composable
fun CloudShelfSlot(
    cloudViewModel: CloudViewModel,
    onOpenFavorite: (SearchBook) -> Unit,
    modifier: Modifier = Modifier,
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

    Box(modifier.fillMaxSize()) {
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
            modifier = Modifier.fillMaxSize(),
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
