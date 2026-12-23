package com.example.cloudsync.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Saki Reader 云端收藏模块数据模型。
 *
 * 设计对齐 Breeze 的「云端收藏」语义：
 * - 云端收藏 = 各漫画源站账号自己的收藏夹（禁漫天堂 / 拷贝漫画）。
 * - 登录源站账号后，把站点收藏夹同步进本地；本地收藏也能推回站点。
 * - 收藏夹是树形结构（syncId / parentSyncId），作品与收藏夹通过链接表关联。
 * - favorite 参与同步、软删除；download 不参与同步。
 *
 * 与现有 Saki 的关系：
 * - 本地收藏沿用 [com.example.data.favorite.FavoriteEntity]（(sourceId, comicId) 主键）。
 * - 本模块只新增「云端账号 / 云端收藏夹 / 云端条目 / 同步映射」四张表，
 *   不改动现有收藏表结构，通过 (sourceId, comicId) 与本地收藏一一映射。
 */

/** 支持的云端源（对应 Breeze 中的禁漫天堂 / 拷贝漫画插件）。 */
enum class CloudSource(val id: String, val displayName: String, val localSourceId: String) {
    // 本地书源 id 必须与 JsComicSource.id（"js_" + sourceKey）一致，否则云端收藏点开时找不到书源。
    JM("jm", "禁漫天堂", "js_jm"),
    COPY("copymanga", "拷贝漫画", "js_copy_manga"),
    ZAIMANHUA("zaimanhua", "再漫画", "js_zaimanhua"),
    NOYACG("noyacg", "NoyAcg", "js_noyacg");

    companion object {
        fun of(id: String): CloudSource? = entries.firstOrNull { it.id == id }
    }
}

/** 同步方向策略。 */
enum class SyncPolicy(val id: String) {
    BOTH("both"),          // 双向合并
    PULL_ONLY("pull"),     // 只拉取云端
    PUSH_ONLY("push"),     // 只推送本地
    MANUAL("manual");      // 仅手动触发

    companion object {
        fun of(id: String): SyncPolicy = entries.firstOrNull { it.id == id } ?: BOTH
    }
}

/** 云端账号：一个源可登录一个账号。凭据（ Cookie / Token / 用户名密码）加密后存这里。 */
@Entity(
    tableName = "cloud_accounts",
    indices = [Index(value = ["source"], unique = true)]
)
data class CloudAccountEntity(
    @PrimaryKey val source: String,
    val username: String = "",
    /** 加密后的凭据 JSON（Token / Cookie / 账号密码），由 CloudCredentialStore 加解密 */
    val encryptedCredentials: String = "",
    val loggedIn: Boolean = false,
    val displayName: String = "",
    val avatarUrl: String? = null,
    /** 上次成功同步时间 */
    val lastSyncAt: Long = 0L,
    val policy: String = SyncPolicy.BOTH.id,
    /** 本地收藏后自动云收藏（对齐 Breeze 开关） */
    val autoCloudFavorite: Boolean = false,
    /** 登录失效标记 */
    val authInvalid: Boolean = false,
)

/**
 * 云端收藏夹：树形结构，syncId 创建后稳定不变。
 * 对齐 Breeze 的 ComicFolder：folderSyncId / parentSyncId + 软删除 + 版本。
 */
@Entity(
    tableName = "cloud_folders",
    indices = [
        Index(value = ["source", "remoteId"]),
        Index(value = ["source", "parentSyncId"]),
    ]
)
data class CloudFolderEntity(
    @PrimaryKey val syncId: String,
    val source: String,
    /** 源站收藏夹 id（禁漫 FID；拷贝漫画无收藏夹概念，固定为空/默认） */
    val remoteId: String = "",
    val name: String,
    val parentSyncId: String? = null,
    /** 排序 */
    val sortOrder: Int = 0,
    /** 软删除时间戳，0 表示有效 */
    val deletedAt: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * 云端收藏条目：某本作品在某源的收藏状态。
 * 通过 (sourceId, comicId) 与本地 [com.example.data.favorite.FavoriteEntity] 映射。
 */
@Entity(
    tableName = "cloud_favorites",
    primaryKeys = ["source", "comicId"],
    indices = [Index(value = ["source", "folderSyncId"])]
)
data class CloudFavoriteEntity(
    val source: String,
    val comicId: String,
    val title: String = "",
    val coverUrl: String? = null,
    /** 所属云端收藏夹的 syncId；空表示默认收藏夹 */
    val folderSyncId: String = "",
    /** 是否在云端收藏中（软删除语义） */
    val favorited: Boolean = true,
    /** 云端最后修改时间（用于冲突合并） */
    val remoteUpdatedAt: Long = 0L,
    /** 本地最后修改时间（用于冲突合并） */
    val localUpdatedAt: Long = 0L,
    val lastSyncedAt: Long = 0L,
    /** 同步状态：synced / pending_push / pending_pull / conflict */
    val syncState: String = SyncState.SYNCED.id,
)

enum class SyncState(val id: String) {
    SYNCED("synced"),
    PENDING_PUSH("pending_push"),
    PENDING_PULL("pending_pull"),
    CONFLICT("conflict");

    companion object {
        fun of(id: String): SyncState = entries.firstOrNull { it.id == id } ?: SYNCED
    }
}

/**
 * 同步映射：把源站作品 id 与本地 Saki 的 (sourceId, comicId) 对齐。
 * 一个源站作品可能对应多个本地书源（换源场景），这里记录主映射。
 */
@Entity(
    tableName = "cloud_sync_mappings",
    primaryKeys = ["source", "remoteComicId"]
)
data class CloudSyncMappingEntity(
    val source: String,
    val remoteComicId: String,
    /** 本地 Saki 书源 id */
    val localSourceId: String,
    /** 本地漫画 id */
    val localComicId: String,
    val mappedAt: Long = System.currentTimeMillis(),
)

/** 同步日志：记录每次同步结果，便于排查与 UI 展示。 */
@Entity(tableName = "cloud_sync_logs")
data class CloudSyncLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String,
    val startedAt: Long,
    val finishedAt: Long = 0L,
    val pulled: Int = 0,
    val pushed: Int = 0,
    val conflicts: Int = 0,
    val success: Boolean = false,
    val message: String = "",
)
