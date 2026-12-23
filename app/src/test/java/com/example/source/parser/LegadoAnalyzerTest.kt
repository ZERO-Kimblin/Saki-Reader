package com.example.source.parser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])

/**
 * Legado 规则引擎（AzukiReader 语义移植）单测：覆盖默认规则段、@css、@json、@xpath、
 * && / || / %% 连接符、索引写法、连接符、URL 模板与 POST 选项。
 */
class LegadoAnalyzerTest {

    private val html = """
        <html><body>
          <ul id="bookList">
            <li class="item"><a href="/book/1">斗破苍穹</a><span class="author">天蚕土豆</span><img src="/img/1.jpg"></li>
            <li class="item"><a href="/book/2">斗罗大陆</a><span class="author">唐家三少</span><img data-src="/img/2.jpg"></li>
            <li class="item"><a href="/book/3">凡人修仙传</a><span class="author">忘语</span><img src="/img/3.jpg"></li>
          </ul>
          <div class="content"><p>第一段</p><p>第二段</p></div>
        </body></html>
    """.trimIndent()

    @Test
    fun defaultRuleSegmentsSelectAndIndex() = runBlocking {
        val items = LegadoAnalyzer.evalList("class.item", html, "https://example.com")
        assertEquals(3, items.size)
        // 位置索引：0 与 -1
        val first = LegadoAnalyzer.evalList("class.item.0@tag.a@text", html, "https://example.com")
        assertEquals(listOf("斗破苍穹"), first)
        val last = LegadoAnalyzer.evalList("class.item.-1@tag.a@text", html, "https://example.com")
        assertEquals(listOf("凡人修仙传"), last)
        // 排除索引
        val excluded = LegadoAnalyzer.evalList("class.item!0@tag.a@text", html, "https://example.com")
        assertEquals(listOf("斗罗大陆", "凡人修仙传"), excluded)
    }

    @Test
    fun cssRuleAndContentAttributes() = runBlocking {
        val titles = LegadoAnalyzer.evalList("@css:.item a@text", html, "https://example.com")
        assertEquals(listOf("斗破苍穹", "斗罗大陆", "凡人修仙传"), titles)
        val hrefs = LegadoAnalyzer.evalList("tag.a@href", html, "https://example.com")
        assertEquals(listOf("/book/1", "/book/2", "/book/3"), hrefs)
        val authors = LegadoAnalyzer.evalList("class.author@text", html, "https://example.com")
        assertEquals(listOf("天蚕土豆", "唐家三少", "忘语"), authors)
    }

    @Test
    fun orAndConcatOperators() = runBlocking {
        // || 取第一个有值；&& 合并
        val a = LegadoAnalyzer.evalList("class.nothing@text||class.author@text", html, "https://example.com")
        assertEquals(listOf("天蚕土豆", "唐家三少", "忘语"), a)
        val orFirst = LegadoAnalyzer.evalList("class.item.0@tag.a@text||class.author@text", html, "https://example.com")
        assertEquals(listOf("斗破苍穹"), orFirst)
        val b = LegadoAnalyzer.evalList("class.author@text&&class.author@text", html, "https://example.com")
        assertEquals(6, b.size)
    }

    @Test
    fun jsonPathRulesWork() = runBlocking {
        val json = """{"data":{"books":[{"name":"书甲","url":"/b/1"},{"name":"书乙","url":"/b/2"}]}}"""
        val names = LegadoAnalyzer.evalList("$.data.books[*].name", json, "https://example.com")
        assertEquals(listOf("书甲", "书乙"), names)
        val first = LegadoAnalyzer.evalList("$.data.books[0].url", json, "https://example.com")
        assertEquals(listOf("/b/1"), first)
        val v2 = LegadoAnalyzer.evalList("$..name", json, "https://example.com")
        assertEquals(listOf("书甲", "书乙"), v2)
    }

    @Test
    fun xpathRulesWork() = runBlocking {
        val texts = LegadoAnalyzer.evalList("@xpath://li[@class='item']/a/text()", html, "https://example.com")
        assertEquals(listOf("斗破苍穹", "斗罗大陆", "凡人修仙传"), texts)
        val href = LegadoAnalyzer.evalList("//li/a/@href", "<html><body><li class='item'><a href='/x/1'>x</a></li></body></html>", "https://example.com")
        assertEquals(listOf("/x/1"), href)
        val text2 = LegadoAnalyzer.evalList("//li[@class='item']/a", "<html><body><li class='item'><a href='/x/1'>x</a></li></body></html>", "https://example.com")
        assertEquals(listOf("<a href=\"/x/1\">x</a>"), text2)
    }

    @Test
    fun regexReplacementAndFix() = runBlocking {
        val titles = LegadoAnalyzer.evalList("class.item@tag.a@text##斗##", html, "https://example.com")
        assertTrue(titles.all { !it.contains("斗") })
    }

    @Test
    fun urlTemplatesAndPostRequest() {
        val get = LegadoAnalyzer.buildSearchRequest(
            "https://example.com/search?q={{key}}&page={{page}}", "https://example.com", "斗罗", 2,
        )
        assertNotNull(get)
        assertTrue(get!!.url.contains("page=2"))
        assertTrue(get.url.contains("%E6%96%97%E7%BD%97"))
        val post = LegadoAnalyzer.buildSearchRequest(
            "/search,{'method':'POST','body':'keyword={{key}}&page={{page}}'}", "https://example.com", "abc", 1,
        )
        assertNotNull(post)
        assertEquals("POST", post!!.method)
        assertTrue(post.body!!.contains("keyword=abc"))
        val encoded = LegadoAnalyzer.buildRequest(
            "https://example.com/s/{{java.base64Encode(key)}}", "https://example.com", "hello", 1,
        )
        assertTrue(encoded!!.url.contains("aGVsbG8="))
    }

    @Test
    fun paragraphsFromContentRule() = runBlocking {
        val paragraphs = LegadoAnalyzer.evalList("class.content@tag.p@text", html, "https://example.com")
        assertEquals(listOf("第一段", "第二段"), paragraphs)
    }
}
