package com.example.source.impl

import android.content.Context
import com.example.i18n.tr
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DetailLink
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.NovelChapterContent
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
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
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.min

/**
 * Saki Reader：轻书架（lightnovel.love）原生书源。
 *
 * 站点后端为 ASP.NET Core SignalR（MessagePack 协议），浏览与阅读均需登录账号。
 * 流程：HTTP 登录换取 JWT → negotiate → WebSocket 连接 /hub/api?access_token=JWT →
 * 发送 MessagePack 调用（GetBookList / GetBookInfo / GetNovelContent）。
 */
class LightNovelShelfSource(
    context: Context,
    private val client: OkHttpClient? = null,
) : ComicSource {

    override val id: String = "lightnovel"
    override val name: String = "轻书架"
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
        client ?: OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()
    }

    private val bases = listOf("https://api.lightnovel.life", "https://cf-api.lightnovel.life")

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
                            return@withContext SourceResult.Success(true)
                        }
                        val msg = json?.optString("Msg").orEmpty().ifBlank { "HTTP ${resp.code}" }
                        if (resp.code in 400..499) {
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

    /** 若 access token 失效则用 refresh token 换新。 */
    private fun tryRefresh(base: String): Boolean {
        val rt = refreshToken()
        if (rt.isBlank()) return false
        return runCatching {
            val body = JSONObject().put("token", rt).toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("$base/api/user/refresh_token")
                .header("Accept", "application/json").header("x-id", visitorId()).header("User-Agent", UA)
                .post(body).build()
            http.newCall(req).execute().use { resp ->
                val json = runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()
                if (resp.code == 200 && json?.optBoolean("Success") == true) {
                    val t = json.optString("Response")
                    if (t.isNotBlank()) { prefs.edit().putString("token", t).apply(); true } else false
                } else false
            }
        }.getOrDefault(false)
    }

    private fun visitorId(): String {
        prefs.getString("xid", null)?.let { return it }
        val id = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("xid", id).apply()
        return id
    }

    // ── SignalR (MessagePack) 调用 ──────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    private suspend fun call(method: String, params: JSONObject): SourceResult<JSONObject> =
        hubInvokeRaw(method, params) as SourceResult<JSONObject>

    private suspend fun hubInvokeRaw(method: String, params: JSONObject): Any = suspendCancellableCoroutine { cont ->
        var settled = false
        fun finish(r: Any) { if (!settled) { settled = true; if (cont.isActive) cont.resume(r) } }
        val base = bases[0]
        val negReq = Request.Builder().url("$base/hub/api/negotiate?negotiateVersion=1")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .header("x-id", visitorId()).header("User-Agent", UA).build()
        val neg = runCatching {
            http.newCall(negReq).execute().use { r ->
                if (!r.isSuccessful) throw SourceException.NetworkError("轻书架 negotiate HTTP ${r.code}")
                JSONObject(r.body?.string().orEmpty())
            }
        }.getOrElse { e -> finish(SourceResult.Error(SourceException.NetworkError(e.message ?: "轻书架连接失败", e))); return@suspendCancellableCoroutine }
        val connToken = neg.optString("connectionToken")
        val wsUrl = base.replaceFirst("https://", "wss://") + "/hub/api?id=" +
            java.net.URLEncoder.encode(connToken, "UTF-8") + "&access_token=" +
            java.net.URLEncoder.encode(token(), "UTF-8")
        val invId = "1"
        val pending = ByteArrayOutputStream()
        var handshakeDone = false
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("{\"protocol\":\"messagepack\",\"version\":1}\u001e")
                webSocket.send(okio.ByteString.of(*encodeInvocation(invId, method, params)))
            }
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                pending.write(bytes.toByteArray())
                var data = pending.toByteArray()
                if (!handshakeDone) {
                    val sep = data.indexOf(0x1e.toByte())
                    if (sep < 0) return
                    handshakeDone = true
                    data = data.copyOfRange(sep + 1, data.size)
                }
                var pos = 0
                while (pos < data.size) {
                    val vh = readVarint(data, pos) ?: break
                    val (len, consumed) = vh
                    if (len <= 0 || pos + consumed + len > data.size) break
                    val payload = data.copyOfRange(pos + consumed, pos + consumed + len)
                    pos += consumed + len
                    val msg = runCatching { MsgPack.decode(payload) as? List<*> }.getOrNull() ?: continue
                    val type = (msg.getOrNull(0) as? Number)?.toInt() ?: continue
                    if (type == 3 && msg.getOrNull(2) == invId) {
                        val kind = (msg.getOrNull(3) as? Number)?.toInt() ?: 1
                        val result: Any = if (kind == 1) {
                            SourceResult.Error(SourceException.NetworkError(tr("轻书架：") + ((msg.getOrNull(4) as? String) ?: "调用失败")))
                        } else {
                            val j = toJson(msg.getOrNull(4))
                            val env = j.optJSONObject("Response")
                            if (j.has("Success") && !j.optBoolean("Success", true)) {
                                SourceResult.Error(SourceException.ParseError(j.optString("Msg").ifBlank { tr("轻书架返回失败") }))
                            } else SourceResult.Success(env ?: j)
                        }
                        finish(result)
                        runCatching { webSocket.close(1000, null) }
                    }
                }
                pending.reset()
                if (pos < data.size) pending.write(data, pos, data.size - pos)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                finish(SourceResult.Error(SourceException.NetworkError(t.message ?: "轻书架连接失败", t)))
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                finish(SourceResult.Error(SourceException.NetworkError("轻书架连接已关闭")))
            }
        }
        val ws = http.newWebSocket(Request.Builder().url(wsUrl).header("User-Agent", UA).build(), listener)
        cont.invokeOnCancellation { runCatching { ws.cancel() } }
    }

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = withContext(Dispatchers.IO) {
        if (!isLoggedIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
        val params = JSONObject().put("Page", 1).put("Size", 24).put("Order", "view").put("KeyWords", keyword)
        when (val r = call("GetBookList", params)) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val rows = r.data.optJSONArray("Data") ?: r.data.optJSONArray("data") ?: JSONArray()
                val list = (0 until rows.length()).mapNotNull { i -> bookFromList(rows.optJSONObject(i)) }
                SourceResult.Success(list)
            }
        }
    }

    private fun bookFromList(o: JSONObject?): SearchBook? {
        o ?: return null
        val id = o.optString("Id").ifBlank { o.optString("id") }
        if (id.isBlank()) return null
        val title = o.optString("Title").ifBlank { o.optString("title") }
        return SearchBook(
            id = id,
            sourceId = this.id,
            title = title,
            author = o.optString("Author").ifBlank { o.optString("author") },
            cover = resolveCover(o.optString("Cover").ifBlank { o.optString("cover") }),
            format = "txt",
            language = "中文",
        )
    }

    private fun resolveCover(raw: String): String? {
        if (raw.isBlank()) return null
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        val path = if (raw.startsWith("/")) raw else "/$raw"
        return "https://www.lightnovel.love$path"
    }

    override suspend fun getCoverHeaders(url: String): Map<String, String> = mapOf("Referer" to "https://www.lightnovel.love/")

    override suspend fun getShareUrl(bookId: String): String? =
        if (bookId.matches(Regex("[0-9]{1,12}"))) "https://www.lightnovel.love/novel/$bookId" else null

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> = withContext(Dispatchers.IO) {
        if (!isLoggedIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
        when (val r = call("GetBookInfo", JSONObject().put("Id", bookId.toLongOrNull() ?: 0L))) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val book = r.data.optJSONObject("Book") ?: r.data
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
                        cover = resolveCover(book.optString("Cover")),
                        description = intro,
                        format = "txt",
                        language = "中文",
                        novelInfo = com.example.source.NovelInfo(
                            synopsis = intro.ifBlank { null },
                            status = null,
                            category = r.data.optString("SeriesTitle").takeIf { it.isNotBlank() },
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
        when (val r = call("GetBookInfo", JSONObject().put("Id", bookId.toLongOrNull() ?: 0L))) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val book = r.data.optJSONObject("Book") ?: r.data
                val arr = book.optJSONArray("Chapters") ?: JSONArray()
                val list = (0 until arr.length()).mapNotNull { i ->
                    val c = arr.optJSONObject(i) ?: return@mapNotNull null
                    val cid = c.optString("Id")
                    val sort = c.optString("SortNum").ifBlank { "$i" }
                    val title = c.optString("Title").ifBlank { tr("第 ${i + 1} 章") }
                    ComicChapter(
                        id = "$bookId|$sort|$cid",
                        title = title,
                        order = sort.toFloatOrNull() ?: i.toFloat(),
                    )
                }
                if (list.isEmpty()) SourceResult.Error(SourceException.ParseError(tr("轻书架未返回章节")))
                else SourceResult.Success(list)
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
        when (val r = call("GetNovelContent", JSONObject().put("Bid", bid).put("SortNum", sort))) {
            is SourceResult.Error -> r
            is SourceResult.Success -> {
                val chapter = r.data.optJSONObject("Chapter") ?: r.data
                val html = chapter.optString("Content")
                if (html.isBlank()) return@withContext SourceResult.Error(SourceException.ParseError(tr("轻书架章节内容为空")))
                val doc = Jsoup.parse(html)
                doc.select("script,style").remove()
                val text = doc.body().wholeText().lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
                val title = chapter.optString("Title").takeIf { it.isNotBlank() }
                val full = if (title != null) "$title\n\n$text" else text
                SourceResult.Success(NovelChapterContent(text = full))
            }
        }
    }

    // ── 编码辅助 ────────────────────────────────────────────────────────────

    private fun encodeInvocation(invId: String, method: String, params: JSONObject): ByteArray {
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

    private fun toJson(v: Any?): JSONObject = when (v) {
        is JSONObject -> v
        is Map<*, *> -> JSONObject().also { o -> v.forEach { (k, value) -> o.put(k.toString(), toJsonValue(value)) } }
        else -> JSONObject()
    }

    private fun toJsonValue(v: Any?): Any? = when (v) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().also { o -> v.forEach { (k, value) -> o.put(k.toString(), toJsonValue(value)) } }
        is List<*> -> JSONArray().also { a -> v.forEach { a.put(toJsonValue(it)) } }
        is ByteArray -> String(v, Charsets.UTF_8)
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
        const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 SakiReader/1.3"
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
