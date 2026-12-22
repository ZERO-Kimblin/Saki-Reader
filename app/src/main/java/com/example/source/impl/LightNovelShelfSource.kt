package com.example.source.impl

import android.content.Context
import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEngine
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverFeed
import com.example.discover.DiscoverNativeCategory
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.i18n.tr
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DetailLink
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.NovelChapterBlock
import com.example.source.NovelChapterContent
import com.example.source.NovelComment
import com.example.source.NovelCommentPage
import com.example.source.NovelCommentReply
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceBodyNormalizer
import com.example.source.formatNovelCommentTime
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume

/**
 * Saki Reader：轻书架（lightnovel.love）原生书源。
 *
 * 站点后端为 ASP.NET Core SignalR（MessagePack 协议），浏览与阅读均需登录账号。
 * 流程：HTTP 登录换取 JWT → 带 Bearer 鉴权 negotiate → WebSocket 连接 /hub/api →
 * 发送 MessagePack 调用（GetBookList / GetBookCategories / GetBookInfo / GetNovelContent）。
 *
 * 协议细节对齐官方前端源码（lnweb）：
 * - HTTP 返回统一信封 { Success, Response, Status, Msg }；
 * - 实时调用 envelope 同样包在 SignalR completion 的 result 中；
 * - SignalR 的 negotiate 与 WebSocket 都需要携带 access token（Authorization: Bearer 或 access_token 查询参数）。
 */
class LightNovelShelfSource(
    context: Context,
    private val client: OkHttpClient? = null,
) : ComicSource {

    override val id: String = "lightnovel"
    override val name: String = "轻书架"
    override val supportsInlineArtwork: Boolean = true
    override val capabilities = SourceCapabilities(
        supportEbook = false,
        supportOnlineText = true,
        supportDownload = false,
        downloadRequiresLogin = true,
        searchRequiresLogin = true,
    )
    override val requiresLogin: Boolean get() = true
    override val loginUsesBearerToken: Boolean get() = false

    private val app = context.applicationContext
    private val prefs by lazy { app.getSharedPreferences("saki_lightnovel_account", Context.MODE_PRIVATE) }
    private val http: OkHttpClient by lazy {
        client ?: com.example.source.SharedHttpTransport.builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .build()
    }

    private val bases = listOf("https://api.lightnovel.life", "https://cf-api.lightnovel.life")

    @Volatile
    private var activeBase: String = bases[0]

    private fun token(): String = prefs.getString("token", "").orEmpty()
    private fun refreshToken(): String = prefs.getString("refresh", "").orEmpty()

    override suspend fun isLoggedIn(): Boolean = token().isNotBlank()

    override suspend fun logout() {
        prefs.edit().remove("token").remove("refresh").remove("email").apply()
    }

    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> = withContext(Dispatchers.IO) {
        try {
            val email = credential.username.trim()
            val password = credential.password
            if (email.isBlank() || password.isBlank()) {
                return@withContext SourceResult.Error(SourceException.LoginError(
                    SourceException.LoginFailureKind.CREDENTIALS, tr("请输入轻书架账号邮箱与密码")))
            }
            var last: Exception? = null
            for (base in bases) {
                try {
                    val body = JSONObject().put("email", email).put("password", password).toString()
                        .toRequestBody("application/json".toMediaType())
                    val req = Request.Builder().url("$base/api/user/login")
                        .header("Accept", "application/json")
                        .header("x-id", visitorId())
                        .header("User-Agent", UA)
                        .post(body).build()
                    http.newCall(req).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        val json = runCatching { JSONObject(text) }.getOrNull()
                        if (resp.code == 200 && json?.optBoolean("Success") == true) {
                            val data = json.optJSONObject("Response") ?: JSONObject()
                            val access = data.optString("Token")
                            val refresh = data.optString("RefreshToken")
                            if (access.isBlank()) throw SourceException.LoginError(
                                SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE, tr("登录响应缺少凭证"))
                            prefs.edit().putString("token", access).putString("refresh", refresh).putString("email", email).apply()
                            activeBase = base
                            return@withContext SourceResult.Success(true)
                        }
                        val msg = json?.optString("Msg").orEmpty().ifBlank { "HTTP ${resp.code}" }
                        if (resp.code in 400..499 || json?.optInt("Status", 0) in 400..499) {
                            return@withContext SourceResult.Error(SourceException.LoginError(
                                SourceException.LoginFailureKind.CREDENTIALS, tr("轻书架登录失败：") + msg))
                        }
                        last = SourceException.NetworkError("轻书架返回 HTTP ${resp.code}")
                    }
                } catch (e: SourceException.LoginError) { return@withContext SourceResult.Error(e) }
                catch (e: Exception) { last = e }
            }
            SourceResult.Error(SourceException.LoginError(
                SourceException.LoginFailureKind.NETWORK, last?.message ?: tr("轻书架无法连接")))
        } catch (e: Exception) {
            SourceResult.Error(SourceException.LoginError(
                SourceException.LoginFailureKind.NETWORK, e.message ?: tr("轻书架登录异常"), e))
        }
    }

    /** 用 refresh token 换取新的 access token；成功返回 true。 */
    private fun tryRefresh(): Boolean {
        val rt = refreshToken()
        if (rt.isBlank()) return false
        for (base in bases) {
            val ok = runCatching {
                val body = JSONObject().put("token", rt).toString().toRequestBody("application/json".toMediaType())
                val req = Request.Builder().url("$base/api/user/refresh_token")
                    .header("Accept", "application/json").header("x-id", visitorId()).header("User-Agent", UA)
                    .post(body).build()
                http.newCall(req).execute().use { resp ->
                    val json = runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()
                    if (resp.code == 200 && json?.optBoolean("Success") == true) {
                        val t = json.optString("Response")
                        if (t.isNotBlank()) {
                            prefs.edit().putString("token", t).apply()
                            activeBase = base
                            true
                        } else false
                    } else false
                }
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    private fun visitorId(): String {
        prefs.getString("xid", null)?.let { return it }
        val id = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("xid", id).apply()
        return id
    }

    // ── SignalR (MessagePack) 调用 ──────────────────────────────────────────

    private fun unauthorizedError(message: String): Boolean {
        val m = message.lowercase()
        return m.contains("unauthorized") || m.contains("401") || m.contains("not authenticated")
    }

    /** 调用 hub 方法并解包 MessageModel 信封，返回 Response 载荷（JSONObject / JSONArray / 基础类型）。 */
    @Suppress("UNCHECKED_CAST")
    private suspend fun hubInvoke(method: String, params: JSONObject): SourceResult<Any?> {
        var result = hubInvokeOnce(method, params)
        if (result is SourceResult.Error && unauthorizedError(result.exception.message.orEmpty()) && tryRefresh()) {
            result = hubInvokeOnce(method, params)
        }
        return result
    }

    private suspend fun hubInvokeOnce(method: String, params: JSONObject): SourceResult<Any?> {
        // negotiate：按可用性尝试各接入点，必须携带 Bearer 鉴权（否则 SignalR 视为匿名连接）。
        var lastError: SourceException? = null
        var base: String? = null
        var connToken: String? = null
        val ordered = listOf(activeBase) + bases.filter { it != activeBase }
        for (candidate in ordered) {
            try {
                val negReq = Request.Builder().url("$candidate/hub/api/negotiate?negotiateVersion=1")
                    .post("{}".toRequestBody("application/json".toMediaType()))
                    .header("Authorization", "Bearer ${token()}")
                    .header("Accept", "application/json")
                    .header("x-id", visitorId()).header("User-Agent", UA).build()
                val neg: JSONObject = try {
                    http.newCall(negReq).execute().use { r ->
                        if (r.code == 401 || r.code == 403) throw SourceException.NetworkError("轻书架鉴权失败（HTTP ${r.code}）")
                        if (!r.isSuccessful) throw SourceException.NetworkError("轻书架 negotiate HTTP ${r.code}")
                        JSONObject(r.body?.string().orEmpty())
                    }
                } catch (e: SourceException) {
                    lastError = e
                    continue
                } catch (e: Exception) {
                    lastError = SourceException.NetworkError(e.message ?: "轻书架连接失败", e)
                    continue
                }
                val ct = neg.optString("connectionToken")
                if (ct.isBlank()) {
                    lastError = SourceException.NetworkError(neg.optString("error").ifBlank { "轻书架 negotiate 未返回 connectionToken" })
                    continue
                }
                base = candidate
                connToken = ct
                break
            } catch (e: SourceException) {
                lastError = e
            } catch (e: Exception) {
                lastError = SourceException.NetworkError(e.message ?: "轻书架连接失败", e)
            }
        }
        val useBase = base
        val useToken = connToken
        if (useBase == null || useToken == null) {
            return SourceResult.Error(lastError ?: SourceException.NetworkError("轻书架无法连接"))
        }
        activeBase = useBase
        val outcome = withTimeoutOrNull(22_000L) { invokeOnSocket(useBase, useToken, method, params) }
        return outcome ?: SourceResult.Error(SourceException.NetworkError("轻书架请求超时"))
    }

    private suspend fun invokeOnSocket(
        base: String,
        connToken: String,
        method: String,
        params: JSONObject,
    ): SourceResult<Any?> = suspendCancellableCoroutine { cont ->
        var settled = false
        fun finish(r: SourceResult<Any?>) {
            if (!settled) {
                settled = true
                if (cont.isActive) cont.resume(r)
            }
        }
        val wsUrl = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") +
            "/hub/api?id=" + java.net.URLEncoder.encode(connToken, "UTF-8") +
            "&access_token=" + java.net.URLEncoder.encode(token(), "UTF-8")
        val invId = "1"
        var handshakeDone = false
        var buffer = ByteArray(0)
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("{\"protocol\":\"messagepack\",\"version\":1}\u001e")
                val payload = encodeFrame(invId, method, params)
                webSocket.send(okio.ByteString.of(*payload))
            }

            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                buffer += bytes.toByteArray()
                if (!handshakeDone) {
                    val sep = buffer.indexOf(0x1e.toByte())
                    if (sep < 0) {
                        if (buffer.size > 4096) finish(SourceResult.Error(SourceException.NetworkError("轻书架握手异常")))
                        return
                    }
                    handshakeDone = true
                    buffer = if (sep + 1 <= buffer.size) buffer.copyOfRange(sep + 1, buffer.size) else ByteArray(0)
                }
                var pos = 0
                while (pos < buffer.size) {
                    val vh = readVarint(buffer, pos) ?: break
                    val (len, consumed) = vh
                    if (len <= 0 || pos + consumed + len > buffer.size) break
                    val payload = buffer.copyOfRange(pos + consumed, pos + consumed + len)
                    pos += consumed + len
                    val msg = runCatching { MsgPack.decode(payload) as? List<*> }.getOrNull() ?: continue
                    val type = (msg.getOrNull(0) as? Number)?.toInt() ?: continue
                    if (type == 6 || type == 7) continue // ping / close
                    if (type == 3 && msg.getOrNull(2)?.toString() == invId) {
                        val kind = (msg.getOrNull(3) as? Number)?.toInt() ?: 1
                        if (kind == 1) {
                            val err = msg.getOrNull(4) as? String ?: "调用失败"
                            finish(SourceResult.Error(SourceException.NetworkError(tr("轻书架：") + err)))
                        } else {
                            finish(unwrapEnvelope(msg.getOrNull(4)))
                        }
                        runCatching { webSocket.close(1000, null) }
                        return
                    }
                }
                buffer = if (pos < buffer.size) buffer.copyOfRange(pos, buffer.size) else ByteArray(0)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                finish(SourceResult.Error(SourceException.NetworkError(t.message ?: "轻书架连接失败", t)))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                finish(SourceResult.Error(SourceException.NetworkError("轻书架连接已关闭")))
            }
        }
        val request = Request.Builder().url(wsUrl)
            .header("Authorization", "Bearer ${token()}")
            .header("User-Agent", UA).build()
        val ws = http.newWebSocket(request, listener)
        cont.invokeOnCancellation { runCatching { ws.cancel() } }
    }

    /** 解包 { Success, Response, Status, Msg }；Response 可能是对象、数组、JSON 字符串或 gzip 字节。 */
    private fun unwrapEnvelope(raw: Any?): SourceResult<Any?> {
        val root = raw as? Map<*, *>
            ?: return SourceResult.Success(convert(raw))
        // 某些方法直接返回数组/标量，而不是信封。
        if (!root.containsKey("Success") && !root.containsKey("Response")) return SourceResult.Success(convert(root))
        val success = when (val s = root["Success"]) {
            null -> true
            is Boolean -> s
            is Number -> s.toInt() != 0
            else -> s.toString().equals("true", ignoreCase = true)
        }
        if (!success) {
            val msg = root["Msg"]?.toString().orEmpty().ifBlank { tr("轻书架返回失败") }
            return SourceResult.Error(SourceException.ParseError(msg))
        }
        return SourceResult.Success(convert(root["Response"]))
    }

    private fun convert(v: Any?): Any? = when (v) {
        null -> null
        is Map<*, *> -> JSONObject().also { o -> v.forEach { (k, value) -> o.put(k.toString(), convert(value)) } }
        is List<*> -> JSONArray().also { a -> v.forEach { a.put(convert(it)) } }
        is ByteArray -> decodeBytes(v)
        is okio.ByteString -> decodeBytes(v.toByteArray())
        is String -> parseMaybeJson(v)
        else -> v
    }

    private fun decodeBytes(bytes: ByteArray): Any? {
        val raw = if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            runCatching { GZIPInputStream(bytes.inputStream()).use { it.readBytes() } }.getOrDefault(bytes)
        } else bytes
        return parseMaybeJson(String(raw, Charsets.UTF_8))
    }

    private fun parseMaybeJson(text: String): Any? {
        val t = text.trim()
        if (t.startsWith("{") || t.startsWith("[")) {
            runCatching { JSONObject(t) }.getOrNull()?.let { return it }
            runCatching { JSONArray(t) }.getOrNull()?.let { return it }
        }
        return text
    }

    private fun asObject(r: SourceResult<Any?>): JSONObject? = (r as? SourceResult.Success)?.data as? JSONObject
    private fun asArray(r: SourceResult<Any?>): JSONArray? = (r as? SourceResult.Success)?.data as? JSONArray

    // ── 搜索 / 发现 / 详情 ───────────────────────────────────────────────────

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = withContext(Dispatchers.IO) {
        if (!isLoggedIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
        val params = JSONObject()
            .put("Page", 1).put("Size", 24).put("KeyWords", keyword.trim())
            .put("IgnoreJapanese", true).put("IgnoreAI", true)
        when (val r = hubInvoke("GetBookList", params)) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val obj = r.data as? JSONObject
                if (obj == null) {
                    val arr = r.data as? JSONArray ?: JSONArray()
                    return@withContext SourceResult.Success(booksFromArray(arr))
                }
                val rows = obj.optJSONArray("Data") ?: obj.optJSONArray("data") ?: JSONArray()
                if (rows.length() == 0 && keyword.isNotBlank() && !obj.has("Data")) {
                    return@withContext SourceResult.Error(SourceException.ParseError(
                        tr("轻书架返回格式异常：") + obj.keys().asSequence().take(3).joinToString(",")))
                }
                SourceResult.Success(booksFromArray(rows))
            }
        }
    }

    private fun booksFromArray(rows: JSONArray): List<SearchBook> =
        (0 until rows.length()).mapNotNull { i -> bookFromList(rows.optJSONObject(i)) }

    private fun bookFromList(o: JSONObject?): SearchBook? {
        o ?: return null
        val id = o.optString("Id").ifBlank { o.optString("id") }
        if (id.isBlank() || id == "0") return null
        val title = o.optString("Title").ifBlank { o.optString("title") }
        if (title.isBlank()) return null
        val author = o.optString("Author").ifBlank { o.optString("author") }.let { if (it == "null") "" else it }
        return SearchBook(
            id = id,
            sourceId = this.id,
            title = title,
            author = author.ifBlank { o.optString("UserName").takeIf { it != "null" }.orEmpty() },
            cover = resolveCover(coverField(o)),
            format = "txt",
            language = "中文",
        )
    }

    private fun coverField(o: JSONObject?): String {
        o ?: return ""
        for (key in arrayOf("Cover", "cover", "CoverUrl", "coverUrl", "ImageUrl", "imageUrl", "Image", "image")) {
            val v = o.optString(key)
            if (v.isNotBlank() && v != "null") return v
        }
        return ""
    }

    private fun resolveCover(raw: String): String? {
        val s = raw.trim().replace("&amp;", "&")
        if (s.isBlank() || s == "null" || s == "undefined") return null
        val url = when {
            // 协议相对地址（//p.lightnovel.life/...）必须补全为 https，不能拼到主站域名下。
            s.startsWith("//") -> "https:$s"
            s.startsWith("https://") -> s
            s.startsWith("http://") -> "https://" + s.removePrefix("http://")
            s.startsWith("/") -> "https://p.lightnovel.life$s"
            else -> "https://p.lightnovel.life/$s"
        }
        return url
    }

    override suspend fun getCoverHeaders(url: String): Map<String, String> = mapOf(
        "Referer" to "https://www.lightnovel.love/",
        "Accept" to "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
    )

    override suspend fun getShareUrl(bookId: String): String? =
        if (bookId.matches(Regex("[0-9]{1,12}"))) "https://www.lightnovel.love/novel/$bookId" else null

    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> = withContext(Dispatchers.IO) {
        val categories = ArrayList<DiscoverNativeCategory>()
        if (isLoggedIn()) {
            val r = hubInvoke("GetBookCategories", JSONObject().put("Type", "Novel"))
            asArray(r)?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    val cid = c.optInt("Id", -1)
                    val label = c.optString("Name").trim()
                    if (cid <= 0 || label.isBlank()) continue
                    categories += DiscoverNativeCategory("ln:cat:$cid", label, "分类")
                }
            }
        }
        SourceResult.Success(
            DiscoverCatalog(
                feeds = listOf(
                    DiscoverFeed("ln:latest", tr("最近更新"), "updates"),
                    DiscoverFeed("ln:new", tr("最新上架"), "updates"),
                    DiscoverFeed("ln:hot", tr("人气排行"), "ranking"),
                ),
                categories = categories.distinctBy { it.id },
                dynamicCategories = categories.isEmpty(),
                declared = true,
                capabilities = mapOf(
                    "updates" to listOf("最新"),
                    "ranking" to listOf("热门"),
                ),
            )
        )
    }

    override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> = withContext(Dispatchers.IO) {
        if (!isLoggedIn()) return@withContext SourceResult.Success(
            DiscoverPage(supported = false, notice = tr("轻书架需要登录后浏览：请到书源管理登录轻书架账号")))
        val supportedDims = setOf(DiscoverDimension.UPDATES, DiscoverDimension.RANKING)
        if (query.dimension !in supportedDims) {
            return@withContext SourceResult.Success(DiscoverPage(supported = false, notice = tr("轻书架未提供此维度数据")))
        }
        val order = when (query.feedId) {
            "ln:new" -> "new"
            "ln:hot" -> "view"
            "ln:latest" -> "latest"
            else -> if (query.dimension == DiscoverDimension.RANKING) "view" else "latest"
        }
        val categoryRaw = query.categoryIds.firstOrNull() ?: query.categoryId
        // 非法分类不回退成未过滤列表。
        val categoryId: Int? = categoryRaw?.let { raw ->
            if (raw.startsWith("ln:cat:")) raw.removePrefix("ln:cat:").toIntOrNull() else raw.toIntOrNull()
        }
        if (categoryRaw != null && categoryId == null) {
            return@withContext SourceResult.Success(DiscoverPage(supported = false, notice = tr("轻书架分类不存在")))
        }
        val page = query.page.coerceAtLeast(1)
        val params = JSONObject()
            .put("Page", page).put("Size", 24).put("Order", order)
            .put("IgnoreJapanese", true).put("IgnoreAI", true)
        if (categoryId != null) params.put("CategoryId", categoryId)
        when (val r = hubInvoke("GetBookList", params)) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val obj = r.data as? JSONObject
                val rows = obj?.optJSONArray("Data") ?: (r.data as? JSONArray) ?: JSONArray()
                val totalPages = obj?.optInt("TotalPages", 0) ?: 0
                val originLabel = when (query.feedId) {
                    "ln:new" -> tr("最新上架")
                    "ln:hot" -> tr("人气排行")
                    "ln:latest" -> tr("最近更新")
                    else -> if (query.dimension == DiscoverDimension.RANKING) tr("人气排行") else tr("最近更新")
                }
                val entries = (0 until rows.length()).mapNotNull { i ->
                    val book = bookFromList(rows.optJSONObject(i)) ?: return@mapNotNull null
                    val raw = rows.optJSONObject(i)
                    DiscoverEntry(
                        book = book,
                        updatedAt = DiscoverEngine.parseDate(raw?.optString("LastUpdatedAt")),
                        rank = if (order == "view") query.offset + i + 1 else null,
                        nativeOrder = query.offset + i,
                        origin = originLabel,
                        subtitle = raw?.optJSONObject("Category")?.optString("Name")?.takeIf { it.isNotBlank() },
                        native = true,
                    )
                }
                val hasMore = if (totalPages > 0) page < totalPages else rows.length() >= 24
                SourceResult.Success(DiscoverPage(entries = entries, hasMore = hasMore, native = true))
            }
        }
    }

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> = withContext(Dispatchers.IO) {
        if (!isLoggedIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
        when (val r = hubInvoke("GetBookInfo", JSONObject().put("Id", bookId.toLongOrNull() ?: 0L))) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val root = r.data as? JSONObject
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("轻书架返回格式异常")))
                val book = root.optJSONObject("Book") ?: root
                val title = book.optString("Title").ifBlank { book.optString("title") }
                if (title.isBlank()) return@withContext SourceResult.Error(SourceException.BookNotFound)
                val intro = Jsoup.parse(book.optString("Introduction")).text()
                val chapters = book.optJSONArray("Chapters")
                SourceResult.Success(
                    SearchBook(
                        id = book.optString("Id").ifBlank { bookId },
                        sourceId = this@LightNovelShelfSource.id,
                        title = title,
                        author = book.optString("Author").let { if (it == "null") "" else it },
                        cover = resolveCover(coverField(book)),
                        description = intro,
                        format = "txt",
                        language = "中文",
                        novelInfo = NovelInfo(
                            synopsis = intro.ifBlank { null },
                            status = null,
                            category = root.optString("SeriesTitle").takeIf { it.isNotBlank() },
                            latestChapter = book.optString("LastUpdatedChapter").takeIf { it.isNotBlank() },
                            updatedAt = book.optString("LastUpdatedAt").takeIf { it.isNotBlank() && it != "null" },
                            chapterCount = chapters?.length()?.takeIf { it > 0 },
                            notice = tr("轻书架在线阅读需要登录账号；部分章节可能受站点权限限制。"),
                        ),
                    )
                )
            }
        }
    }

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
        SourceResult.Error(SourceException.ParseError(tr("轻书架为在线阅读源，暂不支持整本下载")))

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = withContext(Dispatchers.IO) {
        if (!isLoggedIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
        when (val r = hubInvoke("GetBookInfo", JSONObject().put("Id", bookId.toLongOrNull() ?: 0L))) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val root = r.data as? JSONObject
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("轻书架返回格式异常")))
                val book = root.optJSONObject("Book") ?: root
                val arr = book.optJSONArray("Chapters") ?: JSONArray()
                val list = (0 until arr.length()).mapNotNull { i ->
                    val c = arr.optJSONObject(i) ?: return@mapNotNull null
                    val cid = c.optString("Id")
                    val sort = c.optInt("SortNum", i + 1)
                    val title = c.optString("Title").ifBlank { tr("第 ${i + 1} 章") }
                    ComicChapter(
                        id = "$bookId|$sort|$cid",
                        title = title,
                        order = sort.toFloat(),
                    )
                }
                if (list.isEmpty()) SourceResult.Error(SourceException.ParseError(tr("轻书架未返回章节")))
                else SourceResult.Success(list.sortedBy { it.order })
            }
        }
    }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        SourceResult.Error(SourceException.ParseError(tr("轻书架是文字书源，不提供图片章节")))

    override suspend fun getChapterText(chapterId: String): SourceResult<String> = getChapterContent(chapterId).map { it.text }

    override suspend fun getChapterContent(chapterId: String): SourceResult<NovelChapterContent> = withContext(Dispatchers.IO) {
        if (!isLoggedIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
        val parts = chapterId.split("|")
        if (parts.size < 2) return@withContext SourceResult.Error(SourceException.ParseError(tr("无效的轻书架章节")))
        val bid = parts[0].toLongOrNull() ?: 0L
        val sort = parts[1].toIntOrNull() ?: 0
        when (val r = hubInvoke("GetNovelContent", JSONObject().put("Bid", bid).put("SortNum", sort))) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val root = r.data as? JSONObject
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("轻书架返回格式异常")))
                val chapter = root.optJSONObject("Chapter") ?: root
                val html = chapter.optString("Content")
                if (html.isBlank()) return@withContext SourceResult.Error(SourceException.ParseError(tr("轻书架章节内容为空")))
                val headers = getCoverHeaders("")
                val blocks = htmlToBlocks(html, headers)
                if (blocks.isEmpty()) return@withContext SourceResult.Error(SourceException.ParseError(tr("轻书架章节内容为空")))
                val title = chapter.optString("Title").takeIf { it.isNotBlank() }
                val all = if (title != null) listOf(NovelChapterBlock(text = title, isHeading = true)) + blocks else blocks
                val body = all.joinToString("\n\n") { block -> block.imageUrl?.let { "[插图] $it" } ?: block.text }
                SourceResult.Success(NovelChapterContent(text = body, blocks = all))
            }
        }
    }

    /** 将章节 HTML 按原顺序拆成文本块与插画块（`<img>` 的相对地址按书源图片规则补全）。 */
    private fun htmlToBlocks(html: String, headers: Map<String, String>): List<NovelChapterBlock> {
        val doc = Jsoup.parse(html)
        doc.select("script,style,noscript").remove()
        val blocks = ArrayList<NovelChapterBlock>()
        val buffer = StringBuilder()
        fun flush() {
            if (buffer.isEmpty()) return
            val raw = buffer.toString()
            buffer.setLength(0)
            raw.split(Regex("\\r?\\n")).forEach { line ->
                val t = SourceBodyNormalizer.normalizeBlock(line)
                if (t.isNotBlank()) blocks += NovelChapterBlock(text = t)
            }
        }
        fun walk(node: org.jsoup.nodes.Node) {
            when (node) {
                is org.jsoup.nodes.TextNode -> buffer.append(node.wholeText)
                is org.jsoup.nodes.Element -> when (node.normalName()) {
                    "script", "style", "noscript" -> Unit
                    "img" -> {
                        flush()
                        imageSrc(node)?.let { blocks += NovelChapterBlock(imageUrl = it, headers = headers) }
                    }
                    "br" -> buffer.append('\n')
                    "hr" -> flush()
                    "p", "div", "section", "article", "blockquote", "li", "ul", "ol",
                    "h1", "h2", "h3", "h4", "h5", "h6", "pre", "table", "tr", "figure", "figcaption" -> {
                        flush()
                        node.childNodes().forEach(::walk)
                        flush()
                    }
                    else -> node.childNodes().forEach(::walk)
                }
            }
        }
        doc.body()?.childNodes()?.forEach(::walk)
        flush()
        return blocks
    }

    private fun imageSrc(img: org.jsoup.nodes.Element): String? {
        for (key in arrayOf("src", "data-src", "data-original", "data-lazy-src", "data-url")) {
            val v = img.attr(key).trim()
            if (v.isNotBlank() && !v.startsWith("data:")) return resolveCover(v)
        }
        return null
    }

    // ── 作品评论（GetComments，需要登录账号） ────────────────────────────────

    suspend fun loadComments(bookId: String, page: Int): SourceResult<NovelCommentPage> = withContext(Dispatchers.IO) {
        if (!isLoggedIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
        val id = bookId.toLongOrNull()
            ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("无效的轻书架作品标识")))
        val p = page.coerceAtLeast(1)
        when (val r = hubInvoke("GetComments", JSONObject().put("Type", "Book").put("Id", id).put("Page", p))) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val root = r.data as? JSONObject
                    ?: return@withContext SourceResult.Success(NovelCommentPage(page = p, totalPages = p))
                SourceResult.Success(parseComments(root, p))
            }
        }
    }

    private fun parseComments(root: JSONObject, page: Int): NovelCommentPage {
        val users = root.optJSONObject("Users") ?: JSONObject()
        val commentaries = root.optJSONObject("Commentaries") ?: JSONObject()
        fun commentary(id: String): JSONObject? = if (id.isBlank()) null else commentaries.optJSONObject(id)
        fun userOf(c: JSONObject?): JSONObject? {
            val uid = c?.optString("UserId").orEmpty()
            return if (uid.isBlank()) null else users.optJSONObject(uid)
        }
        fun nameOf(c: JSONObject?): String =
            userOf(c)?.optString("UserName")?.takeIf { it.isNotBlank() && it != "null" } ?: tr("匿名用户")
        fun avatarOf(c: JSONObject?): String? {
            val raw = userOf(c)?.optString("Avatar").orEmpty().trim()
            return when {
                raw.isBlank() || raw == "null" -> null
                raw.startsWith("//") -> "https:$raw"
                raw.startsWith("https://") -> raw
                raw.startsWith("http://") -> "https://" + raw.removePrefix("http://")
                raw.startsWith("/") -> "https://p.lightnovel.life$raw"
                else -> "https://p.lightnovel.life/$raw"
            }
        }
        fun clean(raw: String): String = Jsoup.parse(raw).text().trim()
        fun replyOf(id: String): NovelCommentReply? {
            val c = commentary(id) ?: return null
            val content = clean(c.optString("Content"))
            if (content.isBlank()) return null
            val replyId = c.optString("ReplyId")
            val replyTo = if (replyId.isNotBlank() && replyId != "0" && replyId != "null") {
                commentary(replyId)?.let { nameOf(it) }
            } else null
            return NovelCommentReply(
                id = id, author = nameOf(c), content = content, replyTo = replyTo,
                time = formatNovelCommentTime(c.optString("CreatedAt")), avatar = avatarOf(c),
            )
        }
        val rows = root.optJSONArray("Data") ?: JSONArray()
        val items = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = row.opt("Id")?.toString().orEmpty()
            val c = commentary(id) ?: return@mapNotNull null
            val content = clean(c.optString("Content"))
            if (content.isBlank()) return@mapNotNull null
            val replyIds = row.optJSONArray("Reply")
            val replies = if (replyIds == null) emptyList() else (0 until replyIds.length()).mapNotNull { j ->
                replyOf(replyIds.opt(j)?.toString().orEmpty())
            }
            NovelComment(
                id = id, author = nameOf(c), content = content,
                time = formatNovelCommentTime(c.optString("CreatedAt")), avatar = avatarOf(c),
                replyCount = replies.size, replies = replies, repliesLoaded = true,
            )
        }
        val current = root.optInt("Page", page).takeIf { it > 0 } ?: page
        val totalPages = root.optInt("TotalPages", current).coerceAtLeast(current)
        return NovelCommentPage(
            page = current, totalPages = totalPages, total = items.size,
            items = items, canLoadMore = current < totalPages,
        )
    }

    // ── 编码辅助 ────────────────────────────────────────────────────────────

    private fun encodeFrame(invId: String, method: String, params: JSONObject): ByteArray {
        val payload = MsgPack.encode(
            listOf(
                1,
                emptyMap<String, Any?>(),
                invId,
                method,
                listOf(jsonToAny(params), mapOf("UseGzip" to false)),
            )
        )
        val out = ByteArrayOutputStream()
        writeVarint(out, payload.size)
        out.write(payload)
        return out.toByteArray()
    }

    private fun jsonToAny(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONObject -> v.keys().asSequence().associateWith { jsonToAny(v.opt(it)) }
        is JSONArray -> (0 until v.length()).map { jsonToAny(v.opt(it)) }
        else -> v
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while (true) {
            if (v and 0x7f.inv() == 0) { out.write(v); return }
            out.write((v and 0x7f) or 0x80)
            v = v ushr 7
        }
    }

    private fun readVarint(data: ByteArray, start: Int): Pair<Int, Int>? {
        var result = 0; var shift = 0; var pos = start
        while (pos < data.size) {
            val b = data[pos++].toInt() and 0xff
            result = result or ((b and 0x7f) shl shift)
            if (b and 0x80 == 0) return result to (pos - start)
            shift += 7
            if (shift > 28) return null
        }
        return null
    }

    private companion object {
        const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 SakiReader/1.4"
    }
}

/** 轻量 MessagePack 编解码（SignalR MessagePack 协议所需子集）。 */
internal object MsgPack {
    fun encode(v: Any?): ByteArray {
        val out = ByteArrayOutputStream()
        encodeInto(out, v)
        return out.toByteArray()
    }

    private fun encodeInto(out: ByteArrayOutputStream, v: Any?) {
        when (v) {
            null -> out.write(0xc0)
            is Boolean -> out.write(if (v) 0xc3 else 0xc2)
            is Int -> when {
                v in 0..127 -> out.write(v)
                v in -32..-1 -> out.write(v and 0xff)
                v in 0..255 -> { out.write(0xcc); out.write(v) }
                v in 0..65535 -> { out.write(0xcd); out.write((v shr 8) and 255); out.write(v and 255) }
                else -> { out.write(0xce); for (i in 3 downTo 0) out.write((v ushr (8 * i)) and 255) }
            }
            is Long -> { out.write(0xd3); for (i in 7 downTo 0) out.write(((v ushr (8 * i)) and 255).toInt()) }
            is Float -> { out.write(0xca); val bits = java.lang.Float.floatToIntBits(v); for (i in 3 downTo 0) out.write((bits ushr (8 * i)) and 255) }
            is Double -> { out.write(0xcb); val bits = java.lang.Double.doubleToLongBits(v); for (i in 7 downTo 0) out.write(((bits ushr (8 * i)) and 255).toInt()) }
            is String -> {
                val bytes = v.toByteArray(Charsets.UTF_8)
                when {
                    bytes.size < 32 -> out.write(0xa0 or bytes.size)
                    bytes.size < 256 -> { out.write(0xd9); out.write(bytes.size) }
                    bytes.size < 65536 -> { out.write(0xda); out.write((bytes.size shr 8) and 255); out.write(bytes.size and 255) }
                    else -> { out.write(0xdb); for (i in 3 downTo 0) out.write((bytes.size ushr (8 * i)) and 255) }
                }
                out.write(bytes)
            }
            is ByteArray -> {
                if (v.size < 256) { out.write(0xc4); out.write(v.size) }
                else { out.write(0xc5); out.write((v.size shr 8) and 255); out.write(v.size and 255) }
                out.write(v)
            }
            is List<*> -> {
                val n = v.size
                when {
                    n < 16 -> out.write(0x90 or n)
                    n < 65536 -> { out.write(0xdc); out.write((n shr 8) and 255); out.write(n and 255) }
                    else -> { out.write(0xdd); for (i in 3 downTo 0) out.write((n ushr (8 * i)) and 255) }
                }
                v.forEach { encodeInto(out, it) }
            }
            is Map<*, *> -> {
                val n = v.size
                when {
                    n < 16 -> out.write(0x80 or n)
                    n < 65536 -> { out.write(0xde); out.write((n shr 8) and 255); out.write(n and 255) }
                    else -> { out.write(0xdf); for (i in 3 downTo 0) out.write((n ushr (8 * i)) and 255) }
                }
                v.forEach { (k, value) -> encodeInto(out, k.toString()); encodeInto(out, value) }
            }
            else -> encodeInto(out, v.toString())
        }
    }

    fun decode(buf: ByteArray): Any? {
        val pos = intArrayOf(0)
        return read(buf, pos)
    }

    private fun u8(b: ByteArray, p: Int) = b[p].toInt() and 0xff

    private fun read(b: ByteArray, pos: IntArray): Any? {
        val t = u8(b, pos[0]++).toInt()
        return when {
            t < 0x80 -> t
            t >= 0xe0 -> t - 256
            t and 0xf0 == 0x80 -> readMap(b, pos, t and 0x0f)
            t and 0xf0 == 0x90 -> readArray(b, pos, t and 0x0f)
            t and 0xf0 == 0xa0 -> readStr(b, pos, t and 0x0f)
            t == 0xc0 -> null
            t == 0xc2 -> false
            t == 0xc3 -> true
            t == 0xc4 -> readBin(b, pos, u8(b, pos[0]++))
            t == 0xc5 -> { val n = (u8(b, pos[0]) shl 8) or u8(b, pos[0] + 1); pos[0] += 2; readBin(b, pos, n) }
            t == 0xc6 -> { val n = (u8(b, pos[0]) shl 24) or (u8(b, pos[0] + 1) shl 16) or (u8(b, pos[0] + 2) shl 8) or u8(b, pos[0] + 3); pos[0] += 4; readBin(b, pos, n) }
            t == 0xca -> { val v = java.lang.Float.intBitsToFloat(((u8(b, pos[0]) shl 24) or (u8(b, pos[0] + 1) shl 16) or (u8(b, pos[0] + 2) shl 8) or u8(b, pos[0] + 3))); pos[0] += 4; v.toDouble() }
            t == 0xcb -> { var v = 0L; for (i in 0 until 8) v = (v shl 8) or u8(b, pos[0] + i).toLong(); pos[0] += 8; java.lang.Double.longBitsToDouble(v) }
            t == 0xcc -> u8(b, pos[0]++).toLong()
            t == 0xcd -> { val v = (u8(b, pos[0]) shl 8) or u8(b, pos[0] + 1); pos[0] += 2; v.toLong() }
            t == 0xce -> { val v = (u8(b, pos[0]) shl 24) or (u8(b, pos[0] + 1) shl 16) or (u8(b, pos[0] + 2) shl 8) or u8(b, pos[0] + 3); pos[0] += 4; v.toLong() }
            t == 0xcf -> { var v = 0L; for (i in 0 until 8) v = (v shl 8) or u8(b, pos[0] + i).toLong(); pos[0] += 8; v }
            t == 0xd0 -> b[pos[0]++].toInt().toLong()
            t == 0xd1 -> { val v = ((u8(b, pos[0]) shl 8) or u8(b, pos[0] + 1)).toShort(); pos[0] += 2; v.toLong() }
            t == 0xd2 -> { val v = (u8(b, pos[0]) shl 24) or (u8(b, pos[0] + 1) shl 16) or (u8(b, pos[0] + 2) shl 8) or u8(b, pos[0] + 3); pos[0] += 4; v.toLong() }
            t == 0xd3 -> { var v = 0L; for (i in 0 until 8) v = (v shl 8) or u8(b, pos[0] + i).toLong(); pos[0] += 8; v }
            t == 0xd4 -> { pos[0] += 1; readBin(b, pos, 1) }
            t == 0xd5 -> { pos[0] += 1; readBin(b, pos, 2) }
            t == 0xd6 -> { pos[0] += 1; readBin(b, pos, 4) }
            t == 0xd7 -> { pos[0] += 1; readBin(b, pos, 8) }
            t == 0xd8 -> { pos[0] += 1; readBin(b, pos, 16) }
            t == 0xd9 -> readStr(b, pos, u8(b, pos[0]++))
            t == 0xda -> { val n = (u8(b, pos[0]) shl 8) or u8(b, pos[0] + 1); pos[0] += 2; readStr(b, pos, n) }
            t == 0xdb -> { val n = (u8(b, pos[0]) shl 24) or (u8(b, pos[0] + 1) shl 16) or (u8(b, pos[0] + 2) shl 8) or u8(b, pos[0] + 3); pos[0] += 4; readStr(b, pos, n) }
            t == 0xdc -> { val n = (u8(b, pos[0]) shl 8) or u8(b, pos[0] + 1); pos[0] += 2; readArray(b, pos, n) }
            t == 0xdd -> { val n = (u8(b, pos[0]) shl 24) or (u8(b, pos[0] + 1) shl 16) or (u8(b, pos[0] + 2) shl 8) or u8(b, pos[0] + 3); pos[0] += 4; readArray(b, pos, n) }
            t == 0xde -> { val n = (u8(b, pos[0]) shl 8) or u8(b, pos[0] + 1); pos[0] += 2; readMap(b, pos, n) }
            t == 0xdf -> { val n = (u8(b, pos[0]) shl 24) or (u8(b, pos[0] + 1) shl 16) or (u8(b, pos[0] + 2) shl 8) or u8(b, pos[0] + 3); pos[0] += 4; readMap(b, pos, n) }
            else -> null
        }
    }

    private fun readMap(b: ByteArray, pos: IntArray, n: Int): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        repeat(n) {
            val k = read(b, pos)
            m[k?.toString() ?: ""] = read(b, pos)
        }
        return m
    }

    private fun readArray(b: ByteArray, pos: IntArray, n: Int): List<Any?> {
        val list = ArrayList<Any?>(n)
        repeat(n) { list.add(read(b, pos)) }
        return list
    }

    private fun readStr(b: ByteArray, pos: IntArray, n: Int): String {
        val s = String(b, pos[0], n, Charsets.UTF_8)
        pos[0] += n
        return s
    }

    private fun readBin(b: ByteArray, pos: IntArray, n: Int): ByteArray {
        val out = b.copyOfRange(pos[0], pos[0] + n)
        pos[0] += n
        return out
    }
}
