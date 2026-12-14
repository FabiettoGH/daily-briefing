package com.dailybriefing.app.data.repository

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.dailybriefing.app.data.local.BriefingStore
import com.dailybriefing.app.data.model.ArchiveIndex
import com.dailybriefing.app.data.model.EpisodeProgress
import com.dailybriefing.app.data.model.LatestBriefing
import com.dailybriefing.app.data.remote.BriefingApi
import com.dailybriefing.app.widget.BriefingWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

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
    val episodeProgressFlow: Flow<Map<String, EpisodeProgress>> = store.episodeProgressFlow

    fun baseUrl(): String = api.normalizedBaseUrl()

    fun resolveUrl(pathOrUrl: String): String = api.resolveUrl(pathOrUrl)

    suspend fun getCachedLatest(): LatestBriefing? = store.getCachedLatest()

    suspend fun getCachedIndex(): ArchiveIndex? = store.getCachedIndex()

    suspend fun getCachedHtml(cacheKey: String): String? = store.getCachedHtml(cacheKey)

    suspend fun getLastNotifiedIssueId(): String? = store.getLastNotifiedId()

    suspend fun markIssueNotified(issueId: String) = store.markIssueNotified(issueId)

    /**
     * Fetches latest.json from GitHub Pages/mirrors, caches into DataStore, and notifies Glance widgets.
     * Falls back seamlessly to previously cached data when offline.
     */
    suspend fun syncLatestForWidget(prefetchHtml: Boolean = true): Result<LatestBriefing> {
        return try {
            val (latest, rawJson) = api.fetchLatestJson()
            store.saveLatestJson(rawJson)
            if (prefetchHtml) {
                // Best-effort prefetch of latest.html so clicking the widget opens instantly even offline
                try {
                    val html = api.fetchHtml("latest.html")
                    store.saveHtml(CACHE_KEY_LATEST, html)
                    store.saveHtml(latest.id, html)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
            try {
                BriefingWidget().updateAll(context.applicationContext)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
            Result.success(latest)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun refreshIndex(): Result<ArchiveIndex> {
        return try {
            val (index, rawJson) = api.fetchIndexJson()
            store.saveIndexJson(rawJson)
            Result.success(index)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Loads HTML for latest.html or a specific archive issue, falling back to cached HTML offline.
     */
    suspend fun loadBriefingHtml(
        cacheKey: String,
        pathOrUrl: String,
        aliasCacheKey: String? = null,
    ): Result<HtmlLoadResult> {
        val resolved = api.resolveUrl(pathOrUrl)
        val remoteError: Throwable? = try {
            val html = api.fetchHtml(pathOrUrl)
            store.saveHtml(cacheKey, html)
            if (!aliasCacheKey.isNullOrBlank() && aliasCacheKey != cacheKey) {
                store.saveHtml(aliasCacheKey, html)
            }
            return Result.success(
                HtmlLoadResult(html = html, resolvedUrl = resolved, fromCache = false)
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            t
        }

        val cached = store.getCachedHtml(cacheKey)
            ?: aliasCacheKey?.takeIf { it.isNotBlank() }?.let { store.getCachedHtml(it) }
        if (cached != null) {
            return Result.success(
                HtmlLoadResult(html = cached, resolvedUrl = resolved, fromCache = true)
            )
        }
        return Result.failure(
            remoteError ?: IllegalStateException("无法加载简报内容")
        )
    }

    companion object {
        const val CACHE_KEY_LATEST = "latest"
    }
}
