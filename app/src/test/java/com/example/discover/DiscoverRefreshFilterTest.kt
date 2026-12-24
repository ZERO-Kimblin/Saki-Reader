package com.example.discover

import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** 发现页可读性过滤：文字源（在线阅读）的作品在刷新时按「能否列出章节列表」过滤。 */
class DiscoverRefreshFilterTest {
    private class TextFixture(override val id: String, private val chapterOk: Set<String>) : ComicSource {
        override val name = "测试文字源"
        override val capabilities = SourceCapabilities(supportSearch = true, supportOnlineText = true)
        override suspend fun search(keyword: String) = SourceResult.Success(emptyList<SearchBook>())
        override suspend fun getDetail(bookId: String) = SourceResult.Success(SearchBook(bookId, id, "书$bookId", ""))
        override suspend fun getChapters(bookId: String) =
            if (bookId in chapterOk) SourceResult.Success(listOf(ComicChapter("$id-$bookId-1", "第1章")))
            else SourceResult.Error(SourceException.ParseError("无目录"))
        override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
        override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
            SourceResult.Error(SourceException.ParseError("n/a"))
        override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn() = true
    }

    private fun entries(vararg ids: String) =
        ids.map { DiscoverEntry(SearchBook(it, "txt1", "书$it", "作者$it")) }

    @Test fun filterKeepsOnlyBooksWithChapterList() = runBlocking {
        DiscoverReadability.clear()
        val src = TextFixture("txt1", chapterOk = setOf("1", "3"))
        val kept = DiscoverReadability.filterReadable(src, entries("1", "2", "3", "4"))
        assertEquals(listOf("1", "3"), kept?.map { it.book.id })
    }

    @Test fun filterReturnsNullForNonOnlineTextSource() = runBlocking {
        DiscoverReadability.clear()
        val src = object : ComicSource {
            override val id = "comic1"
            override val name = "漫画源"
            override val capabilities = SourceCapabilities(supportSearch = true, supportComic = true)
            override suspend fun search(keyword: String) = SourceResult.Success(emptyList<SearchBook>())
            override suspend fun getDetail(bookId: String) = SourceResult.Success(SearchBook(bookId, id, "x", ""))
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<ComicChapter>())
            override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
            override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
                SourceResult.Error(SourceException.ParseError("n/a"))
            override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
            override suspend fun logout() = Unit
            override suspend fun isLoggedIn() = true
        }
        assertNull(DiscoverReadability.filterReadable(src, entries("1", "2")))
        assertFalse(DiscoverReadability.needsChapterCheck(src))
    }
}
