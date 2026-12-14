package com.dailybriefing.app.data.remote

import com.dailybriefing.app.BuildConfig
import com.dailybriefing.app.data.model.ArchiveIndex
import com.dailybriefing.app.data.model.LatestBriefing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class BriefingApi(
    private val baseUrl: String = BuildConfig.BASE_URL,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            val ipv4 = addresses.filterIsInstance<Inet4Address>()
            val other = addresses.filterNot { it is Inet4Address }
            return ipv4 + other
        }
    }

    private val client = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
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
        val raw = getTextWithFallback(candidateUrls("latest.json", allowCdnMirror = false))
        val parsed = json.decodeFromString(LatestBriefing.serializer(), raw)
        return parsed to raw
    }

    suspend fun fetchIndexJson(): Pair<ArchiveIndex, String> {
        val raw = getTextWithFallback(candidateUrls("index.json", allowCdnMirror = false))
        val parsed = json.decodeFromString(ArchiveIndex.serializer(), raw)
        return parsed to raw
    }

    suspend fun fetchHtml(pathOrUrl: String): String {
        val rel = extractRelativePath(pathOrUrl)
        val isArchive = rel?.startsWith("archive/") == true
        return getTextWithFallback(candidateUrls(pathOrUrl, allowCdnMirror = isArchive))
    }

    internal fun candidateUrls(pathOrUrl: String, allowCdnMirror: Boolean): List<String> {
        val urls = linkedSetOf<String>()
        val primary = resolveUrl(pathOrUrl)
        if (primary.isNotBlank()) {
            urls.add(primary)
        }
        val base = normalizedBaseUrl()
        val rel = extractRelativePath(pathOrUrl)
        if (rel != null && base.contains("fabiettogh.github.io/daily-briefing", ignoreCase = true)) {
            urls.add("$GITHUB_RAW_PUBLIC_BASE$rel")
            if (allowCdnMirror) {
                urls.add("$JSDELIVR_PUBLIC_BASE$rel")
            }
        }
        return urls.toList()
    }

    private fun extractRelativePath(pathOrUrl: String): String? {
        val candidate = pathOrUrl.trim()
        if (candidate.isEmpty()) return null
        if (!candidate.startsWith("http://") && !candidate.startsWith("https://")) {
            return candidate.trimStart('/')
        }
        val base = normalizedBaseUrl()
        if (candidate.startsWith(base, ignoreCase = true)) {
            return candidate.substring(base.length).trimStart('/')
        }
        if (candidate.startsWith(GITHUB_PAGES_BASE, ignoreCase = true)) {
            return candidate.substring(GITHUB_PAGES_BASE.length).trimStart('/')
        }
        return null
    }

    private suspend fun getTextWithFallback(urls: List<String>): String = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        for (url in urls) {
            coroutineContext.ensureActive()
            try {
                return@withContext getText(url)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw (lastError as? IOException)
            ?: IOException("Failed to fetch from all mirrors (${lastError?.message ?: "unknown error"})", lastError)
    }

    private fun getText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/html;q=0.9, */*;q=0.8")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} fetching $url")
            }
            return response.body?.string()
                ?: throw IOException("Empty response body for $url")
        }
    }

    companion object {
        private const val USER_AGENT = "DailyBriefing-Android/1.2.2"
        private const val GITHUB_PAGES_BASE = "https://fabiettogh.github.io/daily-briefing/"
        private const val GITHUB_RAW_PUBLIC_BASE =
            "https://raw.githubusercontent.com/FabiettoGH/daily-briefing/main/public/"
        private const val JSDELIVR_PUBLIC_BASE =
            "https://cdn.jsdelivr.net/gh/FabiettoGH/daily-briefing@main/public/"
        private const val GITHUB_RELEASE_AUDIO_BASE =
            "https://github.com/FabiettoGH/daily-briefing/releases/download/podcast-audio/"

        fun audioCandidateUrls(episodeId: String, primaryUrl: String): List<String> {
            val urls = linkedSetOf<String>()
            val cleanPrimary = primaryUrl.trim()
            if (cleanPrimary.isNotBlank()) {
                urls.add(cleanPrimary)
            }
            val cleanId = episodeId.trim()
            if (cleanId.isNotBlank()) {
                val filename = if (cleanId.endsWith(".m4a", ignoreCase = true)) cleanId else "$cleanId.m4a"
                urls.add("$GITHUB_RELEASE_AUDIO_BASE$filename")
                urls.add("${GITHUB_PAGES_BASE}audio/$filename")
            }
            return urls.toList()
        }
    }
}
