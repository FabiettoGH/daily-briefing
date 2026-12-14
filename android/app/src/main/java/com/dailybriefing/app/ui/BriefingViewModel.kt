package com.dailybriefing.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dailybriefing.app.audio.PodcastAudioCache
import com.dailybriefing.app.audio.PodcastPlaybackState
import com.dailybriefing.app.audio.PodcastPlayerManager
import com.dailybriefing.app.data.model.ArchiveIndexItem
import com.dailybriefing.app.data.model.AudioChapter
import com.dailybriefing.app.data.model.EpisodeProgress
import com.dailybriefing.app.data.repository.BriefingRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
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
    val currentAudioChapters: List<AudioChapter> = emptyList(),
    val archiveItems: List<ArchiveIndexItem> = emptyList(),
    val episodeProgressMap: Map<String, EpisodeProgress> = emptyMap(),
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

    private var activeLoadJob: Job? = null
    private var activeEpisodeUrl: String? = null
    private var activeEpisodeDurationSec: Int? = null
    @Volatile
    private var pendingAutoPlay: Boolean = false

    init {
        playerManager.bindIfAvailable()
        viewModelScope.launch {
            repo.episodeProgressFlow.collect { map ->
                _uiState.update { it.copy(episodeProgressMap = map) }
            }
        }
        loadInitial()
    }

    private fun loadInitial() {
        viewModelScope.launch {
            // Hydrate metadata, index, AND cached HTML immediately so UI never sits blank
            val cachedLatest = repo.getCachedLatest()
            val cachedIndex = repo.getCachedIndex()
            val cachedHtml = repo.getCachedHtml(BriefingRepository.CACHE_KEY_LATEST)
                ?: cachedLatest?.id?.let { repo.getCachedHtml(it) }

            if (cachedLatest != null || cachedIndex != null || cachedHtml != null) {
                val resolvedAudio = cachedLatest?.audioUrl?.takeIf { it.isNotBlank() }?.let { repo.resolveUrl(it) }
                _uiState.update { state ->
                    state.copy(
                        headerTitle = cachedLatest?.let { "每日${it.edition}" } ?: state.headerTitle,
                        headerSubtitle = when {
                            cachedLatest != null && cachedHtml != null -> "${cachedLatest.date} · 正在同步"
                            cachedLatest != null -> cachedLatest.date
                            else -> state.headerSubtitle
                        },
                        htmlContent = cachedHtml ?: state.htmlContent,
                        renderVersion = if (cachedHtml != null) state.renderVersion + 1 else state.renderVersion,
                        selectedIssueId = cachedLatest?.id,
                        currentIssueFullTitle = cachedLatest?.title ?: state.currentIssueFullTitle,
                        currentAudioUrl = resolvedAudio,
                        currentAudioDurationSec = cachedLatest?.audioDurationSec,
                        currentAudioChapters = cachedLatest?.audioChapters.orEmpty(),
                        archiveItems = cachedIndex?.items.orEmpty(),
                        isLoading = cachedHtml.isNullOrBlank(),
                        isOfflineFallback = cachedHtml != null,
                    )
                }
            }
            refreshCurrent(initial = cachedHtml == null)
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

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun refreshCurrent(initial: Boolean = false, autoPlayAfterLoad: Boolean = false) {
        activeLoadJob?.cancel()
        activeLoadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = initial && it.htmlContent.isBlank(),
                    isRefreshing = !(initial && it.htmlContent.isBlank()),
                    errorMessage = null,
                )
            }

            try {
                val currentTarget = _uiState.value.selectedPathOrUrl
                val (latestResult, indexResult) = coroutineScope {
                    val latestDeferred = async {
                        repo.syncLatestForWidget(prefetchHtml = false)
                    }
                    val indexDeferred = async {
                        repo.refreshIndex()
                    }
                    latestDeferred.await() to indexDeferred.await()
                }
                coroutineContext.ensureActive()

                val latestMeta = latestResult.getOrNull() ?: repo.getCachedLatest()
                if (latestMeta != null) {
                    repo.markIssueNotified(latestMeta.id)
                }
                val archiveList = indexResult.getOrNull()?.items ?: repo.getCachedIndex()?.items.orEmpty()

                val isViewingLatest = currentTarget == "latest.html" ||
                    (latestMeta != null && _uiState.value.selectedIssueId == latestMeta.id)

                val cacheKey = if (isViewingLatest) {
                    BriefingRepository.CACHE_KEY_LATEST
                } else {
                    _uiState.value.selectedIssueId ?: BriefingRepository.CACHE_KEY_LATEST
                }
                val aliasCacheKey = when {
                    isViewingLatest -> latestMeta?.id
                    latestMeta != null && _uiState.value.selectedIssueId == latestMeta.id ->
                        BriefingRepository.CACHE_KEY_LATEST
                    else -> null
                }
                val fetchPath = if (isViewingLatest) "latest.html" else currentTarget

                val htmlResult = repo.loadBriefingHtml(
                    cacheKey = cacheKey,
                    pathOrUrl = fetchPath,
                    aliasCacheKey = aliasCacheKey,
                )
                coroutineContext.ensureActive()

                htmlResult.onSuccess { loaded ->
                    val activeArchiveItem = archiveList.firstOrNull { it.id == _uiState.value.selectedIssueId }
                    val title = when {
                        isViewingLatest && latestMeta != null -> "每日${latestMeta.edition}"
                        activeArchiveItem != null -> "每日${activeArchiveItem.edition}"
                        else -> _uiState.value.headerTitle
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
                    val audioChapters = when {
                        isViewingLatest && latestMeta != null -> latestMeta.audioChapters
                        activeArchiveItem != null -> activeArchiveItem.audioChapters
                        else -> emptyList()
                    }
                    val fullTitle = when {
                        isViewingLatest && latestMeta != null -> latestMeta.title.ifBlank { title }
                        activeArchiveItem != null -> activeArchiveItem.title.ifBlank { title }
                        else -> title
                    }
                    val syncWarn = if (loaded.fromCache && isViewingLatest && latestResult.isFailure) {
                        "网络较慢或不可达，当前显示本地缓存"
                    } else {
                        null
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
                            currentAudioChapters = audioChapters,
                            archiveItems = archiveList,
                            isLoading = false,
                            isRefreshing = false,
                            isOfflineFallback = loaded.fromCache,
                            errorMessage = syncWarn,
                        )
                    }
                    if (latestMeta != null && !latestMeta.audioUrl.isNullOrBlank()) {
                        val prefetchUrl = repo.resolveUrl(latestMeta.audioUrl)
                        viewModelScope.launch {
                            runCatching {
                                PodcastAudioCache.prefetchEpisodeIfWifi(
                                    context = getApplication(),
                                    episodeId = latestMeta.id,
                                    primaryUrl = prefetchUrl,
                                    expectedSizeBytes = latestMeta.audioSizeBytes,
                                )
                            }
                        }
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
                            errorMessage = "加载失败：${err.message ?: "请检查网络或切换节点后重试"}",
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun selectArchiveItem(item: ArchiveIndexItem) {
        activeLoadJob?.cancel()
        activeLoadJob = viewModelScope.launch {
            val resolvedAudio = item.audioUrl?.takeIf { it.isNotBlank() }?.let { repo.resolveUrl(it) }
            val cachedHtml = repo.getCachedHtml(item.id)
            _uiState.update { state ->
                state.copy(
                    headerTitle = "每日${item.edition}",
                    headerSubtitle = if (cachedHtml != null) "${item.date} · 正在更新" else item.date,
                    htmlContent = cachedHtml ?: "",
                    renderVersion = if (cachedHtml != null) state.renderVersion + 1 else state.renderVersion,
                    selectedIssueId = item.id,
                    selectedPathOrUrl = item.htmlUrl,
                    currentIssueFullTitle = item.title,
                    currentAudioUrl = resolvedAudio,
                    currentAudioDurationSec = item.audioDurationSec,
                    currentAudioChapters = item.audioChapters,
                    isLoading = cachedHtml == null,
                    isRefreshing = cachedHtml != null,
                    isOfflineFallback = cachedHtml != null,
                    errorMessage = null,
                )
            }

            try {
                val result = repo.loadBriefingHtml(
                    cacheKey = item.id,
                    pathOrUrl = item.htmlUrl,
                )
                coroutineContext.ensureActive()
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
                            currentAudioChapters = item.audioChapters,
                            isLoading = false,
                            isRefreshing = false,
                            isOfflineFallback = loaded.fromCache,
                            errorMessage = null,
                        )
                    }
                }.onFailure { err ->
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = "加载 ${item.date} ${item.edition} 失败：${err.message ?: "网络不可用且无本地缓存"}",
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun chaptersForEpisode(episodeId: String?): List<AudioChapter> {
        if (episodeId.isNullOrBlank()) return emptyList()
        val state = _uiState.value
        val matched = state.archiveItems.firstOrNull { it.id == episodeId }
        if (matched != null && matched.audioChapters.isNotEmpty()) {
            return matched.audioChapters
        }
        return if (state.selectedIssueId == episodeId) state.currentAudioChapters else emptyList()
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
