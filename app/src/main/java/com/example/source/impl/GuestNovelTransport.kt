package com.example.source.impl

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.IOException

/**
 * Bounded retries for interrupted public GET requests; cancellation never becomes a retry.
 * 延迟过高时重试是最主要的放大器：原实现的 750ms + 1500ms 退避叠加 40s 超时，
 * 单个失效节点会把一次搜索拖到几十秒。这里缩短退避并限制为最多 2 次尝试，
 * 让失效源快速失败、有效源立即返回，测速与日常搜索响应都明显加快。
 */
internal suspend fun <T> guestNovelIoRetry(block: suspend () -> T): T {
    for (attempt in 0 until 2) {
        try { return block() }
        catch (e: Exception) {
            val retryable = e is IOException || (e is com.example.source.SourceException.NetworkError &&
                Regex("HTTP (?:408|429|5[0-9]{2})\\b").containsMatchIn(e.message.orEmpty()))
            if (!retryable || attempt == 1) throw e
            currentCoroutineContext().ensureActive()
            delay(200L)
        }
    }
    error("Guest request retry exhausted")
}
