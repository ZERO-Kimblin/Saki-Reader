package com.example.discover

import com.example.source.SearchBook

/**
 * Saki Reader：屏蔽规则 —— 屏蔽标签 / 屏蔽关键词 / 屏蔽作者。
 * 对发现页、搜索结果（聚合与单源）、书架可选过滤统一生效。
 */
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
        blockedAuthors: Set<String> = emptySet(),
    ): Boolean {
        if (blockedTags.isNotEmpty()) {
            val normalized = tags.map { norm(it) }
            if (blockedTags.any { raw ->
                    val t = norm(raw)
                    t.isNotEmpty() && normalized.any { it == t || it.contains(t) }
                }
            ) return true
        }
        if (blockedAuthors.isNotEmpty() && author.isNotBlank()) {
            val a = norm(author)
            if (blockedAuthors.any { raw ->
                    val x = norm(raw)
                    x.isNotEmpty() && a == x
                }
            ) return true
        }
        if (blockedKeywords.isNotEmpty()) {
            val text = buildString {
                append(title)
                append('\n').append(author)
                // 也匹配标签：用户常把「后宫」「系统」当关键词屏蔽。
                tags.forEach { append('\n').append(it) }
            }.lowercase()
            if (blockedKeywords.any { raw ->
                    val k = norm(raw)
                    k.isNotEmpty() && text.contains(k)
                }
            ) return true
        }
        return false
    }

    fun isBlocked(
        book: SearchBook,
        extraTags: List<String>,
        blockedTags: Set<String>,
        blockedKeywords: Set<String>,
        blockedAuthors: Set<String> = emptySet(),
    ): Boolean = isBlocked(book.title, book.author, tagsOf(book, extraTags), blockedTags, blockedKeywords, blockedAuthors)

    fun isBlocked(work: DiscoverWork, blockedTags: Set<String>, blockedKeywords: Set<String>): Boolean =
        isBlocked(work.book.title, work.book.author, work.tags, blockedTags, blockedKeywords)

    /** 过滤搜索结果：标题 / 作者 / 标签 / 描述命中任一屏蔽词即隐藏。 */
    fun filterBooks(
        books: List<SearchBook>,
        blockedTags: Set<String>,
        blockedKeywords: Set<String>,
        blockedAuthors: Set<String> = emptySet(),
    ): List<SearchBook> {
        if (blockedTags.isEmpty() && blockedKeywords.isEmpty() && blockedAuthors.isEmpty()) return books
        return books.filterNot { book ->
            val tags = buildFilterTags(book)
            isBlocked(book.title, book.author, tags, blockedTags, blockedKeywords, blockedAuthors) ||
                (blockedKeywords.isNotEmpty() && blockedKeywords.any { raw ->
                    val k = norm(raw)
                    k.isNotEmpty() && buildString {
                        append(book.description.orEmpty())
                        book.novelInfo?.let { info ->
                            append('\n').append(info.category.orEmpty())
                            append('\n').append(info.synopsis.orEmpty())
                        }
                    }.lowercase().contains(k)
                })
        }
    }

    /** 搜索结果里可用的标签信号：发现标签 + 分类 + 状态 + 来源提示。 */
    private fun buildFilterTags(book: SearchBook): List<String> = buildList {
        addAll(book.discoverTags)
        book.novelInfo?.category?.takeIf { it.isNotBlank() }?.let { add(it) }
        book.novelInfo?.status?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.map { it.trim() }.filter { it.isNotBlank() }.distinct()

    /** 书架过滤：书名 / 作者命中屏蔽词时返回 true。 */
    fun isBlockedShelfBook(title: String, author: String, blockedKeywords: Set<String>, blockedAuthors: Set<String> = emptySet()): Boolean {
        if (blockedAuthors.isNotEmpty() && author.isNotBlank() &&
            blockedAuthors.any { it.isNotBlank() && norm(it) == norm(author) }) return true
        if (blockedKeywords.isNotEmpty()) {
            val text = (title + "\n" + author).lowercase()
            if (blockedKeywords.any { it.isNotBlank() && text.contains(norm(it)) }) return true
        }
        return false
    }
}
