package com.example.source.impl

import com.example.i18n.tr

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverFeed
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.NovelChapterBlock
import com.example.source.NovelChapterContent
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SharedHttpTransport
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResponse
import com.example.source.SourceResult
import com.example.source.UpdatableNovelSource
import com.example.source.executeCancellable
import com.example.source.js.JsSourceProxy
import com.example.source.readNovelHtml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 哔哩轻小说（bilinovel.net）原站在线阅读源。
 *
 * 解析规则与分页逻辑参考开源项目 LightNovelReader 的 linovelib 数据源插件
 * （dmzz-yyhyy/LightNovelReader + j955229/LightNovelReaderPlugin-linovelib）：
 * - 详情页：`meta[property=og:image]` 封面、`.authorname a` 作者、`#bookSummary content` 简介。
 * - 目录页：`#volumes .catalog-volume` 分卷，`.jsChapter a` 章节（`/novel/{bookId}/{chapterId}.html`）。
 * - 章节页：`#acontent` 正文与 `<img>` 插画；长章节按 `ReadParams.url_next` 指向的 `_2.html`、`_3.html`...
 *   分页，逐页合并为一章；超过 20 段的页面，其第 21 段之后会被站点按固定伪随机置换打乱，按同一算法还原。
 * - 列表/排行：`/wenku/...`、`/top/...`、`/topfull/...` 页面里的 `li.book-li` 卡片。
 *
 * 站点站内搜索需要图片验证码，因此搜索框支持直接输入书籍 ID / 书籍链接，普通关键词走 Bing 站内检索兜底，
 * 真正的详情、封面、目录与正文全部回到原站抓取。
 */
class LinovelibSource(
    context: Context,
    private val baseUrl: HttpUrl = BASE_URL.toHttpUrl(),
    client: OkHttpClient? = null
) : ComicSource, UpdatableNovelSource {

    override val id: String = SOURCE_ID
    override val name: String = "哔哩轻小说"

    // 在线文字源：图文混排由 OnlineBookReader 直接按插图块渲染，无需整本下载。
    override val supportsInlineArtwork: Boolean = true
    override val capabilities: SourceCapabilities = SourceCapabilities(
        supportSearch = true,
        supportDownload = false,
        supportOnlineText = true,
        supportEbook = false,
        supportComic = false,
    )

    private val appContext: Context = context.applicationContext
    private val http: OkHttpClient = client ?: JsSourceProxy.failoverClient(
        appContext,
        SharedHttpTransport.builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    )

    private val pageCache = LruCache<String, Pair<Long, String>>(16)
    private val detailCache = LruCache<String, Pair<Long, SearchBook>>(12)
    private val chapterCache = LruCache<String, NovelChapterContent>(8)
    private val imageHeaders: Map<String, String> = mapOf(
        "Referer" to baseUrl.toString(),
        "User-Agent" to USER_AGENT,
    )

    override suspend fun getCoverHeaders(url: String): Map<String, String> = imageHeaders

    override suspend fun getShareUrl(bookId: String): String? =
        runCatching { bookUrl(validBookId(bookId.trim())).toString() }.getOrNull()

    private fun validBookId(raw: String): String {
        val id = raw.trim()
        require(Regex("\\d{1,9}").matches(id)) { tr("小说标识无效") }
        return id
    }

    private fun bookUrl(bookId: String): HttpUrl =
        baseUrl.newBuilder().addPathSegment("novel").addPathSegment("$bookId.html").build()

    private fun catalogUrl(bookId: String): HttpUrl =
        baseUrl.newBuilder().addPathSegment("novel").addPathSegment(bookId).addPathSegment("catalog").build()

    private fun chapterUrl(bookId: String, chapterId: String): HttpUrl =
        baseUrl.newBuilder().addPathSegment("novel").addPathSegment(bookId).addPathSegment("$chapterId.html").build()

    private fun parseChapterId(chapterId: String): Pair<String, String> {
        val match = Regex("^(\\d{1,9})/(\\d{1,9})$").matchEntire(chapterId.trim())
            ?: throw SourceException.ParseError(tr("章节标识无效"))
        return match.groupValues[1] to match.groupValues[2]
    }

    private suspend fun html(url: String, cache: Boolean = true): String = withContext(Dispatchers.IO) {
        if (cache) {
            pageCache.get(url)?.takeIf { SystemClock.elapsedRealtime() - it.first < 60_000 }?.let { return@withContext it.second }
        }
        val request = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", baseUrl.toString())
            .header("Cookie", "night=0")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.7")
            .build()
        http.newCall(request).executeCancellable().use { response ->
            if (response.code == 404) throw SourceException.ParseError(tr("作品或章节不存在，可能已下架"))
            if (!response.isSuccessful) throw SourceException.NetworkError("$name HTTP ${response.code}")
            val text = response.readNovelHtml(3 * 1024 * 1024)
            SourceResponse.problem(text)?.let { throw SourceException.ParseError(it) }
            if (cache) pageCache.put(url, SystemClock.elapsedRealtime() to text)
            text
        }
    }

    private suspend fun <T> result(block: suspend () -> T): SourceResult<T> = withContext(Dispatchers.IO) {
        try {
            SourceResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: java.io.IOException) {
            SourceResult.Error(SourceException.NetworkError(e.message ?: tr("网络连接失败，请检查网络或代理设置"), e))
        } catch (e: Exception) {
            SourceResult.Error(SourceException.ParseError(e.message ?: tr("页面解析失败，站点可能已改版")))
        }
    }

    // ------------------------------------------------------------------ 详情

    private suspend fun detail(bookId: String, fresh: Boolean = false): SearchBook {
        val id = validBookId(bookId)
        if (!fresh) {
            detailCache.get(id)?.takeIf { SystemClock.elapsedRealtime() - it.first < 60_000 }?.let { return it.second }
        }
        val doc = Jsoup.parse(html(bookUrl(id).toString()), baseUrl.toString())
        val book = parseDetail(id, doc)
        detailCache.put(id, SystemClock.elapsedRealtime() to book)
        return book
    }

    private fun parseDetail(bookId: String, doc: Document): SearchBook {
        fun meta(property: String): String =
            doc.selectFirst("meta[property='$property']")?.attr("content")?.trim().orEmpty()

        val title = doc.selectFirst(".book-detail-info .book-title")?.text()?.trim().orEmpty()
            .ifBlank { doc.selectFirst(".book-title")?.text()?.trim().orEmpty() }
            .ifBlank { meta("og:novel:book_name") }
            .ifBlank { meta("og:title") }
        require(title.isNotBlank()) { tr("未找到小说详情，站点可能暂时不可用") }

        val author = doc.selectFirst(".authorname a")?.text()?.trim().orEmpty()
            .ifBlank { meta("og:novel:author") }
        val cover = meta("og:image").ifBlank {
            doc.selectFirst(".module-item-cover img.book-cover")?.let { it.absUrl("src").ifBlank { it.attr("src") } }.orEmpty()
        }.substringBefore("?").takeIf { it.isNotBlank() }
        val metaText = doc.select(".book-detail-info .book-meta.book-layout-inline, .book-meta.book-layout-inline")
            .joinToString(" ") { it.text() }
        val tags = doc.select(".tag-small-group .tag-small")
            .filterNot { it.hasClass("orange") || it.hasClass("gray") }
            .map { it.text().trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val category = doc.selectFirst(".tag-small.orange")?.text()?.trim().orEmpty()
            .ifBlank { meta("og:novel:category") }
        val synopsis = doc.selectFirst("#bookSummary content")?.let(::textWithBreaks)?.takeIf { it.isNotBlank() }
            ?: meta("og:description").takeIf { it.isNotBlank() }
        val statusText = metaText + " " + meta("og:novel:status")
        val status = when {
            statusText.contains("完结") || statusText.contains("完結") || statusText.contains("已完結") -> "完结"
            statusText.contains("连载") || statusText.contains("連載") -> "连载"
            else -> null
        }
        val wordCount = Regex("([\\d.]+)\\s*万字").find(metaText)?.let { "${it.groupValues[1]} 万字" }
        val updatedAt = Regex("\\d{4}-\\d{2}-\\d{2}").find(
            doc.selectFirst(".book-status .book-meta-l")?.text().orEmpty().ifBlank { meta("og:novel:update_time") }
        )?.value
        val latestChapter = doc.selectFirst(".book-meta.book-status .book-meta-r")?.text()?.trim()?.takeIf { it.isNotBlank() }

        return SearchBook(
            id = bookId,
            sourceId = id,
            title = title,
            author = author,
            cover = cover,
            description = tr("哔哩轻小说在线阅读：支持卷册目录、章节分页合并与插画显示，无需整本下载。\n") + synopsis.orEmpty(),
            format = "epub",
            language = "中文",
            novelInfo = NovelInfo(
                synopsis = synopsis,
                status = status,
                category = category.takeIf { it.isNotBlank() },
                latestChapter = latestChapter,
                updatedAt = updatedAt,
                wordCount = wordCount,
                tags = tags,
                translation = "轻小说",
                notice = tr("在线章节阅读：进入目录后按章加载，含插画。"),
            ),
        )
    }

    private fun textWithBreaks(element: Element): String =
        Jsoup.parseBodyFragment(element.html().replace(Regex("(?i)<br\\s*/?>"), "\n")).body().wholeText()
            .replace(Regex("[ \\t]*\\n[ \\t]*"), "\n")
            .replace(Regex("\\n{2,}"), "\n")
            .trim()

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> = result { detail(bookId) }

    override suspend fun refreshNovelDetail(bookId: String): SourceResult<SearchBook> = result { detail(bookId, fresh = true) }

    // ------------------------------------------------------------------ 目录

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = result {
        val id = validBookId(bookId)
        val doc = Jsoup.parse(html(catalogUrl(id).toString(), cache = false), baseUrl.toString())
        val chapters = mutableListOf<ComicChapter>()
        var order = 0

        fun addChapter(a: Element, volumeTitle: String?) {
            val href = a.attr("href")
            val chapterId = CHAPTER_HREF.find(href)?.groupValues?.get(1) ?: return
            val title = a.selectFirst(".chapter-index")?.text()?.trim().orEmpty().ifBlank { a.text().trim() }
            if (title.isBlank()) return
            order += 1
            chapters += ComicChapter(
                id = "$id/$chapterId",
                title = title,
                volume = volumeTitle,
                order = order.toFloat(),
            )
        }

        doc.select("#volumes .catalog-volume").forEach { volume ->
            val volumeTitle = volume.selectFirst(".chapter-bar h3, .chapter-bar")?.text()?.trim()?.takeIf { it.isNotBlank() }
            volume.select(".jsChapter a[href]").forEach { addChapter(it, volumeTitle) }
        }
        if (chapters.isEmpty()) {
            doc.select(".jsChapter a[href]").forEach { addChapter(it, null) }
        }
        require(chapters.isNotEmpty()) { tr("目录暂不可用或站点改版，请稍后重试") }
        chapters.distinctBy { it.id }
    }

    // ------------------------------------------------------------------ 正文

    override suspend fun getChapterText(chapterId: String): SourceResult<String> =
        getChapterContent(chapterId).map { it.text }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        SourceResult.Error(SourceException.ParseError(tr("哔哩轻小说是文字小说源，请使用小说在线阅读")))

    override suspend fun getChapterContent(chapterId: String): SourceResult<NovelChapterContent> = result {
        chapterCache.get(chapterId)?.let { return@result it }
        val (bookId, cid) = parseChapterId(chapterId)
        val visited = HashSet<String>()
        val collected = mutableListOf<NovelChapterBlock>()
        var nextUrl: String? = chapterUrl(bookId, cid).toString()
        var pages = 0

        while (nextUrl != null && pages < MAX_CHAPTER_PAGES) {
            val url = nextUrl
            if (!visited.add(url)) break
            val doc = Jsoup.parse(html(url, cache = false), baseUrl.toString())
            pages += 1
            val content = doc.selectFirst("#acontent")
            if (content != null) {
                val copy = content.clone()
                copy.select(".cgo, center, script, style, ins").remove()
                val pageBlocks = extractPageBlocks(cid, copy)
                if (pageBlocks.isNotEmpty()) collected += pageBlocks
            }
            val scriptText = doc.select("script").joinToString("\n") { it.data() + it.html() }
            val href = Regex("url_next\\s*:\\s*(['\"])(.*?)\\1").find(scriptText)?.groupValues?.get(2).orEmpty()
            val resolved = resolveUrl(href)
            val nextChapterId = CHAPTER_HREF.find(resolved)?.groupValues?.get(1)
            nextUrl = if (resolved.isNotBlank() && nextChapterId == cid) resolved else null
        }

        val blocks = normalizeBlocks(collected)
        val text = blocks.filter { it.imageUrl == null }.joinToString("\n\n") { it.text }.trim()
        require(text.isNotBlank() || blocks.any { it.imageUrl != null }) { tr("本章内容为空或站点改版，请稍后重试") }
        NovelChapterContent(text = text, blocks = blocks).also { chapterCache.put(chapterId, it) }
    }

    private fun extractPageBlocks(chapterId: String, content: Element): List<NovelChapterBlock> {
        val children = content.children().toList()
        if (children.isEmpty()) return emptyList()
        // 站点防采集：一页超过 20 个段落后，第 21 段起按章节号伪随机置换；按同一算法还原。
        val paragraphIndices = children.indices.filter { i ->
            val e = children[i]
            e.normalName() == "p" && e.html().replace(Regex("\\s+"), "").isNotEmpty()
        }
        val ordered = children.toMutableList()
        if (paragraphIndices.size > PARAGRAPH_ORDER_PROTECTED) {
            val restored = restoreParagraphOrder(
                chapterId,
                paragraphIndices.map { children[it] },
            )
            paragraphIndices.forEachIndexed { k, i -> ordered[i] = restored[k] }
        }
        return ordered.flatMap { elementBlocks(it) }
    }

    private fun elementBlocks(element: Element): List<NovelChapterBlock> {
        if (element.hasClass("cgo") || element.normalName() in SKIPPED_TAGS) return emptyList()
        if (element.normalName() == "img") {
            val url = imageUrl(element) ?: return emptyList()
            return listOf(NovelChapterBlock(imageUrl = url, headers = imageHeaders))
        }
        if (element.selectFirst("img") == null) {
            if (element.selectFirst("br") == null) return splitTextBlocks(element.text())
            val blocks = mutableListOf<NovelChapterBlock>()
            val buffer = StringBuilder()
            fun flushLine() {
                val line = buffer.toString()
                buffer.setLength(0)
                blocks += splitTextBlocks(line)
            }
            element.childNodes().forEach { node ->
                when (node) {
                    is TextNode -> buffer.append(node.text())
                    is Element -> if (node.normalName() == "br") flushLine() else buffer.append(node.text())
                }
            }
            flushLine()
            return blocks
        }
        val blocks = mutableListOf<NovelChapterBlock>()
        val buffer = StringBuilder()
        fun flush() {
            val text = buffer.toString()
            buffer.setLength(0)
            blocks += splitTextBlocks(text)
        }
        element.childNodes().forEach { node ->
            when (node) {
                is TextNode -> buffer.append(node.text())
                is Element -> when {
                    node.normalName() == "br" -> buffer.append('\n')
                    node.normalName() == "img" || node.selectFirst("img") != null -> {
                        flush()
                        blocks += elementBlocks(node)
                    }
                    else -> buffer.append(node.text())
                }
            }
        }
        flush()
        return blocks
    }

    private fun splitTextBlocks(raw: String): List<NovelChapterBlock> {
        if (raw.isBlank()) return emptyList()
        return raw.split('\n').mapNotNull { line ->
            val cleaned = cleanContentText(line)
            cleaned.takeIf { it.isNotBlank() }?.let { NovelChapterBlock(text = it) }
        }
    }

    /** 去掉站点在分页截断处插入的“内容加载失败 / 请使用手机阅读”提示及残缺半句。 */
    private fun cleanContentText(raw: String): String {
        var text = raw.replace('\u3000', ' ').replace(Regex("[ \\t]+"), " ").trim()
        if (text.isEmpty()) return ""
        if (text.removeSuffix("。") in NOISE_TEXTS || NOISE_TEXTS.any { text == it }) return ""
        val cut = CONTENT_CUT_MARKERS
            .map { marker -> text.indexOf(marker) }
            .filter { it >= 0 }
            .minOrNull()
        if (cut != null) {
            text = text.substring(0, cut).trim()
            text = text.replace(Regex("(?:…|\\.{3,}|．{1,})[（(]?$"), "").trim()
            val lastEnd = Regex("[。！？!?」』”\"）)]").findAll(text).lastOrNull()?.range?.last
            if (lastEnd != null && lastEnd < text.lastIndex) {
                text = text.substring(0, lastEnd + 1).trim()
            } else if (lastEnd == null) {
                // 整段都是被截断的半句：保留开头前已有内容，避免输出残句。
                text = ""
            }
        }
        text = text.replace(Regex("^[（(]?\\s*(?:內容加載失敗|内容加载失败|手機版頁面|手机版页面).*$"), "").trim()
        if (text.isBlank()) return ""
        if (text in NOISE_TEXTS || text in PAGE_TURN_TEXTS) return ""
        return text
    }

    private fun normalizeBlocks(blocks: List<NovelChapterBlock>): List<NovelChapterBlock> {
        val cleaned = mutableListOf<NovelChapterBlock>()
        for (block in blocks) {
            val last = cleaned.lastOrNull()
            if (block.imageUrl != null) {
                if (last?.imageUrl == block.imageUrl) continue
                cleaned += block
            } else {
                val text = block.text.trim()
                if (text.isEmpty() || text in NOISE_TEXTS || text in PAGE_TURN_TEXTS) continue
                if (last != null && last.imageUrl == null && last.text == text) continue
                cleaned += block.copy(text = text)
            }
        }
        return cleaned
    }

    private fun restoreParagraphOrder(chapterId: String, shuffled: List<Element>): List<Element> {
        if (shuffled.size <= PARAGRAPH_ORDER_PROTECTED) return shuffled
        val numericId = chapterId.toLongOrNull() ?: return shuffled
        val permutation = MutableList(shuffled.size) { it }
        var seed = numericId * ORDER_CHAPTER_MULTIPLIER + ORDER_CHAPTER_INCREMENT
        for (index in shuffled.lastIndex downTo PARAGRAPH_ORDER_PROTECTED + 1) {
            seed = (seed * ORDER_MULTIPLIER + ORDER_INCREMENT) % ORDER_MODULUS
            val swapIndex = PARAGRAPH_ORDER_PROTECTED +
                ((seed.toDouble() / ORDER_MODULUS) * (index - PARAGRAPH_ORDER_PROTECTED + 1)).toInt()
            val tmp = permutation[index]
            permutation[index] = permutation[swapIndex]
            permutation[swapIndex] = tmp
        }
        val restored = MutableList(shuffled.size) { shuffled[it] }
        for (rawIndex in shuffled.indices) {
            restored[permutation[rawIndex]] = shuffled[rawIndex]
        }
        return restored
    }

    private fun imageUrl(img: Element): String? {
        val raw = listOf("data-src", "data-original", "data-lazy-src", "src")
            .map { img.attr(it).trim() }
            .firstOrNull { it.isNotBlank() && !it.startsWith("data:") }
            ?: return null
        val resolved = resolveUrl(raw) ?: return null
        return if (resolved.startsWith("https://") || resolved.startsWith("http://")) resolved else null
    }

    private fun resolveUrl(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        val absolute = when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("http://") || value.startsWith("https://") -> value
            value.startsWith("/") -> baseUrl.toString().trimEnd('/') + value
            else -> baseUrl.toString().trimEnd('/') + "/" + value
        }
        return absolute.substringBefore("#")
    }

    // ------------------------------------------------------------------ 搜索

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = result {
        val query = keyword.trim()
        if (query.isEmpty()) return@result emptyList<SearchBook>()
        directBookId(query)?.let { return@result listOf(detail(it, fresh = true)) }
        val found = bingSearch(query)
        if (found.isNotEmpty()) return@result found
        throw SourceException.ParseError(tr("未找到相关作品。可直接输入书籍 ID（如 4649）或 /novel/4649.html 链接定位；也可在发现页浏览排行榜与文库列表。"))
    }

    private fun directBookId(keyword: String): String? {
        if (Regex("\\d{1,9}").matches(keyword)) return keyword
        val match = Regex("(?:bilinovel\\.net|linovelib\\.com)/novel/(\\d{1,9})|^/novel/(\\d{1,9})").find(keyword)
            ?: return null
        return match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
    }

    /** 站内搜索需要图片验证码；用 Bing 的 site: 检索拿原站书籍 ID，再回原站取详情。 */
    private suspend fun bingSearch(keyword: String): List<SearchBook> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode("site:bilinovel.net $keyword", "UTF-8")
        val url = "https://cn.bing.com/search?q=$encoded&count=30&setlang=zh-Hans"
        val doc = try {
            Jsoup.parse(html(url, cache = false), "https://cn.bing.com/")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext emptyList()
        }
        val found = linkedMapOf<String, SearchBook>()
        doc.select("li.b_algo").forEach { item ->
            val anchor = item.selectFirst("h2 a[href]") ?: return@forEach
            val href = anchor.attr("href")
            val bookId = Regex("(?:bilinovel\\.net|linovelib\\.com)/novel/(\\d{1,9})").find(href)
                ?.groupValues?.get(1) ?: return@forEach
            val title = anchor.text().trim()
                .replace(Regex("\\s*[-_|–—]\\s*(?:哔哩轻小说|嗶哩輕小說|linovelib).*$", RegexOption.IGNORE_CASE), "")
                .trim()
            if (title.isBlank()) return@forEach
            val snippet = item.selectFirst(".b_caption p, .b_algoSlug, p")?.text()?.trim()?.takeIf { it.isNotBlank() }
            found.putIfAbsent(
                bookId,
                SearchBook(
                    id = bookId,
                    sourceId = id,
                    title = title,
                    author = "",
                    description = snippet,
                    format = "epub",
                    language = "中文",
                    novelInfo = NovelInfo(synopsis = snippet, translation = "轻小说"),
                )
            )
        }
        found.values.toList()
    }

    // ------------------------------------------------------------------ 发现（列表 / 排行）

    private data class FeedSpec(
        val id: String,
        val label: String,
        val kind: String,
        val path: (Int) -> String,
        val maxPages: Int,
    )

    private fun base(): String = baseUrl.toString().trimEnd('/')

    private fun feedSpecs(): List<FeedSpec> = listOf(
        FeedSpec("latest", "最新更新", "updates", { p -> "${base()}/wenku/postdate_0_0_0_0_0_0_0_${p}_0.html" }, 300),
        FeedSpec("allvisit", "总点击榜", "ranking", { p -> "${base()}/wenku/allvisit_0_0_0_0_0_0_0_${p}_0.html" }, 300),
        FeedSpec("allvote", "总推荐榜", "ranking", { p -> "${base()}/wenku/allvote_0_0_0_0_0_0_0_${p}_0.html" }, 300),
        FeedSpec("top_postdate", "最近更新排行", "ranking", { p -> "${base()}/top/postdate/$p.html" }, 40),
        FeedSpec("top_monthvisit", "月点击排行", "ranking", { p -> "${base()}/top/monthvisit/$p.html" }, 40),
        FeedSpec("top_newhot", "新书热度排行", "ranking", { p -> "${base()}/top/newhot/$p.html" }, 40),
        FeedSpec("top_goodnum", "好评排行", "ranking", { p -> "${base()}/top/goodnum/$p.html" }, 40),
        FeedSpec("topfull", "全本完结榜", "ranking", { p -> "${base()}/topfull/postdate/$p.html" }, 40),
    )

    private fun catalog(): DiscoverCatalog = DiscoverCatalog(
        feeds = feedSpecs().map { DiscoverFeed(it.id, it.label, it.kind) },
        declared = true,
        explicit = true,
        capabilities = mapOf(
            "updates" to listOf("最新"),
            "ranking" to listOf("热门"),
        ),
    )

    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> =
        result { catalog() }

    override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> = result {
        val specs = feedSpecs()
        val spec = specs.firstOrNull { it.id == query.feedId }
            ?: specs.firstOrNull { it.kind == query.dimension.name.lowercase() }
            ?: specs.first()
        val cursorUrl = query.cursor?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val currentPage = cursorUrl?.let { pageNumberOf(it) } ?: query.page.coerceAtLeast(1)
        val url = cursorUrl ?: spec.path(currentPage)
        val doc = Jsoup.parse(html(url, cache = false), url)
        val books = parseListBooks(doc)
        if (books.isEmpty() && cursorUrl == null && query.page <= 1) {
            throw SourceException.ParseError(tr("源站未返回可识别的小说列表"))
        }
        val ranked = spec.kind == "ranking"
        val entries = books.mapIndexed { index, book ->
            DiscoverEntry(
                book = book,
                latestChapter = null,
                rank = if (ranked) query.offset + index + 1 else null,
                nativeOrder = query.offset + index,
                origin = spec.label,
                native = true,
            )
        }
        val lastPage = if (spec.kind == "updates") {
            doc.selectFirst("#pagelink a.last")?.text()?.trim()?.toIntOrNull() ?: currentPage
        } else spec.maxPages
        val hasMore = books.isNotEmpty() && currentPage < lastPage && currentPage < spec.maxPages &&
            (spec.kind == "updates" || books.size >= 20)
        val nextCursor = if (hasMore) spec.path(currentPage + 1) else null
        DiscoverPage(
            entries = entries,
            hasMore = hasMore,
            nextCursor = nextCursor,
            catalog = catalog(),
            native = true,
        )
    }

    private fun pageNumberOf(url: String): Int =
        Regex("_(\\d+)_0\\.html").find(url)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("/(\\d+)\\.html").find(url)?.groupValues?.get(1)?.toIntOrNull()
            ?: 1

    private fun parseListBooks(doc: Document): List<SearchBook> {
        val found = linkedMapOf<String, SearchBook>()
        val cards = doc.select("li.book-li, a.book-layout, .book-li")
        cards.forEach { card ->
            val link = when {
                card.normalName() == "a" -> card
                else -> card.selectFirst("a.book-layout[href], a[href*=/novel/]") ?: return@forEach
            }
            val href = link.attr("href")
            val bookId = Regex("/novel/(\\d{1,9})\\.html").find(href)?.groupValues?.get(1) ?: return@forEach
            val title = (link.selectFirst("h4.book-title, .book-title")?.text()
                ?: link.selectFirst("img[alt]")?.attr("alt")).orEmpty().trim()
                .ifBlank { link.selectFirst("img[alt]")?.attr("alt").orEmpty().trim() }
            if (title.isBlank()) return@forEach
            val authorSpan = link.selectFirst(".book-author")?.clone()?.also { it.select("svg").remove() }
            val author = (authorSpan?.text() ?: "").trim().removePrefix("作者").removePrefix("作 者").trim()
            val description = link.selectFirst(".book-desc")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val img = link.selectFirst("img[data-src], img[data-original], img[src]")
            val cover = listOf("data-src", "data-original", "src").firstNotNullOfOrNull { key ->
                img?.attr(key)?.trim()
                    ?.takeIf { it.isNotBlank() && !it.contains("book-cover-no") && !it.contains("noavatar") }
                    ?.let { resolveUrl(it).substringBefore("?") }
            }
            val tags = link.select(".tag-small.yellow")
                .flatMap { it.text().trim().split(Regex("[\\s,，、]+")) }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            val status = link.selectFirst(".tag-small.red")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val words = link.selectFirst(".tag-small.blue")?.text()?.trim()?.takeIf { it.isNotBlank() }
            found.putIfAbsent(
                bookId,
                SearchBook(
                    id = bookId,
                    sourceId = id,
                    title = title,
                    author = author,
                    cover = cover,
                    description = description,
                    format = "epub",
                    language = "中文",
                    novelInfo = NovelInfo(
                        synopsis = description,
                        status = status,
                        category = tags.firstOrNull(),
                        wordCount = words,
                        tags = tags,
                        translation = "轻小说",
                    ),
                )
            )
        }
        return found.values.toList()
    }

    // ------------------------------------------------------------------ 其他接口

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
        SourceResult.Error(SourceException.ParseError(tr("哔哩轻小说是在线阅读源，无需整本下载，请直接在线阅读")))

    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> = SourceResult.Success(true)

    override suspend fun logout() = Unit

    override suspend fun isLoggedIn(): Boolean = true

    companion object {
        const val SOURCE_ID = "bilinovel"
        private const val BASE_URL = "https://www.bilinovel.net/"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36 EdgA/135.0.0.0"
        private const val MAX_CHAPTER_PAGES = 60
        private val CHAPTER_HREF = Regex("/novel/\\d+/(\\d+)(?:_\\d+)?\\.html")
        private const val PARAGRAPH_ORDER_PROTECTED = 20
        private const val ORDER_MULTIPLIER = 9302L
        private const val ORDER_INCREMENT = 49397L
        private const val ORDER_MODULUS = 233280L
        private const val ORDER_CHAPTER_MULTIPLIER = 126L
        private const val ORDER_CHAPTER_INCREMENT = 232L
        private val SKIPPED_TAGS = setOf("center", "script", "style", "ins", "noscript")
        private val NOISE_TEXTS = setOf("翻下页", "翻上頁", "翻上页", "下一頁", "上一頁", "下一页", "上一页")
        private val PAGE_TURN_TEXTS = setOf("下一章", "上一章", "目录", "返回目录")
        private val CONTENT_CUT_MARKERS = listOf(
            "内容加载失败", "內容加載失敗", "內容加載失敗！", "內容加載失敗!",
            "请使用手机阅读", "請使用手機閱讀", "手机版页面", "手機版頁面",
        )
    }
}
