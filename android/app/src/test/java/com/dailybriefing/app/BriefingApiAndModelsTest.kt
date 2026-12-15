package com.dailybriefing.app

import com.dailybriefing.app.audio.PodcastAudioCache
import com.dailybriefing.app.data.model.ArchiveIndex
import com.dailybriefing.app.data.model.LatestBriefing
import com.dailybriefing.app.data.remote.BriefingApi
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefingApiAndModelsTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    @Test
    fun candidateUrls_includeRawMirrorForLatestAndJsDelivrForArchive() {
        val api = BriefingApi("https://fabiettogh.github.io/daily-briefing/")

        val latestUrls = api.candidateUrls("latest.json", allowCdnMirror = false)
        assertEquals(
            listOf(
                "https://fabiettogh.github.io/daily-briefing/latest.json",
                "https://raw.githubusercontent.com/FabiettoGH/daily-briefing/main/public/latest.json",
            ),
            latestUrls,
        )

        val archiveUrls = api.candidateUrls(
            "https://fabiettogh.github.io/daily-briefing/archive/2026-12-14-morning.html",
            allowCdnMirror = true,
        )
        assertEquals(
            listOf(
                "https://fabiettogh.github.io/daily-briefing/archive/2026-12-14-morning.html",
                "https://raw.githubusercontent.com/FabiettoGH/daily-briefing/main/public/archive/2026-12-14-morning.html",
                "https://cdn.jsdelivr.net/gh/FabiettoGH/daily-briefing@main/public/archive/2026-12-14-morning.html",
            ),
            archiveUrls,
        )
    }

    @Test
    fun audioCandidateUrls_includeGitHubReleaseFallbackWithoutDuplicates() {
        val urls = BriefingApi.audioCandidateUrls(
            episodeId = "2026-12-14-morning",
            primaryUrl = "https://fabiettogh.github.io/daily-briefing/audio/2026-12-14-morning.m4a",
        )
        assertEquals(
            listOf(
                "https://fabiettogh.github.io/daily-briefing/audio/2026-12-14-morning.m4a",
                "https://github.com/FabiettoGH/daily-briefing/releases/download/podcast-audio/2026-12-14-morning.m4a",
            ),
            urls,
        )
    }

    @Test
    fun cacheKeyForEpisode_sanitizesSafely() {
        assertEquals("episode_2026-12-14-morning", PodcastAudioCache.cacheKeyForEpisode("2026-12-14-morning"))
        assertEquals("episode_2026_12_14", PodcastAudioCache.cacheKeyForEpisode("2026/12 14"))
    }

    @Test
    fun modelsDeserializeWithAndWithoutAudioChapters() {
        val latestWithChapters = json.decodeFromString(
            LatestBriefing.serializer(),
            """
            {
              "schema_version": 1,
              "id": "2026-12-14-morning",
              "edition": "早报",
              "edition_key": "morning",
              "date": "2026-12-14",
              "updated_at": "2026-12-14T08:15:00+08:00",
              "title": "每日科技与影视早报 · 2026-12-14",
              "audio_url": "audio/2026-12-14-morning.m4a",
              "audio_duration_sec": 380,
              "audio_chapters": [
                {"title": "AI 前沿", "start_sec": 0},
                {"title": "智能终端", "start_sec": 110},
                {"title": "影视文娱", "start_sec": 265}
              ]
            }
            """.trimIndent(),
        )
        assertEquals(3, latestWithChapters.audioChapters.size)
        assertEquals("智能终端", latestWithChapters.audioChapters[1].title)
        assertEquals(110, latestWithChapters.audioChapters[1].startSec)

        val legacyIndex = json.decodeFromString(
            ArchiveIndex.serializer(),
            """
            {
              "schema_version": 1,
              "updated_at": "2026-12-14T08:15:00+08:00",
              "items": [
                {
                  "id": "2026-12-13-evening",
                  "edition": "晚报",
                  "edition_key": "evening",
                  "date": "2026-12-13",
                  "updated_at": "2026-12-13T18:15:00+08:00",
                  "title": "每日科技与影视晚报 · 2026-12-13",
                  "html_url": "archive/2026-12-13-evening.html"
                }
              ]
            }
            """.trimIndent(),
        )
        assertEquals(1, legacyIndex.items.size)
        assertTrue(legacyIndex.items[0].audioChapters.isEmpty())
    }

    @Test
    fun injectEmbeddedAudioHeader_embedsPlayButtonInsideMasthead() {
        val sampleHtml = """
            <html><head><title>Test</title></head><body>
            <header class="masthead">
              <div class="masthead-top"><span>晚报</span></div>
              <h1 class="masthead-title">每日科技与影视晚报</h1>
            </header>
            </body></html>
        """.trimIndent()

        val injected = com.dailybriefing.app.ui.components.injectEmbeddedAudioHeader(
            sampleHtml,
            com.dailybriefing.app.ui.components.EmbeddedAudioHeaderState(
                hasAudio = true,
                isPlaying = false,
                isBuffering = false,
                metaLabel = "精讲播客 · 时长 07:29",
            ),
        )
        assertTrue(injected.contains("dailybriefing://play-current"))
        assertTrue(injected.contains("masthead-play-btn"))
        assertTrue(injected.contains("精讲播客 · 时长 07:29"))
        assertTrue(injected.contains("每日科技与影视晚报"))
    }

    @Test
    fun injectEmbeddedAudioHeader_preservesEscapedJsStringsAndFloatingDock() {
        val sampleHtml = """
            <html><head><title>Test</title></head><body>
            <header class="masthead">
              <h1 class="masthead-title">每日科技与影视早报</h1>
            </header>
            </body></html>
        """.trimIndent()

        val injected = com.dailybriefing.app.ui.components.injectEmbeddedAudioHeader(
            rawHtml = sampleHtml,
            state = com.dailybriefing.app.ui.components.EmbeddedAudioHeaderState(
                hasAudio = true,
                isPlaying = false,
                metaLabel = "精讲播客 · 时长 06:06",
                dockActive = true,
            ),
            dockState = com.dailybriefing.app.ui.components.WebDockPlayerState(
                hasActive = true,
                title = "AI 精讲 · 每日早报",
                timeText = "01:30",
                durationText = "06:06",
                durationMs = 366_000L,
                progressPct = 0.25f,
            ),
        )
        assertTrue(injected.contains("id=\"db-floating-dock\""))
        assertTrue(injected.contains("style=\"display:flex;\""))
        assertTrue(injected.contains("dailybriefing://skip-back"))
        assertTrue(injected.contains("dailybriefing://skip-forward"))
        assertTrue(injected.contains("id=\"db-dock-scrubber\""))
        assertTrue(injected.contains("dailybriefing://seek?ms="))
        assertTrue(!injected.contains("id=\"db-dock-speed\""))
        assertTrue(injected.contains("window.__dbSyncChrome = function(s)"))
        // Ensure Regex replacement did not strip backslashes from JSON-encoded SVG literals
        assertTrue(injected.contains("""var PLAY_SVG = "\u003Csvg viewBox=\"0 0 24 24\"\u003E"""))
        assertTrue(injected.contains("""var PAUSE_SVG = "\u003Csvg viewBox=\"0 0 24 24\"\u003E"""))
    }
}
