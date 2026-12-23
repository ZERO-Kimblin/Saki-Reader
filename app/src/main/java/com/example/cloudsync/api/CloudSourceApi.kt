package com.example.cloudsync.api

import com.example.cloudsync.data.CloudSource

/**
 * 云端源站 API 契约。
 *
 * 对齐 Breeze 插件的云端收藏工作流：
 * - login：账号密码登录，返回凭据（Token / Cookie / JWT）
 * - folders：列出收藏夹（禁漫支持多级；拷贝无收藏夹概念，返回单个「默认」）
 * - cloudFavorites：分页拉取某收藏夹的云端收藏
 * - addFavorite / removeFavorite：收藏 / 取消收藏
 * - createFolder / moveFavorite：新建收藏夹 / 移动到收藏夹（禁漫支持）
 *
 * 结果用 sealed class 表达，便于上层统一处理登录失效、网络错误。
 */
interface CloudSourceApi {
    val source: CloudSource

    suspend fun login(username: String, password: String): Result<LoginResult>
    suspend fun restoreSession(credentials: Map<String, String>): Result<Unit>

    /** 列出收藏夹。拷贝漫画无收藏夹概念时返回单个默认夹。 */
    suspend fun listFolders(): Result<List<RemoteFolder>>

    /** 分页拉取云端收藏；page 从 1 开始。 */
    suspend fun listFavorites(folderId: String, page: Int, order: String = "default"): Result<RemoteFavoritePage>

    suspend fun addFavorite(comicId: String): Result<Unit>
    suspend fun removeFavorite(comicId: String): Result<Unit>

    /** 新建收藏夹。不支持的源返回 Unsupported 错误。 */
    suspend fun createFolder(name: String): Result<RemoteFolder>

    /** 把作品移动到收藏夹。不支持的源返回 Unsupported 错误。 */
    suspend fun moveFavorite(comicId: String, folderId: String): Result<Unit>

    /**
     * 直接拉取站点的「云端收藏」（只读浏览，不落库）：
     * 用于书架云端收藏页按软件展示（禁漫 / 拷贝 / 再漫画 / NoyAcg）。
     * 不支持的源返回 null（界面会提示暂不支持）。
     */
    suspend fun fetchRemoteFavorites(): Result<List<RemoteFavorite>>? = null

    /** 是否是真正实现了云端收藏接口的源（仅作为标签/提示用）。 */
    val supportsCloudFavorites: Boolean get() = false
}

data class LoginResult(
    val username: String,
    val displayName: String = "",
    val avatarUrl: String? = null,
    /** 序列化后的凭据 JSON，交给 CloudCredentialStore 加密保存 */
    val credentials: Map<String, String>,
)

data class RemoteFolder(
    val id: String,
    val name: String,
    val parentId: String? = null,
)

data class RemoteFavorite(
    val comicId: String,
    val title: String,
    val coverUrl: String? = null,
    val folderId: String = "",
    /** 源站收藏时间（毫秒） */
    val favoritedAt: Long = 0L,
)

data class RemoteFavoritePage(
    val items: List<RemoteFavorite>,
    val hasMore: Boolean,
    val page: Int,
)

/** 统一的错误类型，便于触发"登录失效"提示。 */
sealed class CloudApiError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Unauthorized(message: String) : CloudApiError(message)
    class Network(message: String, cause: Throwable? = null) : CloudApiError(message, cause)
    class Unsupported(message: String) : CloudApiError(message)
    class Parse(message: String, cause: Throwable? = null) : CloudApiError(message, cause)
    class Business(message: String, val code: Int? = null) : CloudApiError(message)
}
