package com.example.discover

import com.example.source.ComicInfo
import com.example.source.SearchBook
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 屏蔽规则：屏蔽标签（命中作品 tag）与屏蔽关键词（命中标题 / 作者）必须同时生效。 */
class DiscoverBlockingTest {
    private fun comic(title: String, tags: List<String> = emptyList(), author: String = "作者") =
        SearchBook(id = "1", sourceId = "src", title = title, author = author, comicInfo = ComicInfo(tags = tags))

    @Test fun blockedTagHidesMatchingWorkIgnoringCaseAndWhitespace() {
        val book = comic("某作品", tags = listOf("NTR", "校园"))
        assertTrue(DiscoverBlocking.isBlocked(book, emptyList(), setOf(" ntr "), emptySet()))
        assertTrue(DiscoverBlocking.isBlocked(book, emptyList(), setOf("校园"), emptySet()))
        assertFalse(DiscoverBlocking.isBlocked(book, emptyList(), setOf("纯爱"), emptySet()))
    }

    @Test fun blockedKeywordMatchesTitleOrAuthor() {
        val book = comic("重生之我是测试", author = "张三")
        assertTrue(DiscoverBlocking.isBlocked(book, emptyList(), emptySet(), setOf("重生")))
        assertTrue(DiscoverBlocking.isBlocked(book, emptyList(), emptySet(), setOf("张三")))
        assertFalse(DiscoverBlocking.isBlocked(book, emptyList(), emptySet(), setOf("异世界")))
    }

    @Test fun blankRulesNeverBlockAndFilterBooksKeepsOrder() {
        val books = listOf(comic("A", listOf("标签一")), comic("B 广告", listOf("标签二")), comic("C"))
        assertTrue(DiscoverBlocking.filterBooks(books, emptySet(), setOf("   ")).size == 3)
        val filtered = DiscoverBlocking.filterBooks(books, setOf("标签一"), setOf("广告"))
        assertFalse(filtered.any { it.title == "A" || it.title == "B 广告" })
        assertTrue(filtered.single().title == "C")
    }

    @Test fun extraTagsFromWorkAreConsidered() {
        val book = comic("作品", tags = emptyList())
        assertTrue(DiscoverBlocking.isBlocked(book, listOf("连载中"), setOf("连载中"), emptySet()))
    }

    @Test fun blockedAuthorHidesAllBooksByThatAuthor() {
        val book = comic("任意书名", author = "张三")
        assertTrue(DiscoverBlocking.filterBooks(listOf(book), emptySet(), emptySet(), setOf("张三")).isEmpty())
        assertFalse(DiscoverBlocking.filterBooks(listOf(book), emptySet(), emptySet(), setOf("李四")).isEmpty())
    }

    @Test fun keywordAlsoMatchesDiscoverTags() {
        val book = comic("普通标题", tags = listOf("校园", "恋爱"))
        assertTrue(DiscoverBlocking.filterBooks(listOf(book), emptySet(), setOf("校园")).isEmpty())
        assertFalse(DiscoverBlocking.filterBooks(listOf(book), emptySet(), setOf("奇幻")).isEmpty())
    }
}
