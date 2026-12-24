package com.example.cloudsync.api

import com.example.cloudsync.data.CloudSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 再漫画（zaimanhua.com）云端收藏 API —— 移植自 Breeze-plugin-zaiManHuan（deretame）。
 *
 * 关键协议：
 * - 登录：POST https://account-api.zaimanhua.com/v1/login/passwd
 *   form: username + passwd=md5(明文密码) → data.user.token（JWT）
 * - 业务 API：https://v4api.zaimanhua.com/app/v1
 *   默认查询参数 platform=android&timestamp=<s>&_v=2.3.7&_c=101_01_01_000，
 *   请求头 Platform/X-Client-ID/AppVersion/BuildNumber/Channel，鉴权 Authorization: Bearer <token>
 * - 收藏列表：GET /comic/sub/list?page=&size=30 → data.subList
 * - 收藏/取消：GET /comic/sub/add?comic_id=<数字ID>、GET /comic/sub/del?comic_id=<数字ID>
 * - 作品 ID：站点返回 M_123，与本应用内置 zaimanhua.js 一致，统一归一化为数字字符串 "123"。
 * - 无收藏夹概念，listFolders 返回单个默认夹，createFolder/moveFavorite 返回 Unsupported。
 */
class ZaimanhuaCloudApi(
    private val client: OkHttpClient = defaultClient(),
) : CloudSourceApi {

    override val source: CloudSource = CloudSource.ZAIMANHUA

    @Volatile
    private var token: String = ""
    @Volatile
    private var username: String = ""
    @Volatile
    private var password: String = ""

    companion object {
        private const val API_BASE = "https://v4api.zaimanhua.com/app/v1"
        private const val ACCOUNT_BASE = "https://account-api.zaimanhua.com/v1"
        private const val PAGE_SIZE = 30
        const val DEFAULT_FOLDER_ID = "__default__"
        const val DEFAULT_FOLDER_NAME = "默认收藏"

        private val AUTH_ERRNOS = setOf(401, 403, 1001, 1002, 1003, 1004)

        private fun defaultClient(): OkHttpClient = com.example.source.network.GlobalNetworkPolicy
            .apply(OkHttpClient.Builder())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        fun md5Hex(input: String): String {
            val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        /** M_123 → 123；已经是数字 ID 时保持不变。 */
        fun normalizeId(raw: String): String {
            val s = raw.trim()
            return Regex("""^M_(\d+)$""", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1) ?: s
        }

        private fun isAuthError(errno: Int, msg: String): Boolean =
            errno in AUTH_ERRNOS || Regex("登录|令牌|token|授权|认证|未登录|过期|unauthorized|forbidden", RegexOption.IGNORE_CASE).containsMatchIn(msg)
    }

    private fun headers(auth: Boolean): Map<String, String> = buildMap {
        put("User-Agent", "Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A.230805.001) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
        put("Accept", "application/json")
        put("Accept-Encoding", "identity")
        put("Platform", "android")
        put("X-Client-ID", "saki-reader-cloud")
        put("AppVersion", "2.3.7")
        put("BuildNumber", "1502277")
        put("Channel", "101_01_01_000")
        if (auth && token.isNotBlank()) put("Authorization", "Bearer $token")
    }

    private suspend fun request(
        path: String,
        params: Map<String, String> = emptyMap(),
        auth: Boolean = true,
        method: String = "GET",
        accountApi: Boolean = false,
        form: Map<String, String> = emptyMap(),
    ): JSONObject = withContext(Dispatchers.IO) {
        suspend fun once(): JSONObject {
            val base = if (accountApi) ACCOUNT_BASE else API_BASE
            val builder = HttpUrl.Builder()
                .scheme("https")
                .host(base.removePrefix("https://"))
                .addPathSegments(path.trimStart('/'))
            if (!accountApi) {
                builder.addQueryParameter("platform", "android")
                builder.addQueryParameter("timestamp", (System.currentTimeMillis() / 1000).toString())
                builder.addQueryParameter("_v", "2.3.7")
                builder.addQueryParameter("_c", "101_01_01_000")
            }
            params.forEach { (k, v) -> builder.addQueryParameter(k, v) }
            val req = Request.Builder().url(builder.build())
            headers(auth).forEach { (k, v) -> req.header(k, v) }
            val body = if (form.isEmpty()) null else FormBody.Builder().apply {
                form.forEach { (k, v) -> add(k, v) }
            }.build()
            req.method(method, body)
            val response = client.newCall(req.build()).execute()
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw CloudApiError.Network("服务器响应异常 (${response.code})")
            }
            val json = runCatching { JSONObject(text) }
                .getOrElse { throw CloudApiError.Parse("响应解析失败") }
            val errno = json.optInt("errno", 0)
            val msg = json.optString("errmsg", "")
            if (errno != 0) {
                if (isAuthError(errno, msg)) throw CloudApiError.Unauthorized("登录已失效，请重新登录")
                throw CloudApiError.Business(msg.ifBlank { "请求失败 (errno=$errno)" }, errno)
            }
            return json
        }

        try {
            once()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudApiError.Unauthorized) {
            if (accountApi || username.isBlank() || password.isBlank()) throw e
            // JWT 过期：用已保存账密自动重登后重试一次（与 Breeze 一致）
            login(username, password).getOrThrow()
            once()
        }
    }

    override suspend fun login(username: String, password: String): Result<LoginResult> = runCatching {
        val json = request(
            "/login/passwd",
            method = "POST",
            auth = false,
            accountApi = true,
            form = mapOf("username" to username, "passwd" to md5Hex(password)),
        )
        val user = json.optJSONObject("data")?.optJSONObject("user")
        val newToken = user?.optString("token").orEmpty().ifBlank {
            json.optJSONObject("data")?.optString("token").orEmpty()
        }
        if (newToken.isBlank()) throw CloudApiError.Business("登录成功但未返回 token")
        this.token = newToken
        this.username = username
        this.password = password
        LoginResult(
            username = username,
            displayName = user?.optString("nickname").orEmpty().ifBlank { username },
            credentials = mapOf("username" to username, "password" to password, "token" to newToken),
        )
    }

    override suspend fun restoreSession(credentials: Map<String, String>): Result<Unit> = runCatching {
        this.token = credentials["token"].orEmpty()
        this.username = credentials["username"].orEmpty()
        this.password = credentials["password"].orEmpty()
        if (token.isBlank()) throw CloudApiError.Unauthorized("缺少登录凭据")
    }

    override suspend fun listFolders(): Result<List<RemoteFolder>> = runCatching {
        listOf(RemoteFolder(id = DEFAULT_FOLDER_ID, name = DEFAULT_FOLDER_NAME))
    }

    override suspend fun listFavorites(folderId: String, page: Int, order: String): Result<RemoteFavoritePage> = runCatching {
        val data = request("/comic/sub/list", mapOf("page" to page.toString(), "size" to PAGE_SIZE.toString()))
            .optJSONObject("data")
        val arr: JSONArray? = when {
            data == null -> null
            data.optJSONArray("subList") != null -> data.optJSONArray("subList")
            data.optJSONArray("list") != null -> data.optJSONArray("list")
            data is JSONArray -> data
            else -> null
        }
        val items = mutableListOf<RemoteFavorite>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val rawId = item.optString("id").ifBlank { item.optString("comic_id") }
                    .ifBlank { item.optString("comicId") }
                val comicId = normalizeId(rawId)
                if (comicId.isBlank() || comicId.startsWith("N_", ignoreCase = true)) continue
                val cover = item.optString("coverUrl").ifBlank { item.optString("cover") }
                    .ifBlank { item.optString("cover_url") }
                val ts = item.optLong("datetime_modifier", 0L)
                    .takeIf { it > 0 } ?: item.optLong("created_at", 0L)
                items += RemoteFavorite(
                    comicId = comicId,
                    title = item.optString("title").ifBlank { item.optString("name") }.ifBlank { "漫画 $comicId" },
                    coverUrl = cover.takeIf { it.isNotBlank() },
                    folderId = DEFAULT_FOLDER_ID,
                    favoritedAt = if (ts > 0L && ts < 1_000_000_000_000L) ts * 1000L else ts,
                )
            }
        }
        RemoteFavoritePage(items = items, hasMore = items.size >= PAGE_SIZE, page = page)
    }

    override suspend fun addFavorite(comicId: String): Result<Unit> = runCatching {
        request("/comic/sub/add", mapOf("comic_id" to normalizeId(comicId), "source" to "1"))
        Unit
    }

    override suspend fun removeFavorite(comicId: String): Result<Unit> = runCatching {
        request("/comic/sub/del", mapOf("comic_id" to normalizeId(comicId), "source" to "1"))
        Unit
    }

    override suspend fun createFolder(name: String): Result<RemoteFolder> =
        Result.failure(CloudApiError.Unsupported("再漫画不支持收藏夹"))

    override suspend fun moveFavorite(comicId: String, folderId: String): Result<Unit> =
        Result.failure(CloudApiError.Unsupported("再漫画不支持收藏夹"))

    override val supportsCloudFavorites: Boolean get() = true

    override suspend fun fetchRemoteFavorites(): Result<List<RemoteFavorite>> = runCatching {
        val out = ArrayList<RemoteFavorite>()
        var page = 1
        while (page <= 20) {
            val result = listFavorites(DEFAULT_FOLDER_ID, page).getOrThrow()
            if (result.items.isEmpty()) break
            out += result.items
            if (!result.hasMore) break
            page++
        }
        out.distinctBy { it.comicId }
    }
}
