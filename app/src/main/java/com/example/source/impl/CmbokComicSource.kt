package com.example.source.impl

import android.content.Context
import android.net.Uri
import androidx.annotation.Keep
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.HtmlExploreRule
import com.example.source.HtmlSearchRule
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.executeCancellable
import com.example.source.readSourceText
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import com.example.source.SourceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID

/**
 * Saki Reader：Cmbok 漫画源配置执行器（`{ "version":1, "sources":[ {type:"config", config:{...}} ] }`）。
 *
 * 用户提供的 `base-encrypt.json` 是 Cmbok 的 `CMS1` 加密源包。本项目能解密时（见 [CmbokPack]）
 * 直接解出明文配置；无法解密时也可以在书源管理中粘贴/导入同格式的明文 cmbok 配置（例如社区公开的
 * `cmbok-comic` / `base.json` 等），这里负责把 `type:"config"` 的网页源完整执行：
 * 搜索 / 分类浏览 / 详情 / 章节 / 图片，支持 `search_url` 模板与 POST、`img_attr`、`img_referer`、
 * `url_rewrites`、`chapter_url_pattern` 等字段（字段语义对齐 Cmbok `source_definition.dart`）。
 */
@Keep
data class CmbokRunningConfig(val rawJson: String)

class CmbokComicSource(
    private val context: Context,
    private val sourceJson: String,
) : ComicSource {

    private val cfg: JSONObject = runCatching { JSONObject(sourceJson) }.getOrElse { JSONObject() }

    private val cfgName: String = cfg.optString("name").ifBlank { "漫画源" }
    private val baseUrl: String = cfg.optString("url").trim().let { if (it.endsWith("/")) it else "$it/" }

    override val id: String = "cmbok_" + cfgName.lowercase()
        .replace(Regex("[^a-z0-9\\u4e00-\\u9fff]+"), "_").trim('_').ifBlank { UUID.randomUUID().toString().take(8) }
    override val name: String = cfgName
    override val supportsInlineArtwork: Boolean = true
    override val capabilities = SourceCapabilities(
        supportComic = true,
        supportOnlineText = false,
        supportDownload = true,
        supportSearch = cfg.optString("search_url").isNotBlank() || cfg.optString("search_result_dom").isNotBlank(),
    )

    private val app get() = context.applicationContext
    private val requestClient = com.example.source.SharedHttpTransport.builder()
        .connectTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    // ───────────────────────────── HTTP 基础 ─────────────────────────────

    private fun absUrl(raw: String): String {
        val u = raw.trim()
        if (u.startsWith("http://", true) || u.startsWith("https://", true)) return u
        return if (u.startsWith("/")) {
            val schemeEnd = baseUrl.indexOf("://")
            val hostEnd = baseUrl.indexOf('/', schemeEnd + 3)
            (if (hostEnd >= 0) baseUrl.substring(0, hostEnd) else baseUrl.trimEnd('/')) + u
        } else baseUrl + u.removePrefix("./")
    }

    private fun applyUrlRewrites(url: String): String {
        val rewrites = cfg.optJSONArray("url_rewrites") ?: return url
        var out = url
        for (i in 0 until rewrites.length()) {
            val item = rewrites.optJSONObject(i) ?: continue
            val from = item.optString("from").ifBlank { return out }
            val to = item.optString("to")
            if (out.contains(from)) out = out.replace(from, to)
        }
        return out
    }

    private fun requestHeaders(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        out["User-Agent"] = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        out["Accept-Language"] = "zh-CN,zh;q=0.9"
        cfg.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> h.optString(k).takeIf { it.isNotBlank() }?.let { out[k] = it } } }
        out.putAll(extra)
        return out
    }

    private suspend fun getHtml(url: String, headers: Map<String, String> = emptyMap(), postBody: String? = null, contentType: String? = null): String {
        var builder = okhttp3.Request.Builder().url(url)
        requestHeaders(headers).forEach { (k, v) -> builder.header(k, v) }
        if (postBody != null) {
            val media = (contentType ?: "application/x-www-form-urlencoded; charset=utf-8").toMediaType()
            builder.post(postBody.toRequestBody(media))
        } else builder.get()
        return requestClient.newCall(builder.build()).executeCancellable().use { resp ->
            if (!resp.isSuccessful) throw SourceException.NetworkError("HTTP ${resp.code}")
            val text = resp.readSourceText(fallback = cfg.optString("encoding").ifBlank { null })
            text
        }
    }

    private fun selectList(doc: Document, selector: String): List<Element> = runCatching { doc.select(selector).toList() }.getOrDefault(emptyList())

    private fun selectFirst(doc: Element, selector: String): Element? = runCatching {
        if (selector.isBlank()) null else doc.selectFirst(selector)
    }.getOrNull()

    private fun text(el: Element?, selector: String? = null): String {
        if (el == null) return ""
        val target = selector?.takeIf { it.isNotBlank() }?.let { selectFirst(el, it) } ?: el
        return target.text().trim()
    }

    private fun attr(el: Element?, selector: String?, attribute: String): String {
        if (el == null) return ""
        val target = selector?.takeIf { it.isNotBlank() }?.let { selectFirst(el, it) } ?: el
        val value = target.attr(attribute).trim()
        return if (value.startsWith("data:")) "" else value
    }

    // ───────────────────────────── 搜索 ─────────────────────────────

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = withContext(Dispatchers.IO) {
        val searchUrl = cfg.optString("search_url").trim()
        val resultDom = cfg.optString("search_result_dom").trim()
        if (searchUrl.isBlank() && cfg.optString("search_list_field").isBlank()) {
            return@withContext SourceResult.Success(emptyList())
        }
        try {
            val q = encode(keyword, cfg.optString("search_encoding").ifBlank { "utf-8" })
            val method = cfg.optString("search_method").uppercase()
            val jsonListField = cfg.optString("search_list_field").trim()
            val url = absUrl(searchUrl.replace("{q}", q).replace("{page}", "1"))
            val headers = LinkedHashMap<String, String>()
            headers["Referer"] = baseUrl
            if (method == "POST" && jsonListField.isBlank()) {
                val form = LinkedHashMap<String, String>()
                cfg.optJSONObject("search_post_body")?.let { body ->
                    body.keys().forEach { k -> form[k] = body.optString(k).replace("{q}", keyword).replace("{page}", "1") }
                }
                val encoded = form.entries.joinToString("&") { "${encode(it.key, "utf-8")}=${encode(it.value, "utf-8")}" }
                val html = getHtml(url, headers, encoded, "application/x-www-form-urlencoded; charset=utf-8")
                return@withContext SourceResult.Success(parseSearchHtml(html, resultDom))
            }
            if (method == "POST" && jsonListField.isNotBlank()) {
                val body = cfg.optJSONObject("search_post_body")?.let { b ->
                    val out = JSONObject()
                    b.keys().forEach { k -> out.put(k, b.opt(k).toString().replace("{q}", keyword).replace("{page}", "1")) }
                    out.toString()
                } ?: JSONObject().put("keyword", keyword).toString()
                val text = getHtml(url, headers, body, "application/json; charset=utf-8")
                return@withContext SourceResult.Success(parseSearchJson(text, jsonListField))
            }
            val html = getHtml(url, headers)
            if (jsonListField.isNotBlank()) return@withContext SourceResult.Success(parseSearchJson(html, jsonListField))
            SourceResult.Success(parseSearchHtml(html, resultDom))
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
        }
    }

    private fun parseSearchHtml(html: String, resultDom: String): List<SearchBook> {
        if (resultDom.isBlank()) return emptyList()
        val doc = Jsoup.parse(html, baseUrl)
        val titleDom = cfg.optString("search_title_dom").trim()
        val coverDom = cfg.optString("search_cover_dom").trim()
        val urlDom = cfg.optString("search_manga_url_dom").trim()
        return selectList(doc, resultDom).mapNotNull { item ->
            val title = text(item, titleDom).ifBlank { text(item) }
            val href = attr(item, urlDom.ifBlank { "a" }, "href").ifBlank { attr(item, "a", "href") }
            if (title.isBlank() || href.isBlank()) return@mapNotNull null
            val cover = attr(item, coverDom, "src").ifBlank { attr(item, coverDom, "data-src") }.ifBlank { attr(item, coverDom, "data-original") }
            SearchBook(
                id = absUrl(href),
                sourceId = id,
                title = title,
                author = text(item, cfg.optString("search_author_dom").ifBlank { null }),
                cover = cover.takeIf { it.isNotBlank() }?.let { applyUrlRewrites(absUrl(it)) },
                format = "漫画",
            )
        }
    }

    private fun parseSearchJson(text: String, listField: String): List<SearchBook> {
        val fields = cfg.optJSONObject("search_json_fields") ?: JSONObject()
        val items = jsonPathList(text, listField)
        return items.mapNotNull { item ->
            val title = jsonField(item, fields.optString("title").ifBlank { "title" })
            val url = jsonField(item, fields.optString("url").ifBlank { "url" })
            if (title.isBlank() || url.isBlank()) return@mapNotNull null
            val cover = jsonField(item, fields.optString("cover").ifBlank { "cover" })
            SearchBook(
                id = absUrl(url),
                sourceId = id,
                title = title,
                author = jsonField(item, fields.optString("author").ifBlank { "author" }),
                cover = cover.takeIf { it.isNotBlank() }?.let { applyUrlRewrites(absUrl(it)) },
                format = "漫画",
            )
        }
    }

    // ───────────────────────────── 发现 / 分类 ─────────────────────────────

    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<com.example.discover.DiscoverCatalog> {
        val cats = cfg.optJSONArray("categories") ?: return SourceResult.Success(com.example.discover.DiscoverCatalog(feeds = emptyList(), declared = true))
        val labels = ArrayList<String>()
        for (i in 0 until cats.length()) cats.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { labels.add(it) }
        return SourceResult.Success(
            com.example.discover.DiscoverCatalog(
                feeds = labels.mapIndexed { idx, label -> com.example.discover.DiscoverFeed("cmbok:$idx", label, null) },
                declared = true, explicit = true,
            )
        )
    }

    override suspend fun discover(query: com.example.discover.DiscoverQuery): SourceResult<com.example.discover.DiscoverPage> = withContext(Dispatchers.IO) {
        try {
            val cats = cfg.optJSONArray("categories") ?: JSONArray()
            val slug = query.feedId?.removePrefix("cmbok:")?.toIntOrNull()?.let { cats.optJSONObject(it) }
                ?: cats.optJSONObject(0) ?: return@withContext SourceResult.Success(com.example.discover.DiscoverPage(supported = false))
            val catUrl = cfg.optString("category_url").trim()
            if (catUrl.isBlank()) return@withContext SourceResult.Success(com.example.discover.DiscoverPage(supported = false))
            val pageUrl = if (query.page <= 1) catUrl.replace("{slug}", slug.optString("value"))
            else cfg.optString("category_page_url").trim().replace("{slug}", slug.optString("value")).replace("{page}", (query.page - 1).toString())
            val html = getHtml(absUrl(pageUrl), mapOf("Referer" to baseUrl))
            val doc = Jsoup.parse(html, baseUrl)
            val listDom = cfg.optString("category_list_dom").trim()
            val titleDom = cfg.optString("category_title_dom").trim()
            val coverDom = cfg.optString("category_cover_dom").trim()
            val urlDom = cfg.optString("category_url_dom").trim()
            val entries = selectList(doc, listDom).mapIndexedNotNull { index, item ->
                val title = text(item, titleDom).ifBlank { text(item) }
                val href = attr(item, urlDom.ifBlank { "a" }, "href").ifBlank { attr(item, "a", "href") }
                if (title.isBlank() || href.isBlank()) return@mapIndexedNotNull null
                val cover = attr(item, coverDom, "src").ifBlank { attr(item, coverDom, "data-src") }.ifBlank { attr(item, coverDom, "data-original") }
                val book = SearchBook(
                    id = absUrl(href), sourceId = id, title = title, author = "",
                    cover = cover.takeIf { it.isNotBlank() }?.let { applyUrlRewrites(absUrl(it)) },
                    format = "漫画",
                )
                com.example.discover.DiscoverEntry(book, nativeOrder = query.offset + index, native = true, origin = slug.optString("name"))
            }
            val hasNext = cfg.optString("category_next_page_dom").isNotBlank() && selectFirst(doc, cfg.optString("category_next_page_dom")) != null
            SourceResult.Success(com.example.discover.DiscoverPage(entries, hasMore = hasNext, native = true))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("发现列表失败: ${e.message}", e))
        }
    }

    // ───────────────────────────── 详情 / 章节 / 图片 ─────────────────────────────

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> = withContext(Dispatchers.IO) {
        try {
            val html = getHtml(absUrl(bookId), mapOf("Referer" to baseUrl))
            val doc = Jsoup.parse(html, baseUrl)
            val title = text(doc, cfg.optString("comic_name_dom")) .ifBlank { text(doc.selectFirst("h1") ?: doc) }
            val author = text(doc, cfg.optString("comic_author_dom"))
            val desc = text(doc, cfg.optString("comic_desc_dom"))
            val cover = attr(doc, cfg.optString("comic_cover_dom"), "src").ifBlank { attr(doc, cfg.optString("comic_cover_dom"), "data-src") }
            val tags = text(doc, cfg.optString("comic_tags_dom"))
            SourceResult.Success(
                SearchBook(
                    id = absUrl(bookId), sourceId = id, title = title, author = author,
                    cover = cover.takeIf { it.isNotBlank() }?.let { applyUrlRewrites(absUrl(it)) },
                    description = desc.takeIf { it.isNotBlank() },
                    format = "漫画",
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

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = withContext(Dispatchers.IO) {
        try {
            val html = getHtml(absUrl(bookId), mapOf("Referer" to baseUrl))
            val doc = Jsoup.parse(html, baseUrl)
            val nameDom = cfg.optString("chapter_name_dom").trim()
            val linkDom = cfg.optString("chapter_link_dom").trim()
            val pattern = cfg.optString("chapter_url_pattern").trim()
            val links = if (linkDom.isNotBlank()) selectList(doc, linkDom) else doc.select("a[href]")
            val chapters = links.mapNotNull { el ->
                val href = el.attr("href").trim()
                if (href.isBlank() || href.startsWith("javascript:") || href == "#") return@mapNotNull null
                if (pattern.isNotBlank() && !href.contains(pattern)) return@mapNotNull null
                val title = if (nameDom.isNotBlank()) text(el, nameDom).ifBlank { text(el) } else text(el)
                if (title.isBlank()) return@mapNotNull null
                ComicChapter(id = absUrl(href), title = title)
            }.distinctBy { it.id }
            val ordered = orderChapters(chapters)
            if (ordered.isEmpty()) SourceResult.Error(SourceException.ParseError("未解析到章节列表"))
            else SourceResult.Success(ordered)
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
        }
    }

    /** 按章节号排序（正序）；解析不到章节号时倒序（多数漫画站新章在前）。 */
    private fun orderChapters(chapters: List<ComicChapter>): List<ComicChapter> {
        val numbers = chapters.map { chapterNumber(it.title) }
        return if (numbers.any { it != null } && numbers.zipWithNext().all { (a, b) -> (a ?: 0) <= (b ?: 0) }) chapters
        else if (numbers.any { it != null } && numbers.zipWithNext().all { (a, b) -> (a ?: 0) >= (b ?: 0) }) chapters.reversed()
        else chapters.reversed()
    }

    private fun chapterNumber(title: String): Int? =
        Regex("(\\d+(?:\\.\\d+)?)").find(title)?.groupValues?.get(1)?.substringBefore('.')?.toIntOrNull()

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> = withContext(Dispatchers.IO) {
        try {
            val html = getHtml(absUrl(chapterId), mapOf("Referer" to baseUrl))
            val doc = Jsoup.parse(html, baseUrl)
            val imgDom = cfg.optString("img_dom").trim()
            val imgAttr = cfg.optString("img_attr").trim().ifBlank { "src" }
            val elements = if (imgDom.isNotBlank()) selectList(doc, imgDom) else doc.select("img")
            val images = elements.mapNotNull { el ->
                val raw = el.attr(imgAttr).ifBlank { el.attr("src") }.ifBlank { el.attr("data-src") }.ifBlank { el.attr("data-original") }.trim()
                if (raw.isBlank()) null else applyUrlRewrites(absUrl(raw))
            }.filter { it.startsWith("http://", true) || it.startsWith("https://", true) }.distinct()
            if (images.isEmpty()) SourceResult.Error(SourceException.ParseError("该章节没有可读取的图片"))
            else SourceResult.Success(images)
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
        }
    }

    override suspend fun getCoverHeaders(url: String): Map<String, String> = imageHeaders()

    override suspend fun getChapterImageHeaders(chapterId: String, urls: List<String>): Map<String, Map<String, String>> {
        val headers = imageHeaders()
        return if (headers.isEmpty()) emptyMap() else urls.associateWith { headers }
    }

    private fun imageHeaders(): Map<String, String> {
        val referer = cfg.optString("img_referer").trim()
        return when {
            referer == "none" -> emptyMap()
            referer.isNotBlank() -> mapOf("Referer" to referer)
            else -> mapOf("Referer" to baseUrl)
        }
    }

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
        SourceResult.Error(SourceException.ParseError("cmbok 源不支持整本打包下载"))

    override suspend fun login(credential: com.example.source.LoginCredential): SourceResult<Boolean> = SourceResult.Success(false)
    override suspend fun logout() {}
    override suspend fun isLoggedIn(): Boolean = false

    // ───────────────────────────── JSON 工具 ─────────────────────────────

    private fun encode(value: String, charset: String): String = try {
        URLEncoder.encode(value, charset)
    } catch (_: Exception) {
        URLEncoder.encode(value, "UTF-8")
    }

    private fun jsonPathList(text: String, path: String): List<Any> {
        val root = runCatching { org.json.JSONTokener(text).nextValue() }.getOrNull() ?: return emptyList()
        var cur: Any? = root
        if (path.isNotBlank()) {
            for (seg in path.split('.').filter { it.isNotBlank() }) {
                val idx = seg.toIntOrNull()
                cur = when {
                    cur is JSONObject -> cur.opt(seg)
                    cur is JSONArray && idx != null -> cur.opt(idx)
                    else -> null
                }
            }
        }
        return when (cur) {
            is JSONArray -> (0 until cur.length()).map { cur.opt(it) }
            is JSONObject -> listOf(cur)
            else -> emptyList()
        }.filter { it is JSONObject }
    }

    private fun jsonField(item: Any, expr: String): String {
        val obj = item as? JSONObject ?: return ""
        val e = expr.trim()
        if (e.isBlank()) return ""
        val m = Regex("^(\\w+(?:\\.\\w+)*)(?:\\[(\\d+)])?$").find(e)
        if (m != null) {
            var cur: Any? = obj
            for (seg in m.groupValues[1].split('.')) cur = (cur as? JSONObject)?.opt(seg)
            val idx = m.groupValues[2].toIntOrNull()
            if (idx != null) cur = (cur as? JSONArray)?.opt(idx)
            return cur?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
        }
        // {Field} 模板
        return Regex("\\{(\\w+)}").replace(e) { mm ->
            obj.optString(mm.groupValues[1]).let { if (it == "null") "" else it }
        }.trim()
    }
}
