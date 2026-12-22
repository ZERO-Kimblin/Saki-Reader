package com.example.source.yiove

import com.example.source.SharedHttpTransport
import com.example.source.importer.SourceImporter
import kotlinx.coroutines.Dispatchers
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
)

data class YioveImportPreview(
    val compatibleJson: String,
    val items: List<YioveCompatibility>,
) {
    val compatibleCount: Int get() = items.count { it.compatible }
}

/**
 * Yiove 书源仓库（shuyuan.yiove.com，开源阅读 Legado 书源合集）。
 *
 * 公开接口：
 * - GET /shuyuan/book-sources?page=&page_size=                列表
 * - GET /shuyuan/search?search_key=&search_type=book-sources  搜索
 * - GET /import/book-source/{id}                              单个书源 JSON（可直接导入）
 * - GET /import/book-sources/{page}-{size}                    整页书源 JSON 数组
 * - GET /import/book-source-search/{page}-{size}/{keyword}    搜索结果的整页 JSON 数组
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

    /** 读取整页书源并在本地判定哪些能导入，避免把 JS/WebView 源误报成“导入失败”。 */
    suspend fun preview(page: Int, size: Int = PAGE_SIZE, keyword: String? = null): Result<YioveImportPreview> =
        loadText(if (keyword.isNullOrBlank()) pageImportUrl(page, size) else searchImportUrl(page, size, keyword))
            .map { raw ->
                val compatible = JSONArray()
                val items = ArrayList<YioveCompatibility>()
                val root = if (raw.trimStart().startsWith("[")) JSONArray(raw) else JSONArray().put(JSONObject(raw))
                for (i in 0 until root.length()) {
                    val obj = root.optJSONObject(i) ?: continue
                    val reason = SourceImporter.sourceIncompatibility(obj)
                    val name = obj.optString("bookSourceName", obj.optString("name", "未命名书源"))
                    items.add(YioveCompatibility(i, name, reason == null, reason))
                    if (reason == null) compatible.put(obj)
                }
                YioveImportPreview(compatible.toString(), items)
            }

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
