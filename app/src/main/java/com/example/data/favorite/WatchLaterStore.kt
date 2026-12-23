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
    private const val KEY_META = "meta"
    private const val SEP = "\u0001"
    private const val META_SEP = "\u0002"

    private val _ids = MutableStateFlow<List<String>>(emptyList())
    val ids: StateFlow<List<String>> = _ids

    /** key → "sourceId|comicId|title|author|coverUrl|localThumb"（用于稍后再看页在未收藏时也能展示） */
    private val _meta = MutableStateFlow<Map<String, WatchLaterMeta>>(emptyMap())
    val meta: StateFlow<Map<String, WatchLaterMeta>> = _meta

    private var loaded = false

    data class WatchLaterMeta(
        val sourceId: String,
        val comicId: String,
        val title: String,
        val author: String = "",
        val coverUrl: String? = null,
        val localThumbPath: String? = null,
    )

    /** 应用启动时调用一次：读取持久化的稍后再看 key 与条目信息。 */
    fun init(context: Context) { ensureLoaded(context) }

    @Synchronized
    private fun ensureLoaded(context: Context) {
        if (loaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, "").orEmpty()
        _ids.value = raw.split(SEP).filter { it.isNotBlank() }
        val metaRaw = prefs.getString(KEY_META, "").orEmpty()
        val map = LinkedHashMap<String, WatchLaterMeta>()
        metaRaw.split(META_SEP).filter { it.isNotBlank() }.forEach { entry ->
            val p = entry.split("|")
            if (p.size >= 3) {
                val src = p[0]; val cid = p[1]; val title = p[2]
                val key = "$src::$cid"
                map[key] = WatchLaterMeta(
                    sourceId = src, comicId = cid, title = title,
                    author = p.getOrNull(3).orEmpty(),
                    coverUrl = p.getOrNull(4)?.takeIf { it.isNotBlank() },
                    localThumbPath = p.getOrNull(5)?.takeIf { it.isNotBlank() },
                )
            }
        }
        _meta.value = map
        loaded = true
    }

    private fun persist(context: Context, list: List<String>, meta: Map<String, WatchLaterMeta>) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, list.joinToString(SEP))
            .putString(KEY_META, meta.values.joinToString(META_SEP) {
                listOf(it.sourceId, it.comicId, it.title, it.author, it.coverUrl.orEmpty(), it.localThumbPath.orEmpty()).joinToString("|")
            })
            .apply()
    }

    fun refresh(context: Context) = ensureLoaded(context)

    private fun toMeta(item: FavoriteItem) = WatchLaterMeta(
        sourceId = item.favorite.sourceId,
        comicId = item.favorite.comicId,
        title = item.favorite.title,
        author = item.favorite.author,
        coverUrl = item.favorite.coverUrl,
        localThumbPath = item.favorite.localThumbPath,
    )

    /** 加入稍后再看（幂等，放在最前，B 站式最新在前）。 */
    fun add(context: Context, item: FavoriteItem) {
        ensureLoaded(context)
        val key = item.key
        val next = listOf(key) + _ids.value.filter { it != key }
        val nextMeta = LinkedHashMap(_meta.value).apply { put(key, toMeta(item)) }
        _ids.value = next
        _meta.value = nextMeta
        persist(context, next, nextMeta)
    }

    fun remove(context: Context, key: String) {
        ensureLoaded(context)
        val next = _ids.value.filter { it != key }
        val nextMeta = LinkedHashMap(_meta.value).apply { remove(key) }
        _ids.value = next
        _meta.value = nextMeta
        persist(context, next, nextMeta)
    }

    fun toggle(context: Context, item: FavoriteItem): Boolean {
        ensureLoaded(context)
        val exists = item.key in _ids.value
        if (exists) remove(context, item.key) else add(context, item)
        return !exists
    }

    fun contains(key: String): Boolean = key in _ids.value

    /** 把稍后再看 key 还原为 FavoriteItem（收藏不存在时用 meta 兜底，仅展示用）。 */
    fun resolve(context: Context, favoriteItems: List<FavoriteItem>, key: String): FavoriteItem? {
        ensureLoaded(context)
        favoriteItems.firstOrNull { it.key == key }?.let { return it }
        val m = _meta.value[key] ?: return null
        val entity = FavoriteEntity(
            sourceId = m.sourceId, comicId = m.comicId, title = m.title,
            author = m.author, coverUrl = m.coverUrl, localThumbPath = m.localThumbPath,
        )
        return FavoriteItem(entity)
    }

    fun allItems(context: Context, favoriteItems: List<FavoriteItem>): List<FavoriteItem> {
        ensureLoaded(context)
        return _ids.value.mapNotNull { resolve(context, favoriteItems, it) }
    }
}
