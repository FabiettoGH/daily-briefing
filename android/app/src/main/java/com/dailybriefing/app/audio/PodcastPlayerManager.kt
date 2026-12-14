package com.dailybriefing.app.audio

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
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

    private var sessionEpisodeId: String? = null
    private var sessionTitle: String = ""
    private var sessionExpectedDurationMs: Long = 0L
    private var sessionErrorMessage: String? = null

    private val controllerListener = object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
            applySessionExtras(extras)
            syncSnapshot()
        }

        override fun onDisconnected(controller: MediaController) {
            updateTicker(false)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            syncSnapshot()
            val shouldTick = isPlaying ||
                (controller?.let { it.playWhenReady && it.playbackState == Player.STATE_BUFFERING } == true)
            updateTicker(shouldTick)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = controller
            when (playbackState) {
                Player.STATE_ENDED, Player.STATE_IDLE -> {
                    if (ctrl?.playWhenReady != true) {
                        updateTicker(false)
                    }
                }
                Player.STATE_BUFFERING -> {
                    if (ctrl?.playWhenReady == true) {
                        updateTicker(true)
                    }
                }
            }
            syncSnapshot()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncSnapshot()
        }

        override fun onPlayerError(error: PlaybackException) {
            syncSnapshot()
        }
    }

    private fun applySessionExtras(extras: Bundle) {
        if (extras.containsKey(PodcastPlaybackService.SESSION_EXTRA_EPISODE_ID)) {
            sessionEpisodeId = extras.getString(PodcastPlaybackService.SESSION_EXTRA_EPISODE_ID)
        }
        if (extras.containsKey(PodcastPlaybackService.SESSION_EXTRA_EPISODE_TITLE)) {
            sessionTitle = extras.getString(PodcastPlaybackService.SESSION_EXTRA_EPISODE_TITLE).orEmpty()
        }
        if (extras.containsKey(PodcastPlaybackService.SESSION_EXTRA_EXPECTED_DURATION_MS)) {
            sessionExpectedDurationMs = extras.getLong(PodcastPlaybackService.SESSION_EXTRA_EXPECTED_DURATION_MS, 0L)
        }
        if (extras.containsKey(PodcastPlaybackService.SESSION_EXTRA_ERROR)) {
            sessionErrorMessage = extras.getString(PodcastPlaybackService.SESSION_EXTRA_ERROR)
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
        val future = MediaController.Builder(appContext, token)
            .setListener(controllerListener)
            .buildAsync()
        controllerFuture = future
        Futures.addCallback(
            future,
            object : com.google.common.util.concurrent.FutureCallback<MediaController> {
                override fun onSuccess(result: MediaController) {
                    controller = result
                    result.addListener(playerListener)
                    applySessionExtras(result.sessionExtras)
                    syncSnapshot()
                    if (result.isPlaying || (result.playWhenReady && result.playbackState == Player.STATE_BUFFERING)) {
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
        ensureController { ctrl ->
            applySessionExtras(ctrl.sessionExtras)
            syncSnapshot()
        }
    }

    fun playOrToggle(
        episodeId: String,
        title: String,
        audioUrl: String,
        expectedDurationSec: Int? = null,
    ) {
        val cleanDurSec = expectedDurationSec?.coerceAtLeast(0) ?: 0
        sessionEpisodeId = episodeId
        sessionTitle = title
        sessionExpectedDurationMs = cleanDurSec * 1000L
        sessionErrorMessage = null
        _state.update {
            it.copy(
                currentEpisodeId = episodeId,
                currentTitle = title,
                durationMs = if (it.currentEpisodeId == episodeId && it.durationMs > 0L) {
                    it.durationMs
                } else {
                    cleanDurSec * 1000L
                },
                errorMessage = null,
            )
        }

        ensureController { ctrl ->
            val args = Bundle().apply {
                putString(PodcastPlaybackService.EXTRA_EPISODE_ID, episodeId)
                putString(PodcastPlaybackService.EXTRA_EPISODE_TITLE, title)
                putString(PodcastPlaybackService.EXTRA_AUDIO_URL, audioUrl)
                putInt(PodcastPlaybackService.EXTRA_DURATION_SEC, cleanDurSec)
            }
            ctrl.sendCustomCommand(
                SessionCommand(PodcastPlaybackService.CMD_PLAY_OR_TOGGLE, Bundle.EMPTY),
                args,
            )
            updateTicker(true)
            syncSnapshot()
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
        sessionErrorMessage = null
        _state.update { it.copy(errorMessage = null) }
        controller?.sendCustomCommand(
            SessionCommand(PodcastPlaybackService.CMD_DISMISS_ERROR, Bundle.EMPTY),
            Bundle.EMPTY,
        )
    }

    private fun syncSnapshot() {
        val ctrl = controller ?: return
        val mediaId = ctrl.currentMediaItem?.mediaId ?: sessionEpisodeId
        val mediaTitle = ctrl.currentMediaItem?.mediaMetadata?.title?.toString().orEmpty()
            .ifBlank { sessionTitle }
        val duration = ctrl.duration.takeIf { it > 0L }
            ?: sessionExpectedDurationMs.takeIf { it > 0L }
            ?: _state.value.durationMs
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
                errorMessage = if (ctrl.isPlaying || ctrl.playbackState == Player.STATE_READY) {
                    null
                } else {
                    sessionErrorMessage
                },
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
