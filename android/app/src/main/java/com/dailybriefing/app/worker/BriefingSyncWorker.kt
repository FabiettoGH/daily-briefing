package com.dailybriefing.app.worker

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
        val seenIssueId = repo.getLastNotifiedIssueId() ?: repo.getCachedLatest()?.id
        val latestResult = repo.syncLatestForWidget()
        // Best-effort refresh of archive index alongside latest.json
        repo.refreshIndex()

        // Always chain the next edition-window check so morning/evening arrive promptly
        scheduleNextEditionWindows(applicationContext)

        return if (latestResult.isSuccess) {
            val latest = latestResult.getOrNull()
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
            Log.w(TAG, "Sync failed, keeping cached briefing", latestResult.exceptionOrNull())
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val TAG = "BriefingSyncWorker"
        private const val PERIODIC_WORK_NAME = "daily_briefing_periodic_sync"
        private const val IMMEDIATE_WORK_NAME = "daily_briefing_immediate_sync"
        private const val TARGETED_WINDOW_WORK_NAME = "daily_briefing_targeted_window_sync"
        private val BEIJING_ZONE = ZoneId.of("Asia/Shanghai")
        private val EDITION_CHECK_WINDOWS = listOf(
            LocalTime.of(8, 25),
            LocalTime.of(8, 40),
            LocalTime.of(18, 23),
            LocalTime.of(18, 38),
        )

        fun schedulePeriodicSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<BriefingSyncWorker>(2, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        fun scheduleNextEditionWindows(context: Context) {
            val now = ZonedDateTime.now(BEIJING_ZONE)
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
            val delayMs = nextTarget?.let {
                Duration.between(now, it).toMillis().coerceAtLeast(120_000L)
            } ?: return

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<BriefingSyncWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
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
            val request = OneTimeWorkRequestBuilder<BriefingSyncWorker>().build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
