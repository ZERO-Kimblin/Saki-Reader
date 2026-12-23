package com.example.source.impl

import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.source.SourceBodyNormalizer
import com.example.source.SourceConfig
import com.example.source.SourceException
import com.example.source.SourceLog
import com.example.source.SourceResult
import com.example.source.SourceResponse
import com.example.source.executeCancellable
import com.example.source.readSourceText
import com.example.source.parser.LegadoAnalyzer
import com.example.source.parser.LegadoRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException

/**
 * Legado（开源阅读 / AzukiReader）书源执行引擎。
 *
 * 与旧版「把 Legado 规则压成简化 CSS 选择器」不同，这里保留 `ruleSearch` / `ruleBookInfo` /
 * `ruleToc` / `ruleContent` / `ruleExplore` 的原始规则，由 [LegadoAnalyzer] 完整求值，
 * 支持默认规则段、CSS、XPath、JSONPath、`@js:`、`&&` / `||` / `%%`、`##` 正则与 URL 模板。
 */
internal class LegadoEngine(
    private val config: SourceConfig,
    private val client: OkHttpClient,
    private val defaultUa: String,
) {
    private val rules = config.legado ?: error("LegadoEngine requires LegadoRules")
    private val baseUrl: String get() = config.baseUrl.trim()
    private val jsLib: String get() = rules.jsLib.ifBlank { config.jsLib }
    private val ruleSearch: JSONObject by lazy { parse(rules.ruleSearch) }
    private val ruleBookInfo: JSONObject by lazy { parse(rules.ruleBookInfo) }
    private val ruleToc: JSONObject by lazy { parse(rules.ruleToc) }
    private val ruleContent: JSONObject by lazy { parse(rules.ruleContent) }
    private val ruleExplore: JSONObject by lazy { parse(rules.ruleExplore) }

    private fun parse(raw: String): JSONObject = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrDefault(JSONObject())

    // ───────────────────────────── 搜索 ─────────────────────────────

    suspend fun search(keyword: String, page: Int = 1): SourceResult<List<SearchBook>> = withContext(Dispatchers.IO) {
        try {
            val request = LegadoAnalyzer.buildSearchRequest(rules.searchUrl, baseUrl, keyword, page)
                ?: return@withContext SourceResult.Error(SourceException.ParseError("搜索地址含暂不支持的模板表达式"))
            val raw = fetch(request.url, request.method, request.body, request.charset, request.headers)
            val listRule = ruleSearch.optString("bookList")
            if (listRule.isBlank()) return@withContext SourceResult.Error(SourceException.ParseError("书源未配置搜索列表规则"))
            val items = LegadoAnalyzer.evalList(listRule, raw, request.url, keyword, page, jsLib)
            val books = items.mapNotNull { item -> parseSearchItem(item, keyword, page, request.url) }
            SourceLog.log(config.name, "搜索「$keyword」→ ${books.size} 条结果")
            if (books.isEmpty() && items.isEmpty()) SourceLog.log(config.name, "搜索原始响应片段: ${raw.take(160)}")
            SourceResult.Success(books)
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
        }
    }

    private suspend fun parseSearchItem(item: String, key: String, page: Int, pageUrl: String): SearchBook? {
        val title = field(ruleSearch, "name", item, pageUrl, key, page)?.ifBlank { null } ?: fallbackTitle(item) ?: return null
        val bookUrl = field(ruleSearch, "bookUrl", item, pageUrl, key, page)?.ifBlank { null } ?: fallbackHref(item) ?: return null
        val author = field(ruleSearch, "author", item, pageUrl, key, page).orEmpty()
        val coverRaw = field(ruleSearch, "coverUrl", item, pageUrl, key, page)
        val intro = field(ruleSearch, "intro", item, pageUrl, key, page)
        val kind = field(ruleSearch, "kind", item, pageUrl, key, page)
        return SearchBook(
            id = LegadoAnalyzer.resolveUrl(pageUrl, bookUrl),
            sourceId = config.id,
            title = cleanText(title),
            author = cleanText(author).ifBlank { "未知作者" },
            cover = coverRaw?.takeIf { it.isNotBlank() }?.let { LegadoAnalyzer.resolveUrl(pageUrl, it) },
            description = intro?.takeIf { it.isNotBlank() },
            format = when {
                config.type == "comic" -> "漫画"
                kind?.contains("漫画") == true -> "漫画"
                else -> config.download.defaultFormat.ifBlank { "" }
            },
        )
    }

    // ───────────────────────────── 发现 / 探索 ─────────────────────────────

    suspend fun explore(urlTemplate: String, page: Int, fallbackSearch: com.example.source.HtmlSearchRule? = null): SourceResult<List<SearchBook>> = withContext(Dispatchers.IO) {
        try {
            val request = LegadoAnalyzer.buildRequest(urlTemplate, baseUrl, "", page)
                ?: return@withContext SourceResult.Error(SourceException.ParseError("发现列表地址含暂不支持的模板表达式"))
            val raw = fetch(request.url, request.method, request.body, request.charset, request.headers)
            val listRule = ruleExplore.optString("bookList").ifBlank { fallbackSearch?.listSelector.orEmpty() }
            if (listRule.isBlank()) return@withContext SourceResult.Error(SourceException.ParseError("书源未配置发现列表规则"))
            val items = LegadoAnalyzer.evalList(listRule, raw, request.url, "", page, jsLib)
            val books = items.mapNotNull { item ->
                parseSearchItemWith(ruleExplore.ifEmptyFields(fallbackSearch), item, "", page, request.url)
            }
            SourceResult.Success(books)
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
        }
    }

    private fun JSONObject.ifEmptyFields(fallback: com.example.source.HtmlSearchRule?): JSONObject {
        if (fallback == null) return this
        val merged = JSONObject(this.toString())
        fun putIfBlank(key: String, value: String) {
            if (merged.optString(key).isBlank() && value.isNotBlank()) merged.put(key, value)
        }
        putIfBlank("name", fallback.titleSelector)
        putIfBlank("author", fallback.authorSelector)
        putIfBlank("coverUrl", fallback.coverSelector)
        putIfBlank("bookUrl", fallback.detailUrlSelector)
        putIfBlank("intro", fallback.introSelector)
        return merged
    }

    private suspend fun parseSearchItemWith(obj: JSONObject, item: String, key: String, page: Int, pageUrl: String): SearchBook? {
        val title = field(obj, "name", item, pageUrl, key, page)?.ifBlank { null } ?: fallbackTitle(item) ?: return null
        val bookUrl = field(obj, "bookUrl", item, pageUrl, key, page)?.ifBlank { null } ?: fallbackHref(item) ?: return null
        val author = field(obj, "author", item, pageUrl, key, page).orEmpty()
        val coverRaw = field(obj, "coverUrl", item, pageUrl, key, page)
        val intro = field(obj, "intro", item, pageUrl, key, page)
        return SearchBook(
            id = LegadoAnalyzer.resolveUrl(pageUrl, bookUrl),
            sourceId = config.id,
            title = cleanText(title),
            author = cleanText(author).ifBlank { "未知作者" },
            cover = coverRaw?.takeIf { it.isNotBlank() }?.let { LegadoAnalyzer.resolveUrl(pageUrl, it) },
            description = intro?.takeIf { it.isNotBlank() },
            format = if (config.type == "comic") "漫画" else config.download.defaultFormat.ifBlank { "" },
        )
    }

    // ───────────────────────────── 详情 ─────────────────────────────

    suspend fun detail(bookId: String): SourceResult<SearchBook> = withContext(Dispatchers.IO) {
        try {
            val url = LegadoAnalyzer.resolveUrl(baseUrl, bookId)
            val raw = fetch(url)
            val title = field(ruleBookInfo, "name", raw, url, "", 1)
            val author = field(ruleBookInfo, "author", raw, url, "", 1)
            val cover = field(ruleBookInfo, "coverUrl", raw, url, "", 1)
            val intro = field(ruleBookInfo, "intro", raw, url, "", 1)
            val kind = field(ruleBookInfo, "kind", raw, url, "", 1)
            val wordCount = field(ruleBookInfo, "wordCount", raw, url, "", 1)
            SourceResult.Success(
                SearchBook(
                    id = url,
                    sourceId = config.id,
                    title = title?.let(::cleanText) ?: "",
                    author = author?.let(::cleanText).orEmpty(),
                    cover = cover?.takeIf { it.isNotBlank() }?.let { LegadoAnalyzer.resolveUrl(url, it) },
                    description = intro?.takeIf { it.isNotBlank() },
                    format = when {
                        config.type == "comic" -> "漫画"
                        kind?.contains("漫画") == true -> "漫画"
                        else -> config.download.defaultFormat.ifBlank { "" }
                    },
                    novelInfo = if (config.type == "comic") null else com.example.source.NovelInfo(
                        synopsis = intro?.takeIf { it.isNotBlank() },
                        category = kind?.takeIf { it.isNotBlank() },
                        wordCount = wordCount?.takeIf { it.isNotBlank() },
                    ),
                )
            )
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
        }
    }

    // ───────────────────────────── 目录 ─────────────────────────────

    suspend fun chapters(bookId: String): SourceResult<List<ComicChapter>> = withContext(Dispatchers.IO) {
        try {
            val detailUrl = LegadoAnalyzer.resolveUrl(baseUrl, bookId)
            val detailRaw = fetch(detailUrl)
            val tocRule = ruleBookInfo.optString("tocUrl")
            val tocUrlRaw = if (tocRule.isNotBlank()) field(ruleBookInfo, "tocUrl", detailRaw, detailUrl, "", 1) else null
            var pageUrl = detailUrl
            var raw = detailRaw
            if (!tocUrlRaw.isNullOrBlank()) {
                val resolved = LegadoAnalyzer.resolveUrl(detailUrl, tocUrlRaw)
                if (resolved != detailUrl) {
                    try {
                        raw = fetch(resolved)
                        pageUrl = resolved
                        SourceLog.log(config.name, "目录页跳转 → ${resolved.take(120)}")
                    } catch (e: Exception) {
                        SourceLog.log(config.name, "目录页跳转失败，回退详情页: ${e.message}")
                    }
                }
            }
            val listRule = ruleToc.optString("chapterList")
            if (listRule.isBlank()) return@withContext SourceResult.Error(SourceException.ParseError("书源未配置目录规则"))
            val items = LegadoAnalyzer.evalList(listRule, raw, pageUrl, "", 1, jsLib)
            val isVolumeRule = ruleToc.optString("isVolume")
            val volumeRule = ruleToc.optString("isVolume")
            val chapters = items.mapNotNull { item ->
                if (volumeRule.isNotBlank()) {
                    val isVol = field(ruleToc, "isVolume", item, pageUrl, "", 1)
                    if (isVol.equals("true", ignoreCase = true)) return@mapNotNull null
                }
                val name = field(ruleToc, "chapterName", item, pageUrl, "", 1)?.ifBlank { null }
                    ?: fallbackTitle(item) ?: return@mapNotNull null
                val href = field(ruleToc, "chapterUrl", item, pageUrl, "", 1)?.ifBlank { null }
                    ?: fallbackHref(item) ?: return@mapNotNull null
                ComicChapter(
                    id = LegadoAnalyzer.resolveUrl(pageUrl, href),
                    title = cleanText(name),
                )
            }
            val reverse = ruleToc.optBoolean("reverseToc", false)
            val ordered = if (reverse) chapters.reversed() else chapters
            SourceLog.log(config.name, "目录 ${ordered.size} 章 ← ${bookId.take(80)}")
            if (ordered.isEmpty() && isVolumeRule.isNotBlank()) Unit
            SourceResult.Success(ordered)
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
        }
    }

    // ───────────────────────────── 正文 ─────────────────────────────

    suspend fun chapterText(chapterId: String): SourceResult<String> = withContext(Dispatchers.IO) {
        try {
            val url = LegadoAnalyzer.resolveUrl(baseUrl, chapterId)
            val raw = fetch(url)
            val contentRule = ruleContent.optString("content")
            if (contentRule.isBlank()) return@withContext SourceResult.Error(SourceException.ParseError("书源未配置正文规则"))
            val values = LegadoAnalyzer.evalList(contentRule, raw, url, "", 1, jsLib)
            var text = buildChapterText(values, url)
            val replaceRegex = ruleContent.optString("replaceRegex")
            if (replaceRegex.isNotBlank()) text = applyReplaceRegex(text, replaceRegex)
            text = text.trim()
            if (text.isBlank()) {
                SourceLog.log(config.name, "正文无文字 ← ${chapterId.take(80)}（规则可能失效）")
                SourceResult.Error(SourceException.ParseError("本章内容为空（正文规则可能失效）"))
            } else {
                SourceLog.log(config.name, "正文 ${text.length} 字 ← ${chapterId.take(80)}")
                SourceResult.Success(text)
            }
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
        }
    }

    suspend fun chapterImages(chapterId: String): SourceResult<List<String>> = withContext(Dispatchers.IO) {
        try {
            val url = LegadoAnalyzer.resolveUrl(baseUrl, chapterId)
            val raw = fetch(url)
            val contentRule = ruleContent.optString("content")
            if (contentRule.isBlank()) return@withContext SourceResult.Error(SourceException.ParseError("书源未配置正文规则"))
            val values = LegadoAnalyzer.evalList(contentRule, raw, url, "", 1, jsLib)
            val images = values.flatMap { extractImageUrls(it) }
                .mapNotNull { runCatching { LegadoAnalyzer.resolveUrl(url, it) }.getOrNull() }
                .filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
                .distinct()
            if (images.isEmpty()) {
                SourceLog.log(config.name, "正文无图片 ← ${chapterId.take(80)}（可能是文本书源或规则失效）")
                SourceResult.Error(SourceException.ParseError("该章节没有可读取的图片（若为文本书源，请前往详情页下载原文件）"))
            } else SourceResult.Success(images)
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
        }
    }

    private fun buildChapterText(values: List<String>, pageUrl: String): String {
        if (values.isEmpty()) return ""
        val out = ArrayList<String>()
        for (value in values) {
            val v = value.trim()
            if (v.isEmpty()) continue
            if (looksLikeHtml(v)) {
                val normalized = SourceBodyNormalizer.normalizeBlock(v)
                if (normalized.isNotBlank()) out.add(normalized)
            } else {
                val decoded = SourceBodyNormalizer.decodeText(v)
                decoded.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add(it) }
            }
        }
        return out.joinToString("\n\n")
    }

    private fun looksLikeHtml(v: String): Boolean =
        Regex("""</?(p|div|br|span|a|img|section|article|h\d|li|ul|ol|strong|em|b|i|font|pre)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(v)

    private fun applyReplaceRegex(text: String, rule: String): String {
        val parts = rule.split("##")
        if (parts.size < 2) return text
        return try {
            Regex(parts[0]).replace(text, parts.getOrElse(1) { "" })
        } catch (_: Exception) {
            text
        }
    }

    private fun extractImageUrls(value: String): List<String> {
        val v = value.trim()
        if (v.isEmpty()) return emptyList()
        if (Regex("""<(img|amp-img|mip-img|source)\b""", RegexOption.IGNORE_CASE).containsMatchIn(v)) {
            val fragment = Jsoup.parseBodyFragment(v)
            val htmlUrls = fragment.select("img, amp-img, mip-img, source").mapNotNull { el ->
                el.attr("data-src").ifBlank { el.attr("data-original") }.ifBlank { el.attr("data-lazy-src") }
                    .ifBlank { el.attr("src") }.ifBlank { el.attr("data-url") }.trim().ifBlank { null }
            }
            if (htmlUrls.isNotEmpty()) return htmlUrls
        }
        return Regex("""https?://[^\s"'<>\\]+""").findAll(v).map { it.value.trimEnd(',', ';', ']', '}') }.toList()
    }

    // ───────────────────────────── 通用 ─────────────────────────────

    private suspend fun field(obj: JSONObject, key: String, item: String, pageUrl: String, keyword: String, page: Int): String? {
        val rule = obj.optString(key).trim()
        if (rule.isEmpty()) return null
        return try {
            LegadoAnalyzer.evalFirst(rule, item, pageUrl, keyword, page, jsLib)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun fallbackTitle(item: String): String? {
        val text = if (item.trimStart().startsWith("{") || item.trimStart().startsWith("[")) {
            runCatching { JSONObject(item.trim()) }.getOrNull()?.let { obj ->
                listOf("name", "title", "bookName", "chapterName").firstNotNullOfOrNull { k ->
                    obj.optString(k).takeIf { it.isNotBlank() }
                }
            }
        } else null
        return (text ?: Jsoup.parseBodyFragment(item).text()).trim().ifBlank { null }
    }

    private fun fallbackHref(item: String): String? {
        if (item.trimStart().startsWith("{") || item.trimStart().startsWith("[")) {
            runCatching { JSONObject(item.trim()) }.getOrNull()?.let { obj ->
                listOf("url", "bookUrl", "chapterUrl", "href", "link").firstNotNullOfOrNull { k ->
                    obj.optString(k).takeIf { it.isNotBlank() }
                }?.let { return it }
            }
        }
        val doc = Jsoup.parseBodyFragment(item)
        return (doc.selectFirst("a[href]")?.attr("href") ?: doc.selectFirst("[href]")?.attr("href"))
            ?.trim()?.ifBlank { null }
    }

    private fun cleanText(value: String): String = value.replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()

    private fun parseHeaders(raw: String): Map<String, String> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        if (text.startsWith("{")) {
            runCatching { JSONObject(text) }.getOrNull()?.let { obj ->
                obj.keys().forEach { k ->
                    val v = obj.opt(k)?.toString().orEmpty()
                    if (k.isNotBlank() && v.isNotBlank()) out[k.trim()] = v
                }
                return out
            }
        }
        text.lines().forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val name = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) out[name] = value
            }
        }
        return out
    }

    private suspend fun fetch(
        url: String,
        method: String = "GET",
        body: String? = null,
        charset: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): String {
        val builder = Request.Builder().url(url)
        val merged = LinkedHashMap<String, String>()
        merged.putAll(parseHeaders(rules.header))
        merged.putAll(config.search.headers)
        merged.putAll(headers)
        if (merged.keys.none { it.equals("User-Agent", true) }) builder.header("User-Agent", defaultUa)
        if (merged.keys.none { it.equals("Accept-Language", true) }) builder.header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        merged.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) builder.header(k, v) }
        if (method.equals("POST", true)) {
            val payload = body.orEmpty()
            val media = if (payload.trimStart().startsWith("{") || payload.trimStart().startsWith("[")) {
                "application/json; charset=utf-8"
            } else {
                "application/x-www-form-urlencoded; charset=utf-8"
            }
            builder.post(payload.toRequestBody(media.toMediaType()))
        } else {
            builder.get()
        }
        SourceLog.log(config.name, "请求 $method ${url.take(120)}")
        return client.newCall(builder.build()).executeCancellable().use { response ->
            if (!response.isSuccessful) {
                SourceLog.log(config.name, "HTTP ${response.code} ← $method ${url.take(120)}")
                throw SourceException.NetworkError("HTTP ${response.code} @ ${url.take(160)}")
            }
            val text = response.readSourceText(fallback = charset?.ifBlank { null })
            SourceResponse.problem(text)?.let { throw SourceException.ParseError(it) }
            text
        }
    }
}
