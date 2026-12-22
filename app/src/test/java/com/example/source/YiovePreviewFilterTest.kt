package com.example.source

import com.example.source.yiove.YioveSourceApi
import com.example.source.yiove.YioveSourceItem
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Yiove 列表接口与整页导入接口顺序不可信（导入接口会剔除无效/不支持源后错位）。
 * 自动添加必须以 URL 对齐：列表里没有导入数据的源标成不可导入，重复站点只导入一次。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class YiovePreviewFilterTest {

    private fun legado(
        name: String,
        url: String,
        type: Int = 0,
        searchName: String = "class.a.0@text",
        toc: String? = "class.chapter",
    ): JSONObject {
        val ruleSearch = JSONObject().put("bookList", "class.item").put("name", searchName)
            .put("bookUrl", "class.a.0@href")
        val ruleToc = JSONObject().apply { if (toc != null) put("chapterList", toc) }
        val ruleContent = JSONObject().put("content", "@css:img@src")
        return JSONObject()
            .put("bookSourceName", name)
            .put("bookSourceType", type)
            .put("bookSourceUrl", url)
            .put("searchUrl", "/search?q={{key}}")
            .put("ruleSearch", ruleSearch.toString())
            .put("ruleToc", ruleToc.toString())
            .put("ruleContent", ruleContent.toString())
    }

    private fun item(id: String, name: String, url: String, valid: Boolean = true) =
        YioveSourceItem(id = id, name = name, url = url, description = "", viewTotal = 10, valid = valid)

    @Test
    fun pageItemsAreAlignedByUrlAndUnimportableSourcesAreDropped() {
        val payload = JSONArray()
            .put(legado("可用文字源", "https://ok.example.com"))
            // 同一站点重复条目：注册时共享同一个书源 id，只保留一条。
            .put(legado("可用文字源（重复）", "https://ok.example.com/"))
            // 有声源：即便在列表里也要标为不可导入并从批量导入中剔除。
            .put(legado("听书源", "https://audio.example.com", type = 1))
            .put(legado("嗅探源", "https://webview.example.com", searchName = "@js:java.webView(result)"))

        val pageItems = listOf(
            item("1", "可用文字源", "http://www.ok.example.com/"),
            item("2", "听书源", "https://audio.example.com"),
            item("3", "嗅探源", "https://webview.example.com"),
            // 列表有、导入接口整页数据没有的源：无法导入，自动添加必须跳过。
            item("4", "已丢掉数据的源", "https://missing.example.com"),
            item("5", "已下架源", "https://dead.example.com", valid = false),
        )

        val preview = YioveSourceApi.alignPreview(payload.toString(), pageItems)
        assertEquals(5, preview.items.size)

        assertTrue(preview.items[0].compatible)
        assertFalse(preview.items[1].compatible)
        assertTrue(preview.items[1].reason.orEmpty().contains("有声"))
        assertFalse(preview.items[2].compatible)
        assertTrue(preview.items[2].reason.orEmpty().contains("WebView"))
        assertFalse(preview.items[3].compatible)
        assertTrue(preview.items[3].reason.orEmpty().contains("无法导入"))
        assertFalse(preview.items[4].compatible)
        assertTrue(preview.items[4].reason.orEmpty().contains("失效"))

        // 批量“自动添加”只应包含当前页真正能导入且去重后的 1 个源。
        assertEquals(1, preview.compatibleCount)
        val json = JSONArray(preview.compatibleJson)
        assertEquals(1, json.length())
        assertEquals("https://ok.example.com", json.getJSONObject(0).getString("bookSourceUrl"))
    }

    @Test
    fun payloadWithoutPageItemsStillFiltersUnsupportedAndDuplicates() {
        val payload = JSONArray()
            .put(legado("可用文字源", "https://ok.example.com"))
            .put(legado("可用文字源副本", "https://www.ok.example.com"))
            .put(legado("影视源", "https://tv.example.com", type = 4))
            .put(legado("缺少目录", "https://broken.example.com", toc = null))

        val preview = YioveSourceApi.alignPreview(payload.toString())
        // 两个同站点条目在解析阶段就去重，因此只剩 3 条。
        assertEquals(3, preview.items.size)
        assertEquals(1, preview.compatibleCount)
        assertTrue(preview.items.any { !it.compatible && it.reason.orEmpty().contains("影视") })
        assertTrue(preview.items.any { !it.compatible && it.reason.orEmpty().contains("ruleToc") })
        assertEquals(1, JSONArray(preview.compatibleJson).length())
    }
}
