package com.example.cloudsync.api

import com.example.cloudsync.data.CloudSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 拷贝漫画云端收藏 API —— 移植自 Breeze-plugin-copyComic 的收藏工作流。
 *
 * 关键协议（对齐 Breeze 插件）：
 * - 登录：POST /login { username, password: base64("密码-1729"), salt:1729 }
 *   → 返回 results.token，后续 authorization: Token {token}
 * - 反盗版绕过：命中反盗版文案时换 APP 头重试
 * - 收藏列表：GET /member/collect/comics?platform=1（token 鉴权）
 * - 收藏：POST /member/collect/comic { comic_id: uuid, is_collect:1 }
 * - 取消：DELETE /member/collect/comics { ids: collectId }
 *
 * 重要差异：拷贝漫画**没有收藏夹概念**（全局收藏），因此
 * listFolders 返回一个「默认收藏」虚拟夹，createFolder/moveFavorite 返回 Unsupported。
 * 这与 Breeze 的处理一致（插件只实现 add/removeAll）。
 */
class CopyCloudApi(
    private val client: OkHttpClient = defaultClient(),
) : CloudSourceApi {

    override val source: CloudSource = CloudSource.COPY

    private var token: String = ""
    private var username: String = ""

    companion object {
        private const val DEFAULT_API_BASE = "https://api.mangacopy.com/api/v3"
        /** 与 Breeze-plugin-copyComic 的 API_DOMAIN_BASE_MAP 对齐。 */
        private val API_BASES = listOf(
            "https://api.mangacopy.com/api/v3",
            "https://api.copy2000.online/api/v3",
            "https://api.copy3000.com/api/v3",
            "https://api.copy202601.com/api/v3",
            "https://api.2026copy.com/api/v3",
            "https://api.2025copy.com/api/v3",
            "https://api.copy-manga.com/api/v3",
            "https://mapi.copy20.com/api/v3",
            "https://mapi.copy2000.site/api/v3",
            "https://mapi.hotmangasd.com/api/v3",
            "https://api.manga2025.com/api/v3",
            "https://mapi.hotmangasf.com/api/v3",
            "https://mapi.hotmangasg.com/api/v3",
            "https://mapi.elfgjfghkk.club/api/v3",
            "https://mapi.fgjfghkk.club/api/v3",
            "https://mapi.fgjfghkkcenter.club/api/v3",
        )
        private const val SALT = "1729"
        const val DEFAULT_FOLDER_ID = "__default__"
        const val DEFAULT_FOLDER_NAME = "默认收藏"

        /** Breeze 反盗版绕过头：不带 x-auth-signature / umstring，避免 210 拦截。 */
        private val WEB_HEADERS = mapOf(
            "Accept" to "application/json",
            "Accept-Language" to "en-US,en;q=0.9,zh-TW;q=0.8,zh;q=0.7",
            "version" to "2025.05.09",
            "Origin" to "https://2025copy.com",
            "region" to "0",
            "webp" to "0",
            "platform" to "1",
            "User-Agent" to "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.5735.196 Mobile Safari/537.36 iDOKit/1.0.0 RSSX/1.0.0",
        )
        private val APP_HEADERS = WEB_HEADERS

        private fun defaultClient(): OkHttpClient = com.example.source.network.GlobalNetworkPolicy
            .apply(OkHttpClient.Builder())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        /** 与 Breeze 一致：密码 base64("密码-1729")。 */
        fun encodePassword(password: String): String =
            Base64.getEncoder().encodeToString("$password-$SALT".toByteArray(Charsets.UTF_8))
    }

    private var apiBase: String = DEFAULT_API_BASE

    private fun isAntiPiracy(msg: String): Boolean =
        msg.contains("盗版") || msg.contains(" pirate", ignoreCase = true) || msg.contains("采取法律")

    private suspend fun requestRaw(
        path: String,
        method: String = "GET",
        form: Map<String, String> = emptyMap(),
        params: Map<String, String> = emptyMap(),
        auth: Boolean = false,
        appHeaders: Boolean = false,
    ): JSONObject = withContext(Dispatchers.IO) {
        val orderedBases = (listOf(apiBase) + API_BASES).distinct()
        var lastError: Exception? = null
        var antiPiracyHits = 0
        for (base in orderedBases) {
            val baseUrl = runCatching { base.toHttpUrl() }.getOrNull() ?: continue
            val urlBuilder = baseUrl.newBuilder().addPathSegments(path.trimStart('/'))
            params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
            val url = urlBuilder.build().toString()

            val baseHeaders = if (appHeaders) APP_HEADERS else WEB_HEADERS
            val builder = Request.Builder().url(url)
            baseHeaders.forEach { (k, v) -> builder.header(k, v) }
            if (auth && token.isNotBlank()) builder.header("authorization", "Token $token")

            val formBody = if (form.isEmpty()) null else FormBody.Builder().apply {
                form.forEach { (k, v) -> add(k, v) }
            }.build()
            builder.method(method, formBody)

            try {
                val response = client.newCall(builder.build()).execute()
                val body = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull()
                val code = json?.optInt("code", 0) ?: 0
                val msg = json?.optString("message", "").orEmpty()
                if (response.code == 210 || code == 210) {
                    // 210 在拷贝漫画既可能是反盗版签名拦截，也可能是普通业务错误（如「該賬戶不存在」）。
                    // 只有命中反盗版/强制升级文案才换线路；真实业务错误要原样回显给用户。
                    val antiPiracy = msg.contains("破解") || msg.contains("正版") ||
                        msg.contains("官網") || msg.contains("官网") ||
                        msg.contains("download", ignoreCase = true) ||
                        msg.contains("更新最新", ignoreCase = true) ||
                        msg.contains("升級", ignoreCase = true) || msg.contains("升级", ignoreCase = true)
                    if (!antiPiracy) throw CloudApiError.Business(msg.ifBlank { "请求失败 (code=210)" }, 210)
                    lastError = CloudApiError.Business(msg, 210)
                    if (++antiPiracyHits >= 5) break
                    continue
                }
                if (!response.isSuccessful) {
                    lastError = CloudApiError.Network("服务器响应异常 (${response.code})")
                    continue
                }
                if (json == null) throw CloudApiError.Parse("响应解析失败")
                if (code != 200) {
                    if (code == 401 || msg.contains("登录", ignoreCase = true) || msg.contains("token", ignoreCase = true)) {
                        throw CloudApiError.Unauthorized("登录已失效，请重新登录")
                    }
                    throw CloudApiError.Business(msg.ifBlank { "请求失败 (code=$code)" }, code)
                }
                apiBase = base
                return@withContext json
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudApiError.Unauthorized) {
                throw e
            } catch (e: CloudApiError.Business) {
                throw e
            } catch (e: CloudApiError.Parse) {
                lastError = e
            } catch (e: Exception) {
                lastError = CloudApiError.Network(e.message ?: "网络请求失败", e)
            }
        }
        throw lastError ?: CloudApiError.Network("所有拷贝漫画线路均不可用")
    }

    override suspend fun login(username: String, password: String): Result<LoginResult> = runCatching {
        val form = mapOf(
            "username" to username,
            "password" to encodePassword(password),
            "salt" to SALT,
        )
        val json = try {
            requestRaw("/login", "POST", form = form, appHeaders = false)
        } catch (e: CloudApiError.Business) {
            if (isAntiPiracy(e.message.orEmpty())) {
                requestRaw("/login", "POST", form = form, appHeaders = true)
            } else throw e
        }
        val results = json.optJSONObject("results")
        val newToken = results?.optString("token").orEmpty()
        if (newToken.isBlank()) throw CloudApiError.Business("登录成功但未返回 token")
        this.token = newToken
        this.username = username
        LoginResult(
            username = username,
            displayName = results?.optString("nickname").orEmpty().ifBlank { results?.optString("username").orEmpty() },
            avatarUrl = results?.optString("avatar")?.takeIf { it.isNotBlank() },
            credentials = mapOf(
                "username" to username,
                "password" to password,
                "token" to newToken,
            ),
        )
    }

    override suspend fun restoreSession(credentials: Map<String, String>): Result<Unit> = runCatching {
        this.token = credentials["token"].orEmpty()
        this.username = credentials["username"].orEmpty()
        if (token.isBlank()) throw CloudApiError.Unauthorized("缺少登录凭据")
    }

    override suspend fun listFolders(): Result<List<RemoteFolder>> = runCatching {
        listOf(RemoteFolder(id = DEFAULT_FOLDER_ID, name = DEFAULT_FOLDER_NAME))
    }

    override suspend fun listFavorites(folderId: String, page: Int, order: String): Result<RemoteFavoritePage> = runCatching {
        val json = requestRaw(
            "/member/collect/comics", "GET",
            params = mapOf("platform" to "1", "page" to page.toString()),
            auth = true,
        )
        val results = json.optJSONObject("results")
        val arr = results?.optJSONArray("list")
            ?: results?.optJSONArray("comics")
            ?: json.optJSONArray("list")
        val items = mutableListOf<RemoteFavorite>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val comic = item.optJSONObject("comic")
                val pathWord = comic?.optString("path_word").orEmpty()
                    .ifBlank { item.optString("path_word") }
                if (pathWord.isBlank()) continue
                items += RemoteFavorite(
                    comicId = pathWord,
                    title = comic?.optString("name").orEmpty().ifBlank { item.optString("name") },
                    coverUrl = comic?.optString("cover")?.takeIf { it.isNotBlank() },
                    folderId = DEFAULT_FOLDER_ID,
                    favoritedAt = item.optLong("datetime_modifier", 0L),
                )
            }
        }
        RemoteFavoritePage(items = items, hasMore = items.isNotEmpty(), page = page)
    }

    override suspend fun addFavorite(comicId: String): Result<Unit> = runCatching {
        val uuid = fetchComicUuid(comicId)
        requestRaw(
            "/member/collect/comic", "POST",
            form = mapOf("comic_id" to uuid, "is_collect" to "1"),
            params = mapOf("platform" to "1"),
            auth = true,
        )
        Unit
    }

    override suspend fun removeFavorite(comicId: String): Result<Unit> = runCatching {
        val collectId = queryCollectId(comicId) ?: return@runCatching Unit
        requestRaw(
            "/member/collect/comics", "DELETE",
            form = mapOf("ids" to collectId.toString()),
            params = mapOf("platform" to "1"),
            auth = true,
        )
        Unit
    }

    /** 取漫画 UUID（收藏接口要 uuid 而非 path_word）。 */
    private suspend fun fetchComicUuid(comicId: String): String {
        val json = requestRaw(
            "/comic2/$comicId", "GET",
            params = mapOf("platform" to "1"),
        )
        val comic = json.optJSONObject("results")?.optJSONObject("comic")
        return comic?.optString("uuid").orEmpty().ifBlank {
            throw CloudApiError.Business("未找到漫画 UUID，无法收藏")
        }
    }

    /** 查询收藏记录 id（取消收藏要用）。 */
    private suspend fun queryCollectId(comicId: String): Long? {
        val json = requestRaw(
            "/comic2/$comicId/query", "GET",
            params = mapOf("platform" to "1"),
            auth = true,
        )
        val collect = json.optJSONObject("results")?.optLong("collect", 0L) ?: 0L
        return collect.takeIf { it > 0 }
    }

    override suspend fun createFolder(name: String): Result<RemoteFolder> =
        Result.failure(CloudApiError.Unsupported("拷贝漫画不支持收藏夹"))

    override suspend fun moveFavorite(comicId: String, folderId: String): Result<Unit> =
        Result.failure(CloudApiError.Unsupported("拷贝漫画不支持收藏夹"))

    override val supportsCloudFavorites: Boolean get() = true

    override suspend fun fetchRemoteFavorites(): Result<List<RemoteFavorite>> = runCatching {
        val out = ArrayList<RemoteFavorite>()
        var page = 1
        while (page <= 20) {
            val result = listFavorites(DEFAULT_FOLDER_ID, page).getOrElse { if (page == 1) null else throw it } ?: break
            if (result.items.isEmpty()) break
            out += result.items
            if (!result.hasMore) break
            page++
        }
        out.distinctBy { it.comicId }
    }
}
