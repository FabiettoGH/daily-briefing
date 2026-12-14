package com.dailybriefing.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class KpiItem(
    val label: String,
    val value: String,
    val sub: String,
)

@Serializable
data class AudioChapter(
    val title: String,
    @SerialName("start_sec")
    val startSec: Int = 0,
)

@Serializable
data class EpisodeProgress(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val completed: Boolean = false,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class LatestBriefing(
    @SerialName("schema_version")
    val schemaVersion: Int = 1,
    val id: String,
    val edition: String,
    @SerialName("edition_key")
    val editionKey: String,
    val date: String,
    @SerialName("updated_at")
    val updatedAt: String,
    val title: String = "",
    val kpis: List<KpiItem> = emptyList(),
    val highlights: List<String> = emptyList(),
    @SerialName("html_url")
    val htmlUrl: String = "latest.html",
    @SerialName("audio_url")
    val audioUrl: String? = null,
    @SerialName("audio_duration_sec")
    val audioDurationSec: Int? = null,
    @SerialName("audio_size_bytes")
    val audioSizeBytes: Long? = null,
    @SerialName("audio_chapters")
    val audioChapters: List<AudioChapter> = emptyList(),
)

@Serializable
data class ArchiveIndexItem(
    val id: String,
    val edition: String,
    @SerialName("edition_key")
    val editionKey: String,
    val date: String,
    @SerialName("updated_at")
    val updatedAt: String,
    val title: String,
    val lead: String = "",
    @SerialName("html_url")
    val htmlUrl: String,
    @SerialName("audio_url")
    val audioUrl: String? = null,
    @SerialName("audio_duration_sec")
    val audioDurationSec: Int? = null,
    @SerialName("audio_size_bytes")
    val audioSizeBytes: Long? = null,
    @SerialName("audio_chapters")
    val audioChapters: List<AudioChapter> = emptyList(),
)

@Serializable
data class ArchiveIndex(
    @SerialName("schema_version")
    val schemaVersion: Int = 1,
    @SerialName("updated_at")
    val updatedAt: String = "",
    val items: List<ArchiveIndexItem> = emptyList(),
)
