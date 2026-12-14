package com.dailybriefing.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dailybriefing.app.audio.PodcastPlaybackState
import com.dailybriefing.app.audio.PodcastPlayerManager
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
    val currentIssueFullTitle: String = "每日科技与影视简报",
    val currentAudioUrl: String? = null,
    val currentAudioDurationSec: Int? = null,
    val archiveItems: List<ArchiveIndexItem> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isOfflineFallback: Boolean = false,
    val errorMessage: String? = null,
)

class BriefingViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = BriefingRepository(application.applicationContext)
    private val playerManager = PodcastPlayerManager(application.applicationContext)

    private val _uiState = MutableStateFlow(
        BriefingUiState(baseUrl = repo.baseUrl())
    )
    val uiState: StateFlow<BriefingUiState> = _uiState.asStateFlow()
    val playbackState: StateFlow<PodcastPlaybackState> = playerManager.state

    private var activeEpisodeUrl: String? = null
    private var activeEpisodeDurationSec: Int? = null
    @Volatile
    private var pendingAutoPlay: Boolean = false

    init {
        playerManager.bindIfAvailable()
        loadInitial()
    }

    private fun loadInitial() {
        viewModelScope.launch {
            // Hydrate immediately from local cache so UI never flickers blank offline
            val cachedLatest = repo.getCachedLatest()
            val cachedIndex = repo.getCachedIndex()
            if (cachedLatest != null || cachedIndex != null) {
                val resolvedAudio = cachedLatest?.audioUrl?.takeIf { it.isNotBlank() }?.let { repo.resolveUrl(it) }
                _uiState.update { state ->
                    state.copy(
                        headerTitle = cachedLatest?.let { "每日${it.edition}" } ?: state.headerTitle,
                        headerSubtitle = cachedLatest?.date ?: state.headerSubtitle,
                        selectedIssueId = cachedLatest?.id,
                        currentIssueFullTitle = cachedLatest?.title ?: state.currentIssueFullTitle,
                        currentAudioUrl = resolvedAudio,
                        currentAudioDurationSec = cachedLatest?.audioDurationSec,
                        archiveItems = cachedIndex?.items.orEmpty(),
                    )
                }
            }
            refreshCurrent(initial = true)
        }
    }

    fun openLatestFromNotification(autoPlay: Boolean, isNewIntent: Boolean) {
        if (autoPlay) {
            pendingAutoPlay = true
        }
        if (isNewIntent) {
            _uiState.update {
                it.copy(
                    selectedPathOrUrl = "latest.html",
                    selectedIssueId = null,
                )
            }
            refreshCurrent(initial = false, autoPlayAfterLoad = autoPlay)
        } else if (autoPlay) {
            val state = _uiState.value
            if (!state.isLoading && state.currentAudioUrl != null && state.selectedIssueId != null) {
                pendingAutoPlay = false
                playCurrentIssueAudio()
            }
        }
    }

    fun refreshCurrent(initial: Boolean = false, autoPlayAfterLoad: Boolean = false) {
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
            if (latestMeta != null) {
                repo.markIssueNotified(latestMeta.id)
            }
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
                val rawAudioUrl = when {
                    isViewingLatest && latestMeta?.audioUrl != null -> latestMeta.audioUrl
                    activeArchiveItem?.audioUrl != null -> activeArchiveItem.audioUrl
                    else -> null
                }
                val resolvedAudio = rawAudioUrl?.takeIf { it.isNotBlank() }?.let { repo.resolveUrl(it) }
                val audioDurationSec = when {
                    isViewingLatest && latestMeta != null -> latestMeta.audioDurationSec
                    activeArchiveItem != null -> activeArchiveItem.audioDurationSec
                    else -> null
                }
                val fullTitle = when {
                    isViewingLatest && latestMeta != null -> latestMeta.title.ifBlank { title }
                    activeArchiveItem != null -> activeArchiveItem.title.ifBlank { title }
                    else -> title
                }

                _uiState.update { state ->
                    state.copy(
                        headerTitle = title,
                        headerSubtitle = if (loaded.fromCache && subtitle.isNotBlank()) "$subtitle · 离线缓存" else subtitle,
                        htmlContent = loaded.html,
                        baseUrl = repo.baseUrl(),
                        renderVersion = state.renderVersion + 1,
                        selectedIssueId = resolvedIssueId,
                        currentIssueFullTitle = fullTitle,
                        currentAudioUrl = resolvedAudio,
                        currentAudioDurationSec = audioDurationSec,
                        archiveItems = archiveList,
                        isLoading = false,
                        isRefreshing = false,
                        isOfflineFallback = loaded.fromCache,
                        errorMessage = null,
                    )
                }
                if ((autoPlayAfterLoad || pendingAutoPlay) && resolvedAudio != null && resolvedIssueId != null) {
                    pendingAutoPlay = false
                    playCurrentIssueAudio()
                }
            }.onFailure { err ->
                pendingAutoPlay = false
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
            val resolvedAudio = item.audioUrl?.takeIf { it.isNotBlank() }?.let { repo.resolveUrl(it) }
            _uiState.update {
                it.copy(
                    isRefreshing = true,
                    selectedIssueId = item.id,
                    selectedPathOrUrl = item.htmlUrl,
                    currentIssueFullTitle = item.title,
                    currentAudioUrl = resolvedAudio,
                    currentAudioDurationSec = item.audioDurationSec,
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
                        currentIssueFullTitle = item.title,
                        currentAudioUrl = resolvedAudio,
                        currentAudioDurationSec = item.audioDurationSec,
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

    fun playCurrentIssueAudio() {
        val state = _uiState.value
        val issueId = state.selectedIssueId ?: return
        val audioUrl = state.currentAudioUrl ?: return
        activeEpisodeUrl = audioUrl
        activeEpisodeDurationSec = state.currentAudioDurationSec
        playerManager.playOrToggle(
            episodeId = issueId,
            title = state.currentIssueFullTitle,
            audioUrl = audioUrl,
            expectedDurationSec = state.currentAudioDurationSec,
        )
    }

    fun toggleActiveOrPlayCurrentAudio() {
        val playback = playbackState.value
        val activeId = playback.currentEpisodeId
        if (activeId != null) {
            val matchedArchive = _uiState.value.archiveItems.firstOrNull { it.id == activeId }
            val fallbackUrl = matchedArchive?.audioUrl?.takeIf { it.isNotBlank() }?.let { repo.resolveUrl(it) }
                ?: activeEpisodeUrl
                ?: _uiState.value.currentAudioUrl
                ?: return
            playerManager.playOrToggle(
                episodeId = activeId,
                title = playback.currentTitle.ifBlank { _uiState.value.currentIssueFullTitle },
                audioUrl = fallbackUrl,
                expectedDurationSec = matchedArchive?.audioDurationSec ?: activeEpisodeDurationSec,
            )
            return
        }
        playCurrentIssueAudio()
    }

    fun playArchiveAudio(item: ArchiveIndexItem) {
        val audioUrl = item.audioUrl?.takeIf { it.isNotBlank() }?.let { repo.resolveUrl(it) } ?: return
        activeEpisodeUrl = audioUrl
        activeEpisodeDurationSec = item.audioDurationSec
        playerManager.playOrToggle(
            episodeId = item.id,
            title = item.title,
            audioUrl = audioUrl,
            expectedDurationSec = item.audioDurationSec,
        )
    }

    fun seekAudioTo(positionMs: Long) = playerManager.seekTo(positionMs)

    fun skipAudioBy(deltaMs: Long) = playerManager.skipBy(deltaMs)

    fun cycleAudioSpeed() = playerManager.cycleSpeed()

    override fun onCleared() {
        playerManager.release()
        super.onCleared()
    }
}
