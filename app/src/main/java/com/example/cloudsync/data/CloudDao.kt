package com.example.cloudsync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 云端收藏模块的数据库访问入口。 */
@Dao
interface CloudDao {

    // ── 账号 ────────────────────────────────────────────────────────────────
    @Query("SELECT * FROM cloud_accounts ORDER BY source")
    fun observeAccounts(): Flow<List<CloudAccountEntity>>

    @Query("SELECT * FROM cloud_accounts ORDER BY source")
    suspend fun accounts(): List<CloudAccountEntity>

    @Query("SELECT * FROM cloud_accounts WHERE source = :source LIMIT 1")
    suspend fun account(source: String): CloudAccountEntity?

    @Query("SELECT * FROM cloud_accounts WHERE source = :source LIMIT 1")
    fun observeAccount(source: String): Flow<CloudAccountEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccount(account: CloudAccountEntity)

    @Query("UPDATE cloud_accounts SET loggedIn = :loggedIn, displayName = :displayName, avatarUrl = :avatarUrl, authInvalid = :authInvalid WHERE source = :source")
    suspend fun updateAccountLogin(source: String, loggedIn: Boolean, displayName: String, avatarUrl: String?, authInvalid: Boolean)

    @Query("UPDATE cloud_accounts SET lastSyncAt = :at WHERE source = :source")
    suspend fun updateLastSync(source: String, at: Long)

    @Query("UPDATE cloud_accounts SET policy = :policy WHERE source = :source")
    suspend fun updatePolicy(source: String, policy: String)

    @Query("UPDATE cloud_accounts SET autoCloudFavorite = :enabled WHERE source = :source")
    suspend fun updateAutoCloudFavorite(source: String, enabled: Boolean)

    @Query("DELETE FROM cloud_accounts WHERE source = :source")
    suspend fun deleteAccount(source: String)

    // ── 收藏夹 ──────────────────────────────────────────────────────────────
    @Query("SELECT * FROM cloud_folders WHERE source = :source AND deletedAt = 0 ORDER BY sortOrder, name")
    fun observeFolders(source: String): Flow<List<CloudFolderEntity>>

    @Query("SELECT * FROM cloud_folders WHERE source = :source AND deletedAt = 0 ORDER BY sortOrder, name")
    suspend fun folders(source: String): List<CloudFolderEntity>

    @Query("SELECT * FROM cloud_folders WHERE source = :source ORDER BY sortOrder, name")
    suspend fun allFolders(source: String): List<CloudFolderEntity>

    @Query("SELECT * FROM cloud_folders WHERE syncId = :syncId LIMIT 1")
    suspend fun folder(syncId: String): CloudFolderEntity?

    @Query("SELECT * FROM cloud_folders WHERE source = :source AND remoteId = :remoteId LIMIT 1")
    suspend fun folderByRemote(source: String, remoteId: String): CloudFolderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolders(folders: List<CloudFolderEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: CloudFolderEntity)

    @Update
    suspend fun updateFolder(folder: CloudFolderEntity)

    /** 软删除收藏夹及其子文件夹（对齐 Breeze：favorite 参与同步，软删除）。 */
    @Query("UPDATE cloud_folders SET deletedAt = :now, updatedAt = :now WHERE syncId = :syncId OR parentSyncId = :syncId")
    suspend fun softDeleteFolder(syncId: String, now: Long = System.currentTimeMillis())

    /** 复活软删除的收藏夹（按 remoteId 找回）。 */
    @Query("UPDATE cloud_folders SET deletedAt = 0, updatedAt = :now WHERE source = :source AND remoteId = :remoteId")
    suspend fun restoreFolder(source: String, remoteId: String, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM cloud_folders WHERE source = :source")
    suspend fun clearFolders(source: String)

    // ── 云端收藏 ────────────────────────────────────────────────────────────
    @Query("SELECT * FROM cloud_favorites WHERE source = :source AND favorited = 1 ORDER BY localUpdatedAt DESC")
    fun observeFavorites(source: String): Flow<List<CloudFavoriteEntity>>

    @Query("SELECT * FROM cloud_favorites WHERE source = :source AND favorited = 1 ORDER BY localUpdatedAt DESC")
    suspend fun favorites(source: String): List<CloudFavoriteEntity>

    @Query("SELECT * FROM cloud_favorites WHERE source = :source AND folderSyncId = :folderSyncId AND favorited = 1")
    fun observeFavoritesInFolder(source: String, folderSyncId: String): Flow<List<CloudFavoriteEntity>>

    @Query("SELECT * FROM cloud_favorites WHERE source = :source AND comicId = :comicId LIMIT 1")
    suspend fun favorite(source: String, comicId: String): CloudFavoriteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFavorite(favorite: CloudFavoriteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFavorites(favorites: List<CloudFavoriteEntity>)

    @Update
    suspend fun updateFavorite(favorite: CloudFavoriteEntity)

    @Query("UPDATE cloud_favorites SET favorited = 0, syncState = :state, localUpdatedAt = :now WHERE source = :source AND comicId = :comicId")
    suspend fun softDeleteFavorite(source: String, comicId: String, state: String = SyncState.PENDING_PUSH.id, now: Long = System.currentTimeMillis())

    @Query("UPDATE cloud_favorites SET syncState = :state WHERE source = :source AND comicId = :comicId")
    suspend fun setSyncState(source: String, comicId: String, state: String)

    @Query("SELECT COUNT(*) FROM cloud_favorites WHERE source = :source AND syncState != :synced")
    suspend fun pendingCount(source: String, synced: String = SyncState.SYNCED.id): Int

    @Query("DELETE FROM cloud_favorites WHERE source = :source")
    suspend fun clearFavorites(source: String)

    // ── 同步映射 ────────────────────────────────────────────────────────────
    @Query("SELECT * FROM cloud_sync_mappings WHERE source = :source")
    suspend fun mappings(source: String): List<CloudSyncMappingEntity>

    @Query("SELECT * FROM cloud_sync_mappings WHERE source = :source AND remoteComicId = :remoteId LIMIT 1")
    suspend fun mappingByRemote(source: String, remoteId: String): CloudSyncMappingEntity?

    @Query("SELECT * FROM cloud_sync_mappings WHERE localSourceId = :localSource AND localComicId = :localComic LIMIT 1")
    suspend fun mappingByLocal(localSource: String, localComic: String): CloudSyncMappingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMapping(mapping: CloudSyncMappingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMappings(mappings: List<CloudSyncMappingEntity>)

    @Query("DELETE FROM cloud_sync_mappings WHERE source = :source")
    suspend fun clearMappings(source: String)

    // ── 同步日志 ────────────────────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: CloudSyncLogEntity): Long

    @Query("SELECT * FROM cloud_sync_logs ORDER BY startedAt DESC LIMIT :limit")
    fun recentLogs(limit: Int = 30): Flow<List<CloudSyncLogEntity>>

    @Query("DELETE FROM cloud_sync_logs WHERE startedAt < :before")
    suspend fun pruneLogs(before: Long)

    /** 清空某源的全部本地云端数据（账号除外）。 */
    @Transaction
    suspend fun clearSourceData(source: String) {
        clearFavorites(source)
        clearFolders(source)
        clearMappings(source)
    }
}
