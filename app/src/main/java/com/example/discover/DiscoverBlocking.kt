package com.example.discover

import com.example.source.SearchBook

/** Saki Reader：屏蔽规则 —— 屏蔽标签 / 屏蔽关键词（对发现页与搜索聚合结果统一生效）。 */
object DiscoverBlocking {
    private fun norm(value: String) = value.trim().lowercase()

    fun tagsOf(book: SearchBook, extra: List<String> = emptyList()): List<String> =
        (extra + book.discoverTags).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun isBlocked(
        title: String,
        author: String,
        tags: List<String>,
        blockedTags: Set<String>,
        blockedKeywords: Set<String>,
    ): Boolean {
        if (blockedTags.isNotEmpty()) {
            val normalized = tags.map { norm(it) }
            if (blockedTags.any { raw ->
                    val t = norm(raw)
                    t.isNotEmpty() && normalized.any { it == t || it.contains(t) }
                }
            ) return true
        }
        if (blockedKeywords.isNotEmpty()) {
            val text = (title + "\n" + author).lowercase()
            if (blockedKeywords.any { raw ->
                    val k = norm(raw)
                    k.isNotEmpty() && text.contains(k)
                }
            ) return true
        }
        return false
    }

    fun isBlocked(book: SearchBook, extraTags: List<String>, blockedTags: Set<String>, blockedKeywords: Set<String>): Boolean =
        isBlocked(book.title, book.author, tagsOf(book, extraTags), blockedTags, blockedKeywords)

    fun isBlocked(work: DiscoverWork, blockedTags: Set<String>, blockedKeywords: Set<String>): Boolean =
        isBlocked(work.book.title, work.book.author, work.tags, blockedTags, blockedKeywords)

    fun filterBooks(books: List<SearchBook>, blockedTags: Set<String>, blockedKeywords: Set<String>): List<SearchBook> =
        if (blockedTags.isEmpty() && blockedKeywords.isEmpty()) books
        else books.filterNot { isBlocked(it, emptyList(), blockedTags, blockedKeywords) }
}
