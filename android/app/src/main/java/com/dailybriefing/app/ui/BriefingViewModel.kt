package com.dailybriefing.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dailybriefing.app.data.model.ArchiveIndexItem
import com.dailybriefing.app.data.repository.BriefingRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BriefingUiState(
    val headerTitle: String = "每日科技与影视简报",
    val headerSubtitle: String = "正在同步最新期...",
    val htmlContent: String = "",
    val baseUrl: String = "",
    val renderVersion: Int = 0,
    val selectedIssueId: String? = null,
    val selectedPathOrUrl: String = "latest.html",
    val archiveItems: List<ArchiveIndexItem> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isOfflineFallback: Boolean = false,
    val errorMessage: String? = null,
)

class BriefingViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = BriefingRepository(application.applicationContext)

    private val _uiState = MutableStateFlow(
        BriefingUiState(baseUrl = repo.baseUrl())
    )
    val uiState: StateFlow<BriefingUiState> = _uiState.asStateFlow()

    init {
        loadInitial()
    }

    private fun loadInitial() {
        viewModelScope.launch {
            // Hydrate immediately from local cache so UI never flickers blank offline
            val cachedLatest = repo.getCachedLatest()
            val cachedIndex = repo.getCachedIndex()
            if (cachedLatest != null || cachedIndex != null) {
                _uiState.update { state ->
                    state.copy(
                        headerTitle = cachedLatest?.let { "每日${it.edition}" } ?: state.headerTitle,
                        headerSubtitle = cachedLatest?.date ?: state.headerSubtitle,
                        selectedIssueId = cachedLatest?.id,
                        archiveItems = cachedIndex?.items.orEmpty(),
                    )
                }
            }
            refreshCurrent(initial = true)
        }
    }

    fun refreshCurrent(initial: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = initial && it.htmlContent.isBlank(),
                    isRefreshing = !initial,
                    errorMessage = null,
                )
            }

            // Refresh metadata & archive index in parallel-safe sequence
            val latestResult = repo.syncLatestForWidget()
            val indexResult = repo.refreshIndex()

            val latestMeta = latestResult.getOrNull() ?: repo.getCachedLatest()
            val archiveList = indexResult.getOrNull()?.items ?: repo.getCachedIndex()?.items.orEmpty()

            val currentTarget = _uiState.value.selectedPathOrUrl
            val isViewingLatest = currentTarget == "latest.html" ||
                (latestMeta != null && _uiState.value.selectedIssueId == latestMeta.id)

            val cacheKey = if (isViewingLatest) {
                BriefingRepository.CACHE_KEY_LATEST
            } else {
                _uiState.value.selectedIssueId ?: BriefingRepository.CACHE_KEY_LATEST
            }
            val fetchPath = if (isViewingLatest) "latest.html" else currentTarget

            val htmlResult = repo.loadBriefingHtml(cacheKey = cacheKey, pathOrUrl = fetchPath)

            htmlResult.onSuccess { loaded ->
                val activeArchiveItem = archiveList.firstOrNull { it.id == _uiState.value.selectedIssueId }
                val title = when {
                    isViewingLatest && latestMeta != null -> "每日${latestMeta.edition}"
                    activeArchiveItem != null -> "每日${activeArchiveItem.edition}"
                    else -> "每日科技与影视简报"
                }
                val subtitle = when {
                    isViewingLatest && latestMeta != null -> latestMeta.date
                    activeArchiveItem != null -> activeArchiveItem.date
                    else -> ""
                }
                val resolvedIssueId = if (isViewingLatest) {
                    latestMeta?.id ?: archiveList.firstOrNull()?.id
                } else {
                    _uiState.value.selectedIssueId
                }

                _uiState.update { state ->
                    state.copy(
                        headerTitle = title,
                        headerSubtitle = if (loaded.fromCache && subtitle.isNotBlank()) "$subtitle · 离线缓存" else subtitle,
                        htmlContent = loaded.html,
                        baseUrl = repo.baseUrl(),
                        renderVersion = state.renderVersion + 1,
                        selectedIssueId = resolvedIssueId,
                        archiveItems = archiveList,
                        isLoading = false,
                        isRefreshing = false,
                        isOfflineFallback = loaded.fromCache,
                        errorMessage = null,
                    )
                }
            }.onFailure { err ->
                _uiState.update { state ->
                    state.copy(
                        archiveItems = archiveList,
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = "加载失败：${err.message ?: "请检查网络或 GitHub Pages 地址"}",
                    )
                }
            }
        }
    }

    fun selectArchiveItem(item: ArchiveIndexItem) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRefreshing = true,
                    selectedIssueId = item.id,
                    selectedPathOrUrl = item.htmlUrl,
                    errorMessage = null,
                )
            }
            val result = repo.loadBriefingHtml(
                cacheKey = item.id,
                pathOrUrl = item.htmlUrl,
            )
            result.onSuccess { loaded ->
                _uiState.update { state ->
                    state.copy(
                        headerTitle = "每日${item.edition}",
                        headerSubtitle = if (loaded.fromCache) "${item.date} · 离线缓存" else item.date,
                        htmlContent = loaded.html,
                        baseUrl = repo.baseUrl(),
                        renderVersion = state.renderVersion + 1,
                        selectedIssueId = item.id,
                        selectedPathOrUrl = item.htmlUrl,
                        isLoading = false,
                        isRefreshing = false,
                        isOfflineFallback = loaded.fromCache,
                        errorMessage = null,
                    )
                }
            }.onFailure { err ->
                _uiState.update { state ->
                    state.copy(
                        isRefreshing = false,
                        errorMessage = "切换归档失败：${err.message ?: "网络不可用且无本地缓存"}",
                    )
                }
            }
        }
    }
}
