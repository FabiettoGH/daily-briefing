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

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            syncSnapshot()
            updateTicker(isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            syncSnapshot()
            if (playbackState == Player.STATE_ENDED) {
                controller?.seekTo(0L)
                controller?.pause()
                updateTicker(false)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncSnapshot()
        }

        override fun onPlayerError(error: PlaybackException) {
            updateTicker(false)
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "音频播放失败：${error.errorCodeName}",
                )
            }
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
        _state.update { it.copy(errorMessage = null) }
        ensureController { ctrl ->
            val currentId = ctrl.currentMediaItem?.mediaId
            if (currentId == episodeId) {
                if (ctrl.isPlaying) {
                    ctrl.pause()
                } else {
                    if (ctrl.playbackState == Player.STATE_ENDED) {
                        ctrl.seekTo(0L)
                    }
                    ctrl.play()
                }
                syncSnapshot()
                return@ensureController
            }

            val metadata = MediaMetadata.Builder()
                .setTitle(title)
                .setArtist("每日科技与影视早晚报 · AI 精讲")
                .build()
            val item = MediaItem.Builder()
                .setMediaId(episodeId)
                .setUri(Uri.parse(audioUrl))
                .setMediaMetadata(metadata)
                .build()

            ctrl.setMediaItem(item)
            ctrl.prepare()
            ctrl.setPlaybackSpeed(_state.value.playbackSpeed)
            ctrl.play()

            val fallbackDur = (expectedDurationSec ?: 0) * 1000L
            _state.update {
                it.copy(
                    currentEpisodeId = episodeId,
                    currentTitle = title,
                    isPlaying = true,
                    isBuffering = true,
                    positionMs = 0L,
                    durationMs = fallbackDur,
                    errorMessage = null,
                )
            }
            updateTicker(true)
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
        _state.update { prev ->
            prev.copy(
                currentEpisodeId = mediaId ?: prev.currentEpisodeId,
                currentTitle = mediaTitle.ifBlank { prev.currentTitle },
                isPlaying = ctrl.isPlaying,
                isBuffering = ctrl.playbackState == Player.STATE_BUFFERING,
                positionMs = ctrl.currentPosition.coerceAtLeast(0L),
                durationMs = duration.coerceAtLeast(0L),
                playbackSpeed = ctrl.playbackParameters.speed,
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
        tickerJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        scope.cancel()
    }
}
