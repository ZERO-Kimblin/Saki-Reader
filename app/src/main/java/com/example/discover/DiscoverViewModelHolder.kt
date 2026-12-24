package com.example.discover

import android.util.LruCache

/**
 * Saki Reader：发现页 ViewModel 持有者。
 *
 * DiscoverViewModel 原本由 DiscoverScreen 内的 `viewModel(key = ...)` 按分区创建；
 * 为了让 MainActivity 在首屏到位后就能「预加载」发现页（提前拉取首屏数据），
 * 这里按分区缓存同一个实例：预加载与页面组合拿到的是同一个 ViewModel，
 * 真正切到发现页时直接命中已加载好的状态，不再从骨架屏开始。
 *
 * 生命周期：与进程同寿（发现页 ViewModel 本身持有源管理器与磁盘缓存，跨页面复用无副作用）。
 */
internal object DiscoverViewModelHolder {
    private val cache = LruCache<String, DiscoverViewModel>(4)

    fun of(manager: com.example.source.SourceManager, store: DiscoverStore, partition: DiscoverPartition): DiscoverViewModel {
        val key = partition.name
        cache.get(key)?.let { return it }
        return DiscoverViewModel(manager, store, partition).also { cache.put(key, it) }
    }

    fun get(partition: DiscoverPartition): DiscoverViewModel? = cache.get(partition.name)

    /** 主动触发某分区首屏加载（预加载用）：不等待页面组合，先把第一页数据拉起来。 */
    fun preload(manager: com.example.source.SourceManager, store: DiscoverStore, partition: DiscoverPartition) {
        runCatching {
            val vm = of(manager, store, partition)
            if (vm.state.value.entries.isEmpty() && !vm.state.value.loading) {
                vm.configure(
                    sourceId = store.string("last_source", "aggregate"),
                    dimension = DiscoverDimension.UPDATES,
                    range = store.string("range_UPDATES", "最新")
                        .takeIf { it in DiscoverDimension.UPDATES.ranges } ?: "最新",
                )
            }
        }
    }
}
