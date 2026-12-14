package com.dailybriefing.app.audio

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.glance.appwidget.updateAll
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.dailybriefing.app.R
import com.dailybriefing.app.data.local.BriefingStore
import com.dailybriefing.app.data.remote.BriefingApi
import com.dailybriefing.app.data.repository.BriefingRepository
import com.dailybriefing.app.notification.BriefingNotifier
import com.dailybriefing.app.ui.MainActivity
import com.dailybriefing.app.widget.BriefingWidget
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PodcastPlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var store: BriefingStore
    private lateinit var repo: BriefingRepository

    private var bufferingWatchdogJob: Job? = null
    private var progressSaverJob: Job? = null
    private var widgetSyncJob: Job? = null
    private var widgetLoadAndPlayJob: Job? = null

    private var activeEpisodeId: String? = null
    private var activeTitle: String = ""
    private var activePrimaryUrl: String = ""
    private var activeExpectedDurationMs: Long = 0L
    private var candidateUrls: List<String> = emptyList()
    private var candidateIndex: Int = 0
    private var lastErrorMessage: String? = null

    private var lastWidgetEpisodeId: String? = null
    private var lastWidgetStatus: String = WIDGET_STATUS_IDLE

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                cancelBufferingWatchdog()
                lastErrorMessage = null
                startProgressSaver()
            } else {
                stopProgressSaver()
                persistCurrentProgress(completed = false)
            }
            syncSessionAndWidget()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_ENDED -> {
                    cancelBufferingWatchdog()
                    stopProgressSaver()
                    persistCurrentProgress(completed = true)
                    player.seekTo(0L)
                    player.pause()
                }
                Player.STATE_READY -> {
                    cancelBufferingWatchdog()
                    lastErrorMessage = null
                }
                Player.STATE_IDLE -> {
                    cancelBufferingWatchdog()
                    stopProgressSaver()
                }
                Player.STATE_BUFFERING -> {
                    if (player.playWhenReady) {
                        ensureBufferingWatchdog()
                    } else {
                        cancelBufferingWatchdog()
                    }
                }
            }
            syncSessionAndWidget()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncSessionAndWidget()
        }

        override fun onPlayerError(error: PlaybackException) {
            val currentMediaId = player.currentMediaItem?.mediaId
            if (currentMediaId != null && activeEpisodeId != null && currentMediaId != activeEpisodeId) {
                return
            }
            tryFallbackOrFail("音频加载失败（${error.errorCodeName}），点按重试")
        }
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(CMD_PLAY_OR_TOGGLE, Bundle.EMPTY))
                .add(SessionCommand(CMD_DISMISS_ERROR, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            return when (customCommand.customAction) {
                CMD_PLAY_OR_TOGGLE -> {
                    val episodeId = args.getString(EXTRA_EPISODE_ID).orEmpty()
                    val title = args.getString(EXTRA_EPISODE_TITLE).orEmpty()
                    val audioUrl = args.getString(EXTRA_AUDIO_URL).orEmpty()
                    val durationSec = args.getInt(EXTRA_DURATION_SEC, 0)
                    if (episodeId.isNotBlank() && audioUrl.isNotBlank()) {
                        widgetLoadAndPlayJob?.cancel()
                        handlePlayOrToggle(episodeId, title, audioUrl, durationSec)
                    }
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_DISMISS_ERROR -> {
                    lastErrorMessage = null
                    syncSessionAndWidget()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                else -> super.onCustomCommand(session, controller, customCommand, args)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceAlive = true
        BriefingNotifier.ensureChannel(this)
        store = BriefingStore(applicationContext)
        repo = BriefingRepository(applicationContext)

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(MEDIA_NOTIFICATION_ID)
                .setChannelId(BriefingNotifier.CHANNEL_ID)
                .build()
        )

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        val cacheDataSourceFactory = PodcastAudioCache.buildCacheDataSourceFactory(this)

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheDataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(15_000L)
            .setSeekForwardIncrementMs(15_000L)
            .build()
            .also { it.addListener(playerListener) }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(pendingIntent)
            .setCallback(sessionCallback)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val superResult = super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_WIDGET_TOGGLE_PLAY) {
            handleWidgetToggleIntent(intent)
        }
        return superResult
    }

    private fun handleWidgetToggleIntent(intent: Intent) {
        val extraId = intent.getStringExtra(EXTRA_EPISODE_ID).orEmpty()
        val extraTitle = intent.getStringExtra(EXTRA_EPISODE_TITLE).orEmpty()
        val extraUrl = intent.getStringExtra(EXTRA_AUDIO_URL).orEmpty()
        val extraDurationSec = intent.getIntExtra(EXTRA_DURATION_SEC, 0)

        if (extraId.isNotBlank() && extraUrl.isNotBlank()) {
            // Ensure immediate foreground compliance when started via FGS PendingIntent while cold or paused
            val isAlreadyPlayingSame = player.currentMediaItem?.mediaId == extraId &&
                (player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING))
            if (!isAlreadyPlayingSame) {
                startForeground(MEDIA_NOTIFICATION_ID, buildBootstrapNotification(extraTitle.ifBlank { "每日播客精讲" }))
            }
            widgetLoadAndPlayJob?.cancel()
            handlePlayOrToggle(extraId, extraTitle, extraUrl, extraDurationSec)
            return
        }

        // Fallback when widget lacked cached episode metadata: promote FGS immediately then sync
        startForeground(MEDIA_NOTIFICATION_ID, buildBootstrapNotification("正在同步最新期播客..."))
        widgetLoadAndPlayJob?.cancel()
        widgetLoadAndPlayJob = serviceScope.launch {
            val cached = store.getCachedLatest()
            val latest = if (cached != null && !cached.audioUrl.isNullOrBlank()) {
                cached
            } else {
                repo.syncLatestForWidget(prefetchHtml = false).getOrNull() ?: cached
            }
            val audioUrl = latest?.audioUrl?.takeIf { it.isNotBlank() }?.let { repo.resolveUrl(it) }
            if (latest == null || audioUrl.isNullOrBlank()) {
                lastErrorMessage = "当前期暂无播客音频或网络不可达"
                syncSessionAndWidget()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return@launch
            }
            val title = latest.title.ifBlank { "每日${latest.edition} · ${latest.date}" }
            handlePlayOrToggle(latest.id, title, audioUrl, latest.audioDurationSec ?: 0)
        }
    }

    private fun handlePlayOrToggle(
        episodeId: String,
        title: String,
        audioUrl: String,
        expectedDurationSec: Int,
    ) {
        val hadError = !lastErrorMessage.isNullOrBlank()
        lastErrorMessage = null

        val currentId = player.currentMediaItem?.mediaId
        if (currentId == episodeId) {
            if (activeEpisodeId != episodeId || candidateUrls.isEmpty()) {
                activeEpisodeId = episodeId
                activeTitle = title
                activePrimaryUrl = audioUrl
                activeExpectedDurationMs = expectedDurationSec.coerceAtLeast(0) * 1000L
                candidateUrls = BriefingApi.audioCandidateUrls(episodeId, audioUrl)
                candidateIndex = 0
            }
            when {
                hadError || player.playerError != null || player.playbackState == Player.STATE_IDLE -> {
                    val resumePos = player.currentPosition.coerceAtLeast(0L)
                    candidateUrls = BriefingApi.audioCandidateUrls(episodeId, audioUrl)
                    candidateIndex = 0
                    prepareCandidate(resumePositionMs = resumePos)
                }
                player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING) -> {
                    cancelBufferingWatchdog()
                    stopProgressSaver()
                    persistCurrentProgress(completed = false)
                    if (!player.isPlaying && player.playbackState == Player.STATE_BUFFERING && player.currentPosition <= 1_000L) {
                        player.pause()
                        player.stop()
                    } else {
                        player.pause()
                    }
                    syncSessionAndWidget()
                }
                else -> {
                    if (player.playbackState == Player.STATE_ENDED) {
                        player.seekTo(0L)
                    }
                    player.play()
                    if (player.playbackState == Player.STATE_BUFFERING) {
                        ensureBufferingWatchdog()
                    }
                    syncSessionAndWidget()
                }
            }
            return
        }

        // Persist outgoing episode's progress before switching
        persistCurrentProgress(completed = false)
        cancelBufferingWatchdog()
        stopProgressSaver()
        player.stop()
        player.clearMediaItems()

        activeEpisodeId = episodeId
        activeTitle = title
        activePrimaryUrl = audioUrl
        activeExpectedDurationMs = expectedDurationSec.coerceAtLeast(0) * 1000L
        candidateUrls = BriefingApi.audioCandidateUrls(episodeId, audioUrl)
        candidateIndex = 0

        // Look up saved resume position before preparing stream
        serviceScope.launch {
            val saved = runCatching { store.getEpisodeProgress(episodeId) }.getOrNull()
            if (activeEpisodeId != episodeId) return@launch
            val effectiveDur = (saved?.durationMs ?: 0L).coerceAtLeast(activeExpectedDurationMs)
            val resumeMs = if (
                saved != null &&
                !saved.completed &&
                saved.positionMs >= RESUME_MIN_MS &&
                (effectiveDur <= 0L || saved.positionMs < effectiveDur - COMPLETION_MARGIN_MS)
            ) {
                saved.positionMs
            } else {
                0L
            }
            prepareCandidate(resumePositionMs = resumeMs)
        }
    }

    private fun prepareCandidate(resumePositionMs: Long) {
        val episodeId = activeEpisodeId ?: return
        val targetUrl = candidateUrls.getOrNull(candidateIndex) ?: return

        val metadata = MediaMetadata.Builder()
            .setTitle(activeTitle)
            .setArtist("每日科技与影视早晚报 · AI 精讲")
            .build()
        val item = MediaItem.Builder()
            .setMediaId(episodeId)
            .setUri(Uri.parse(targetUrl))
            .setCustomCacheKey(PodcastAudioCache.cacheKeyForEpisode(episodeId))
            .setMediaMetadata(metadata)
            .build()

        lastErrorMessage = null
        player.stop()
        player.setMediaItem(item)
        if (resumePositionMs > 0L) {
            player.seekTo(resumePositionMs)
        }
        player.prepare()
        player.play()

        syncSessionAndWidget()
        ensureBufferingWatchdog(resetIfActive = true)
    }

    private fun startProgressSaver() {
        if (progressSaverJob?.isActive == true) return
        progressSaverJob = serviceScope.launch {
            while (true) {
                delay(PROGRESS_SAVE_INTERVAL_MS)
                if (player.isPlaying) {
                    persistCurrentProgress(completed = false)
                } else {
                    break
                }
            }
        }
    }

    private fun stopProgressSaver() {
        progressSaverJob?.cancel()
        progressSaverJob = null
    }

    private fun persistCurrentProgress(completed: Boolean) {
        val episodeId = activeEpisodeId ?: player.currentMediaItem?.mediaId ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it > 0L } ?: activeExpectedDurationMs
        val effectivelyDone = completed || (dur > 0L && pos >= dur - COMPLETION_MARGIN_MS)
        if (!effectivelyDone && pos < RESUME_MIN_MS) return
        val ctx = applicationContext
        serviceScope.launch(Dispatchers.IO) {
            runCatching {
                BriefingStore(ctx).saveEpisodeProgress(
                    episodeId = episodeId,
                    positionMs = if (effectivelyDone) 0L else pos,
                    durationMs = dur,
                    completed = effectivelyDone,
                )
            }
        }
    }

    private fun ensureBufferingWatchdog(resetIfActive: Boolean = false) {
        if (!resetIfActive && bufferingWatchdogJob?.isActive == true) return
        bufferingWatchdogJob?.cancel()
        val watchedEpisodeId = activeEpisodeId
        val watchedCandidateIndex = candidateIndex
        bufferingWatchdogJob = serviceScope.launch {
            val startPos = player.currentPosition
            delay(BUFFERING_TIMEOUT_MS)
            if (
                activeEpisodeId == watchedEpisodeId &&
                candidateIndex == watchedCandidateIndex &&
                player.playWhenReady &&
                player.playbackState == Player.STATE_BUFFERING &&
                kotlin.math.abs(player.currentPosition - startPos) < 500L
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
        if (activeEpisodeId != null && candidateIndex + 1 < candidateUrls.size) {
            val resumePos = player.currentPosition.takeIf { it > 0L } ?: 0L
            candidateIndex += 1
            prepareCandidate(resumePositionMs = resumePos)
            return
        }
        cancelBufferingWatchdog()
        lastErrorMessage = failureMessage
        player.pause()
        player.stop()
        syncSessionAndWidget()
    }

    private fun syncSessionAndWidget() {
        val extras = Bundle().apply {
            putString(SESSION_EXTRA_EPISODE_ID, activeEpisodeId)
            putString(SESSION_EXTRA_EPISODE_TITLE, activeTitle)
            putLong(SESSION_EXTRA_EXPECTED_DURATION_MS, activeExpectedDurationMs)
            putString(SESSION_EXTRA_ERROR, lastErrorMessage)
        }
        mediaSession?.setSessionExtras(extras)

        val status = when {
            !lastErrorMessage.isNullOrBlank() || player.playbackState == Player.STATE_IDLE -> WIDGET_STATUS_IDLE
            player.isPlaying -> WIDGET_STATUS_PLAYING
            player.playWhenReady && player.playbackState == Player.STATE_BUFFERING -> WIDGET_STATUS_BUFFERING
            player.currentMediaItem != null -> WIDGET_STATUS_PAUSED
            else -> WIDGET_STATUS_IDLE
        }

        if (status != lastWidgetStatus || activeEpisodeId != lastWidgetEpisodeId) {
            lastWidgetStatus = status
            lastWidgetEpisodeId = activeEpisodeId
            widgetSyncJob?.cancel()
            widgetSyncJob = serviceScope.launch {
                runCatching {
                    store.saveWidgetPlaybackState(activeEpisodeId, status)
                    BriefingWidget().updateAll(applicationContext)
                }
            }
        }
    }

    private fun buildBootstrapNotification(title: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            1,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, BriefingNotifier.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText("正在准备 AI 精讲播客...")
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        isServiceAlive = false
        cancelBufferingWatchdog()
        stopProgressSaver()
        widgetSyncJob?.cancel()
        widgetLoadAndPlayJob?.cancel()

        val finalEpisodeId = activeEpisodeId ?: player.currentMediaItem?.mediaId
        val finalPos = player.currentPosition.coerceAtLeast(0L)
        val finalDur = player.duration.takeIf { it > 0L } ?: activeExpectedDurationMs

        serviceScope.cancel()

        val ctx = applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val ds = BriefingStore(ctx)
                if (!finalEpisodeId.isNullOrBlank() && finalPos >= RESUME_MIN_MS) {
                    val done = finalDur > 0L && finalPos >= finalDur - COMPLETION_MARGIN_MS
                    ds.saveEpisodeProgress(
                        episodeId = finalEpisodeId,
                        positionMs = if (done) 0L else finalPos,
                        durationMs = finalDur,
                        completed = done,
                    )
                }
                ds.saveWidgetPlaybackState(null, WIDGET_STATUS_IDLE)
                BriefingWidget().updateAll(ctx)
            }
        }

        mediaSession?.run {
            player.removeListener(playerListener)
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_WIDGET_TOGGLE_PLAY = "com.dailybriefing.app.action.WIDGET_TOGGLE_PLAY"
        const val EXTRA_EPISODE_ID = "extra_episode_id"
        const val EXTRA_EPISODE_TITLE = "extra_episode_title"
        const val EXTRA_AUDIO_URL = "extra_audio_url"
        const val EXTRA_DURATION_SEC = "extra_duration_sec"

        const val CMD_PLAY_OR_TOGGLE = "com.dailybriefing.app.cmd.PLAY_OR_TOGGLE"
        const val CMD_DISMISS_ERROR = "com.dailybriefing.app.cmd.DISMISS_ERROR"

        const val SESSION_EXTRA_EPISODE_ID = "session_extra_episode_id"
        const val SESSION_EXTRA_EPISODE_TITLE = "session_extra_episode_title"
        const val SESSION_EXTRA_EXPECTED_DURATION_MS = "session_extra_expected_duration_ms"
        const val SESSION_EXTRA_ERROR = "session_extra_error"

        const val WIDGET_STATUS_IDLE = "idle"
        const val WIDGET_STATUS_BUFFERING = "buffering"
        const val WIDGET_STATUS_PLAYING = "playing"
        const val WIDGET_STATUS_PAUSED = "paused"

        private const val MEDIA_NOTIFICATION_ID = 1003
        private const val BUFFERING_TIMEOUT_MS = 12_000L
        private const val PROGRESS_SAVE_INTERVAL_MS = 5_000L
        private const val RESUME_MIN_MS = 3_000L
        private const val COMPLETION_MARGIN_MS = 8_000L

        @Volatile
        var isServiceAlive: Boolean = false
            private set
    }
}
