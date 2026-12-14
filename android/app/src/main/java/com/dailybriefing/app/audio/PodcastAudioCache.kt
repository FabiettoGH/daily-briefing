package com.dailybriefing.app.audio

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.dailybriefing.app.data.remote.BriefingApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(UnstableApi::class)
object PodcastAudioCache {

    private const val TAG = "PodcastAudioCache"
    private const val MAX_CACHE_BYTES = 64L * 1024L * 1024L // ~5-6 episodes (~10 MB each)
    private const val USER_AGENT = "DailyBriefing-Android/1.4.0"

    @Volatile
    private var simpleCache: SimpleCache? = null

    fun cacheKeyForEpisode(episodeId: String): String {
        val clean = episodeId.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return "episode_$clean"
    }

    fun getCache(context: Context): SimpleCache {
        simpleCache?.let { return it }
        return synchronized(this) {
            simpleCache ?: run {
                val appContext = context.applicationContext
                val cacheDir = File(appContext.cacheDir, "podcast_audio_cache").apply {
                    if (!exists()) mkdirs()
                }
                val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)
                val dbProvider = StandaloneDatabaseProvider(appContext)
                SimpleCache(cacheDir, evictor, dbProvider).also { simpleCache = it }
            }
        }
    }

    fun buildHttpDataSourceFactory(): DefaultHttpDataSource.Factory {
        return DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(12_000)
            .setAllowCrossProtocolRedirects(true)
    }

    fun buildCacheDataSourceFactory(context: Context): CacheDataSource.Factory {
        val upstream = DefaultDataSource.Factory(context.applicationContext, buildHttpDataSourceFactory())
        return CacheDataSource.Factory()
            .setCache(getCache(context))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun cachedBytesForEpisode(context: Context, episodeId: String): Long {
        if (episodeId.isBlank()) return 0L
        return runCatching {
            val cache = getCache(context)
            val key = cacheKeyForEpisode(episodeId)
            cache.getCachedSpans(key).sumOf { it.length }
        }.getOrDefault(0L)
    }

    fun isUnmeteredNetwork(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /**
     * Best-effort offline pre-download on Wi-Fi / unmetered networks.
     * Uses the same custom cache key as ExoPlayer so playback starts instantaneously offline.
     */
    suspend fun prefetchEpisodeIfWifi(
        context: Context,
        episodeId: String,
        primaryUrl: String,
        expectedSizeBytes: Long? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        if (episodeId.isBlank() || primaryUrl.isBlank()) return@withContext false
        if (!isUnmeteredNetwork(context)) return@withContext false

        val cacheKey = cacheKeyForEpisode(episodeId)
        val alreadyCached = cachedBytesForEpisode(context, episodeId)
        val minCompleteBytes = expectedSizeBytes?.takeIf { it > 0L }?.let { (it * 95L) / 100L } ?: (512L * 1024L)
        if (alreadyCached >= minCompleteBytes) {
            return@withContext true
        }

        val candidates = BriefingApi.audioCandidateUrls(episodeId, primaryUrl)
        val cacheDataSourceFactory = buildCacheDataSourceFactory(context)
        for (url in candidates) {
            coroutineContext.ensureActive()
            try {
                val dataSpec = DataSpec.Builder()
                    .setUri(Uri.parse(url))
                    .setKey(cacheKey)
                    .build()
                val cacheDataSource = cacheDataSourceFactory.createDataSourceForDownloading()
                val writer = CacheWriter(cacheDataSource, dataSpec, null, null)
                writer.cache()
                Log.i(TAG, "Prefetched podcast $episodeId into local cache from $url")
                return@withContext true
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "Prefetch attempt failed for $episodeId ($url): ${t.message}")
            }
        }
        false
    }
}
