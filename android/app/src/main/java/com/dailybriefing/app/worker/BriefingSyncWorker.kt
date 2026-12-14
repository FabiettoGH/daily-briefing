package com.dailybriefing.app.worker

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.dailybriefing.app.audio.PodcastAudioCache
import com.dailybriefing.app.data.repository.BriefingRepository
import com.dailybriefing.app.notification.BriefingNotifier
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

class BriefingSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repo = BriefingRepository(applicationContext)
        val cachedLatest = repo.getCachedLatest()
        val seenIssueId = repo.getLastNotifiedIssueId() ?: cachedLatest?.id
        val isWindowCheck = inputData.getBoolean(KEY_IS_WINDOW_CHECK, false)
        val nowBeijing = ZonedDateTime.now(BEIJING_ZONE)
        val expectedId = expectedEditionIdForWindow(nowBeijing)

        if (isWindowCheck && cachedLatest?.id == expectedId) {
            Log.i(TAG, "Edition $expectedId already synced; skipping redundant window request.")
            scheduleNextEditionWindows(applicationContext)
            return Result.success()
        }

        val latestResult = repo.syncLatestForWidget()
        // Always chain the next edition-window check so morning/evening arrive promptly
        scheduleNextEditionWindows(applicationContext)

        return if (latestResult.isSuccess) {
            // Only fetch index once latest succeeded so widget/notifications stay minimal on network
            repo.refreshIndex()
            val latest = latestResult.getOrNull()
            if (latest != null && !latest.audioUrl.isNullOrBlank()) {
                runCatching {
                    PodcastAudioCache.prefetchEpisodeIfWifi(
                        context = applicationContext,
                        episodeId = latest.id,
                        primaryUrl = repo.resolveUrl(latest.audioUrl),
                        expectedSizeBytes = latest.audioSizeBytes,
                    )
                }
            }
            if (latest != null && latest.id != seenIssueId) {
                val notified = BriefingNotifier.showNewBriefingNotification(applicationContext, latest)
                if (notified) {
                    repo.markIssueNotified(latest.id)
                }
                Log.i(TAG, "Synced new briefing ${latest.id} (notified=$notified)")
            } else {
                Log.i(TAG, "Synced briefing ${latest?.id} (already seen)")
            }
            Result.success()
        } else {
            Log.w(TAG, "Sync failed; next targeted window will retry cleanly.", latestResult.exceptionOrNull())
            Result.success()
        }
    }

    companion object {
        private const val TAG = "BriefingSyncWorker"
        private const val LEGACY_PERIODIC_WORK_NAME = "daily_briefing_periodic_sync"
        private const val IMMEDIATE_WORK_NAME = "daily_briefing_immediate_sync"
        private const val TARGETED_WINDOW_WORK_NAME = "daily_briefing_targeted_window_sync"
        private const val KEY_IS_WINDOW_CHECK = "is_window_check"
        private val BEIJING_ZONE = ZoneId.of("Asia/Shanghai")
        private val EDITION_CHECK_WINDOWS = listOf(
            LocalTime.of(8, 20),
            LocalTime.of(8, 35),
            LocalTime.of(8, 55),
            LocalTime.of(18, 20),
            LocalTime.of(18, 35),
            LocalTime.of(18, 55),
        )

        internal fun expectedEditionIdForWindow(now: ZonedDateTime): String {
            val editionKey = if (now.hour < 14) "morning" else "evening"
            return "${now.toLocalDate()}-$editionKey"
        }

        internal fun computeNextWindowDelayMs(now: ZonedDateTime): Long? {
            val minTarget = now.plusMinutes(2)
            var nextTarget: ZonedDateTime? = null
            for (dayOffset in 0L..1L) {
                val baseDate = now.toLocalDate().plusDays(dayOffset)
                for (window in EDITION_CHECK_WINDOWS) {
                    val candidate = ZonedDateTime.of(baseDate, window, BEIJING_ZONE)
                    if (!candidate.isBefore(minTarget)) {
                        nextTarget = candidate
                        break
                    }
                }
                if (nextTarget != null) break
            }
            return nextTarget?.let {
                Duration.between(now, it).toMillis().coerceAtLeast(120_000L)
            }
        }

        fun cancelPeriodicSync(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(LEGACY_PERIODIC_WORK_NAME)
        }

        fun scheduleNextEditionWindows(context: Context) {
            val now = ZonedDateTime.now(BEIJING_ZONE)
            val delayMs = computeNextWindowDelayMs(now) ?: return

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<BriefingSyncWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(KEY_IS_WINDOW_CHECK to true))
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                TARGETED_WINDOW_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }

        fun enqueueImmediateSync(context: Context) {
            val request = OneTimeWorkRequestBuilder<BriefingSyncWorker>()
                .setInputData(workDataOf(KEY_IS_WINDOW_CHECK to false))
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
