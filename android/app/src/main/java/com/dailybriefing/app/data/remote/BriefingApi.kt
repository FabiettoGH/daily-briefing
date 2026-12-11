package com.dailybriefing.app.data.remote

import com.dailybriefing.app.BuildConfig
import com.dailybriefing.app.data.model.ArchiveIndex
import com.dailybriefing.app.data.model.LatestBriefing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

class BriefingApi(
    private val baseUrl: String = BuildConfig.BASE_URL,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun normalizedBaseUrl(): String {
        val trimmed = baseUrl.trim()
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    fun resolveUrl(pathOrUrl: String): String {
        val candidate = pathOrUrl.trim()
        return if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
            candidate
        } else {
            normalizedBaseUrl() + candidate.trimStart('/')
        }
    }

    suspend fun fetchLatestJson(): Pair<LatestBriefing, String> {
        val raw = getText(resolveUrl("latest.json"))
        val parsed = json.decodeFromString(LatestBriefing.serializer(), raw)
        return parsed to raw
    }

    suspend fun fetchIndexJson(): Pair<ArchiveIndex, String> {
        val raw = getText(resolveUrl("index.json"))
        val parsed = json.decodeFromString(ArchiveIndex.serializer(), raw)
        return parsed to raw
    }

    suspend fun fetchHtml(pathOrUrl: String): String {
        return getText(resolveUrl(pathOrUrl))
    }

    private suspend fun getText(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Accept", "application/json, text/html;q=0.9, */*;q=0.8")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} fetching $url")
            }
            response.body?.string()
                ?: throw IOException("Empty response body for $url")
        }
    }
}
