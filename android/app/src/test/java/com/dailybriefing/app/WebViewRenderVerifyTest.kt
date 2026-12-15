package com.dailybriefing.app

import com.dailybriefing.app.ui.components.EmbeddedAudioHeaderState
import com.dailybriefing.app.ui.components.WebDockPlayerState
import com.dailybriefing.app.ui.components.injectEmbeddedAudioHeader
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Generates real injected light/dark HTML artifacts from public/latest.html into
 * android/app/build/webview-verify/ so the headless Chromium verifier can inspect
 * exact JS execution, console errors, element geometry, and visual screenshots.
 */
class WebViewRenderVerifyTest {

    @Test
    fun dumpInjectedLatestHtmlForHeadlessChromeVerification() {
        val rawHtml = locateLatestHtml()?.readText(Charsets.UTF_8) ?: FALLBACK_SAMPLE_HTML

        val outDir = File("build/webview-verify").apply { mkdirs() }

        val audioState = EmbeddedAudioHeaderState(
            hasAudio = true,
            isPlaying = false,
            isBuffering = false,
            metaLabel = "精讲播客 · 时长 06:06",
            dockActive = true,
        )
        val dockState = WebDockPlayerState(
            hasActive = true,
            title = "AI 前沿 · 每日科技与影视早报",
            timeText = "01:32",
            durationText = "06:06",
            durationMs = 366_000L,
            progressPct = 0.25f,
            speedText = "1.0x",
            isPlaying = false,
            isBuffering = false,
            showSwitchBtn = false,
            errorText = null,
        )

        val lightHtml = injectEmbeddedAudioHeader(
            rawHtml = rawHtml,
            state = audioState,
            darkTheme = false,
            navPillText = "每日早报 · 12-15",
            statusTopDp = 38,
            navBottomDp = 24,
            bannerExtraTopDp = 0,
            isRefreshing = false,
            dockState = dockState,
        )
        val darkHtml = injectEmbeddedAudioHeader(
            rawHtml = rawHtml,
            state = audioState.copy(isPlaying = true, metaLabel = "正在播放本期播客 · 06:06"),
            darkTheme = true,
            navPillText = "每日早报 · 12-15",
            statusTopDp = 38,
            navBottomDp = 24,
            bannerExtraTopDp = 0,
            isRefreshing = false,
            dockState = dockState.copy(isPlaying = true, progressPct = 0.48f, timeText = "02:56"),
        )

        File(outDir, "light.html").writeText(lightHtml, Charsets.UTF_8)
        File(outDir, "dark.html").writeText(darkHtml, Charsets.UTF_8)

        assertTrue(File(outDir, "light.html").length() > 1000)
        assertTrue(File(outDir, "dark.html").length() > 1000)
    }

    private fun locateLatestHtml(): File? {
        val candidates = listOf(
            File("../../public/latest.html"),
            File("../public/latest.html"),
            File("public/latest.html"),
        )
        return candidates.firstOrNull { it.isFile }
    }

    companion object {
        private val FALLBACK_SAMPLE_HTML = """
            <!DOCTYPE html><html lang="zh-CN"><head><meta charset="UTF-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <title>Test Briefing</title></head><body>
            <div class="page-wrap">
              <header class="masthead">
                <div class="masthead-top"><span class="edition-pill">早报</span><span class="issue-date">2026-12-15</span></div>
                <h1 class="masthead-title">每日科技与影视早报</h1>
              </header>
              <section class="section">
                <table class="kpi-table"><tr>
                  <td class="kpi-cell"><div class="kpi-label">GitHub</div><div class="kpi-value">+1,527★</div><div class="kpi-sub">热门</div></td>
                  <td class="kpi-cell"><div class="kpi-label">影坛</div><div class="kpi-value">26条新讯</div><div class="kpi-sub">预告</div></td>
                  <td class="kpi-cell"><div class="kpi-label">奖季</div><div class="kpi-value">23条新讯</div><div class="kpi-sub">榜单</div></td>
                </tr></table>
              </section>
            </div></body></html>
        """.trimIndent()
    }
}
