package com.example.cloudsync.api

import com.example.cloudsync.data.CloudSource

/**
 * 占位云端源：再漫画 / NoyAcg 目前没有公开的「账号收藏夹」网页接口
 * （站点未提供可用的收藏同步 API），这里实现契约以让它们在云端收藏页可见，
 * 登录/同步会给出清晰提示，而不是崩溃。
 */
class UnsupportedCloudApi(override val source: CloudSource) : CloudSourceApi {
    override suspend fun login(username: String, password: String): Result<LoginResult> =
        Result.failure(CloudApiError.Unsupported("${source.displayName} 暂不支持云端收藏同步"))

    override suspend fun restoreSession(credentials: Map<String, String>): Result<Unit> =
        Result.failure(CloudApiError.Unsupported("${source.displayName} 暂不支持云端收藏同步"))

    override suspend fun listFolders(): Result<List<RemoteFolder>> =
        Result.failure(CloudApiError.Unsupported("${source.displayName} 暂不支持云端收藏同步"))

    override suspend fun listFavorites(folderId: String, page: Int, order: String): Result<RemoteFavoritePage> =
        Result.failure(CloudApiError.Unsupported("${source.displayName} 暂不支持云端收藏同步"))

    override suspend fun addFavorite(comicId: String): Result<Unit> =
        Result.failure(CloudApiError.Unsupported("${source.displayName} 暂不支持云端收藏同步"))

    override suspend fun removeFavorite(comicId: String): Result<Unit> =
        Result.failure(CloudApiError.Unsupported("${source.displayName} 暂不支持云端收藏同步"))

    override suspend fun createFolder(name: String): Result<RemoteFolder> =
        Result.failure(CloudApiError.Unsupported("${source.displayName} 暂不支持云端收藏同步"))

    override suspend fun moveFavorite(comicId: String, folderId: String): Result<Unit> =
        Result.failure(CloudApiError.Unsupported("${source.displayName} 暂不支持云端收藏同步"))

    override val supportsCloudFavorites: Boolean get() = false
}
