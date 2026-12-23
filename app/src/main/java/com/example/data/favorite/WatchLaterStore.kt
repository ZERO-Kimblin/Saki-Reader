package com.example.data.favorite

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Saki Reader「稍后再看」（B 站同款）：
 * 在详情页 / 书架长按「稍后再看」后加入列表，在底部 Dock「稍后」页集中查看、一键移除。
 * 独立于「我喜欢的」收藏：不影响下载与阅读进度；持久化在 SharedPreferences。
 */
object WatchLaterStore {
    private const val PREFS = "saki_watch_later"
    private const val KEY = "items"
    private const val SEP = "\u0001"

    private val _ids = MutableStateFlow<List<String>>(emptyList())
    val ids: StateFlow<List<String>> = _ids

    private var loaded = false

    /** 应用启动时调用一次：读取持久化的稍后再看 key 列表。 */
    fun init(context: Context) { ensureLoaded(context) }

    @Synchronized
    private fun ensureLoaded(context: Context) {
        if (loaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, "").orEmpty()
        _ids.value = raw.split(SEP).filter { it.isNotBlank() }
        loaded = true
    }

    private fun persist(context: Context, list: List<String>) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, list.joinToString(SEP)).apply()
    }

    fun refresh(context: Context) = ensureLoaded(context)

    /** 加入稍后再看（幂等，放在最前，B 站式最新在前）。 */
    fun add(context: Context, item: FavoriteItem) {
        ensureLoaded(context)
        val key = item.key
        val next = listOf(key) + _ids.value.filter { it != key }
        _ids.value = next
        persist(context, next)
    }

    fun remove(context: Context, key: String) {
        ensureLoaded(context)
        val next = _ids.value.filter { it != key }
        _ids.value = next
        persist(context, next)
    }

    fun toggle(context: Context, item: FavoriteItem): Boolean {
        ensureLoaded(context)
        val exists = item.key in _ids.value
        if (exists) remove(context, item.key) else add(context, item)
        return !exists
    }

    fun contains(key: String): Boolean = key in _ids.value
}
