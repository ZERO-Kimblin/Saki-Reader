package com.example.cloudsync.api

import com.example.cloudsync.data.CloudSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * 禁漫天堂云端收藏 API —— 移植自 Breeze-plugin-JmComic 的收藏工作流。
 *
 * 关键协议（对齐 Breeze 插件）：
 * - 请求头：token = md5(ts + JM_VERSION)，tokenparam = "ts,version"
 * - 登录：POST /login { username, password } → 返回 jwttoken，后续 Bearer 鉴权
 * - 响应：data 字段是 AES-ECB-PKCS7 加密的 base64，密钥 = md5(ts + seed)
 * - 收藏夹：GET /favorite?page=1&folder_id=&o=mr → folder_list[{FID, name}]
 * - 收藏列表：GET /favorite?page=N&folder_id=X&o=mr
 * - 收藏/取消：POST /favorite { aid }（服务端按当前状态切换）
 * - 新建夹：POST /favorite_folder { type:add, folder_name, aid:"" }
 * - 移动夹：POST /favorite_folder { type:move, folder_id, aid }
 *
 * 注意：站点 API 域名与版本会变动，常量集中在 object 内，便于热更新/适配。
 */
class JmCloudApi(
    private val client: OkHttpClient = defaultClient(),
) : CloudSourceApi {

    override val source: CloudSource = CloudSource.JM

    private var jwtToken: String = ""
    private var username: String = ""

    companion object {
        private const val JM_VERSION = "2.1.14"
        private val AES_SEEDS = listOf("185Hcomic3PAPP7R", "18comicAPPContent")
        private val API_BASES = listOf(
            "https://www.cdnutc.cc",
            "https://www.cdngwc.net",
            "https://www.cdngwc.club",
            "https://www.cdnutc.me",
        )
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
        /** 禁漫图床：与内置禁漫书源保持一致，失败时按顺序回退。 */
        val IMAGE_BASES = listOf(
            "https://cdn-msp.jmapinodeudzn.net",
            "https://cdn-msp3.jmdanjonproxy.vip",
            "https://cdn-msp2.jmapiproxy2.cc",
        )
        private const val FAVORITE_PAGE_SIZE = 20

        /** 收藏列表里 image 经常为空，按 Breeze 的做法用 id 拼出 3x4 封面地址。 */
        fun resolveCoverUrl(image: String?, id: String, base: String = IMAGE_BASES.first()): String? {
            val raw = image?.trim().orEmpty()
            if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
            return when {
                raw.startsWith("/") -> base + raw
                raw.startsWith("media/") -> "$base/$raw"
                raw.isNotBlank() -> "$base/$raw"
                id.isNotBlank() -> "$base/media/albums/${id}_3x4.jpg"
                else -> null
            }
        }

        private fun defaultClient(): OkHttpClient = com.example.source.network.GlobalNetworkPolicy
            .apply(OkHttpClient.Builder())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private var apiBase: String = API_BASES.first()

    private fun md5(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** AES-ECB/PKCS7 解密（禁漫响应 data 字段）。 */
    private fun aesEcbDecrypt(data: String, ts: String): String? {
        for (seed in AES_SEEDS) {
            runCatching {
                val key = md5(ts + seed)
                val keySpec = SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES")
                val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, keySpec)
                val raw = Base64.getDecoder().decode(data.replace("-", "+").replace("_", "/"))
                val plain = cipher.doFinal(raw)
                val text = String(plain, Charsets.UTF_8)
                if (text.isNotBlank()) return text
            }
        }
        return null
    }

    /** 解析响应：先剥 envelope，再尝试解密 data 字段。 */
    private fun parseResponse(body: String, ts: String): JSONObject {
        val envelope = JSONObject(body)
        val code = envelope.optInt("code", 200)
        if (code == 401 || envelope.optString("errorMsg") == "請先登入會員") {
            throw CloudApiError.Unauthorized("登录已失效，请重新登录")
        }
        if (code != 200) {
            throw CloudApiError.Business(envelope.optString("msg", "请求失败 (code=$code)"), code)
        }
        val dataStr = envelope.optString("data", "")
        if (dataStr.isNotBlank()) {
            val decrypted = aesEcbDecrypt(dataStr, ts)
            if (!decrypted.isNullOrBlank()) {
                runCatching { return JSONObject(decrypted) }.getOrElse {
                    throw CloudApiError.Parse("禁漫响应解析失败")
                }
            }
            return runCatching { JSONObject(dataStr) }.getOrElse {
                throw CloudApiError.Parse("禁漫响应解密失败")
            }
        }
        return envelope
    }

    private suspend fun request(
        path: String,
        method: String = "GET",
        form: Map<String, String> = emptyMap(),
        params: Map<String, String> = emptyMap(),
    ): JSONObject = withContext(Dispatchers.IO) {
        val orderedBases = (listOf(apiBase) + API_BASES).distinct()
        var lastError: Exception? = null
        for (base in orderedBases) {
            val ts = (System.currentTimeMillis() / 1000).toString()
            val token = md5(ts + JM_VERSION)
            val baseUrl = runCatching { base.toHttpUrl() }.getOrNull() ?: continue
            val urlBuilder = baseUrl.newBuilder().addPathSegments(path.trimStart('/'))
            params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
            val finalUrl = urlBuilder.build().toString()
            val bodyBuilder = FormBody.Builder()
            form.forEach { (k, v) -> bodyBuilder.add(k, v) }

            val builder = Request.Builder()
                .url(finalUrl)
                .header("token", token)
                .header("tokenparam", "$ts,$JM_VERSION")
                .header("user-agent", USER_AGENT)
                .method(method, if (method == "GET") null else bodyBuilder.build())
            if (!path.contains("/login") && jwtToken.isNotBlank()) {
                builder.header("Authorization", "Bearer $jwtToken")
            }

            try {
                val response = client.newCall(builder.build()).execute()
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    lastError = CloudApiError.Network("服务器响应异常 (${response.code})")
                    continue
                }
                val parsed = parseResponse(body, ts)
                apiBase = base
                return@withContext parsed
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: CloudApiError.Unauthorized) {
                throw e
            } catch (e: CloudApiError) {
                lastError = e
            } catch (e: Exception) {
                lastError = CloudApiError.Network(e.message ?: "网络请求失败", e)
            }
        }
        throw lastError ?: CloudApiError.Network("所有禁漫线路均不可用")
    }

    override suspend fun login(username: String, password: String): Result<LoginResult> = runCatching {
        val resp = request("/login", "POST", mapOf("username" to username, "password" to password))
        val token = resp.optString("jwttoken").ifBlank { resp.optString("token") }
        if (token.isBlank()) throw CloudApiError.Business("登录成功但未返回 token")
        this.jwtToken = token
        this.username = username
        LoginResult(
            username = username,
            displayName = resp.optString("username").ifBlank { resp.optString("nickname") },
            avatarUrl = resp.optString("photo").takeIf { it.isNotBlank() },
            credentials = mapOf(
                "username" to username,
                "password" to password,
                "jwttoken" to token,
            ),
        )
    }

    override suspend fun restoreSession(credentials: Map<String, String>): Result<Unit> = runCatching {
        this.jwtToken = credentials["jwttoken"].orEmpty()
        this.username = credentials["username"].orEmpty()
        if (jwtToken.isBlank()) throw CloudApiError.Unauthorized("缺少登录凭据")
    }

    override suspend fun listFolders(): Result<List<RemoteFolder>> = runCatching {
        val resp = request("/favorite", "GET", params = mapOf("page" to "1", "folder_id" to "", "o" to "mr"))
        val arr = resp.optJSONArray("folder_list")
        val folders = mutableListOf<RemoteFolder>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("FID").ifBlank { item.optString("folder_id") }
                if (id.isBlank()) continue
                folders += RemoteFolder(id = id, name = item.optString("name").ifBlank { "收藏夹 $id" })
            }
        }
        folders
    }

    override suspend fun listFavorites(folderId: String, page: Int, order: String): Result<RemoteFavoritePage> = runCatching {
        val resp = request(
            "/favorite", "GET",
            params = mapOf(
                "page" to page.toString(),
                "folder_id" to folderId,
                "o" to if (order.isBlank()) "mr" else order,
            ),
        )
        val arr = resp.optJSONArray("list") ?: resp.optJSONArray("content")
        val items = mutableListOf<RemoteFavorite>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                // 禁漫 /favorite 实际字段：id / name / image（旧版 aid/title/cover 作兜底）
                val id = item.optString("id").ifBlank { item.optString("aid") }
                if (id.isBlank()) continue
                val image = item.optString("image")
                    .ifBlank { item.optString("cover") }
                    .ifBlank { item.optString("cover_url") }
                items += RemoteFavorite(
                    comicId = id,
                    title = item.optString("name").ifBlank { item.optString("title") },
                    coverUrl = resolveCoverUrl(image, id),
                    folderId = folderId,
                    favoritedAt = item.optLong("favorite_time", item.optLong("fav_time", 0L)),
                )
            }
        }
        val total = resp.optInt("total", 0)
        // 实测总收藏 580 条、每页 20 条：total > 0 时按 total 判断，否则按本页是否满页判断。
        val hasMore = if (total > 0) page * FAVORITE_PAGE_SIZE < total else items.size >= FAVORITE_PAGE_SIZE
        RemoteFavoritePage(items = items, hasMore = hasMore, page = page)
    }

    override suspend fun addFavorite(comicId: String): Result<Unit> = runCatching {
        request("/favorite", "POST", mapOf("aid" to comicId))
        Unit
    }

    override suspend fun removeFavorite(comicId: String): Result<Unit> = runCatching {
        // 禁漫收藏接口是切换式；重复调用会取消。这里按当前状态判断由上层保证。
        request("/favorite", "POST", mapOf("aid" to comicId))
        Unit
    }

    override suspend fun createFolder(name: String): Result<RemoteFolder> = runCatching {
        val resp = request(
            "/favorite_folder", "POST",
            mapOf("type" to "add", "folder_id" to "", "folder_name" to name, "aid" to ""),
        )
        val id = resp.optString("FID").ifBlank { resp.optString("folder_id") }
        if (id.isBlank()) throw CloudApiError.Business("新建收藏夹失败")
        RemoteFolder(id = id, name = name)
    }

    override val supportsCloudFavorites: Boolean get() = true

    override suspend fun fetchRemoteFavorites(): Result<List<RemoteFavorite>> = runCatching {
        coroutineScope {
        suspend fun collectFolder(folderId: String, strictFirst: Boolean): List<RemoteFavorite> {
            val first = listFavorites(folderId, 1).getOrThrow()
            val collected = ArrayList<RemoteFavorite>(first.items)
            if (!first.hasMore) return collected
            // 并发分批拉取后续页，避免 500+ 收藏串行请求几十秒才显示
            var page = 2
            while (page <= 50) {
                val end = minOf(page + 3, 50)
                val pages = (page..end).map { p -> async(Dispatchers.IO) { runCatching { listFavorites(folderId, p) } } }
                var stop = false
                for (deferred in pages) {
                    val r = deferred.await().getOrNull()?.getOrNull() ?: break
                    if (r.items.isEmpty()) { stop = true; break }
                    collected += r.items
                    if (!r.hasMore) { stop = true; break }
                }
                if (stop) break
                page = end + 1
            }
            return collected
        }
        val out = ArrayList<RemoteFavorite>()
        // 默认收藏夹（folder_id=""）必须成功；失败直接抛给 UI，不静默变成“空收藏”
        out += collectFolder("", strictFirst = true)
        // 自定义收藏夹失败不致命，保持默认夹结果
        val folders = runCatching { listFolders().getOrNull() }.getOrNull().orEmpty()
            .filter { it.id.isNotBlank() }
        if (folders.isNotEmpty()) {
            val extra = folders.map { folder -> async(Dispatchers.IO) { runCatching { collectFolder(folder.id, strictFirst = false) }.getOrDefault(emptyList()) } }
                .flatMap { it.await() }
            out += extra
        }
        out.distinctBy { it.comicId }
        }
    }

    override suspend fun moveFavorite(comicId: String, folderId: String): Result<Unit> = runCatching {
        request(
            "/favorite_folder", "POST",
            mapOf("type" to "move", "folder_id" to folderId, "folder_name" to "", "aid" to comicId),
        )
        Unit
    }
}
