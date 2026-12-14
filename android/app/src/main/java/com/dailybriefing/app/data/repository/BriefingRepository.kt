package com.dailybriefing.app.data.repository

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.dailybriefing.app.data.local.BriefingStore
import com.dailybriefing.app.data.model.ArchiveIndex
import com.dailybriefing.app.data.model.LatestBriefing
import com.dailybriefing.app.data.remote.BriefingApi
import com.dailybriefing.app.widget.BriefingWidget

data class HtmlLoadResult(
    val html: String,
    val resolvedUrl: String,
    val fromCache: Boolean,
)

class BriefingRepository(
    private val context: Context,
    private val api: BriefingApi = BriefingApi(),
    private val store: BriefingStore = BriefingStore(context.applicationContext),
) {
    fun baseUrl(): String = api.normalizedBaseUrl()

    fun resolveUrl(pathOrUrl: String): String = api.resolveUrl(pathOrUrl)

    suspend fun getCachedLatest(): LatestBriefing? = store.getCachedLatest()

    suspend fun getCachedIndex(): ArchiveIndex? = store.getCachedIndex()

    suspend fun getLastNotifiedIssueId(): String? = store.getLastNotifiedId()

    suspend fun markIssueNotified(issueId: String) = store.markIssueNotified(issueId)

    /**
     * Fetches latest.json from GitHub Pages, caches into DataStore, and notifies Glance widgets.
     * Falls back seamlessly to previously cached data when offline.
     */
    suspend fun syncLatestForWidget(): Result<LatestBriefing> {
        return runCatching {
            val (latest, rawJson) = api.fetchLatestJson()
            store.saveLatestJson(rawJson)
            // Best-effort prefetch of latest.html so clicking the widget opens instantly even offline
            runCatching {
                val html = api.fetchHtml("latest.html")
                store.saveHtml(CACHE_KEY_LATEST, html)
                store.saveHtml(latest.id, html)
            }
            BriefingWidget().updateAll(context.applicationContext)
            latest
        }
    }

    suspend fun refreshIndex(): Result<ArchiveIndex> {
        return runCatching {
            val (index, rawJson) = api.fetchIndexJson()
            store.saveIndexJson(rawJson)
            index
        }
    }

    /**
     * Loads HTML for latest.html or a specific archive issue.
     * When forceRefresh is false, returns cached HTML if network fails.
     */
    suspend fun loadBriefingHtml(
        cacheKey: String,
        pathOrUrl: String,
    ): Result<HtmlLoadResult> {
        val resolved = api.resolveUrl(pathOrUrl)
        val remoteAttempt = runCatching {
            val html = api.fetchHtml(resolved)
            store.saveHtml(cacheKey, html)
            if (cacheKey == CACHE_KEY_LATEST) {
                store.saveHtml(CACHE_KEY_LATEST, html)
            }
            HtmlLoadResult(html = html, resolvedUrl = resolved, fromCache = false)
        }
        if (remoteAttempt.isSuccess) {
            return remoteAttempt
        }
        val cached = store.getCachedHtml(cacheKey)
        if (cached != null) {
            return Result.success(
                HtmlLoadResult(html = cached, resolvedUrl = resolved, fromCache = true)
            )
        }
        return Result.failure(
            remoteAttempt.exceptionOrNull() ?: IllegalStateException("无法加载简报内容")
        )
    }

    companion object {
        const val CACHE_KEY_LATEST = "latest"
    }
}
