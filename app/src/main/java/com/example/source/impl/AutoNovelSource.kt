package com.example.source.impl

import com.example.i18n.tr

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import com.example.data.readImportBytes
import com.example.source.*
import com.example.source.js.JsSourceProxy
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Guest-facing AutoNovel web-novel API, independently adapted from its public API contract. */
class AutoNovelSource(
    context: Context,
    private val baseUrl: HttpUrl = "https://n.novelia.cc/".toHttpUrl(),
    client: OkHttpClient? = null
) : ComicSource, UpdatableNovelSource {
    override val id = "auto_novel"
    override val name = "Novelia"
    override suspend fun getShareUrl(bookId: String): String {
        path(bookId) // Reuse the source's identity validation.
        return baseUrl.newBuilder().addPathSegments("novel/$bookId").build().toString()
    }
    override val capabilities = SourceCapabilities(supportOnlineText = true)
    override val supportsInlineArtwork = true
    private val http = client ?: JsSourceProxy.failoverClient(context.applicationContext,
        SharedHttpTransport.builder().connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(14, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build())
    private val nativeHttp by lazy { ManagedNativeNovelTransport(setOf(baseUrl.host), client) }
    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel(id)
    private val providers = setOf("syosetu", "kakuyomu", "novelup", "hameln", "alphapolis")
    private data class Metadata(val at: Long, val data: JSONObject)
    private data class CacheKey(val id: String, val rules: ManagedNativeNovel?)
    private val metadata = LruCache<CacheKey, Metadata>(16)
    private val metadataMutex = Mutex()
    private val texts = object : LruCache<CacheKey, NovelChapterContent>(4 * 1024 * 1024) {
        override fun sizeOf(key: CacheKey, value: NovelChapterContent) = value.text.length * 2
    }
    private val textMutex = Mutex()

    private fun path(bookId: String, rules: ManagedNativeNovel? = null): HttpUrl {
        val parts = bookId.split('/')
        require(parts.size == 2 && parts[0] in providers && parts[1].matches(Regex("[A-Za-z0-9_-]{1,100}"))) {
            "无效的小说标识"
        }
        return baseUrl.newBuilder().addPathSegments("api/novel").useNativePath(rules, "detailPath")
            .addPathSegment(parts[0]).addPathSegment(parts[1]).build()
    }

    /** 公开镜像（与原站同路径/同数据，仅作原站被重置或 TLS 握手失败时的回退）。 */
    private val mirrorBaseUrls: List<HttpUrl> = listOf(
        "https://book.xkvi.top/".toHttpUrl(),
        "https://books.kotoban.top/".toHttpUrl(),
    )

    private fun withMirrorBase(url: HttpUrl, mirror: HttpUrl): HttpUrl =
        url.newBuilder().scheme(mirror.scheme).host(mirror.host).port(mirror.port).build()

    private suspend fun fetchOne(candidate: HttpUrl): JSONObject {
        val request = Request.Builder().url(candidate).header("Accept", "application/json")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119.0.0.0 Mobile Safari/537.36")
            .header("Referer", candidate.newBuilder().encodedPath("/").build().toString()).build()
        return http.newCall(request).executeCancellable().use { response ->
            if (response.code == 401) throw SourceException.NetworkError(tr("Novelia 当前未开放免登录访问（HTTP 401），请稍后重试或换源"))
            if (!response.isSuccessful) throw java.io.IOException("轻小说源返回 HTTP ${response.code}")
            SourceResponse.jsonObject(response.readSourceText())
        }
    }

    /**
     * 并行竞速所有节点：原站 + 镜像同时发起，最快返回者胜出并取消其余请求。
     * 旧实现串行逐个尝试，失效节点每次都要吃满连接/读取超时，是「延迟非常高」的主因。
     */
    private suspend fun json(url: HttpUrl): JSONObject {
        val candidates = buildList {
            add(url)
            if (url.host.equals(baseUrl.host, ignoreCase = true)) {
                mirrorBaseUrls.forEach { add(withMirrorBase(url, it)) }
            }
        }
        // 记住上次成功的节点，放到队首，让热路径常规只发一次请求。
        val lastGoodHost = lastGoodNovelHost
        val ordered = if (lastGoodHost != null) candidates.sortedByDescending { it.host == lastGoodHost } else candidates
        val failures = java.util.Collections.synchronizedList(ArrayList<String>())
        val authFailure = java.util.concurrent.atomic.AtomicReference<SourceException?>(null)
        val winner: JSONObject? = withContext(Dispatchers.IO) {
            val deferred = CompletableDeferred<JSONObject>()
            val jobs = ordered.map { candidate ->
                launch {
                    try {
                        val data = fetchOne(candidate)
                        lastGoodNovelHost = candidate.host
                        deferred.complete(data)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is SourceException && e.message.orEmpty().contains("401")) {
                            authFailure.set(e)
                        } else {
                            failures += "${candidate.host}: ${e.message.orEmpty()}"
                        }
                        // 全部节点都失败时立即结束等待，不必吃满 22 秒超时。
                        val failed = failures.size + (if (authFailure.get() != null) 1 else 0)
                        if (failed >= ordered.size) deferred.completeExceptionally(e)
                    }
                }
            }
            try {
                withTimeoutOrNull(22_000L) { deferred.await() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                jobs.forEach { it.cancel() }
            }
        }
        if (winner != null) return winner
        authFailure.get()?.let { throw it }
        throw SourceException.NetworkError(
            tr("轻小说源连接失败（已尝试 %1\$d 个节点）：%2\$s").format(ordered.size, failures.joinToString("；").take(240)),
            null
        )
    }

    @Volatile private var lastGoodNovelHost: String? = null

    /**
     * Managed response-name rules only rename JSON fields; requests and query values are fixed by
     * this adapter. They must never bypass the user's proxy or the public mirrors.
     */
    private suspend fun json(url: HttpUrl, rules: ManagedNativeNovel?): JSONObject {
        if (rules == null) return json(url)
        return try {
            json(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            if ((e.message.orEmpty()).contains("401")) throw e
            try {
                nativeHttp.json(url)
            } catch (_: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw e
            }
        }
    }

    private suspend fun detail(bookId: String, fresh: Boolean = false, rules: ManagedNativeNovel? = rules()): JSONObject =
        metadataMutex.withLock {
            val key = CacheKey(bookId, rules)
            metadata[key]?.takeIf { !fresh && SystemClock.elapsedRealtime() - it.at < 60_000 }?.data
                ?: json(path(bookId, rules), rules).also { metadata.put(key, Metadata(SystemClock.elapsedRealtime(), it)) }
        }

    private fun title(data: JSONObject, rules: ManagedNativeNovel?, chapter: Boolean = false) =
        (data.opt(rules?.get(if (chapter) "chapterTitleKey" else "titleKey") ?: "titleZh") as? String).orEmpty()
            .ifBlank { (data.opt(rules?.get("originalTitleKey") ?: "titleJp") as? String).orEmpty() }
    private fun book(bookId: String, data: JSONObject, rules: ManagedNativeNovel? = null): SearchBook {
        val author = data.optJSONArray("authors")?.let { authors ->
            (0 until authors.length()).mapNotNull { i ->
                authors.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }
            }.joinToString("、")
        }.orEmpty()
        val toc = data.optJSONArray(rules?.get("catalogListKey") ?: "toc")
        val chapters = toc?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i)?.takeIf { c -> c.optString("chapterId").isNotBlank() } } }
        val updated = data.optLong("updateAt", data.optLong("syncAt", 0))
        val tags = data.optJSONArray("keywords")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty()
        return SearchBook(bookId, id, title(data, rules), author, format = "epub", language = "中文（机翻）",
            description = tr("日本轻小说 Web 版，正文为中文机器翻译；缺译章节会提示等待译文。\n\n") +
                (data.opt("introductionZh") as? String).orEmpty(),
            novelInfo = NovelInfo(synopsis = (data.opt("introductionZh") as? String),
                originalTitle = (data.opt(rules?.get("originalTitleKey") ?: "titleJp") as? String), status = (data.opt("type") as? String),
                latestChapter = chapters?.lastOrNull()?.let { title(it, rules, chapter = true) },
                chapterCount = chapters?.size ?: data.optInt("jp").takeIf { it > 0 },
                updatedAt = updated.takeIf { it > 0 }?.let { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(it * 1000)) },
                tags = tags, translation = "中文机翻 · 日本 Web 版",
                notice = "机器翻译；整本文件的缺译章节取决于原站译文进度。"))
    }

    private suspend fun <T> result(block: suspend () -> T): SourceResult<T> = withContext(Dispatchers.IO) {
        try { SourceResult.Success(block()) }
        catch (e: CancellationException) { throw e }
        catch (e: SourceException) { SourceResult.Error(e) }
        catch (e: java.io.IOException) { SourceResult.Error(SourceException.NetworkError(tr("轻小说源连接失败，请稍后重试"), e)) }
        catch (e: Exception) { SourceResult.Error(SourceException.ParseError(e.message ?: "轻小说数据格式异常")) }
    }

    override suspend fun search(keyword: String) = result {
        val rules = rules()
        val query = keyword.trim()
        if (query.isEmpty()) return@result emptyList<SearchBook>()
        if (query.lowercase().replace(Regex("[ :：-]"), "") in setOf("re0", "rezero")) {
            return@result listOf(book("syosetu/n2267be", detail("syosetu/n2267be", rules = rules), rules))
        }
        val url = baseUrl.newBuilder().addPathSegments("api/novel").useNativePath(rules, "searchPath")
            .addQueryParameter("page", "0").addQueryParameter("pageSize", "20")
            .addQueryParameter(rules?.get("searchParam") ?: "query", query).addQueryParameter("provider", providers.joinToString(","))
            .addQueryParameter("type", "0").addQueryParameter("level", "1")
            .addQueryParameter("translate", "2").addQueryParameter("sort", "0").build()
        require(url.queryParameterNames.none { url.queryParameterValues(it).size > 1 }) { "Duplicate source search parameter" }
        val items = json(url, rules).optJSONArray(rules?.get("searchListKey") ?: "items") ?: throw SourceException.ParseError(tr("未返回小说列表"))
        (0 until items.length()).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            val provider = item.optString("providerId")
            val novel = item.optString("novelId")
            if (provider !in providers || !novel.matches(Regex("[A-Za-z0-9_-]{1,100}")) ||
                title(item, rules).isBlank()) null else book("$provider/$novel", item, rules)
        }.distinctBy { it.id }
    }

    private val discovery by lazy { AutoNovelDiscovery(baseUrl, ::json, { bookId, row -> book(bookId, row) },
        managedJson = { nativeHttp.json(it) }) }
    override suspend fun discoverCatalog(resolveDynamic: Boolean) = SourceResult.Success(discovery.catalog)
    override suspend fun discover(query: com.example.discover.DiscoverQuery) = result { discovery.discover(query, rules()?.forOperation("discover")) }

    override suspend fun getDetail(bookId: String) = result {
        val rules = rules()
        book(bookId, detail(bookId, rules = rules), rules)
    }
    override suspend fun refreshNovelDetail(bookId: String) = result {
        val rules = rules()
        book(bookId, detail(bookId, fresh = true, rules = rules), rules)
    }
    override suspend fun getChapters(bookId: String) = result {
        val rules = rules()
        val toc = detail(bookId, rules = rules).optJSONArray(rules?.get("catalogListKey") ?: "toc") ?: throw SourceException.ParseError(tr("未返回完整目录"))
        var group = ""
        (0 until toc.length()).mapNotNull { i ->
            val item = toc.optJSONObject(i) ?: return@mapNotNull null
            val chapterId = item.optString("chapterId")
            if (chapterId.isBlank()) { group = title(item, rules, chapter = true); return@mapNotNull null }
            require(chapterId.matches(Regex("[A-Za-z0-9_-]{1,100}"))) { tr("章节标识无效") }
            ComicChapter("$bookId/$chapterId", title(item, rules, chapter = true), volume = group, order = i.toFloat())
        }.distinctBy { it.id }.also { require(it.isNotEmpty()) { tr("小说目录为空") } }
    }

    private suspend fun chapterContent(chapterId: String): NovelChapterContent {
        val rules = rules()
        val key = CacheKey(chapterId, rules)
        return textMutex.withLock {
            texts[key] ?: run {
                val bookId = chapterId.substringBeforeLast('/')
                val chapter = chapterId.substringAfterLast('/')
                require(chapter.matches(Regex("[A-Za-z0-9_-]{1,100}"))) { tr("章节标识无效") }
                val defaultBook = path(bookId, rules)
                val url = rules?.get("chapterPath")?.let {
                    baseUrl.newBuilder().encodedPath(it).addPathSegments(bookId).addPathSegment(chapter).build()
                } ?: defaultBook.newBuilder().addPathSegment("chapter").addPathSegment(chapter).build()
                val data = json(url, rules)
                paragraphBlocks(data, rules?.get("readerKey") ?: "paragraphs").also { texts.put(key, it) }
            }
        }
    }

    override suspend fun getChapterText(chapterId: String) = result { chapterContent(chapterId).text }

    override suspend fun getChapterContent(chapterId: String) = result { chapterContent(chapterId) }

    /** 解析段落：普通段落输出文本块，`<图片>` 段落输出内嵌插画块（保留原文顺序）。 */
    internal fun paragraphBlocks(data: JSONObject, originalKey: String = "paragraphs"): NovelChapterContent {
        val original = data.optJSONArray(originalKey) ?: throw SourceException.ParseError(tr("正文缺失"))
        val translations = listOf("sakuraParagraphs", "gptParagraphs", "youdaoParagraphs", "baiduParagraphs")
            .mapNotNull { data.optJSONArray(it)?.takeIf { a -> a.length() == original.length() } }
        var missing = 0
        val blocks = ArrayList<NovelChapterBlock>()
        for (i in 0 until original.length()) {
            val source = (original.opt(i) as? String).orEmpty().trim()
            val translated = translations.firstNotNullOfOrNull { (it.opt(i) as? String)?.trim()?.takeIf(String::isNotEmpty) }
            val imageRaw = when {
                source.startsWith(IMAGE_PREFIX) -> source.removePrefix(IMAGE_PREFIX)
                translated?.startsWith(IMAGE_PREFIX) == true -> translated.removePrefix(IMAGE_PREFIX)
                else -> null
            }
            if (imageRaw != null) {
                val imageUrl = resolveArtworkUrl(imageRaw)
                if (imageUrl != null) {
                    blocks += NovelChapterBlock(imageUrl = imageUrl, headers = artworkHeaders(imageUrl))
                    continue
                }
            }
            val text = translated ?: when {
                source.startsWith(IMAGE_PREFIX) || source.none { it.isLetter() } -> source
                else -> { missing++; "" }
            }
            val normalized = SourceBodyNormalizer.normalizeBlock(text)
            if (normalized.startsWith(IMAGE_PREFIX)) {
                val imageUrl = resolveArtworkUrl(normalized.removePrefix(IMAGE_PREFIX))
                if (imageUrl != null) {
                    blocks += NovelChapterBlock(imageUrl = imageUrl, headers = artworkHeaders(imageUrl))
                    continue
                }
            }
            if (normalized.isNotBlank()) blocks += NovelChapterBlock(text = normalized)
        }
        if (missing > 0) throw SourceException.ParseError("本章中文译文尚未齐全（缺 $missing 段），请稍后重试")
        require(blocks.isNotEmpty()) { tr("本章中文译文为空") }
        val text = blocks.joinToString("\n\n") { block ->
            if (block.imageUrl != null) "[插图] " + block.imageUrl else block.text
        }
        return NovelChapterContent(text = text, blocks = blocks)
    }

    internal fun paragraphText(data: JSONObject, originalKey: String = "paragraphs"): String =
        paragraphBlocks(data, originalKey).text

    private fun resolveArtworkUrl(raw: String): String? {
        val s = raw.trim().trim('"', '\'')
        if (s.isBlank()) return null
        val resolved = when {
            s.startsWith("//") -> "https:$s"
            s.startsWith("http://") || s.startsWith("https://") -> s
            else -> baseUrl.resolve(s)?.toString() ?: return null
        }
        return resolved.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }

    private fun artworkHeaders(url: String): Map<String, String> =
        mapOf("Referer" to baseUrl.toString(), "Accept" to "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")

    // ── 作品评论（Novelia 论坛公开接口，匿名可读） ─────────────────────────────

    private val forumCommentBase = "https://forum.novelia.cc/api/v1/external/comment/novel".toHttpUrl()
    private val forumReferer = "https://forum.novelia.cc/"

    private fun commentSubjectKey(bookId: String): String {
        val parts = bookId.split('/')
        require(parts.size == 2 && parts[0] in providers && parts[1].matches(Regex("[A-Za-z0-9_-]{1,100}"))) {
            "无效的小说标识"
        }
        return "web-${parts[0]}-${parts[1]}"
    }

    private suspend fun forumJson(url: HttpUrl): JSONObject = guestNovelIoRetry {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119.0.0.0 Mobile Safari/537.36")
            .header("Referer", forumReferer).build()
        http.newCall(request).executeCancellable().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("评论接口返回 HTTP ${response.code}")
            SourceResponse.jsonObject(response.readSourceText())
        }
    }

    /** 拉取一页作品评论（对应论坛 subjectKey = web-{provider}-{novelId}）。 */
    suspend fun loadComments(bookId: String, page: Int): SourceResult<NovelCommentPage> = result {
        val p = page.coerceAtLeast(1)
        val key = commentSubjectKey(bookId)
        val url = forumCommentBase.newBuilder().addPathSegment(key)
            .addQueryParameter("page", p.toString()).addQueryParameter("page_size", "20").build()
        parseForumCommentPage(forumJson(url), p)
    }

    /** 拉取某条主评论的更多回复。 */
    suspend fun loadCommentReplies(bookId: String, rootId: String, page: Int): SourceResult<List<NovelCommentReply>> = result {
        require(rootId.matches(Regex("[0-9]{1,20}"))) { "无效的评论标识" }
        val key = commentSubjectKey(bookId)
        val url = forumCommentBase.newBuilder().addPathSegment(key).addPathSegment(rootId)
            .addPathSegment("reply").addQueryParameter("page", page.coerceAtLeast(1).toString())
            .addQueryParameter("page_size", "50").build()
        val arr = forumJson(url).optJSONArray("items") ?: org.json.JSONArray()
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::parseForumReply) }
    }

    private fun parseForumCommentPage(obj: JSONObject, page: Int): NovelCommentPage {
        val arr = obj.optJSONArray("items") ?: org.json.JSONArray()
        val total = obj.optInt("total", 0)
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val content = cleanForumText(o.optString("content"))
            if (content.isBlank()) return@mapNotNull null
            val r = o.optJSONObject("replies")
            val rArr = r?.optJSONArray("items") ?: org.json.JSONArray()
            val replies = (0 until rArr.length()).mapNotNull { j -> rArr.optJSONObject(j)?.let(::parseForumReply) }
            val replyTotal = maxOf(r?.optInt("total", 0) ?: 0, o.optInt("replyCount", 0))
            NovelComment(
                id = o.opt("id")?.toString().orEmpty(),
                author = o.optString("authorUsername").ifBlank { tr("匿名用户") },
                content = content,
                time = formatNovelCommentTime(o.optString("createdAt")),
                replyCount = replyTotal,
                replies = replies,
                repliesLoaded = replyTotal <= replies.size,
            )
        }
        val pageSize = 20
        val totalPages = when {
            total > 0 -> (total + pageSize - 1) / pageSize
            items.size >= pageSize -> page + 1
            else -> page
        }
        return NovelCommentPage(
            page = page, totalPages = totalPages, total = maxOf(total, items.size),
            items = items, canLoadMore = page < totalPages,
        )
    }

    private fun parseForumReply(o: JSONObject): NovelCommentReply? {
        val content = cleanForumText(o.optString("content"))
        if (content.isBlank()) return null
        return NovelCommentReply(
            id = o.opt("id")?.toString().orEmpty(),
            author = o.optString("authorUsername").ifBlank { tr("匿名用户") },
            content = content,
            time = formatNovelCommentTime(o.optString("createdAt")),
        )
    }

    private fun cleanForumText(raw: String): String =
        raw.trim().replace(Regex("\\r\\n?"), "\n")


    override suspend fun getDownloadInfo(bookId: String) = getDownloadInfo(bookId, "epub")
    override suspend fun getDownloadInfo(bookId: String, preferredFormat: String?) = result {
        val format = preferredFormat?.lowercase()?.takeIf { it in setOf("epub", "txt") } ?: "epub"
        val rules = rules()
        val fileName = title(detail(bookId, rules = rules), rules).replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".$format"
        val url = path(bookId).newBuilder().addPathSegment("file")
            .addQueryParameter("mode", "zh").addQueryParameter("translationsMode", "priority")
            .addQueryParameter("type", format).addQueryParameter("filename", fileName)
        listOf("sakura", "gpt", "youdao", "baidu").forEach { url.addQueryParameter("translations", it) }
        DownloadInfo(url.build().toString(), fileName, format, referer = baseUrl.toString())
    }
    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        SourceResult.Error(SourceException.ParseError(tr("请使用小说文字阅读器")))
    override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
    override suspend fun logout() = Unit
    override suspend fun isLoggedIn() = true

    private companion object {
        const val IMAGE_PREFIX = "<图片>"
    }
}
