package com.example.cloudsync.repo

import com.example.cloudsync.api.CloudApiError
import com.example.cloudsync.api.CloudSourceApi
import com.example.cloudsync.api.CopyCloudApi
import com.example.cloudsync.api.JmCloudApi
import com.example.cloudsync.api.RemoteFavorite
import com.example.cloudsync.api.RemoteFolder
import com.example.cloudsync.data.CloudAccountEntity
import com.example.cloudsync.data.CloudCredentialStore
import com.example.cloudsync.data.CloudDao
import com.example.cloudsync.data.CloudFavoriteEntity
import com.example.cloudsync.data.CloudFolderEntity
import com.example.cloudsync.data.CloudSource
import com.example.cloudsync.data.CloudSyncLogEntity
import com.example.cloudsync.data.CloudSyncMappingEntity
import com.example.cloudsync.data.SyncPolicy
import com.example.cloudsync.data.SyncState
import com.example.data.favorite.FavoriteEntity
import com.example.data.favorite.FavoriteDao
import com.example.data.favorite.SerialStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

/**
 * 云端收藏同步引擎 —— 对齐 Breeze 的双向同步语义。
 *
 * 拉取（PULL）：源站账号 → 收藏夹列表 + 各夹收藏 → 写入 cloud_favorites，
 *   并把云端作品登记为本地"在线收藏"（FavoriteEntity），使其出现在书架/收藏页。
 * 推送（PUSH）：本地收藏（标记 pending_push）→ 调用源站收藏 API → 归入目标收藏夹。
 * 冲突：以 lastUpdated 较大者为准；相等时以云端为准（对齐 Breeze 的云优先倾向）。
 *
 * 本类只处理"收藏维度"，阅读进度同步由 [ProgressSync] 单独负责。
 */
class CloudSyncRepository(
    private val cloudDao: CloudDao,
    private val favoriteDao: FavoriteDao,
    private val credentialStore: CloudCredentialStore,
) {
    private val apis: Map<CloudSource, CloudSourceApi> = mapOf(
        CloudSource.JM to JmCloudApi(),
        CloudSource.COPY to CopyCloudApi(),
        CloudSource.ZAIMANHUA to com.example.cloudsync.api.UnsupportedCloudApi(CloudSource.ZAIMANHUA),
        CloudSource.NOYACG to com.example.cloudsync.api.UnsupportedCloudApi(CloudSource.NOYACG),
    )

    fun api(source: CloudSource): CloudSourceApi = apis.getValue(source)

    /** 恢复所有已登录源的会话（App 启动时调用）。 */
    suspend fun restoreSessions() = withContext(Dispatchers.IO) {
        cloudDao.accounts().filter { it.loggedIn }.forEach { account ->
            val source = CloudSource.of(account.source) ?: return@forEach
            val creds = parseCredentials(account.encryptedCredentials)
            runCatching { api(source).restoreSession(creds) }
                .onFailure { cloudDao.updateAccountLogin(account.source, false, account.displayName, account.avatarUrl, true) }
        }
    }

    // ── 账号 ────────────────────────────────────────────────────────────────

    suspend fun login(source: CloudSource, username: String, password: String): Result<CloudAccountEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val result = api(source).login(username, password).getOrThrow()
                val credsJson = JSONObject(result.credentials).toString()
                val account = CloudAccountEntity(
                    source = source.id,
                    username = result.username,
                    encryptedCredentials = credsJson,
                    loggedIn = true,
                    displayName = result.displayName.ifBlank { result.username },
                    avatarUrl = result.avatarUrl,
                    authInvalid = false,
                )
                cloudDao.upsertAccount(account)
                credentialStore.write(CloudCredentialStore.keyFor(source.id), credsJson)
                account
            }
        }

    suspend fun logout(source: CloudSource) = withContext(Dispatchers.IO) {
        cloudDao.deleteAccount(source.id)
        credentialStore.remove(CloudCredentialStore.keyFor(source.id))
    }

    suspend fun setPolicy(source: CloudSource, policy: SyncPolicy) = withContext(Dispatchers.IO) {
        cloudDao.updatePolicy(source.id, policy.id)
    }

    suspend fun setAutoCloudFavorite(source: CloudSource, enabled: Boolean) = withContext(Dispatchers.IO) {
        cloudDao.updateAutoCloudFavorite(source.id, enabled)
    }

    // ── 同步 ────────────────────────────────────────────────────────────────

    data class SyncResult(
        val pulled: Int,
        val pushed: Int,
        val conflicts: Int,
        val success: Boolean,
        val message: String,
    )

    /** 触发一次完整双向同步。 */
    suspend fun sync(source: CloudSource): SyncResult = withContext(Dispatchers.IO) {
        val account = cloudDao.account(source.id)
            ?: return@withContext SyncResult(0, 0, 0, false, "未登录")
        if (!account.loggedIn) return@withContext SyncResult(0, 0, 0, false, "未登录")

        val started = System.currentTimeMillis()
        var pulled = 0
        var pushed = 0
        var conflicts = 0
        var message = ""
        var success = true

        try {
            val creds = parseCredentials(account.encryptedCredentials)
            api(source).restoreSession(creds)

            when (SyncPolicy.of(account.policy)) {
                SyncPolicy.BOTH, SyncPolicy.PULL_ONLY -> {
                    val r = pull(source)
                    pulled = r.first
                    conflicts += r.second
                }
                else -> Unit
            }
            when (SyncPolicy.of(account.policy)) {
                SyncPolicy.BOTH, SyncPolicy.PUSH_ONLY -> pushed = push(source)
                else -> Unit
            }

            cloudDao.updateLastSync(source.id, System.currentTimeMillis())
        } catch (e: CloudApiError.Unauthorized) {
            success = false
            message = e.message ?: "登录失效"
            cloudDao.updateAccountLogin(source.id, false, account.displayName, account.avatarUrl, true)
        } catch (e: Exception) {
            success = false
            message = e.message ?: "同步失败"
        }

        val log = CloudSyncLogEntity(
            source = source.id,
            startedAt = started,
            finishedAt = System.currentTimeMillis(),
            pulled = pulled,
            pushed = pushed,
            conflicts = conflicts,
            success = success,
            message = message,
        )
        cloudDao.insertLog(log)

        SyncResult(pulled, pushed, conflicts, success, message.ifBlank { "同步完成" })
    }

    /** 拉取云端收藏：收藏夹 + 各夹作品 → 本地云端表 + 本地在线收藏。 */
    private suspend fun pull(source: CloudSource): Pair<Int, Int> {
        val api = api(source)
        val remoteFolders = api.listFolders().getOrThrow()
        syncFolders(source, remoteFolders)

        val now = System.currentTimeMillis()
        val collected = LinkedHashMap<String, RemoteFavorite>()

        suspend fun collect(folderId: String) {
            var page = 1
            while (page <= 100) {
                val result = api.listFavorites(folderId, page).getOrThrow()
                result.items.forEach { item -> collected.putIfAbsent(item.comicId, item) }
                if (!result.hasMore || result.items.isEmpty()) break
                page++
            }
        }

        // 禁漫的默认收藏夹不出现在 folder_list 中（对应 folder_id=""），
        // 必须单独拉取，否则只能看到自定义收藏夹里的少量作品。
        if (source == CloudSource.JM) collect("")
        for (folder in remoteFolders) collect(folder.id)
        val remoteAll = collected.values.toList()

        var conflicts = 0
        var updated = 0
        remoteAll.forEach { remote ->
            val localSourceId = source.localSourceId
            val existing = cloudDao.favorite(source.id, remote.comicId)

            // 冲突判定：本地有未推送修改且比云端新 → 跳过（保留本地）
            if (existing != null && existing.syncState == SyncState.PENDING_PUSH.id &&
                existing.localUpdatedAt > remote.favoritedAt
            ) {
                conflicts++
                cloudDao.setSyncState(source.id, remote.comicId, SyncState.CONFLICT.id)
                return@forEach
            }

            val folderSyncId = remoteFolderSyncId(source, remote.folderId)
            val entity = CloudFavoriteEntity(
                source = source.id,
                comicId = remote.comicId,
                title = remote.title,
                coverUrl = remote.coverUrl,
                folderSyncId = folderSyncId,
                favorited = true,
                remoteUpdatedAt = remote.favoritedAt,
                localUpdatedAt = existing?.localUpdatedAt ?: now,
                lastSyncedAt = now,
                syncState = SyncState.SYNCED.id,
            )
            cloudDao.upsertFavorite(entity)

            // 登记映射到本地源，并把云端作品加入本地在线收藏（使其出现在书架）
            cloudDao.upsertMapping(
                CloudSyncMappingEntity(
                    source = source.id,
                    remoteComicId = remote.comicId,
                    localSourceId = localSourceId,
                    localComicId = remote.comicId,
                )
            )
            ensureLocalFavorite(source, remote)
            updated++
        }
        return updated to conflicts
    }

    /** 推送本地待同步收藏到源站。 */
    private suspend fun push(source: CloudSource): Int {
        val api = api(source)
        val pending = cloudDao.favorites(source.id).filter {
            it.syncState == SyncState.PENDING_PUSH.id || it.syncState == SyncState.CONFLICT.id
        }
        var pushed = 0
        pending.forEach { item ->
            runCatching {
                if (item.favorited) {
                    api.addFavorite(item.comicId)
                    if (item.folderSyncId.isNotBlank()) {
                        cloudDao.folder(item.folderSyncId)?.remoteId?.takeIf { it.isNotBlank() }?.let { fid ->
                            api.moveFavorite(item.comicId, fid)
                        }
                    }
                } else {
                    api.removeFavorite(item.comicId)
                }
                cloudDao.setSyncState(source.id, item.comicId, SyncState.SYNCED.id)
                pushed++
            }
        }
        return pushed
    }

    /** 把云端作品登记为本地在线收藏（在线追漫，不下载）。 */
    private suspend fun ensureLocalFavorite(source: CloudSource, remote: RemoteFavorite) {
        val localSource = source.localSourceId
        val existing = favoriteDao.favorite(localSource, remote.comicId)
        if (existing != null) {
            // 只更新封面/标题等元数据，保留用户的分类和阅读进度
            favoriteDao.addOrRefresh(
                existing.copy(
                    title = remote.title.ifBlank { existing.title },
                    coverUrl = remote.coverUrl ?: existing.coverUrl,
                )
            )
        } else {
            favoriteDao.addOrRefresh(
                FavoriteEntity(
                    sourceId = localSource,
                    comicId = remote.comicId,
                    title = remote.title.ifBlank { remote.comicId },
                    coverUrl = remote.coverUrl,
                    serialStatus = SerialStatus.UNKNOWN.code,
                )
            )
        }
    }

    /** 标记本地收藏变化，供下次推送。 */
    suspend fun markLocalFavoriteChanged(source: CloudSource, comicId: String, favorited: Boolean) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val existing = cloudDao.favorite(source.id, comicId)
            cloudDao.upsertFavorite(
                CloudFavoriteEntity(
                    source = source.id,
                    comicId = comicId,
                    favorited = favorited,
                    localUpdatedAt = now,
                    remoteUpdatedAt = existing?.remoteUpdatedAt ?: 0L,
                    folderSyncId = existing?.folderSyncId.orEmpty(),
                    syncState = SyncState.PENDING_PUSH.id,
                )
            )
        }

    /** 收藏云端：立即调用源站 API + 更新本地云端表。 */
    suspend fun favoriteToCloud(
        source: CloudSource,
        comicId: String,
        title: String,
        coverUrl: String?,
        folderId: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val api = api(source)
            // 禁漫收藏接口是切换式：若本地云端表已标记为已收藏，
            // 再次调用 addFavorite 会误取消。这里做幂等保护。
            val alreadyFavorited = cloudDao.favorite(source.id, comicId)?.favorited == true
            if (!alreadyFavorited) {
                api.addFavorite(comicId)
            }
            if (folderId.isNotBlank() && folderId != CopyCloudApi.DEFAULT_FOLDER_ID) {
                api.moveFavorite(comicId, folderId)
            }
            val now = System.currentTimeMillis()
            cloudDao.upsertFavorite(
                CloudFavoriteEntity(
                    source = source.id,
                    comicId = comicId,
                    title = title,
                    coverUrl = coverUrl,
                    folderSyncId = remoteFolderSyncId(source, folderId),
                    favorited = true,
                    remoteUpdatedAt = now,
                    localUpdatedAt = now,
                    lastSyncedAt = now,
                    syncState = SyncState.SYNCED.id,
                )
            )
        }
    }

    /** 取消云端收藏。 */
    suspend fun unfavoriteFromCloud(source: CloudSource, comicId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                api(source).removeFavorite(comicId)
                cloudDao.softDeleteFavorite(source.id, comicId, SyncState.SYNCED.id)
            }
        }

    // ── 收藏夹 ──────────────────────────────────────────────────────────────

    private suspend fun syncFolders(source: CloudSource, remote: List<RemoteFolder>) {
        val now = System.currentTimeMillis()
        val remoteIds = remote.map { it.id }.toSet()
        // 软删除本地已不存在的夹
        cloudDao.folders(source.id).filter { it.remoteId.isNotBlank() && it.remoteId !in remoteIds }
            .forEach { cloudDao.softDeleteFolder(it.syncId, now) }
        //  upsert 远端夹
        remote.forEach { folder ->
            val existing = cloudDao.folderByRemote(source.id, folder.id)
            val syncId = existing?.syncId ?: UUID.randomUUID().toString()
            cloudDao.upsertFolder(
                CloudFolderEntity(
                    syncId = syncId,
                    source = source.id,
                    remoteId = folder.id,
                    name = folder.name,
                    parentSyncId = folder.parentId?.let { remoteFolderSyncId(source, it) },
                    deletedAt = 0L,
                    updatedAt = now,
                )
            )
        }
    }

    private suspend fun remoteFolderSyncId(source: CloudSource, remoteId: String): String {
        if (remoteId.isBlank() || remoteId == CopyCloudApi.DEFAULT_FOLDER_ID) return ""
        return cloudDao.folderByRemote(source.id, remoteId)?.syncId.orEmpty()
    }

    suspend fun refreshFolders(source: CloudSource): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val remote = api(source).listFolders().getOrThrow()
            syncFolders(source, remote)
        }
    }

    suspend fun createFolder(source: CloudSource, name: String): Result<RemoteFolder> =
        withContext(Dispatchers.IO) {
            runCatching {
                val folder = api(source).createFolder(name).getOrThrow()
                syncFolders(source, listOf(folder))
                folder
            }
        }

    // ── 工具 ────────────────────────────────────────────────────────────────

    private fun parseCredentials(json: String): Map<String, String> = runCatching {
        val obj = JSONObject(json)
        obj.keys().asSequence().associateWith { key -> obj.optString(key) }
    }.getOrDefault(emptyMap())
}

/** 阅读进度同步：把本地已读章节状态推到云端（对齐 Breeze 新版"已读状态纳入云同步"）。 */
object ProgressSync {
    // 禁漫/拷贝的源站账号体系均未提供"章节已读"写入接口，
    // 因此这里只做本地快照记录，待源站支持时可扩展。
    // 保留扩展点以对齐 Breeze 的进度同步语义。
}
