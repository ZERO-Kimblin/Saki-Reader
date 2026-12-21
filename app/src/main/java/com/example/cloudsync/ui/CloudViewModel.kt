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

    init {
        viewModelScope.launch { repo.restoreSessions() }
    }

    val accounts: Flow<List<CloudAccountEntity>> = cloudDao.observeAccounts()
    val folders: Flow<List<CloudFolderEntity>> = source.flatMapLatest { cloudDao.observeFolders(it.id) }
    val favorites: Flow<List<CloudFavoriteEntity>> = source.flatMapLatest { cloudDao.observeFavorites(it.id) }
    val logs: Flow<List<CloudSyncLogEntity>> = cloudDao.recentLogs(20)

    fun setSource(source: CloudSource) {
        _source.value = source
        _selectedFolder.value = ""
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
