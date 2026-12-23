package com.example.cloudsync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.cloudsync.api.CloudApiError
import com.example.cloudsync.api.RemoteFavorite
import com.example.cloudsync.data.CloudCredentialStore
import com.example.cloudsync.data.CloudSource
import com.example.i18n.tr
import com.example.library.GenericCoverLoader
import com.example.source.SearchBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 书架页「云端收藏夹」面板（按软件分组：禁漫天堂 / 拷贝漫画 / 再漫画 / NoyAcg）。
 *
 * 与 [CloudShelfPanel] 的区别：
 * - 直接调用各软件的云端收藏 API（复用 [CloudViewModel.repo] 里的 api），拿到的是「账号里真实的
 *   云端收藏夹」，不依赖先前是否做过本地同步；
 * - 登录凭据使用已保存的账号（若该源已登录），否则展示「去登录」；
 * - 每个软件切换时自动拉取它的收藏，互不混淆；本地书架内容绝不混入这里。
 */
@Composable
fun CloudShelfSlot(
    cloudViewModel: CloudViewModel,
    onOpenFavorite: (SearchBook) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val source by cloudViewModel.source.collectAsStateWithLifecycle()
    val accounts by cloudViewModel.accounts.collectAsStateWithLifecycle(initialValue = emptyList())
    val credentialStore = remember { CloudCredentialStore.get(context) }

    var items by remember { mutableStateOf<List<RemoteFavorite>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var loadedSource by remember { mutableStateOf<String?>(null) }
    var showLogin by remember { mutableStateOf(false) }
    var loginBusy by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf("") }
    var loginAttempt by remember { mutableIntStateOf(0) }

    val account = accounts.firstOrNull { it.source == source.id }
    val loggedIn = account?.loggedIn == true
    // accounts 是 Room flow，首次组合时还是 emptyList；此时不能急着判定“未登录/空收藏”。
    // 等账号流第一次有数据（或确认确实没有该账号）后再加载。
    val accountsSettled by cloudViewModel.accountsSettledFlow.collectAsStateWithLifecycle()
    val accountsReady = accounts.isNotEmpty() || accountsSettled
    // 云端同步缓存（来自上次 CloudSyncRepository.pull 拉到的 cloud_favorites）——远程失败时兜底
    val cachedFavorites by cloudViewModel.favorites.collectAsStateWithLifecycle(initialValue = emptyList())

    suspend fun load() {
        loading = true
        error = ""
        try {
            val api = cloudViewModel.repo.api(source)
            if (!api.supportsCloudFavorites) {
                items = emptyList()
                error = "${source.displayName} 暂不支持云端收藏同步"
                loadedSource = source.id
                return
            }
            // 用已保存凭据恢复会话，再拉取云端收藏：
            // 注意凭据可能只存在于 CredentialStore（登录时 repo.login 写入 "jm.credentials"），
            // 或者只在 account.encryptedCredentials；两处都读一遍，避免“已登录但拉不到收藏”。
            val credsJson = credentialStore.read(CloudCredentialStore.keyFor(source.id))?.takeIf { it.isNotBlank() }
                ?: account?.encryptedCredentials?.takeIf { it.isNotBlank() }
            val creds = runCatching {
                val obj = org.json.JSONObject(credsJson.orEmpty())
                obj.keys().asSequence().associateWith { k -> obj.optString(k) }
            }.getOrDefault(emptyMap())
            var restored = false
            if (creds.isNotEmpty()) {
                restored = withContext(Dispatchers.IO) { api.restoreSession(creds).isSuccess }
                if (!restored) {
                    val user = creds["username"].orEmpty()
                    val pass = creds["password"].orEmpty()
                    if (user.isNotBlank() && pass.isNotBlank()) {
                        restored = withContext(Dispatchers.IO) { api.login(user, pass).isSuccess }
                    }
                }
            }
            // 首次加载失败自动重试 2 次；每次重试前重新恢复会话/用账密重登
            var result: Result<List<RemoteFavorite>>? = null
            var lastError: Throwable? = null
            for (attempt in 0 until 3) {
                if (attempt > 0) {
                    kotlinx.coroutines.delay(600L * attempt)
                    if (creds.isNotEmpty()) {
                        withContext(Dispatchers.IO) { runCatching { api.restoreSession(creds) } }
                        if (!restored) {
                            val user = creds["username"].orEmpty()
                            val pass = creds["password"].orEmpty()
                            if (user.isNotBlank() && pass.isNotBlank()) {
                                restored = withContext(Dispatchers.IO) { runCatching { api.login(user, pass) }.isSuccess }
                            }
                        }
                    }
                }
                if (!restored) {
                    result = Result.failure(CloudApiError.Unauthorized("未登录"))
                    break
                }
                val r = withContext(Dispatchers.IO) { runCatching { api.fetchRemoteFavorites() }.getOrNull() }
                    ?: Result.failure<List<RemoteFavorite>>(CloudApiError.Business("加载云端收藏失败"))
                if (r.isSuccess) { result = r; lastError = null; break }
                lastError = r.exceptionOrNull()
                if (lastError is CloudApiError.Unauthorized) break
            }
            val finalResult = result ?: Result.failure(lastError ?: CloudApiError.Business("加载云端收藏失败"))
            finalResult.fold(
                onSuccess = { items = it; error = "" },
                onFailure = { e ->
                    // 远程拉取失败/为空时，回退到上次云端同步缓存，不让页面变成“空收藏夹”
                    val fallback = cachedFavorites.map { c ->
                        RemoteFavorite(
                            comicId = c.comicId, title = c.title, coverUrl = c.coverUrl,
                            folderId = c.folderSyncId, favoritedAt = c.remoteUpdatedAt,
                        )
                    }
                    if (fallback.isNotEmpty()) {
                        items = fallback
                        error = ""
                    } else {
                        items = emptyList()
                        error = when (e) {
                            is CloudApiError.Unauthorized -> tr("登录已失效，请重新登录")
                            else -> e.message ?: tr("加载云端收藏失败")
                        }
                    }
                },
            )
            loadedSource = source.id
        } finally {
            loading = false
        }
    }

    // 切换软件 / 重新登录成功后自动刷新（账号流就绪前不加载，避免“首次必空、第二次刷新才显示”）
    LaunchedEffect(source.id, accountsReady, loggedIn, account?.encryptedCredentials, loginAttempt) {
        if (!accountsReady) return@LaunchedEffect
        if (source.id == loadedSource && loginAttempt == 0) {
            // 已经为这个软件加载过，不重复加载
            return@LaunchedEffect
        }
        load()
    }

    Column(modifier.fillMaxSize()) {
        // ── 软件切换胶囊：禁漫 / 拷贝 / 再漫画 / NoyAcg（云端收藏按软件各自独立）──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CloudSource.entries.forEach { s ->
                val selected = s == source
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                        .border(0.5.dp, if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                        .clickable { cloudViewModel.setSource(s) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = s.displayName,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                    .clickable { scope.launch { load() } },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = tr("刷新"), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
            }
        }

        val cloudSupported = cloudViewModel.repo.api(source).supportsCloudFavorites
        if (!cloudSupported) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Icon(Icons.Filled.Cloud, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(tr("${source.displayName} 暂不支持云端收藏同步"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(6.dp))
                    Text(tr("该软件目前没有公开的账号收藏夹接口"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else if (!loggedIn) {
            // 未登录：引导登录当前软件
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Icon(Icons.Filled.Cloud, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(tr("登录 ${source.displayName} 账号"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        tr("登录后可查看该软件的云端收藏夹，与本地书架分开显示"),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable { loginError = ""; showLogin = true }
                            .padding(horizontal = 26.dp, vertical = 11.dp),
                    ) {
                        Text(tr("去登录"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            }
        } else if (loading && items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("正在加载云端收藏…"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text(tr("首次加载失败会自动重试 2 次"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                }
            }
        } else if (error.isNotBlank()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(error, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                            .clickable { scope.launch { load() } }
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                    ) {
                        Text(tr("重试"), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                    }
                }
            }
        } else if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Cloud, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(tr("${source.displayName} 云端收藏夹是空的"), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items, key = { "${it.comicId}" }) { item ->
                    RemoteFavoriteCard(item = item, source = source) {
                        val localSource = source.localSourceId
                        val book = SearchBook(
                            id = item.comicId,
                            sourceId = localSource,
                            title = item.title,
                            author = "",
                            cover = item.coverUrl,
                        )
                        // 立即打开详情（不阻塞等待登录）；同时后台用云端账号把本地 JS 源登录一次，
                        // 详情页加载章节时若已完成登录即可正常读
                        onOpenFavorite(book)
                        cloudViewModel.syncJsSourceLogin(source) {}
                    }
                }
            }
        }
    }

    if (showLogin) {
        CloudLoginDialog(
            source = source,
            onDismiss = { showLogin = false },
            onLogin = { u, p ->
                loginBusy = true
                loginError = ""
                scope.launch {
                    val result = cloudViewModel.repo.login(source, u, p)
                    result.onFailure { loginError = it.message ?: tr("登录失败") }
                    loginBusy = false
                    if (result.isSuccess) {
                        showLogin = false
                        loginAttempt++
                    }
                }
            },
            busy = loginBusy,
            error = loginError,
        )
    }
}

@Composable
private fun RemoteFavoriteCard(item: RemoteFavorite, source: CloudSource, onClick: () -> Unit) {
    val context = LocalContext.current
    val imageLoader = remember(context) { GenericCoverLoader.get(context) }
    val model = remember(item.coverUrl) {
        if (item.coverUrl == null) null
        else ImageRequest.Builder(context).data(item.coverUrl).build()
    }
    Column(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f / 1.4f)
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        ) {
            if (model != null) {
                AsyncImage(
                    model = model,
                    imageLoader = imageLoader,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(item.title.take(1), fontSize = 26.sp, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                }
            }
        }
        Text(
            text = item.title,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
