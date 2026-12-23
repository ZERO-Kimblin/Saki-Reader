package com.example.cloudsync.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.cloudsync.data.CloudAccountEntity
import com.example.cloudsync.data.CloudCredentialStore
import com.example.cloudsync.data.CloudDao
import com.example.cloudsync.data.CloudFavoriteEntity
import com.example.cloudsync.data.CloudFolderEntity
import com.example.cloudsync.data.CloudSource
import com.example.cloudsync.data.CloudSyncLogEntity
import com.example.cloudsync.repo.CloudSyncRepository
import com.example.data.AppDatabase
import com.example.data.favorite.FavoriteDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

/**
 * 云端收藏模块 ViewModel。
 *
 * 独立持有自己的 Repository（从 AppDatabase 拿 CloudDao），
 * 不侵入既有 MainViewModel，降低集成风险。
 */
class CloudViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getDatabase(application)
    private val cloudDao: CloudDao = db.cloudDao()
    private val favoriteDao: FavoriteDao = db.favoriteDao()
    private val credentialStore = CloudCredentialStore.get(application)
    val repo = CloudSyncRepository(cloudDao, favoriteDao, credentialStore)

    private val _source = MutableStateFlow(CloudSource.JM)
    val source: StateFlow<CloudSource> = _source.asStateFlow()

    private val _selectedFolder = MutableStateFlow("")
    val selectedFolder: StateFlow<String> = _selectedFolder.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    private val _loginError = MutableStateFlow("")
    val loginError: StateFlow<String> = _loginError.asStateFlow()

    /** accounts 流是否已经完成第一次发射（Room 首帧），用于避免云端页在账号未回填时误判“未登录”。 */
    @Volatile
    var accountsSettled: Boolean = false
        private set
    private val _accountsSettledFlow = MutableStateFlow(false)
    val accountsSettledFlow: StateFlow<Boolean> = _accountsSettledFlow

    init {
        viewModelScope.launch { repo.restoreSessions() }
        viewModelScope.launch {
            cloudDao.observeAccounts().collect {
                accountsSettled = true
                _accountsSettledFlow.value = true
            }
        }
        // login/logout 之后 Room flow 可能延迟重发；这里保持 accountsSettled 为 true 即可（flow 本身会更新 accounts 列表）。
    }

    val accounts: Flow<List<CloudAccountEntity>> = cloudDao.observeAccounts()
    val folders: Flow<List<CloudFolderEntity>> = source.flatMapLatest { cloudDao.observeFolders(it.id) }
    val favorites: Flow<List<CloudFavoriteEntity>> = source.flatMapLatest { cloudDao.observeFavorites(it.id) }
    val logs: Flow<List<CloudSyncLogEntity>> = cloudDao.recentLogs(20)

    fun setSource(source: CloudSource) {
        _source.value = source
        _selectedFolder.value = ""
    }

    /** 由 MainActivity 注入：拿本地书源管理器。 */
    var sourceManagerProvider: (() -> com.example.source.SourceManager?)? = null

    /**
     * 用云端账号把对应的本地 JS 漫画源（js_jm / js_copy_manga）也登录一次，
     * 这样从云端收藏点开作品时，本地书源带着登录态可正常读（否则会提示登录/无法加载）。
     */
    fun syncJsSourceLogin(source: CloudSource, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val credsJson = credentialStore.read(CloudCredentialStore.keyFor(source.id)).orEmpty()
            val creds = runCatching {
                val obj = org.json.JSONObject(credsJson)
                obj.keys().asSequence().associateWith { k -> obj.optString(k) }
            }.getOrDefault(emptyMap())
            val user = creds["username"].orEmpty()
            val pass = creds["password"].orEmpty()
            if (user.isBlank() || pass.isBlank()) { onDone(false); return@launch }
            val ok = runCatching {
                val mgr = sourceManagerProvider?.invoke() ?: return@runCatching false
                val candidates = listOf(source.localSourceId, source.localSourceId.removePrefix("js_"), "js_${source.localSourceId.removePrefix("js_")}")
                val src = mgr.availableSources.value.firstOrNull { it.id in candidates } as? com.example.source.ComicSource
                    ?: return@runCatching false
                src.login(com.example.source.LoginCredential(user, pass)) is com.example.source.SourceResult.Success
            }.getOrDefault(false)
            onDone(ok)
        }
    }

    fun selectFolder(syncId: String) {
        _selectedFolder.value = syncId
    }

    fun login(username: String, password: String) {
        viewModelScope.launch {
            _busy.value = true
            _loginError.value = ""
            val result = repo.login(_source.value, username, password)
            result.onSuccess {
                _message.value = "登录成功"
                refreshFolders()
            }.onFailure { _loginError.value = it.message ?: "登录失败" }
            _busy.value = false
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            if (_syncing.value) return@launch
            _syncing.value = true
            val result = repo.sync(_source.value)
            _message.value = result.message
            _syncing.value = false
        }
    }

    fun refreshFolders() {
        viewModelScope.launch { repo.refreshFolders(_source.value) }
    }

    /** 收藏到云端（详情页调用）：无收藏夹概念的源直接收藏，否则由 UI 先选夹。 */
    fun favoriteToCloud(comicId: String, title: String, coverUrl: String?, folderId: String) {
        viewModelScope.launch {
            _busy.value = true
            val result = repo.favoriteToCloud(_source.value, comicId, title, coverUrl, folderId)
            _message.value = result.fold(
                onSuccess = { "已收藏到云端" },
                onFailure = { "收藏失败：${it.message}" },
            )
            _busy.value = false
        }
    }
}
