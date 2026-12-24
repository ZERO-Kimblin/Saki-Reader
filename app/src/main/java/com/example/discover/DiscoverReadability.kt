package com.example.discover

import com.example.source.BookSource
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.SourceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Saki Reader：发现页「可读性过滤 + 章节预加载」。
 *
 * 刷新发现时，对每页作品快速验证「是否有可列出的章节列表」：
 * - 文字源（supportOnlineText）：调用 getChapters，能拿到 ≥1 章即视为可读；
 * - 纯清单源（仅 supportEbook）：不强行拉整本 EPUB，直接放行（避免误杀可用源）；
 * - 超时/未知失败：不误删（交由用户手动打开验证），只排除明确返回错误的。
 * 结果按 (sourceId, bookId) 缓存 15 分钟，命中后不再重复请求；加载下一页时同样过滤。
 */
internal object DiscoverReadability {
    private const val CACHE_TTL_MS = 15 * 60 * 1000L
    private const val PROBE_TIMEOUT_MS = 9_000L
    private const val CONCURRENCY = 6

    private data class Verdict(val readable: Boolean, val at: Long)

    private val cache = ConcurrentHashMap<String, Verdict>()
    private fun key(sourceId: String, bookId: String) = "$sourceId\u0000$bookId"

    /** 该源是否需要验证章节列表（文字在线阅读源才需要）。 */
    fun needsChapterCheck(source: BookSource): Boolean {
        val caps = source.capabilities
        return caps.supportOnlineText && caps.supportSearch
    }

    /**
     * 过滤一页发现结果：保留可读作品，剔除「无法列出章节列表」的作品。
     * 返回 null 表示该源不能被验证（非文字源）→ 调用方保持原样。
     */
    suspend fun filterReadable(
        source: BookSource,
        entries: List<DiscoverEntry>,
        limit: Int = 60,
    ): List<DiscoverEntry>? {
        if (entries.isEmpty() || !needsChapterCheck(source)) return null
        val comic = source as? ComicSource ?: return null
        val targets = entries.take(limit)
        val semaphore = Semaphore(CONCURRENCY)
        val verdicts = ConcurrentHashMap<String, Boolean>()
        coroutineScope {
            for (entry in targets) {
                launch(Dispatchers.IO) {
                    semaphore.withPermit {
                        verdicts[key(entry.book.sourceId, entry.book.id)] =
                            readable(comic, entry.book.sourceId, entry.book.id)
                    }
                }
            }
        }
        return entries.filter { entry -> verdicts[key(entry.book.sourceId, entry.book.id)] != false }
    }

    private suspend fun readable(comic: ComicSource, sourceId: String, bookId: String): Boolean {
        val k = key(sourceId, bookId)
        val now = System.currentTimeMillis()
        cache[k]?.let { if (now - it.at < CACHE_TTL_MS) return it.readable }
        val result = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            runCatching { comic.getChapters(bookId) }.getOrNull()
        }
        val ok = when (result) {
            is SourceResult.Success -> result.data.isNotEmpty()
            is SourceResult.Error -> false
            // 超时/未知失败：不误删（交由用户手动打开验证），只排除明确不可读的。
            null -> true
        }
        cache[k] = Verdict(ok, now)
        return ok
    }

    /** 预加载：提前加载若干章节的正文，失败不影响列表。 */
    suspend fun prefetchChapters(
        source: BookSource,
        bookId: String,
        chapters: List<ComicChapter>,
        count: Int = 3,
    ) {
        val comic = source as? ComicSource ?: return
        if (!source.capabilities.supportOnlineText) return
        coroutineScope {
            for (ch in chapters.take(count)) {
                launch(Dispatchers.IO) {
                    withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                        runCatching { comic.getChapterText(ch.id) }
                    }
                }
            }
        }
    }

    fun clear() { cache.clear() }
}
