package com.example.source

import com.example.i18n.tr
import com.example.source.importer.SourceImporter
import com.example.source.impl.JsonBookSource
import com.example.source.parser.LegadoAnalyzer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Yiove / Legado 书源导入后能显示内容的两个关键语义：
 * 1. bookList / chapterList 的 CSS 与默认选择器规则必须保留元素 HTML，
 *    否则下游 name/bookUrl 字段规则无法再解析标题和链接（发现/搜索全空）；
 * 2. exploreUrl 的换行分隔条目（Legado 标准写法）必须逐条转换成发现频道。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class YioveImportContentTest {

    private val rankingHtml = """
        <div class="rank-view-list"><ul>
          <li class="rank-view-box">
            <h4><a href="/kan/1/">云羽柠裘玉</a></h4>
            <p class="author">蒹葭苍苍</p>
          </li>
          <li class="rank-view-box">
            <h4><a href="/kan/2/">斗罗大陆</a></h4>
            <p class="author">唐家三少</p>
          </li>
        </ul></div>
    """.trimIndent()

    @Test
    fun listRulesKeepElementHtmlForDownstreamFields() = runBlocking {
        val items = LegadoAnalyzer.evalList(
            "@css:div.sort-view-list li, div.rank-view-list li", rankingHtml, "https://example.com"
        )
        assertEquals(2, items.size)
        assertTrue(items[0].contains("<h4>"))
        assertEquals("云羽柠裘玉", LegadoAnalyzer.evalFirst("@css:h4 a@text", items[0], "https://example.com"))
        assertEquals("/kan/1/", LegadoAnalyzer.evalFirst("@css:h4 a@href", items[0], "https://example.com"))

        val defaultItems = LegadoAnalyzer.evalList("class.rank-view-box", rankingHtml, "https://example.com")
        assertEquals(2, defaultItems.size)
        assertEquals("斗罗大陆", LegadoAnalyzer.evalFirst("tag.h4@tag.a@text", defaultItems[1], "https://example.com"))
    }

    @Test
    fun newlineSeparatedExploreUrlCreatesEveryFeed() {
        val source = JSONObject()
            .put("bookSourceName", "换行发现源")
            .put("bookSourceUrl", "https://example.com")
            .put("bookSourceType", 0)
            .put("searchUrl", "https://example.com/search?q={{key}}")
            .put("ruleSearch", JSONObject().put("bookList", "class.item").put("name", "tag.a@text").put("bookUrl", "tag.a@href").toString())
            .put("ruleToc", JSONObject().put("chapterList", "class.chapter").toString())
            .put("ruleContent", JSONObject().put("content", "@css:#content@text").toString())
            .put("exploreUrl", "玄幻::https://example.com/sort/1/{{page}}\n都市::https://example.com/sort/2/{{page}}\n排行::https://example.com/rank/")
            .put("ruleExplore", JSONObject().put("bookList", "class.item").put("name", "tag.a@text").put("bookUrl", "tag.a@href").toString())

        assertNull(SourceImporter.sourceIncompatibility(source))
        val imported = SourceImporter.importBatchFromJsonString(source.toString()).imported.single().first as JsonBookSource
        assertEquals(3, imported.config.explore.size)
        assertEquals("玄幻", imported.config.explore[0].label)
        assertEquals("都市", imported.config.explore[1].label)
        assertEquals("排行", imported.config.explore[2].label)
    }
}
