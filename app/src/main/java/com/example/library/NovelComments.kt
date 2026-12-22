package com.example.library

import android.content.Context
import com.example.i18n.tr
import com.example.source.NovelCommentPage
import com.example.source.NovelCommentReply
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.impl.AutoNovelSource
import com.example.source.impl.LightNovelShelfSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 作品评论统一入口：按书源分发到对应站点的评论接口。
 * - lightnovel：轻书架 GetComments（需登录，复用已保存的 token）；
 * - auto_novel：Novelia 论坛公开评论接口（无需登录）。
 */
object NovelComments {
    fun isSupported(sourceId: String): Boolean =
        sourceId == "lightnovel" || sourceId == "auto_novel"

    private val instances = java.util.concurrent.ConcurrentHashMap<String, Any>()

    private fun source(context: Context, sourceId: String): Any? {
        val app = context.applicationContext
        return when (sourceId) {
            "lightnovel" -> instances.getOrPut(sourceId) { LightNovelShelfSource(app) }
            "auto_novel" -> instances.getOrPut(sourceId) { AutoNovelSource(app) }
            else -> null
        }
    }

    suspend fun load(
        context: Context,
        sourceId: String,
        bookId: String,
        page: Int,
    ): SourceResult<NovelCommentPage> = withContext(Dispatchers.IO) {
        try {
            when (val s = source(context, sourceId)) {
                is LightNovelShelfSource -> s.loadComments(bookId, page)
                is AutoNovelSource -> s.loadComments(bookId, page)
                else -> SourceResult.Error(SourceException.ParseError(tr("该作品暂不支持评论区")))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown(e.message ?: tr("评论加载失败"), e))
        }
    }

    suspend fun loadReplies(
        context: Context,
        sourceId: String,
        bookId: String,
        rootId: String,
        page: Int,
    ): SourceResult<List<NovelCommentReply>> = withContext(Dispatchers.IO) {
        try {
            when (val s = source(context, sourceId)) {
                is AutoNovelSource -> s.loadCommentReplies(bookId, rootId, page)
                else -> SourceResult.Success(emptyList())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown(e.message ?: tr("回复加载失败"), e))
        }
    }
}
