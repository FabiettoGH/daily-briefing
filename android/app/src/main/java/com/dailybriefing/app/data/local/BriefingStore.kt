package com.dailybriefing.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.dailybriefing.app.data.model.ArchiveIndex
import com.dailybriefing.app.data.model.EpisodeProgress
import com.dailybriefing.app.data.model.LatestBriefing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

private val Context.briefingDataStore by preferencesDataStore(name = "daily_briefing_store")

class BriefingStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val htmlCacheDir: File
        get() = File(context.filesDir, "html_cache").apply {
            if (!exists()) mkdirs()
        }

    val latestBriefingFlow: Flow<LatestBriefing?> = context.briefingDataStore.data.map { prefs ->
        prefs[KEY_LATEST_JSON]?.let { decodeLatestOrNull(it) }
    }

    val archiveIndexFlow: Flow<ArchiveIndex?> = context.briefingDataStore.data.map { prefs ->
        prefs[KEY_INDEX_JSON]?.let { decodeIndexOrNull(it) }
    }

    suspend fun getCachedLatest(): LatestBriefing? {
        val raw = context.briefingDataStore.data.first()[KEY_LATEST_JSON] ?: return null
        return decodeLatestOrNull(raw)
    }

    suspend fun getCachedIndex(): ArchiveIndex? {
        val raw = context.briefingDataStore.data.first()[KEY_INDEX_JSON] ?: return null
        return decodeIndexOrNull(raw)
    }

    suspend fun getLastNotifiedId(): String? {
        return context.briefingDataStore.data.first()[KEY_LAST_NOTIFIED_ID]
    }

    suspend fun markIssueNotified(issueId: String) {
        if (issueId.isBlank()) return
        context.briefingDataStore.edit { prefs ->
            prefs[KEY_LAST_NOTIFIED_ID] = issueId
        }
    }

    suspend fun saveLatestJson(rawJson: String) {
        context.briefingDataStore.edit { prefs ->
            prefs[KEY_LATEST_JSON] = rawJson
            prefs[KEY_LAST_SYNC_MS] = System.currentTimeMillis()
        }
    }

    suspend fun saveIndexJson(rawJson: String) {
        context.briefingDataStore.edit { prefs ->
            prefs[KEY_INDEX_JSON] = rawJson
        }
    }

    suspend fun saveHtml(cacheKey: String, htmlContent: String) = withContext(Dispatchers.IO) {
        val file = File(htmlCacheDir, "${sanitizeKey(cacheKey)}.html")
        file.writeText(htmlContent, Charsets.UTF_8)
    }

    suspend fun getCachedHtml(cacheKey: String): String? = withContext(Dispatchers.IO) {
        val file = File(htmlCacheDir, "${sanitizeKey(cacheKey)}.html")
        if (file.exists()) file.readText(Charsets.UTF_8) else null
    }

    suspend fun saveWidgetPlaybackState(episodeId: String?, status: String) {
        context.briefingDataStore.edit { prefs ->
            if (episodeId.isNullOrBlank()) {
                prefs.remove(KEY_WIDGET_EPISODE_ID)
            } else {
                prefs[KEY_WIDGET_EPISODE_ID] = episodeId
            }
            prefs[KEY_WIDGET_STATUS] = status
        }
    }

    suspend fun getWidgetPlaybackState(): Pair<String?, String> {
        val prefs = context.briefingDataStore.data.first()
        return prefs[KEY_WIDGET_EPISODE_ID] to (prefs[KEY_WIDGET_STATUS] ?: "idle")
    }

    val episodeProgressFlow: Flow<Map<String, EpisodeProgress>> = context.briefingDataStore.data.map { prefs ->
        decodeProgressMap(prefs[KEY_EPISODE_PROGRESS_JSON])
    }

    suspend fun getEpisodeProgress(episodeId: String): EpisodeProgress? {
        if (episodeId.isBlank()) return null
        val raw = context.briefingDataStore.data.first()[KEY_EPISODE_PROGRESS_JSON]
        return decodeProgressMap(raw)[episodeId]
    }

    suspend fun saveEpisodeProgress(
        episodeId: String,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean,
    ) {
        if (episodeId.isBlank()) return
        context.briefingDataStore.edit { prefs ->
            val current = decodeProgressMap(prefs[KEY_EPISODE_PROGRESS_JSON]).toMutableMap()
            val normalizedPos = if (completed) 0L else positionMs.coerceAtLeast(0L)
            val normalizedDur = durationMs.coerceAtLeast(current[episodeId]?.durationMs ?: 0L)
            current[episodeId] = EpisodeProgress(
                positionMs = normalizedPos,
                durationMs = normalizedDur,
                completed = completed,
                updatedAtMs = System.currentTimeMillis(),
            )
            // Keep most recent 30 episodes to prevent unbounded DataStore growth
            val trimmed = if (current.size > 30) {
                current.entries
                    .sortedByDescending { it.value.updatedAtMs }
                    .take(30)
                    .associate { it.key to it.value }
            } else {
                current
            }
            prefs[KEY_EPISODE_PROGRESS_JSON] = json.encodeToString(progressMapSerializer, trimmed)
        }
    }

    private fun decodeProgressMap(raw: String?): Map<String, EpisodeProgress> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString(progressMapSerializer, raw)
        }.getOrDefault(emptyMap())
    }

    private fun decodeLatestOrNull(raw: String): LatestBriefing? = runCatching {
        json.decodeFromString(LatestBriefing.serializer(), raw)
    }.getOrNull()

    private fun decodeIndexOrNull(raw: String): ArchiveIndex? = runCatching {
        json.decodeFromString(ArchiveIndex.serializer(), raw)
    }.getOrNull()

    private fun sanitizeKey(key: String): String {
        return key.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }

    companion object {
        private val progressMapSerializer = MapSerializer(String.serializer(), EpisodeProgress.serializer())
        private val KEY_LATEST_JSON = stringPreferencesKey("latest_json")
        private val KEY_INDEX_JSON = stringPreferencesKey("index_json")
        private val KEY_LAST_SYNC_MS = longPreferencesKey("last_sync_epoch_ms")
        private val KEY_LAST_NOTIFIED_ID = stringPreferencesKey("last_notified_issue_id")
        private val KEY_WIDGET_EPISODE_ID = stringPreferencesKey("widget_playback_episode_id")
        private val KEY_WIDGET_STATUS = stringPreferencesKey("widget_playback_status")
        private val KEY_EPISODE_PROGRESS_JSON = stringPreferencesKey("episode_progress_json")
    }
}
