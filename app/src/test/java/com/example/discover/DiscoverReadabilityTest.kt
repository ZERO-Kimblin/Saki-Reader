package com.example.discover

import com.example.source.BookSource
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.LoginCredential
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 发现页可读性过滤：没有章节列表（或目录报错）的作品要从刷新结果里剔除；纯清单源不验证、超时不误删。 */
class DiscoverReadabilityTest {
    private class FakeTextSource(
        override val id: String = "plain_text",
        private val chapters: suspend (String) -> SourceResult<List<ComicChapter>>,
    ) : ComicSource {
        override val name = "测试文字源"
        override val capabilities = SourceCapabilities(supportSearch = true, supportOnlineText = true)
        override suspend fun search(keyword: String) = SourceResult.Success(emptyList<SearchBook>())
        override suspend fun getDetail(bookId: String) = SourceResult.Error(SourceException.ParseError("n/a"))
        override suspend fun getChapters(bookId: String) = chapters(bookId)
        override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
        override suspend fun getDownloadInfo(bookId: String) = SourceResult.Error(SourceException.ParseError("n/a"))
        override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn() = true
    }

    private fun entry(id: String) = DiscoverEntry(SearchBook(id, "plain_text", "书$id", "作者"))

    private fun source(caps: SourceCapabilities): BookSource = object : ComicSource {
        override val id = "noop"
        override val name = "noop"
        override val capabilities = caps
        override suspend fun search(keyword: String) = SourceResult.Success(emptyList<SearchBook>())
        override suspend fun getDetail(bookId: String) = SourceResult.Error(SourceException.ParseError("n/a"))
        override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<ComicChapter>())
        override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
        override suspend fun getDownloadInfo(bookId: String) = SourceResult.Error(SourceException.ParseError("n/a"))
        override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn() = true
    }

    @Test fun dropsEntriesWhoseChapterListIsEmptyOrErrors() = runBlocking {
        DiscoverReadability.clear()
        val src = FakeTextSource { id ->
            when (id) {
                "ok" -> SourceResult.Success(listOf(ComicChapter("c1", "第1章")))
                "empty" -> SourceResult.Success(emptyList())
                "err" -> SourceResult.Error(SourceException.NetworkError("站点维护"))
                else -> SourceResult.Success(listOf(ComicChapter("c1", "第1章")))
            }
        }
        val result = DiscoverReadability.filterReadable(src, listOf(entry("ok"), entry("empty"), entry("err"), entry("ok2")))
        assertEquals(listOf("ok", "ok2"), result?.map { it.book.id })
    }

    @Test fun nonTextSourceIsNotFiltered() = runBlocking {
        val src = source(SourceCapabilities(supportSearch = true, supportEbook = true))
        assertNull(DiscoverReadability.filterReadable(src, listOf(entry("a"))))
    }

    @Test fun needsChapterCheckOnlyForOnlineTextSources() {
        assertTrue(DiscoverReadability.needsChapterCheck(source(SourceCapabilities(supportSearch = true, supportOnlineText = true))))
        assertFalse(DiscoverReadability.needsChapterCheck(source(SourceCapabilities(supportSearch = true, supportEbook = true))))
    }
}
