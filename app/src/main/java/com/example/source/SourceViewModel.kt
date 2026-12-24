package com.example.source

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.source.importer.SourceImporter
import com.example.source.impl.JsonBookSource
import com.example.source.js.JsSourceRepo
import com.example.source.js.BreezeSourceApi
import com.example.ui.source.BreezeRepoEntry
import com.example.source.js.ImportedComicSources
import com.example.source.js.JsComicSource
import com.example.source.js.TargetedVeneraOutcome
import com.example.source.js.TargetedVeneraPin
import com.example.i18n.tr
import com.example.source.storage.SharedPreferencesSourceStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import android.os.SystemClock

data class SourceNotice(val message: String, val failed: Boolean = false)
enum class SourceRefresh { IDLE, BUSY, DONE }

class SourceViewModel(
    application: Application,
    val sourceManager: SourceManager
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application,
        SourceManager(SharedPreferencesSourceStorage(application))
    )

    val allSources: StateFlow<List<BookSource>> = sourceManager.allSources
    val availableSources: StateFlow<List<BookSource>> = sourceManager.availableSources
    val activeSource: StateFlow<BookSource?> = sourceManager.activeSource
    val enabledStates: StateFlow<Map<String, Boolean>> = sourceManager.enabledStates
    internal val pausedOfficialSourceIds = sourceManager.pausedOfficialSourceIds

    val ordering = sourceManager.ordering

    internal val runtimeCatalog = com.example.source.sync.ManagedSourceCatalogRegistry.updates

    internal fun updateSelected(pin: TargetedVeneraPin) {
        if (!_refresh.compareAndSet(SourceRefresh.IDLE, SourceRefresh.BUSY)) return
        viewModelScope.launch {
            try {
                var outcome: TargetedVeneraOutcome? = null
                val loaded = sourceManager.refreshOneComic(
                    pin.sourceId, isStillCurrent = { JsSourceRepo.isConfirmedReferenceCurrent(pin) },
                ) {
                    outcome = JsSourceRepo.refreshSelected(getApplication(), pin).outcome
                    if (outcome == TargetedVeneraOutcome.COMMITTED || outcome == TargetedVeneraOutcome.UNCHANGED)
                        JsSourceRepo.loadConfirmedSelection(getApplication(), pin)
                    else null
                }
                _importStatus.value = when {
                    loaded -> SourceNotice(tr("已加载所选版本") + " " + pin.explicitAstVersion)
                    outcome == TargetedVeneraOutcome.NO_LOCAL_SOURCE ->
                        SourceNotice(tr("未找到可更新的旧源，已保留本地配置"), true)
                    outcome == TargetedVeneraOutcome.COMMITTED || outcome == TargetedVeneraOutcome.CACHE_COMMIT_UNCERTAIN ->
                        SourceNotice(tr("请重新打开应用核对已安装版本"), true)
                    else -> SourceNotice(tr("单源更新未完成，请检查网络或重新同步版本信息"), true)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _importStatus.value = SourceNotice(tr("请重新打开应用核对已安装版本"), true) }
            finally { _refresh.value = SourceRefresh.IDLE }
        }
    }

    fun setSortMode(mode: SourceSortMode) = viewModelScope.launch {
        sourceManager.setSortMode(mode)
    }

    fun saveCustomOrder(ids: List<String>) = viewModelScope.launch {
        sourceManager.saveCustomOrder(ids)
    }

    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            sourceManager.initialize()
        }
    }

    private val _importStatus = MutableStateFlow<SourceNotice?>(null)
    val importStatus = _importStatus.asStateFlow()
    private val _refresh = MutableStateFlow(SourceRefresh.IDLE)
    val refresh = _refresh.asStateFlow()

    internal data class ComicImport(
        val candidates: List<ImportedComicSources.Candidate> = emptyList(),
        val busy: Boolean = true,
        val overflow: Int = 0,
    )

    private val _comicImport = MutableStateFlow<ComicImport?>(null)
    internal val comicImport = _comicImport.asStateFlow()

    fun previewComicSources(files: List<Uri>) {
        if (files.isEmpty() || _comicImport.value?.busy == true) return
        _comicImport.value = ComicImport()
        viewModelScope.launch {
            val candidates = ImportedComicSources.inspect(getApplication(), files)
            val seen = HashSet<String>()
            _comicImport.value = ComicImport(candidates.map { candidate ->
                val key = candidate.definition?.key
                if (key == null || seen.add(key)) candidate
                else candidate.copy(definition = null, error = tr("同一批次已包含这个源"))
            }, busy = false, overflow = (files.distinct().size - ImportedComicSources.MAX_BATCH).coerceAtLeast(0))
        }
    }

    fun dismissComicImport() {
        if (_comicImport.value?.busy == false) _comicImport.value = null
    }

    fun installComicSources(ids: Set<String>) {
        val preview = _comicImport.value ?: return
        if (preview.busy || ids.isEmpty()) return
        _comicImport.value = preview.copy(busy = true)
        viewModelScope.launch {
            var installed = 0
            val failures = mutableListOf<String>()
            for (candidate in preview.candidates) {
                val definition = candidate.definition?.takeIf { it.id in ids } ?: continue
                try {
                    val source = withContext(Dispatchers.IO) {
                        ImportedComicSources.install(getApplication(), definition, replace = candidate.installedVersion != null)
                    } ?: error(tr("这个源已安装"))
                    sourceManager.registerSource(source)
                    installed++
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failures.add(definition.name) }
            }
            _comicImport.value = null
            _importStatus.value = SourceNotice(when {
                failures.isEmpty() -> tr("已导入 %d 个漫画源").format(installed)
                installed == 0 -> tr("漫画源导入失败") + " · " + failures.joinToString("、")
                else -> tr("已导入 %d 个漫画源，%d 个失败").format(installed, failures.size) + " · " + failures.joinToString("、")
            }, failures.isNotEmpty())
        }
    }

    fun enableSource(id: String) {
        viewModelScope.launch {
            sourceManager.setSourceEnabled(id, true)
        }
    }

    fun disableSource(id: String) {
        viewModelScope.launch {
            sourceManager.setSourceEnabled(id, false)
        }
    }

    fun setActiveSource(id: String) {
        viewModelScope.launch {
            sourceManager.setActiveSource(id)
        }
    }

    fun isSourceEnabled(id: String): Boolean {
        return sourceManager.isSourceEnabled(id)
    }

    fun isCustomSource(id: String): Boolean {
        return sourceManager.isCustomSource(id)
    }

    fun removeSource(id: String) {
        viewModelScope.launch {
            if ((sourceManager.getSource(id) as? JsComicSource)?.isUserImported == true) {
                try { withContext(Dispatchers.IO) { ImportedComicSources.remove(getApplication(), id) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { _importStatus.value = SourceNotice(tr("删除漫画源失败"), failed = true); return@launch }
            }
            sourceManager.unregisterSource(id)
        }
    }

    // ── Breeze 源仓库：单项下载 / 删除 ────────────────────────────────────────

    private val _breezeDownloadedKeys = MutableStateFlow<Set<String>>(
        ImportedComicSources.records(getApplication()).mapNotNull { it.pinnedKey ?: it.key }.toSet()
    )
    val breezeDownloadedKeys: StateFlow<Set<String>> = _breezeDownloadedKeys.asStateFlow()

    private val _breezeBusyKeys = MutableStateFlow<Set<String>>(emptySet())
    val breezeBusyKeys: StateFlow<Set<String>> = _breezeBusyKeys.asStateFlow()

    private val _breezeStatusText = MutableStateFlow("")
    val breezeStatusText: StateFlow<String> = _breezeStatusText.asStateFlow()

    private val _breezeCloudPlugins = MutableStateFlow<List<BreezeSourceApi.BreezeCloudPlugin>>(emptyList())
    val breezeCloudPlugins: StateFlow<List<BreezeSourceApi.BreezeCloudPlugin>> = _breezeCloudPlugins.asStateFlow()

    fun refreshBreezeCatalog() {
        viewModelScope.launch(Dispatchers.IO) {
            _breezeStatusText.value = tr("正在刷新 Breeze 目录…")
            BreezeSourceApi.fetchPlugins().fold(
                onSuccess = { list ->
                    _breezeCloudPlugins.value = list
                    _breezeStatusText.value = if (list.isEmpty()) tr("目录为空") else tr("已获取 %d 个插件").format(list.size)
                },
                onFailure = { e ->
                    _breezeStatusText.value = tr("目录暂不可用：%s").format(e.message ?: "网络错误")
                },
            )
        }
    }

    fun downloadBreezeSource(entry: BreezeRepoEntry) {
        val key = entry.scriptKey
        if (key in _breezeBusyKeys.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _breezeBusyKeys.update { it + key }
            _breezeStatusText.value = tr("正在下载 %s…").format(entry.name)
            try {
                BreezeSourceApi.install(getApplication(), key, sourceManager) { _breezeStatusText.value = it }.getOrThrow()
                _breezeDownloadedKeys.update { it + key }
                _breezeStatusText.value = tr("%s 已下载并启用").format(entry.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _breezeStatusText.value = tr("下载 %s 失败：%s").format(entry.name, e.message ?: "未知错误")
            } finally {
                _breezeBusyKeys.update { it - key }
            }
        }
    }

    fun deleteBreezeSource(entry: BreezeRepoEntry) {
        val key = entry.scriptKey
        if (key in _breezeBusyKeys.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _breezeBusyKeys.update { it + key }
            _breezeStatusText.value = tr("正在删除 %s…").format(entry.name)
            try {
                BreezeSourceApi.delete(getApplication(), key, sourceManager).getOrThrow()
                _breezeDownloadedKeys.update { it - key }
                // 删除用户下载版后恢复内置基线（对齐 Breeze 清理后回到初始状态）
                refreshJsSources()
                _breezeStatusText.value = tr("%s 已删除").format(entry.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _breezeStatusText.value = tr("删除 %s 失败：%s").format(entry.name, e.message ?: "未知错误")
            } finally {
                _breezeBusyKeys.update { it - key }
            }
        }
    }

    fun importSourceFromUri(uri: Uri) {
        viewModelScope.launch {
            // Saki Reader：Cmbok 漫画源（明文 config / CMS1 加密包）优先识别
            val rawText = runCatching {
                getApplication<android.app.Application>().contentResolver.openInputStream(uri)?.use { st ->
                    st.readBytes().toString(Charsets.UTF_8).take(4 * 1024 * 1024)
                }
            }.getOrNull()
            if (rawText != null && com.example.source.impl.CmbokImport.isCmbokPayload(rawText)) {
                val message = tryImportCmbok(getApplication(), rawText)
                if (message != null) {
                    _importStatus.value = SourceNotice(message, failed = message.startsWith("导入失败"))
                    return@launch
                }
            }
            val result = SourceImporter.importBatchFromUri(getApplication(), uri)
            if (result.imported.isEmpty()) {
                _importStatus.value = SourceNotice("导入失败: ${result.skipped.firstOrNull()?.second ?: "未找到可导入的书源"}", failed = true)
            } else {
                result.imported.forEach { (source, rawJson) ->
                    sourceManager.registerSource(source, defaultEnabled = true, rawJson = rawJson)
                }
                _importStatus.value = SourceNotice(buildImportStatus(result))
            }
        }
    }

    fun importSourceFromJsonString(jsonStr: String) {
        viewModelScope.launch {
            val cmbokMessage = tryImportCmbok(getApplication(), jsonStr)
            if (cmbokMessage != null) {
                _importStatus.value = SourceNotice(cmbokMessage, failed = cmbokMessage.startsWith("导入失败"))
                return@launch
            }
            val result = SourceImporter.importBatchFromJsonString(jsonStr)
            if (result.imported.isEmpty()) {
                _importStatus.value = SourceNotice("导入失败: ${result.skipped.firstOrNull()?.second ?: "未找到可导入的书源"}", failed = true)
            } else {
                result.imported.forEach { (source, rawJson) ->
                    sourceManager.registerSource(source, defaultEnabled = true, rawJson = rawJson)
                }
                _importStatus.value = SourceNotice(buildImportStatus(result))
            }
        }
    }

    fun importSourceFromUrl(url: String) {
        viewModelScope.launch {
            _importStatus.value = SourceNotice("正在从网络获取书源...")
            val result = SourceImporter.importBatchFromUrl(url)
            if (result.imported.isEmpty()) {
                _importStatus.value = SourceNotice("网络导入失败: ${result.skipped.firstOrNull()?.second ?: "未找到可导入的书源"}", failed = true)
            } else {
                result.imported.forEach { (source, rawJson) ->
                    sourceManager.registerSource(source, defaultEnabled = true, rawJson = rawJson)
                }
                _importStatus.value = SourceNotice(buildImportStatus(result))
            }
        }
    }

    /**
     * 从阅读（Legado）书源仓库导入一个或一批书源（Yiove 导入接口返回单个/数组 JSON）。
     * 返回可直接展示的结果文案，不改动书源管理页自己的 importStatus。
     */
    suspend fun importYioveSource(url: String): SourceNotice {
        val result = SourceImporter.importBatchFromUrl(url)
        if (result.imported.isEmpty()) {
            val reason = result.skipped.firstOrNull()?.second ?: "未找到可导入的书源"
            return SourceNotice(tr("导入失败：") + reason, failed = true)
        }
        result.imported.forEach { (source, rawJson) ->
            sourceManager.registerSource(source, defaultEnabled = true, rawJson = rawJson)
        }
        return SourceNotice(buildImportStatus(result), failed = false)
    }

    /** 导入书源仓库已经判定为兼容的纯规则源，避免重复网络请求和 JS 源误报。 */
    suspend fun importYioveJson(json: String): SourceNotice {
        // 兜底再过滤一次：即使调用方传入了整页原始 JSON，也绝不把 WebView/有声/影视/
        // 缺规则的源“自动添加”进书源列表。
        val (compatible, _) = SourceImporter.compatibleSourcesJson(json)
        if (compatible.isBlank() || compatible == "[]") {
            return SourceNotice(tr("导入失败：没有可导入的书源"), failed = true)
        }
        val result = SourceImporter.importBatchFromJsonString(compatible)
        // 同站点重复条目注册时会互相覆盖（id 相同），先按 id 去重再统计/注册，
        // 这样自动添加的数量与实际新增的书源一致。
        val unique = LinkedHashMap<String, Pair<JsonBookSource, String>>()
        result.imported.forEach { (source, rawJson) -> unique.putIfAbsent(source.id, source to rawJson) }
        if (unique.isEmpty()) {
            val reason = result.skipped.firstOrNull()?.second ?: "未找到可导入的书源"
            return SourceNotice(tr("导入失败：") + reason, failed = true)
        }
        unique.values.forEach { (source, rawJson) ->
            sourceManager.registerSource(source, defaultEnabled = true, rawJson = rawJson)
        }
        val base = "成功导入 ${unique.size} 个书源"
        val notice = if (result.skippedCount > 0) {
            "$base，跳过 ${result.skippedCount} 个（${result.skipped.first().second}）"
        } else base
        return SourceNotice(notice, failed = false)
    }


    /** Saki Reader：尝试按 Cmbok 漫画源格式导入（明文 config 源 / 可读出的 sources）；返回非空文案表示已处理。 */
    private suspend fun tryImportCmbok(context: android.content.Context, text: String): String? {
        if (!com.example.source.impl.CmbokImport.isCmbokPayload(text)) return null
        val (sources, skipped) = com.example.source.impl.CmbokImport.importText(context, text)
        if (sources.isEmpty()) {
            return "导入失败: ${skipped.firstOrNull() ?: tr("无法解析 Cmbok 配置")}"
        }
        sources.forEach { source ->
            sourceManager.registerSource(source, defaultEnabled = true)
        }
        val base = "成功导入 ${sources.size} 个 Cmbok 漫画源"
        return if (skipped.isNotEmpty()) "$base，跳过 ${skipped.size} 个（${skipped.first()}）" else base
    }

    private fun buildImportStatus(result: SourceImporter.BatchImportResult): String {
        val base = "成功导入 ${result.importedCount} 个书源"
        return if (result.skippedCount > 0) {
            val firstSkipped = result.skipped.first().second
            "$base，跳过 ${result.skippedCount} 个（${firstSkipped}）"
        } else {
            base
        }
    }

    fun clearImportStatus() {
        _importStatus.value = null
    }

    /** 刷新 Venera 源仓库：保留导入源和用户设置，安装成功后一次替换。 */
    fun refreshJsSources() {
        if (_refresh.value != SourceRefresh.IDLE) return
        _refresh.value = SourceRefresh.BUSY
        viewModelScope.launch {
            try {
                val prefs = com.example.data.PreferencesManager(getApplication())
                val count = sourceManager.syncComicRepository {
                    JsSourceRepo.install(getApplication(), prefs.jsSourceRepoUrl, prefs.showAdultSources)
                }
                if (count > 0) {
                    val incomplete = withContext(Dispatchers.IO) {
                        JsSourceRepo.needsRepair(getApplication(), prefs.showAdultSources)
                    }
                    if (incomplete) {
                        _importStatus.value = SourceNotice(
                            tr("已加载 %d 个漫画源（含内置与缓存），部分更新失败，可重试").format(count),
                            failed = true
                        )
                    } else {
                        _importStatus.value = SourceNotice(tr("源仓库刷新完成，共 %d 个漫画源").format(count))
                        _refresh.value = SourceRefresh.DONE
                        kotlinx.coroutines.delay(1200)
                    }
                } else {
                    _importStatus.value = SourceNotice(tr("源仓库刷新失败或仓库为空，请检查网络后重试"), failed = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _importStatus.value = SourceNotice(tr("源仓库刷新失败或仓库为空，请检查网络后重试"), failed = true)
            } finally {
                _refresh.compareAndSet(SourceRefresh.BUSY, SourceRefresh.IDLE)
                _refresh.compareAndSet(SourceRefresh.DONE, SourceRefresh.IDLE)
            }
        }
    }

    // ── Saki Reader：书源测速 / 可读性检测 ─────────────────────────────────
    data class SourceSpeed(
        val latencyMs: Long? = null,
        val error: String? = null,
        val measuredAt: Long = 0L,
        /** 可读性检测结果：search/detail/chapter 阶段失败原因（null 表示通过）。 */
        val unreadable: String? = null,
        val checkedReadable: Boolean = false,
    )

    private val _speedResults = MutableStateFlow<Map<String, SourceSpeed>>(emptyMap())
    val speedResults = _speedResults.asStateFlow()
    private val _speedTesting = MutableStateFlow(false)
    val speedTesting = _speedTesting.asStateFlow()
    private val _speedProgress = MutableStateFlow(0 to 0)
    val speedProgress = _speedProgress.asStateFlow()
    /** 本次测速得到的「正常值」上限（毫秒）；不可用或超过它的源可一键屏蔽。 */
    private val _speedThreshold = MutableStateFlow<Long?>(null)
    val speedThreshold = _speedThreshold.asStateFlow()
    private val _speedBlockedCount = MutableStateFlow(0)
    val speedBlockedCount = _speedBlockedCount.asStateFlow()
    /** 可读性检测：存在 book 结果但取不到章节正文的源。 */
    val unreadableSources = MutableStateFlow<Map<String, String>>(emptyMap())

    /** 对所有已启用书源测速：以一次真实搜索耗时作为延迟，超时/失败标记为不可用。 */
    fun testAllSourceSpeeds(keyword: String = "的") {
        if (!_speedTesting.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val sources = sourceManager.allSources.value
                    .filter { (sourceManager.enabledStates.value[it.id] ?: true) && it.id !in sourceManager.pausedOfficialSourceIds.value }
                _speedResults.value = emptyMap()
                _speedProgress.value = 0 to sources.size
                val sem = Semaphore(6)
                val done = java.util.concurrent.atomic.AtomicInteger(0)
                kotlinx.coroutines.coroutineScope {
                    sources.forEach { source ->
                        launch {
                            sem.withPermit {
                                val speed = measureSource(source, keyword)
                                _speedResults.update { it + (source.id to speed) }
                                val d = done.incrementAndGet()
                                _speedProgress.value = d to sources.size
                            }
                        }
                    }
                }
                _speedThreshold.value = normalThreshold(_speedResults.value.values.mapNotNull { it.latencyMs })
                _speedBlockedCount.value = 0
            } finally {
                _speedTesting.value = false
            }
        }
    }

    private suspend fun measureSource(source: BookSource, keyword: String): SourceSpeed {
        val started = SystemClock.elapsedRealtime()
        val result = withTimeoutOrNull(9_000L) {
            runCatching { source.search(keyword) }.getOrNull()
        }
        val elapsed = SystemClock.elapsedRealtime() - started
        return when {
            result == null -> SourceSpeed(latencyMs = null, error = tr("超时"), measuredAt = System.currentTimeMillis())
            result is SourceResult.Success -> {
                val ms = elapsed.coerceAtLeast(1L)
                if (result.data.isEmpty()) SourceSpeed(latencyMs = ms, error = null, measuredAt = System.currentTimeMillis())
                else SourceSpeed(latencyMs = ms, error = null, measuredAt = System.currentTimeMillis())
            }
            result is SourceResult.Error -> SourceSpeed(
                latencyMs = null, error = result.exception.message ?: tr("不可用"),
                measuredAt = System.currentTimeMillis(),
            )
            else -> SourceSpeed(latencyMs = null, error = tr("不可用"), measuredAt = System.currentTimeMillis())
        }
    }

    /**
     * 可读性检测（搜索 → 详情 → 目录 → 首章正文）。用于定位「能搜到但读不了」的源。
     * 二次修改 + 章节接口因源而异，统一用真实路径验证，且不修改用户设置。
     */
    fun checkSourceReadability(keyword: String = "凡人") {
        if (!_speedTesting.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val sources = sourceManager.allSources.value
                    .filter { (sourceManager.enabledStates.value[it.id] ?: true) && it.id !in sourceManager.pausedOfficialSourceIds.value }
                _speedProgress.value = 0 to sources.size
                val sem = Semaphore(4)
                val done = java.util.concurrent.atomic.AtomicInteger(0)
                val found = mutableMapOf<String, String>()
                kotlinx.coroutines.coroutineScope {
                    sources.forEach { source ->
                        launch {
                            sem.withPermit {
                                val problem = try { probeReadable(source, keyword) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: Throwable) { e.message ?: tr("不可用") }
                                if (problem != null) {
                                    synchronized(found) { found[source.id] = problem }
                                    _speedResults.update { it + (source.id to SourceSpeed(
                                        latencyMs = null, error = problem, measuredAt = System.currentTimeMillis(),
                                        unreadable = problem, checkedReadable = true,
                                    )) }
                                } else {
                                    _speedResults.update { it + (source.id to SourceSpeed(
                                        latencyMs = 1L, error = null, measuredAt = System.currentTimeMillis(),
                                        unreadable = null, checkedReadable = true,
                                    )) }
                                }
                                _speedProgress.value = done.incrementAndGet() to sources.size
                            }
                        }
                    }
                }
                unreadableSources.value = found.toMap()
            } finally {
                _speedTesting.value = false
            }
        }
    }

    private suspend fun probeReadable(source: BookSource, keyword: String): String? {
        val deadline = 25_000L
        val search = withTimeoutOrNull(deadline) { runCatching { source.search(keyword) }.getOrNull() }
            ?: return tr("搜索超时")
        val books = when (search) {
            is SourceResult.Success -> search.data
            is SourceResult.Error -> return search.exception.message ?: tr("搜索失败")
            else -> return tr("搜索失败")
        }
        if (books.isEmpty()) return tr("搜索无结果")

        // 文字源：尽量拿到详情 + 章节；漫画/JS 源只验证搜索与详情，避免误报。
        val first = books.first()
        val detail = withTimeoutOrNull(deadline) { runCatching { source.getDetail(first.id) }.getOrNull() }
        if (detail is SourceResult.Error) {
            val msg = detail.exception.message.orEmpty()
            if (msg.contains("不支持") || msg.contains("不存在", true)) return null
            return tr("详情不可读：") + (msg.ifBlank { tr("不可用") })
        }
        val needsText = source.capabilities.supportOnlineText && !source.capabilities.supportDownload
        if (!needsText) return null
        val chapters = withTimeoutOrNull(deadline) { runCatching { (source as? ComicSource)?.getChapters(first.id) }.getOrNull() }
        val list = when (chapters) {
            is SourceResult.Success -> chapters.data
            is SourceResult.Error -> return tr("目录不可读：") + (chapters.exception.message ?: tr("不可用"))
            else -> return null
        }
        val chapter = list.firstOrNull() ?: return tr("目录为空")
        val text = withTimeoutOrNull(deadline) { runCatching { (source as? ComicSource)?.getChapterText(chapter.id) }.getOrNull() }
        return when (text) {
            is SourceResult.Success -> if (text.data.isBlank()) tr("正文为空") else null
            is SourceResult.Error -> tr("正文不可读：") + (text.exception.message ?: tr("不可用"))
            else -> tr("正文超时")
        }
    }


    /** 正常值上限：以成功响应的中位延迟为基准，超过 2 倍且不短于 1.5 秒视为异常慢。 */
    private fun normalThreshold(latencies: List<Long>): Long {
        if (latencies.isEmpty()) return 1500L
        val sorted = latencies.sorted()
        val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2]
        else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        return maxOf(1500L, median * 2)
    }

    /**
     * Saki Reader：一键自动屏蔽低于正常值的书源。
     * 超时 / 不可用，或延迟高于 [speedThreshold] 的源会被停用（不再出现在发现与搜索里）。
     */
    fun blockSlowSources() {
        if (_speedTesting.value) return
        val results = _speedResults.value
        if (results.isEmpty()) return
        val threshold = _speedThreshold.value ?: normalThreshold(results.values.mapNotNull { it.latencyMs })
        val losers = results.filter { (_, speed) -> speed.latencyMs == null || speed.latencyMs > threshold }.keys
        if (losers.isEmpty()) { _speedBlockedCount.value = 0; return }
        viewModelScope.launch(Dispatchers.IO) {
            var count = 0
            losers.forEach { id ->
                runCatching { sourceManager.setSourceEnabled(id, false) }.onSuccess { count++ }
            }
            _speedBlockedCount.value = count
            if (count > 0) refreshJsSources()
        }
    }

    /** 当前测速结果里低于正常值的源数量（尚未屏蔽）。 */
    fun slowSourceCount(): Int {
        val results = _speedResults.value
        if (results.isEmpty()) return 0
        val threshold = _speedThreshold.value ?: normalThreshold(results.values.mapNotNull { it.latencyMs })
        return results.count { (_, speed) -> speed.latencyMs == null || speed.latencyMs > threshold }
    }

    fun clearSpeedResults() {
        _speedResults.value = emptyMap()
        _speedThreshold.value = null
        _speedBlockedCount.value = 0
    }

    /** Legacy callers can refresh the full catalog; the adult-content gate is retired. */
    fun setAdultSourcesEnabled(@Suppress("UNUSED_PARAMETER") enabled: Boolean) = refreshJsSources()
}
