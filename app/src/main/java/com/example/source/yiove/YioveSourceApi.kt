package com.example.source.yiove

import com.example.source.SharedHttpTransport
import com.example.source.importer.SourceImporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class YioveSourceItem(
    val id: String,
    val name: String,
    val url: String,
    val description: String,
    val viewTotal: Int,
    val valid: Boolean,
)

data class YioveSourcePage(
    val items: List<YioveSourceItem>,
    val page: Int,
    val pages: Int,
    val total: Int,
)

data class YioveCompatibility(
    val index: Int,
    val name: String,
    val compatible: Boolean,
    val reason: String? = null,
    val url: String = "",
) {
    val normalizedUrl: String get() = YioveSourceApi.normalizeUrl(url)
}

data class YioveImportPreview(
    val compatibleJson: String,
    val items: List<YioveCompatibility>,
    val compatibleCount: Int = items.count { it.compatible },
)

/**
 * Yiove 书源仓库（shuyuan.yiove.com，开源阅读 Legado 书源合集）。
 *
 * 公开接口：
 * - GET /shuyuan/book-sources?page=&page_size=                列表
 * - GET /shuyuan/search?search_key=&search_type=book-sources  搜索
 * - GET /import/book-source/{id}                              单个书源 JSON（可直接导入）
 * - GET /import/book-sources/{page}-{size}                    整页书源 JSON 数组
 * - GET /import/book-source-search/{page}-{size}/{keyword}    搜索结果的整页 JSON 数组
 *
 * ⚠️ `/import/book-sources/{page}-{size}` 会剔除当前仓库里已经没有导入数据、
 * 或本身不受支持的源再补齐页尾，因此它的顺序与 `/shuyuan/book-sources` 列表
 * **不保证一一对应**（实测第 3 页起就会错位）。所以兼容判定必须按 URL 匹配，
 * 绝不能按数组下标对齐；列表里有、导入数据里没有的源就是无法导入的源。
 */
object YioveSourceApi {
    private const val BASE = "https://shuyuan-api.yiove.com"
    private val client by lazy {
        SharedHttpTransport.builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()
    }

    fun singleImportUrl(id: String): String = "$BASE/import/book-source/${URLEncoder.encode(id, "UTF-8")}"

    fun pageImportUrl(page: Int, size: Int): String = "$BASE/import/book-sources/$page-$size"

    fun searchImportUrl(page: Int, size: Int, keyword: String): String =
        "$BASE/import/book-source-search/$page-$size/${URLEncoder.encode(keyword.trim(), "UTF-8")}"

    suspend fun page(page: Int, size: Int = PAGE_SIZE): Result<YioveSourcePage> =
        load("$BASE/shuyuan/book-sources?page=$page&page_size=$size")

    suspend fun search(keyword: String, page: Int, size: Int = PAGE_SIZE): Result<YioveSourcePage> =
        load("$BASE/shuyuan/search?search_key=${URLEncoder.encode(keyword.trim(), "UTF-8")}&search_type=book-sources&page=$page&page_size=$size")

    /**
     * 读取整页书源并在本地判定哪些能导入，避免把 JS/WebView/有声/影视源误报成“导入失败”。
     *
     * [pageItems] 传入当前列表页展示的条目时，返回的兼容列表与它严格一一对应：
     * 列表里找不到导入数据、或已标记失效的源会明确标成不可导入，`compatibleJson`
     * 也只包含当前页真正能导入且不重复的源（批量“自动添加”不会混入别页或坏源）。
     */
    suspend fun preview(
        page: Int,
        size: Int = PAGE_SIZE,
        keyword: String? = null,
        pageItems: List<YioveSourceItem> = emptyList(),
    ): Result<YioveImportPreview> {
        val raw = loadText(if (keyword.isNullOrBlank()) pageImportUrl(page, size) else searchImportUrl(page, size, keyword))
            .getOrElse { return Result.failure(it) }
        val aligned = alignPreview(raw, pageItems)
        if (pageItems.isEmpty()) return Result.success(aligned)
        // 整页导入接口偶尔会漏掉列表里仍存在的书源（分页错位）。对这些条目单独走
        // `/import/book-source/{id}` 校验：能导入的补进批量 JSON，确实不可导入的标原因。
        val missing = pageItems.withIndex().filter { (index, item) ->
            item.valid && aligned.items.getOrNull(index)?.let { it.reason?.contains(MISSING_REASON) == true } == true
        }
        if (missing.isEmpty()) return Result.success(aligned)
        val resolved = withContext(Dispatchers.IO) {
            coroutineScope {
                missing.map { (index, item) ->
                    async { Triple(index, item, resolveSingle(item)) }
                }.awaitAll()
            }
        }
        val compatible = JSONArray(aligned.compatibleJson)
        val added = HashSet<String>()
        for (i in 0 until compatible.length()) {
            compatible.optJSONObject(i)?.let { obj ->
                val url = normalizeUrl(obj.optString("bookSourceUrl"))
                if (url.isNotBlank()) added.add(url)
            }
        }
        val items = aligned.items.toMutableList()
        for ((index, item, single) in resolved) {
            val (obj, reason) = single
            if (obj != null && reason == null) {
                val key = normalizeUrl(item.url).ifBlank { normalizeUrl(obj.optString("bookSourceUrl")) }
                if (key.isBlank() || added.add(key)) compatible.put(obj)
                items[index] = YioveCompatibility(index, item.name, true, null, item.url)
            } else {
                items[index] = YioveCompatibility(
                    index, item.name, false, reason ?: "该源无法导入", item.url
                )
            }
        }
        return Result.success(YioveImportPreview(compatible.toString(), items, compatible.length()))
    }

    private const val MISSING_REASON = "仓库未提供可导入数据"

    /** 单个书源 JSON：返回 (对象, 不可导入原因)；对象为 null 表示拉取/解析失败。 */
    private suspend fun resolveSingle(item: YioveSourceItem): Pair<JSONObject?, String?> {
        val raw = loadText(singleImportUrl(item.id)).getOrNull() ?: return null to "书源详情获取失败"
        val obj = try {
            val trimmed = raw.trimStart()
            if (trimmed.startsWith("[")) JSONArray(raw).optJSONObject(0) else JSONObject(raw)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null to "书源格式异常"
        return obj to SourceImporter.sourceIncompatibility(obj)
    }

    /** 纯函数解析，便于测试：把导入接口返回的 JSON 与列表页条目按 URL 对齐。 */
    internal fun alignPreview(raw: String, pageItems: List<YioveSourceItem> = emptyList()): YioveImportPreview {
        val root = if (raw.trimStart().startsWith("[")) JSONArray(raw) else JSONArray().put(JSONObject(raw))
        val payload = ArrayList<Pair<JSONObject, YioveCompatibility>>()
        val byUrl = HashMap<String, Pair<JSONObject, YioveCompatibility>>()
        val seenKeys = HashSet<String>()
        for (i in 0 until root.length()) {
            val obj = root.optJSONObject(i) ?: continue
            val name = obj.optString("bookSourceName", obj.optString("name", "未命名书源"))
            val url = obj.optString("bookSourceUrl", obj.optString("baseUrl", ""))
            val key = normalizeUrl(url).ifBlank { "name:${name.trim()}" }
            // 同一站点在仓库里常有多个条目，注册时共享同一个书源 id；自动导入只保留第一个。
            if (!seenKeys.add(key)) continue
            val reason = SourceImporter.sourceIncompatibility(obj)
            val compat = YioveCompatibility(i, name, reason == null, reason, url)
            payload.add(obj to compat)
            if (key.isNotBlank() && !key.startsWith("name:")) byUrl[key] = obj to compat
        }
        if (pageItems.isEmpty()) {
            val compatible = JSONArray()
            payload.forEach { (obj, compat) -> if (compat.compatible) compatible.put(obj) }
            return YioveImportPreview(compatible.toString(), payload.map { it.second }, compatible.length())
        }
        val matches = pageItems.map { item ->
            val key = normalizeUrl(item.url)
            (if (key.isNotBlank()) byUrl[key] else null)
                ?: payload.firstOrNull { (_, compat) -> compat.name.trim() == item.name.trim() }
        }
        val items = pageItems.mapIndexed { index, item ->
            val match = matches[index]
            when {
                !item.valid -> YioveCompatibility(index, item.name, false, "书源已下架或失效，仓库未提供导入数据", item.url)
                match == null -> YioveCompatibility(index, item.name, false, "$MISSING_REASON（无法导入）", item.url)
                else -> match.second.copy(index = index, name = item.name)
            }
        }
        val compatible = JSONArray()
        val added = HashSet<String>()
        pageItems.forEachIndexed { index, item ->
            val match = matches[index] ?: return@forEachIndexed
            if (!item.valid || !match.second.compatible) return@forEachIndexed
            val key = normalizeUrl(item.url).ifBlank { match.second.name.trim() }
            if (added.add(key)) compatible.put(match.first)
        }
        return YioveImportPreview(compatible.toString(), items, compatible.length())
    }

    /** 列表接口与导入接口的同一站点可能带协议 / www / 末尾斜杠差异。 */
    internal fun normalizeUrl(raw: String): String = raw.trim().lowercase()
        .removePrefix("https://").removePrefix("http://")
        .removePrefix("www.")
        .trimEnd('/')

    private suspend fun load(url: String): Result<YioveSourcePage> = loadText(url).map { body ->
        val root = JSONObject(body)
        val array = root.optJSONArray("items") ?: JSONArray()
        val items = (0 until array.length()).mapNotNull { i ->
            val item = array.optJSONObject(i) ?: return@mapNotNull null
            val id = item.optString("id")
            val name = item.optString("name")
            if (id.isBlank() || name.isBlank()) null else YioveSourceItem(
                id = id,
                name = name,
                url = item.optString("url"),
                description = item.optString("description").takeUnless { it == "null" }.orEmpty(),
                viewTotal = item.optInt("view_total"),
                valid = item.optBoolean("is_valid", true),
            )
        }
        YioveSourcePage(
            items = items,
            page = root.optInt("page", 1),
            pages = root.optInt("pages", 1).coerceAtLeast(1),
            total = root.optInt("total", items.size),
        )
    }

    private suspend fun loadText(url: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) SakiReader")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("书源仓库返回 HTTP ${response.code}")
                response.body?.string().orEmpty().also { if (it.isBlank()) error("书源仓库返回内容为空") }
            }
        }
    }

    const val PAGE_SIZE = 20
}
