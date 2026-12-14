package com.dailybriefing.app.audio

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.dailybriefing.app.data.remote.BriefingApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PodcastPlaybackState(
    val currentEpisodeId: String? = null,
    val currentTitle: String = "",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val errorMessage: String? = null,
) {
    val hasActiveEpisode: Boolean get() = currentEpisodeId != null
}

class PodcastPlayerManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PodcastPlaybackState())
    val state: StateFlow<PodcastPlaybackState> = _state.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pendingPlayAction: (() -> Unit)? = null
    private var tickerJob: Job? = null
    private var bufferingWatchdogJob: Job? = null

    private var activeEpisodeId: String? = null
    private var activeTitle: String = ""
    private var activePrimaryUrl: String = ""
    private var activeExpectedDurationSec: Int? = null
    private var candidateUrls: List<String> = emptyList()
    private var candidateIndex: Int = 0

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                cancelBufferingWatchdog()
            }
            syncSnapshot()
            val shouldTick = isPlaying ||
                (controller?.let { it.playWhenReady && it.playbackState == Player.STATE_BUFFERING } == true)
            updateTicker(shouldTick)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = controller
            when (playbackState) {
                Player.STATE_ENDED -> {
                    cancelBufferingWatchdog()
                    ctrl?.seekTo(0L)
                    ctrl?.pause()
                    updateTicker(false)
                }
                Player.STATE_READY -> {
                    cancelBufferingWatchdog()
                }
                Player.STATE_IDLE -> {
                    cancelBufferingWatchdog()
                    if (ctrl?.playWhenReady != true) {
                        updateTicker(false)
                    }
                }
                Player.STATE_BUFFERING -> {
                    if (ctrl?.playWhenReady == true) {
                        ensureBufferingWatchdog()
                        updateTicker(true)
                    } else {
                        cancelBufferingWatchdog()
                    }
                }
            }
            syncSnapshot()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncSnapshot()
        }

        override fun onPlayerError(error: PlaybackException) {
            val currentMediaId = controller?.currentMediaItem?.mediaId
            if (currentMediaId != null && activeEpisodeId != null && currentMediaId != activeEpisodeId) {
                return
            }
            tryFallbackOrFail("音频加载失败（${error.errorCodeName}），点按重试")
        }
    }

    private fun ensureController(onReady: (MediaController) -> Unit) {
        val existing = controller
        if (existing != null) {
            onReady(existing)
            return
        }
        pendingPlayAction = {
            controller?.let(onReady)
        }
        if (controllerFuture != null) return

        val token = SessionToken(appContext, ComponentName(appContext, PodcastPlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        controllerFuture = future
        Futures.addCallback(
            future,
            object : com.google.common.util.concurrent.FutureCallback<MediaController> {
                override fun onSuccess(result: MediaController) {
                    controller = result
                    result.addListener(playerListener)
                    syncSnapshot()
                    if (result.isPlaying) {
                        updateTicker(true)
                    }
                    pendingPlayAction?.invoke()
                    pendingPlayAction = null
                }

                override fun onFailure(t: Throwable) {
                    controllerFuture = null
                    pendingPlayAction = null
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            errorMessage = "无法启动音频播放服务",
                        )
                    }
                }
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    /** Connect early if a service is already running so UI reflects background playback state. */
    fun bindIfAvailable() {
        ensureController { syncSnapshot() }
    }

    fun playOrToggle(
        episodeId: String,
        title: String,
        audioUrl: String,
        expectedDurationSec: Int? = null,
    ) {
        val hadError = _state.value.errorMessage != null
        _state.update { it.copy(errorMessage = null) }
        ensureController { ctrl ->
            val currentId = ctrl.currentMediaItem?.mediaId
            if (currentId == episodeId) {
                if (activeEpisodeId != episodeId || candidateUrls.isEmpty()) {
                    activeEpisodeId = episodeId
                    activeTitle = title
                    activePrimaryUrl = audioUrl
                    activeExpectedDurationSec = expectedDurationSec
                    candidateUrls = BriefingApi.audioCandidateUrls(episodeId, audioUrl)
                    candidateIndex = 0
                }
                when {
                    hadError || ctrl.playerError != null || ctrl.playbackState == Player.STATE_IDLE -> {
                        val resumePos = ctrl.currentPosition.coerceAtLeast(0L)
                        candidateUrls = BriefingApi.audioCandidateUrls(episodeId, audioUrl)
                        candidateIndex = 0
                        prepareCandidate(ctrl, resumePositionMs = resumePos)
                        return@ensureController
                    }
                    ctrl.isPlaying || (ctrl.playWhenReady && ctrl.playbackState == Player.STATE_BUFFERING) -> {
                        cancelBufferingWatchdog()
                        if (!ctrl.isPlaying && ctrl.playbackState == Player.STATE_BUFFERING && ctrl.currentPosition <= 1_000L) {
                            ctrl.pause()
                            ctrl.stop()
                        } else {
                            ctrl.pause()
                        }
                        updateTicker(false)
                        syncSnapshot()
                        return@ensureController
                    }
                    else -> {
                        if (ctrl.playbackState == Player.STATE_ENDED) {
                            ctrl.seekTo(0L)
                        }
                        ctrl.play()
                        updateTicker(true)
                        syncSnapshot()
                        if (ctrl.playbackState == Player.STATE_BUFFERING) {
                            ensureBufferingWatchdog()
                        }
                        return@ensureController
                    }
                }
            }

            cancelBufferingWatchdog()
            ctrl.stop()
            ctrl.clearMediaItems()

            activeEpisodeId = episodeId
            activeTitle = title
            activePrimaryUrl = audioUrl
            activeExpectedDurationSec = expectedDurationSec
            candidateUrls = BriefingApi.audioCandidateUrls(episodeId, audioUrl)
            candidateIndex = 0

            prepareCandidate(ctrl, resumePositionMs = 0L)
        }
    }

    private fun prepareCandidate(ctrl: MediaController, resumePositionMs: Long) {
        val episodeId = activeEpisodeId ?: return
        val targetUrl = candidateUrls.getOrNull(candidateIndex) ?: return

        val metadata = MediaMetadata.Builder()
            .setTitle(activeTitle)
            .setArtist("每日科技与影视早晚报 · AI 精讲")
            .build()
        val item = MediaItem.Builder()
            .setMediaId(episodeId)
            .setUri(Uri.parse(targetUrl))
            .setMediaMetadata(metadata)
            .build()

        ctrl.stop()
        ctrl.setMediaItem(item)
        if (resumePositionMs > 0L) {
            ctrl.seekTo(resumePositionMs)
        }
        ctrl.prepare()
        ctrl.setPlaybackSpeed(_state.value.playbackSpeed)
        ctrl.play()

        val fallbackDur = (activeExpectedDurationSec ?: 0) * 1000L
        val existingDur = ctrl.duration.takeIf { it > 0L } ?: fallbackDur
        _state.update {
            it.copy(
                currentEpisodeId = episodeId,
                currentTitle = activeTitle,
                isPlaying = false,
                isBuffering = true,
                positionMs = resumePositionMs.coerceAtLeast(0L),
                durationMs = existingDur,
                errorMessage = null,
            )
        }
        updateTicker(true)
        ensureBufferingWatchdog(resetIfActive = true)
    }

    private fun ensureBufferingWatchdog(resetIfActive: Boolean = false) {
        if (!resetIfActive && bufferingWatchdogJob?.isActive == true) return
        bufferingWatchdogJob?.cancel()
        val watchedEpisodeId = activeEpisodeId
        val watchedCandidateIndex = candidateIndex
        bufferingWatchdogJob = scope.launch {
            val startPos = controller?.currentPosition ?: 0L
            delay(BUFFERING_TIMEOUT_MS)
            val ctrl = controller ?: return@launch
            if (
                activeEpisodeId == watchedEpisodeId &&
                candidateIndex == watchedCandidateIndex &&
                ctrl.playWhenReady &&
                ctrl.playbackState == Player.STATE_BUFFERING &&
                kotlin.math.abs(ctrl.currentPosition - startPos) < 500L
            ) {
                tryFallbackOrFail("音频加载超时，请检查网络或点按重试")
            }
        }
    }

    private fun cancelBufferingWatchdog() {
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
    }

    private fun tryFallbackOrFail(failureMessage: String) {
        val ctrl = controller
        if (ctrl != null && activeEpisodeId != null && candidateIndex + 1 < candidateUrls.size) {
            val resumePos = ctrl.currentPosition.takeIf { it > 0L } ?: 0L
            candidateIndex += 1
            prepareCandidate(ctrl, resumePositionMs = resumePos)
            return
        }
        cancelBufferingWatchdog()
        updateTicker(false)
        ctrl?.let {
            it.pause()
            it.stop()
        }
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                errorMessage = failureMessage,
            )
        }
    }

    fun seekTo(positionMs: Long) {
        val ctrl = controller ?: return
        val maxDur = ctrl.duration.takeIf { it > 0L } ?: _state.value.durationMs
        val clamped = if (maxDur > 0L) positionMs.coerceIn(0L, maxDur) else positionMs.coerceAtLeast(0L)
        ctrl.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
    }

    fun skipBy(deltaMs: Long) {
        val ctrl = controller ?: return
        seekTo(ctrl.currentPosition + deltaMs)
    }

    fun cycleSpeed() {
        val speeds = listOf(1.0f, 1.25f, 1.5f, 2.0f)
        val current = _state.value.playbackSpeed
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - current) < 0.05f }
        val next = speeds[(idx + 1) % speeds.size]
        controller?.setPlaybackSpeed(next)
        _state.update { it.copy(playbackSpeed = next) }
    }

    fun dismissError() {
        _state.update { it.copy(errorMessage = null) }
    }

    private fun syncSnapshot() {
        val ctrl = controller ?: return
        val mediaId = ctrl.currentMediaItem?.mediaId
        val mediaTitle = ctrl.currentMediaItem?.mediaMetadata?.title?.toString().orEmpty()
        val duration = ctrl.duration.takeIf { it > 0L } ?: _state.value.durationMs
        val activelyBuffering = ctrl.playbackState == Player.STATE_BUFFERING && ctrl.playWhenReady
        _state.update { prev ->
            prev.copy(
                currentEpisodeId = mediaId ?: prev.currentEpisodeId,
                currentTitle = mediaTitle.ifBlank { prev.currentTitle },
                isPlaying = ctrl.isPlaying,
                isBuffering = activelyBuffering,
                positionMs = ctrl.currentPosition.coerceAtLeast(0L),
                durationMs = duration.coerceAtLeast(0L),
                playbackSpeed = ctrl.playbackParameters.speed,
                errorMessage = if (ctrl.isPlaying || ctrl.playbackState == Player.STATE_READY) null else prev.errorMessage,
            )
        }
    }

    private fun updateTicker(active: Boolean) {
        if (!active) {
            tickerJob?.cancel()
            tickerJob = null
            return
        }
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                syncSnapshot()
                delay(500L)
            }
        }
    }

    fun release() {
        cancelBufferingWatchdog()
        tickerJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        scope.cancel()
    }

    private companion object {
        const val BUFFERING_TIMEOUT_MS = 12_000L
    }
}
