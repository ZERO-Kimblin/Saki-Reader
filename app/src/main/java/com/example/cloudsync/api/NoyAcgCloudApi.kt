package com.example.cloudsync.api

import com.example.cloudsync.data.CloudSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * NoyAcg（noymanga.com）云端收藏 API —— 移植自 Breeze-plugin-NoyAcg（deretame）。
 *
 * 关键协议：
 * - 登录：POST {api}/api/login，form user + pass，成功 status="ok" 并下发 Set-Cookie 会话；
 *   会话 Cookie 必须持久化并在后续请求中携带（auth.cookies）。
 * - 收藏列表：POST /api/v4/favorites/get（page、class、filter），
 *   返回 data.data 或 data.info 列表，总数 data.count，作品编号即 bid，
 *   封面 {img}/{bid}/m1.webp。
 * - 收藏分类：POST /api/v4/favorites/class/get → data 数组 {id,name}。
 * - 收藏开关：POST /api/v4/favorites/toggle（bid），是**切换式**接口，
 *   因此先维护当前收藏状态集合，避免重复切换把收藏取消。
 * - 请求头：User-Agent: NoyAcg/3.0、allow-adult: both。
 */
class NoyAcgCloudApi(
    private val client: OkHttpClient = defaultClient(),
) : CloudSourceApi {

    override val source: CloudSource = CloudSource.NOYACG

    private val fallbackJar = SessionCookieJar()
    private val cookieJar: SessionCookieJar
        get() = client.cookieJar as? SessionCookieJar ?: fallbackJar
    private var domainIndex = 0
    private var username: String = ""
    private var password: String = ""
    private val favoritedIds = LinkedHashSet<String>()

    companion object {
        private const val PAGE_SIZE = 20
        private const val ALL_FOLDER_ID = "__all__"
        private const val ALL_FOLDER_NAME = "全部收藏"

        private val DOMAINS = listOf(
            "https://api.noymanga.com" to "https://img.noymanga.com",
            "https://api.noyteam.online" to "https://img.noyteam.online",
            "https://api.noy.asia" to "https://img.noy.asia",
        )

        private fun defaultClient(): OkHttpClient = com.example.source.network.GlobalNetworkPolicy
            .apply(OkHttpClient.Builder())
            .cookieJar(SessionCookieJar())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        fun imageUrl(bid: String): String = DOMAINS.first().second + "/" + bid + "/m1.webp"
    }

    /** 在 OkHttp CookieJar 与可序列化凭据之间桥接会话 Cookie。 */
    private class SessionCookieJar : CookieJar {
        @Volatile
        var header: String = ""

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val raw = header
            if (raw.isBlank()) return emptyList()
            return raw.split(';').mapNotNull { part -> Cookie.parse(url, part.trim()) }
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val merged = LinkedHashMap<String, String>()
            header.split(';').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx > 0) part.substring(0, idx).trim() to part.substring(idx + 1).trim() else null
            }.forEach { (k, v) -> merged[k] = v }
            cookies.forEach { merged[it.name] = it.value }
            header = merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }
    }

    private fun headers(form: Boolean): Map<String, String> = buildMap {
        put("User-Agent", "NoyAcg/3.0")
        put("Accept", "application/json, text/plain, */*")
        put("allow-adult", "both")
        // 显式携带会话 Cookie，切换线路时也不依赖 OkHttp CookieJar 的域名匹配
        val cookies = cookieJar.header
        if (cookies.isNotBlank()) put("Cookie", cookies)
        if (form) put("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
    }

    private suspend fun request(
        path: String,
        method: String = "GET",
        form: Map<String, String> = emptyMap(),
        allowRelogin: Boolean = true,
    ): JSONObject = withContext(Dispatchers.IO) {
        suspend fun once(): JSONObject {
            var lastError: Exception? = null
            for (offset in DOMAINS.indices) {
                val idx = (domainIndex + offset) % DOMAINS.size
                val base = DOMAINS[idx].first
                val builder = Request.Builder().url(base + path)
                headers(form.isNotEmpty()).forEach { (k, v) -> builder.header(k, v) }
                val body = if (form.isEmpty()) null else FormBody.Builder().apply {
                    form.forEach { (k, v) -> add(k, v) }
                }.build()
                builder.method(if (form.isNotEmpty()) "POST" else method, body)
                try {
                    val response = client.newCall(builder.build()).execute()
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        lastError = CloudApiError.Network("服务器响应异常 (${response.code})")
                        continue
                    }
                    val json = runCatching { JSONObject(text) }
                        .getOrElse { throw CloudApiError.Parse("响应解析失败") }
                    val status = json.optString("status", "")
                    if (status.equals("login", ignoreCase = true)) {
                        throw CloudApiError.Unauthorized("登录已失效，请重新登录")
                    }
                    if (status.isNotBlank() && !status.equals("ok", ignoreCase = true)) {
                        val msg = json.optString("message").ifBlank { json.optString("msg") }
                        throw CloudApiError.Business(msg.ifBlank { "请求失败 (status=$status)" })
                    }
                    domainIndex = idx
                    return json
                } catch (e: CancellationException) {
                    throw e
                } catch (e: CloudApiError.Unauthorized) {
                    throw e
                } catch (e: CloudApiError.Business) {
                    throw e
                } catch (e: Exception) {
                    lastError = CloudApiError.Network(e.message ?: "网络请求失败", e)
                }
            }
            throw lastError ?: CloudApiError.Network("所有 NoyAcg 线路均不可用")
        }

        try {
            once()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudApiError.Unauthorized) {
            if (!allowRelogin || username.isBlank() || password.isBlank()) throw e
            login(username, password).getOrThrow()
            once()
        }
    }

    override suspend fun login(username: String, password: String): Result<LoginResult> = runCatching {
        val form = mapOf("user" to username, "pass" to password)
        // 各线路账号库可能不同（Breeze 里可手动切换 domainGroup），
        // 登录时逐一尝试三条线路，命中 ok 的线路即为该账号所在线路。
        var success: JSONObject? = null
        var failedJson: JSONObject? = null
        for (offset in DOMAINS.indices) {
            val idx = (domainIndex + offset) % DOMAINS.size
            val req = Request.Builder().url(DOMAINS[idx].first + "/api/login")
            headers(true).forEach { (k, v) -> req.header(k, v) }
            req.post(FormBody.Builder().add("user", username).add("pass", password).build())
            try {
                val response = withContext(Dispatchers.IO) { client.newCall(req.build()).execute() }
                val text = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
                if (response.isSuccessful && json.optString("status", "").equals("ok", ignoreCase = true)) {
                    domainIndex = idx
                    success = json
                    val cookies = cookieJar.header
                    if (cookies.isBlank()) {
                        // 个别线路只返回 Set-Cookie 头，手动补一份
                        val setCookies = response.headers("Set-Cookie")
                        val merged = LinkedHashMap<String, String>()
                        cookies.split(';').mapNotNull { part ->
                            val eq = part.indexOf('=')
                            if (eq > 0) part.substring(0, eq).trim() to part.substring(eq + 1).trim() else null
                        }.forEach { (k, v) -> merged[k] = v }
                        setCookies.forEach { raw ->
                            val first = raw.split(';').firstOrNull().orEmpty()
                            val eq = first.indexOf('=')
                            if (eq > 0) merged[first.substring(0, eq).trim()] = first.substring(eq + 1).trim()
                        }
                        cookieJar.header = merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    }
                    break
                }
                failedJson = json
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 换下一条线路重试
            }
        }
        if (success == null) {
            val err = failedJson?.optString("message").orEmpty().ifBlank { failedJson?.optString("msg").orEmpty() }
            if (err.isNotBlank()) throw CloudApiError.Business(err)
            throw CloudApiError.Business("账号或密码错误，或当前 NoyAcg 线路不可用")
        }
        this.username = username
        this.password = password
        val cookies = cookieJar.header
        if (cookies.isBlank()) throw CloudApiError.Unauthorized("登录成功但未获取会话 Cookie")
        LoginResult(
            username = username,
            displayName = username,
            credentials = mapOf(
                "username" to username,
                "password" to password,
                "cookies" to cookies,
            ),
        )
    }

    override suspend fun restoreSession(credentials: Map<String, String>): Result<Unit> = runCatching {
        this.username = credentials["username"].orEmpty()
        this.password = credentials["password"].orEmpty()
        cookieJar.header = credentials["cookies"].orEmpty()
        if (cookieJar.header.isBlank()) throw CloudApiError.Unauthorized("缺少登录凭据")
    }

    override suspend fun listFolders(): Result<List<RemoteFolder>> = runCatching {
        val out = mutableListOf(RemoteFolder(id = ALL_FOLDER_ID, name = ALL_FOLDER_NAME))
        runCatching {
            val json = request("/api/v4/favorites/class/get", form = emptyMap())
            val rows = arrayOf(json.optJSONArray("data"), json.optJSONObject("data")?.optJSONArray("data"))
                .firstOrNull { it != null } ?: return@runCatching
            for (i in 0 until rows.length()) {
                val item = rows.optJSONObject(i) ?: continue
                val id = item.optString("id").ifBlank { item.optString("name") }
                val name = item.optString("name").ifBlank { id }
                if (id.isNotBlank()) out += RemoteFolder(id = id, name = name)
            }
        }
        out
    }

    override suspend fun listFavorites(folderId: String, page: Int, order: String): Result<RemoteFavoritePage> = runCatching {
        val form = buildMap {
            put("page", page.toString())
            if (folderId.isNotBlank() && folderId != ALL_FOLDER_ID) put("class", folderId)
            put("filter", order.takeIf { it != "default" }.orEmpty())
        }
        val json = request("/api/v4/favorites/get", form = form)
        val data = json.optJSONObject("data") ?: JSONObject()
        val arr: JSONArray? = when {
            data.optJSONArray("data") != null -> data.optJSONArray("data")
            data.optJSONArray("info") != null -> data.optJSONArray("info")
            json.optJSONArray("data") != null -> json.optJSONArray("data")
            json.optJSONArray("info") != null -> json.optJSONArray("info")
            else -> null
        }
        val items = mutableListOf<RemoteFavorite>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val bid = item.optString("Bid").ifBlank { item.optString("bid") }
                    .ifBlank { item.optString("id") }
                    .ifBlank { item.optString("book_id") }
                if (bid.isBlank()) continue
                val title = item.optString("Bookname").ifBlank { item.optString("bookname") }
                    .ifBlank { item.optString("name") }
                    .ifBlank { item.optString("title") }
                    .ifBlank { "漫画 $bid" }
                val ts = item.optLong("Time", 0L).takeIf { it > 0 } ?: item.optLong("time", 0L)
                items += RemoteFavorite(
                    comicId = bid,
                    title = title,
                    coverUrl = imageUrl(bid),
                    folderId = folderId,
                    favoritedAt = if (ts > 0L && ts < 1_000_000_000_000L) ts * 1000L else ts,
                )
            }
        }
        favoritedIds.addAll(items.map { it.comicId })
        val count = data.optInt("count", json.optInt("count", items.size))
        val hasMore = count > page * PAGE_SIZE || (count <= 0 && items.size >= PAGE_SIZE)
        RemoteFavoritePage(items = items, hasMore = hasMore, page = page)
    }

    /** 切换式接口：只在与已知状态不一致时调用 toggle。 */
    private suspend fun setFavorite(comicId: String, shouldFavorite: Boolean) {
        val bid = comicId.trim()
        if (bid.isBlank()) return
        if (favoritedIds.isEmpty()) runCatching { fetchRemoteFavorites() }
        if (favoritedIds.contains(bid) == shouldFavorite) return
        request("/api/v4/favorites/toggle", form = mapOf("bid" to bid))
        if (shouldFavorite) favoritedIds.add(bid) else favoritedIds.remove(bid)
    }

    override suspend fun addFavorite(comicId: String): Result<Unit> = runCatching {
        setFavorite(comicId, true)
    }

    override suspend fun removeFavorite(comicId: String): Result<Unit> = runCatching {
        setFavorite(comicId, false)
    }

    override suspend fun createFolder(name: String): Result<RemoteFolder> =
        Result.failure(CloudApiError.Unsupported("NoyAcg 不支持新建收藏分类"))

    override suspend fun moveFavorite(comicId: String, folderId: String): Result<Unit> =
        Result.failure(CloudApiError.Unsupported("NoyAcg 不支持移动收藏分类"))

    override val supportsCloudFavorites: Boolean get() = true

    override suspend fun fetchRemoteFavorites(): Result<List<RemoteFavorite>> = runCatching {
        val out = ArrayList<RemoteFavorite>()
        var page = 1
        while (page <= 20) {
            val result = listFavorites(ALL_FOLDER_ID, page).getOrThrow()
            if (result.items.isEmpty()) break
            out += result.items
            if (!result.hasMore) break
            page++
        }
        favoritedIds.clear()
        favoritedIds.addAll(out.map { it.comicId })
        out.distinctBy { it.comicId }
    }
}
