package com.dailybriefing.app.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import java.util.Locale
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

data class EmbeddedAudioHeaderState(
    val hasAudio: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val metaLabel: String = "",
    val dockActive: Boolean = false,
)

data class WebDockPlayerState(
    val hasActive: Boolean = false,
    val title: String = "",
    val timeText: String = "00:00",
    val durationText: String = "00:00",
    val durationMs: Long = 0L,
    val progressPct: Float = 0f,
    val speedText: String = "1.0x",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val showSwitchBtn: Boolean = false,
    val errorText: String? = null,
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BriefingWebView(
    htmlContent: String,
    baseUrl: String,
    renderVersion: Int,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    audioHeaderState: EmbeddedAudioHeaderState = EmbeddedAudioHeaderState(),
    onPlayCurrentIssue: () -> Unit = {},
    darkTheme: Boolean = false,
    navPillText: String = "每日简报",
    statusTopDp: Int = 36,
    navBottomDp: Int = 24,
    bannerExtraTopDp: Int = 0,
    dockState: WebDockPlayerState = WebDockPlayerState(),
    onToggleTheme: () -> Unit = {},
    onOpenArchive: () -> Unit = {},
    onExpandPlayer: () -> Unit = {},
    onTogglePlay: () -> Unit = {},
    onCycleSpeed: () -> Unit = {},
    onSeekTo: (Long) -> Unit = {},
    onSkipBy: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val safeStatusTopDp = statusTopDp.coerceAtLeast(24)
    val safeNavBottomDp = navBottomDp.coerceAtLeast(16)
    val refreshOffsetStartPx = remember(density, safeStatusTopDp) {
        with(density) { (safeStatusTopDp + 52).dp.roundToPx() }
    }
    val refreshOffsetEndPx = remember(density, refreshOffsetStartPx) {
        refreshOffsetStartPx + with(density) { 56.dp.roundToPx() }
    }
    val baseUri = remember(baseUrl) { Uri.parse(baseUrl) }
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    val currentOnPlay by rememberUpdatedState(onPlayCurrentIssue)
    val currentOnToggleTheme by rememberUpdatedState(onToggleTheme)
    val currentOnOpenArchive by rememberUpdatedState(onOpenArchive)
    val currentOnExpandPlayer by rememberUpdatedState(onExpandPlayer)
    val currentOnTogglePlay by rememberUpdatedState(onTogglePlay)
    val currentOnCycleSpeed by rememberUpdatedState(onCycleSpeed)
    val currentOnSeekTo by rememberUpdatedState(onSeekTo)
    val currentOnSkipBy by rememberUpdatedState(onSkipBy)
    val currentDarkTheme by rememberUpdatedState(darkTheme)
    val currentNavPillText by rememberUpdatedState(navPillText)

    val lastContentKey = remember { arrayOf("") }
    val lastLoadKey = remember { arrayOf("") }
    val lastSyncedPayload = remember { arrayOf("") }
    val latestSyncJs = remember { arrayOf("") }
    val pendingScrollY = remember { intArrayOf(-1) }
    val pageLoaded = remember { booleanArrayOf(false) }

    val canvasColorInt = if (darkTheme) Color.parseColor("#000000") else Color.parseColor("#F2F2F5")
    val spinnerColorInt = if (darkTheme) Color.parseColor("#F5F5F7") else Color.parseColor("#1D1D1F")
    val spinnerBgColorInt = if (darkTheme) Color.parseColor("#1C1C1E") else Color.WHITE

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            val webView = WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    builtInZoomControls = false
                    displayZoomControls = false
                    cacheMode = WebSettings.LOAD_DEFAULT
                    setSupportMultipleWindows(false)
                }
                isVerticalScrollBarEnabled = true
                isHorizontalScrollBarEnabled = false
                setBackgroundColor(canvasColorInt)
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        pageLoaded[0] = true
                        val syncJs = latestSyncJs[0]
                        if (syncJs.isNotBlank() && view != null) {
                            view.evaluateJavascript(syncJs, null)
                        }
                        val targetY = pendingScrollY[0]
                        if (targetY >= 0 && view != null) {
                            pendingScrollY[0] = -1
                            view.post { view.scrollTo(0, targetY) }
                        }
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val targetUri = request?.url ?: return false
                        val scheme = targetUri.scheme?.lowercase() ?: return false
                        if (scheme == "dailybriefing") {
                            when (targetUri.host?.lowercase()) {
                                "haptic-tick" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                "play-current" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    currentOnPlay()
                                }
                                "toggle-theme" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    currentOnToggleTheme()
                                }
                                "open-archive" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    currentOnOpenArchive()
                                }
                                "refresh" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    currentOnRefresh()
                                }
                                "expand-player" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    currentOnExpandPlayer()
                                }
                                "toggle-play" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    currentOnTogglePlay()
                                }
                                "cycle-speed" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    currentOnCycleSpeed()
                                }
                                "skip-back" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    currentOnSkipBy(-15_000L)
                                }
                                "skip-forward" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    currentOnSkipBy(15_000L)
                                }
                                "seek" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    val ms = targetUri.getQueryParameter("ms")?.toLongOrNull()
                                    if (ms != null) currentOnSeekTo(ms)
                                }
                                "share" -> {
                                    view?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    val title = targetUri.getQueryParameter("title").orEmpty()
                                    val text = targetUri.getQueryParameter("text").orEmpty()
                                    val url = targetUri.getQueryParameter("url").orEmpty()
                                    val sharedPoster = ShareCardGenerator.shareItemAsPoster(
                                        context = context,
                                        title = title,
                                        text = text,
                                        url = url,
                                        editionLabel = currentNavPillText,
                                        darkTheme = currentDarkTheme,
                                    )
                                    if (!sharedPoster) {
                                        shareNewsItem(context, title, text, url)
                                    }
                                }
                            }
                            return true
                        } else if (scheme == "http" || scheme == "https") {
                            val isSameOriginHtml =
                                targetUri.host.equals(baseUri.host, ignoreCase = true) &&
                                    (targetUri.path?.endsWith(".html") == true)
                            if (!isSameOriginHtml) {
                                openExternally(context, targetUri)
                                return true
                            }
                        } else if (scheme == "mailto" || scheme == "tel") {
                            openExternally(context, targetUri)
                            return true
                        }
                        return false
                    }
                }
            }

            SwipeRefreshLayout(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setColorSchemeColors(spinnerColorInt)
                setProgressBackgroundColorSchemeColor(spinnerBgColorInt)
                setProgressViewOffset(false, refreshOffsetStartPx, refreshOffsetEndPx)
                setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }
                setOnRefreshListener { currentOnRefresh() }
                addView(webView)
                tag = webView
            }
        },
        update = { swipeLayout ->
            swipeLayout.setColorSchemeColors(spinnerColorInt)
            swipeLayout.setProgressBackgroundColorSchemeColor(spinnerBgColorInt)
            swipeLayout.setProgressViewOffset(false, refreshOffsetStartPx, refreshOffsetEndPx)
            if (swipeLayout.isRefreshing != isRefreshing) {
                swipeLayout.isRefreshing = isRefreshing
            }
            val webView = swipeLayout.tag as? WebView ?: return@AndroidView
            webView.setBackgroundColor(canvasColorInt)
            if (htmlContent.isBlank()) {
                lastContentKey[0] = ""
                lastLoadKey[0] = ""
                lastSyncedPayload[0] = ""
                latestSyncJs[0] = ""
                pendingScrollY[0] = -1
                pageLoaded[0] = false
                return@AndroidView
            }

            val syncPayload = buildChromeSyncJson(
                navPillText = navPillText,
                isRefreshing = isRefreshing,
                statusTopDp = safeStatusTopDp,
                navBottomDp = safeNavBottomDp,
                bannerExtraTopDp = bannerExtraTopDp,
                audioHeader = audioHeaderState,
                dock = dockState,
            )
            val syncJs = "window.__dbSyncChrome && window.__dbSyncChrome($syncPayload);"
            latestSyncJs[0] = syncJs

            val contentKey = "$renderVersion:${htmlContent.hashCode()}"
            val loadKey = "$contentKey|$darkTheme|${audioHeaderState.hasAudio}"

            if (lastLoadKey[0] != loadKey) {
                val isSameDocument = lastContentKey[0] == contentKey
                pendingScrollY[0] = if (isSameDocument) webView.scrollY else 0
                lastContentKey[0] = contentKey
                lastLoadKey[0] = loadKey
                lastSyncedPayload[0] = syncPayload
                pageLoaded[0] = false

                val decoratedHtml = injectEmbeddedAudioHeader(
                    rawHtml = htmlContent,
                    state = audioHeaderState,
                    darkTheme = darkTheme,
                    navPillText = navPillText,
                    statusTopDp = safeStatusTopDp,
                    navBottomDp = safeNavBottomDp,
                    bannerExtraTopDp = bannerExtraTopDp,
                    isRefreshing = isRefreshing,
                    dockState = dockState,
                )
                webView.loadDataWithBaseURL(
                    baseUrl,
                    decoratedHtml,
                    "text/html",
                    "UTF-8",
                    null,
                )
            } else if (pageLoaded[0] && lastSyncedPayload[0] != syncPayload) {
                lastSyncedPayload[0] = syncPayload
                webView.evaluateJavascript(syncJs, null)
            }
        },
    )
}

internal fun injectEmbeddedAudioHeader(
    rawHtml: String,
    state: EmbeddedAudioHeaderState,
    darkTheme: Boolean = false,
    navPillText: String = "每日简报",
    statusTopDp: Int = 36,
    navBottomDp: Int = 24,
    bannerExtraTopDp: Int = 0,
    isRefreshing: Boolean = false,
    dockState: WebDockPlayerState = WebDockPlayerState(),
): String {
    if (rawHtml.isBlank()) return rawHtml

    val editorialCss = buildIos27EditorialCss(
        darkTheme = darkTheme,
        statusTopDp = statusTopDp,
        navBottomDp = navBottomDp,
        bannerExtraTopDp = bannerExtraTopDp,
        dockActive = dockState.hasActive || state.dockActive,
    )

    var out = insertBeforeTagIgnoreCase(rawHtml, "</head>", "$editorialCss\n", useLast = false)

    if (state.hasAudio) {
        val titleRegex = Regex("""(<h1\s+class="masthead-title">.*?</h1>)""", setOf(RegexOption.DOT_MATCHES_ALL))
        val match = titleRegex.find(out)
        if (match != null) {
            val btnClass = when {
                state.isPlaying && state.dockActive -> "masthead-play-btn is-playing is-compact-pill"
                state.isPlaying -> "masthead-play-btn is-playing"
                state.isBuffering -> "masthead-play-btn is-buffering"
                state.dockActive -> "masthead-play-btn is-dock-active"
                else -> "masthead-play-btn"
            }
            val btnAria = when {
                state.isPlaying -> "暂停本期播客"
                state.isBuffering -> "取消加载"
                else -> "播放本期播客"
            }
            val iconSvg = when {
                state.isPlaying -> SVG_PAUSE
                state.isBuffering -> SVG_BUFFERING
                else -> SVG_PLAY
            }
            val dotClass = if (state.isPlaying) "masthead-audio-dot is-live" else "masthead-audio-dot"
            val metaStyle = if (state.metaLabel.isNotBlank()) "" else """ style="display:none;""""
            val metaHtml =
                """<div id="db-mh-meta" class="masthead-audio-meta"$metaStyle><span id="db-mh-dot" class="$dotClass"></span><span id="db-mh-meta-text">${escapeHtml(state.metaLabel)}</span></div>"""

            val originalH1 = match.groupValues[1]
            val compactText = if (state.dockActive && state.isPlaying) "<span>播报中</span>" else ""
            val actionHtml =
                """<a id="db-mh-play" class="$btnClass" href="dailybriefing://play-current" aria-label="$btnAria">$iconSvg$compactText</a>"""
            val replacement =
                """<div class="masthead-main"><div class="masthead-title-col">$originalH1$metaHtml</div>$actionHtml</div>"""
            out = out.replaceRange(match.range, replacement)
        }
    }

    val floatingChrome = buildLiquidGlassChromeHtml(
        darkTheme = darkTheme,
        navPillText = navPillText,
        isRefreshing = isRefreshing,
        dock = dockState,
    )

    return insertBeforeTagIgnoreCase(out, "</body>", "$floatingChrome\n", useLast = true)
}

private fun insertBeforeTagIgnoreCase(
    html: String,
    tag: String,
    snippet: String,
    useLast: Boolean,
): String {
    val idx = if (useLast) html.lastIndexOf(tag, ignoreCase = true) else html.indexOf(tag, ignoreCase = true)
    return if (idx >= 0) {
        buildString(html.length + snippet.length) {
            append(html, 0, idx)
            append(snippet)
            append(html, idx, html.length)
        }
    } else if (useLast) {
        "$html\n$snippet"
    } else {
        "$snippet\n$html"
    }
}

private const val SVG_PLAY =
    """<svg viewBox="0 0 24 24"><path d="M8.5 5.4v13.2c0 .76.83 1.23 1.48.83l10.24-6.6a.96.96 0 0 0 0-1.66L9.98 4.57a.96.96 0 0 0-1.48.83z"/></svg>"""
private const val SVG_PAUSE =
    """<svg viewBox="0 0 24 24"><rect x="6.5" y="4.5" width="3.8" height="15" rx="1.4"/><rect x="13.7" y="4.5" width="3.8" height="15" rx="1.4"/></svg>"""
private const val SVG_BUFFERING =
    """<svg viewBox="0 0 24 24" class="db-spin-icon"><circle cx="12" cy="12" r="8.5" fill="none" stroke="currentColor" stroke-width="2.2" stroke-dasharray="32 24" stroke-linecap="round"/></svg>"""
private const val SVG_SUN =
    """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="4"/><path d="M12 2.5v2.2M12 19.3v2.2M4.93 4.93l1.56 1.56M17.51 17.51l1.56 1.56M2.5 12h2.2M19.3 12h2.2M4.93 19.07l1.56-1.56M17.51 6.49l1.56-1.56"/></svg>"""
private const val SVG_MOON =
    """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M20.4 14.7A8.5 8.5 0 0 1 9.3 3.6a8.5 8.5 0 1 0 11.1 11.1Z"/></svg>"""
private const val SVG_HISTORY =
    """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 1 0 3-6.7L3 8"/><path d="M3 3v5h5"/><path d="M12 7.5v4.8l3.2 2"/></svg>"""
private const val SVG_REFRESH =
    """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M20.5 11.5a8.5 8.5 0 0 0-14.9-5.2L3.5 8.5"/><path d="M3.5 3.8v4.7h4.7"/><path d="M3.5 12.5a8.5 8.5 0 0 0 14.9 5.2l2.1-2.2"/><path d="M20.5 20.2v-4.7h-4.7"/></svg>"""
private const val SVG_WAVE =
    """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round"><path d="M4.5 10v4M8.25 6.5v11M12 4.5v15M15.75 7.5v9M19.5 10v4"/></svg>"""
private const val SVG_SKIP_BACK_15 =
    """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round"><path d="M11.4 5.4A7.6 7.6 0 1 1 4.95 10.6" stroke-width="1.85"/><path d="M13.2 2.9 10.2 5.4 13.2 7.9" stroke-width="1.85"/><path d="M8.6 11.6 9.8 10.7v5.1M15.1 10.7h-2.7l-.2 2.3H14c1 0 1.6.55 1.6 1.4 0 .85-.65 1.4-1.6 1.4h-1.8" stroke-width="1.5"/></svg>"""
private const val SVG_SKIP_FWD_15 =
    """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round"><path d="M12.6 5.4A7.6 7.6 0 1 0 19.05 10.6" stroke-width="1.85"/><path d="M10.8 2.9 13.8 5.4 10.8 7.9" stroke-width="1.85"/><path d="M8.6 11.6 9.8 10.7v5.1M15.1 10.7h-2.7l-.2 2.3H14c1 0 1.6.55 1.6 1.4 0 .85-.65 1.4-1.6 1.4h-1.8" stroke-width="1.5"/></svg>"""

private fun buildLiquidGlassChromeHtml(
    darkTheme: Boolean,
    navPillText: String,
    isRefreshing: Boolean,
    dock: WebDockPlayerState,
): String {
    val themeIcon = if (darkTheme) SVG_SUN else SVG_MOON
    val themeLabel = if (darkTheme) "切换浅色模式" else "切换深色模式"
    val refreshClass = if (isRefreshing) "db-nav-btn is-refreshing" else "db-nav-btn"
    val dockDisplay = if (dock.hasActive) "flex" else "none"
    val switchDisplay = if (dock.showSwitchBtn) "inline-flex" else "none"
    val hasError = !dock.errorText.isNullOrBlank()
    val errorDisplay = if (hasError) "block" else "none"
    val progressRowDisplay = if (hasError) "none" else "flex"
    val pctStr = "%.2f".format(Locale.US, dock.progressPct.coerceIn(0f, 1f) * 100f)
    val dockIcon = when {
        dock.isBuffering -> SVG_BUFFERING
        dock.isPlaying -> SVG_PAUSE
        else -> SVG_PLAY
    }
    val dockAria = if (dock.isPlaying) "暂停" else "播放"

    return """
<div class="db-feather-top" aria-hidden="true"></div>
<div id="db-feather-bot" class="db-feather-bot" aria-hidden="true"></div>

<nav class="db-floating-nav" aria-label="顶部悬浮导航">
  <a id="db-nav-pill" class="db-glass db-nav-pill" href="dailybriefing://open-archive" aria-label="打开历史归档">
    <span class="db-nav-dot"></span>
    <span id="db-nav-pill-text" class="db-nav-pill-text">${escapeHtml(navPillText)}</span>
  </a>
  <div class="db-glass db-nav-actions">
    <a class="db-nav-btn" href="dailybriefing://toggle-theme" aria-label="$themeLabel">$themeIcon</a>
    <span class="db-nav-sep" aria-hidden="true"></span>
    <a class="db-nav-btn" href="dailybriefing://open-archive" aria-label="历史归档">$SVG_HISTORY</a>
    <span class="db-nav-sep" aria-hidden="true"></span>
    <a id="db-nav-refresh" class="$refreshClass" href="dailybriefing://refresh" aria-label="刷新">$SVG_REFRESH</a>
  </div>
</nav>

<aside id="db-floating-dock" class="db-floating-dock" style="display:$dockDisplay;" aria-label="播客悬浮控制器">
  <div class="db-glass db-dock-pill">
    <div class="db-dock-top">
      <div class="db-dock-title-tap" onclick="location.href='dailybriefing://expand-player'">
        <span class="db-dock-wave">$SVG_WAVE</span>
        <span id="db-dock-title" class="db-dock-title">${escapeHtml(dock.title)}</span>
        <a id="db-dock-switch" class="db-dock-switch" style="display:$switchDisplay;" href="dailybriefing://play-current" onclick="event.stopPropagation();">切播本期</a>
      </div>
      <div class="db-dock-skips">
        <a class="db-dock-skip-btn" href="dailybriefing://skip-back" onclick="event.stopPropagation();" aria-label="快退 15 秒">$SVG_SKIP_BACK_15</a>
        <a class="db-dock-skip-btn" href="dailybriefing://skip-forward" onclick="event.stopPropagation();" aria-label="快进 15 秒">$SVG_SKIP_FWD_15</a>
      </div>
    </div>
    <div id="db-dock-error" class="db-dock-error" style="display:$errorDisplay;">${escapeHtml(dock.errorText.orEmpty())}</div>
    <div id="db-dock-progress-row" class="db-dock-progress-row" style="display:$progressRowDisplay;">
      <span id="db-dock-time" class="db-dock-time">${escapeHtml(dock.timeText)}</span>
      <div id="db-dock-scrubber" class="db-dock-scrubber" role="slider" aria-label="调节播放进度">
        <div class="db-dock-track">
          <div id="db-dock-fill" class="db-dock-fill" style="width:$pctStr%;"></div>
          <div id="db-dock-thumb" class="db-dock-thumb" style="left:$pctStr%;"></div>
        </div>
      </div>
      <span id="db-dock-dur" class="db-dock-time db-dock-dur">${escapeHtml(dock.durationText)}</span>
    </div>
  </div>
  <a id="db-dock-play" class="db-glass db-dock-orb" href="dailybriefing://toggle-play" aria-label="$dockAria">$dockIcon</a>
</aside>

<script id="db-chrome-sync-script">
(function() {
  var PLAY_SVG = ${jsonString(SVG_PLAY)};
  var PAUSE_SVG = ${jsonString(SVG_PAUSE)};
  var BUF_SVG = ${jsonString(SVG_BUFFERING)};
  var lastDockIconKey = "";
  var lastMhIconKey = "";
  var totalDurMs = ${dock.durationMs};
  var isScrubbing = false;
  var scrubFrac = 0;
  var scrubLockUntil = 0;

  function fmtMs(ms) {
    var sec = Math.max(0, Math.floor((ms || 0) / 1000));
    var m = Math.floor(sec / 60);
    var s = sec % 60;
    return (m < 10 ? "0" : "") + m + ":" + (s < 10 ? "0" : "") + s;
  }

  function applyScrubVisual(frac) {
    var pct = (Math.max(0, Math.min(1, frac)) * 100).toFixed(2) + "%";
    var fill = document.getElementById("db-dock-fill");
    var thumb = document.getElementById("db-dock-thumb");
    if (fill) fill.style.width = pct;
    if (thumb) thumb.style.left = pct;
    if (totalDurMs > 0) {
      var timeEl = document.getElementById("db-dock-time");
      if (timeEl) timeEl.textContent = fmtMs(Math.round(frac * totalDurMs));
    }
  }

  function calcFrac(el, clientX) {
    var rect = el.getBoundingClientRect();
    if (!rect || rect.width <= 0) return 0;
    return Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
  }

  var scrubber = document.getElementById("db-dock-scrubber");
  if (scrubber) {
    scrubber.addEventListener("touchstart", function(e) {
      if (!e.touches || !e.touches.length) return;
      e.stopPropagation();
      e.preventDefault();
      isScrubbing = true;
      scrubber.classList.add("is-scrubbing");
      scrubFrac = calcFrac(scrubber, e.touches[0].clientX);
      applyScrubVisual(scrubFrac);
      location.href = "dailybriefing://haptic-tick";
    }, { passive: false });

    scrubber.addEventListener("touchmove", function(e) {
      if (!isScrubbing || !e.touches || !e.touches.length) return;
      e.stopPropagation();
      e.preventDefault();
      scrubFrac = calcFrac(scrubber, e.touches[0].clientX);
      applyScrubVisual(scrubFrac);
    }, { passive: false });

    function finishScrub(commit) {
      if (!isScrubbing) return;
      isScrubbing = false;
      scrubber.classList.remove("is-scrubbing");
      if (commit && totalDurMs > 0) {
        scrubLockUntil = Date.now() + 650;
        var targetMs = Math.round(scrubFrac * totalDurMs);
        location.href = "dailybriefing://seek?ms=" + targetMs;
      }
    }

    scrubber.addEventListener("touchend", function(e) {
      e.stopPropagation();
      finishScrub(true);
    }, { passive: true });

    scrubber.addEventListener("touchcancel", function(e) {
      e.stopPropagation();
      finishScrub(false);
    }, { passive: true });

    scrubber.addEventListener("click", function(e) {
      e.stopPropagation();
      if (Date.now() < scrubLockUntil || totalDurMs <= 0) return;
      scrubFrac = calcFrac(scrubber, e.clientX);
      applyScrubVisual(scrubFrac);
      scrubLockUntil = Date.now() + 650;
      location.href = "dailybriefing://seek?ms=" + Math.round(scrubFrac * totalDurMs);
    });
  }

  window.__dbSyncChrome = function(s) {
    if (!s) return;
    var root = document.documentElement;
    if (typeof s.statusTop === "number") root.style.setProperty("--db-status-top", s.statusTop + "px");
    if (typeof s.navBottom === "number") root.style.setProperty("--db-nav-bot", s.navBottom + "px");
    if (typeof s.bannerTop === "number") root.style.setProperty("--db-banner-top", s.bannerTop + "px");
    root.style.setProperty("--db-bot-pad", (s.dockActive ? (s.navBottom + 108) : (s.navBottom + 28)) + "px");

    var pillText = document.getElementById("db-nav-pill-text");
    if (pillText && pillText.textContent !== s.navPillText) pillText.textContent = s.navPillText;

    var refBtn = document.getElementById("db-nav-refresh");
    if (refBtn) {
      if (s.isRefreshing) refBtn.classList.add("is-refreshing");
      else refBtn.classList.remove("is-refreshing");
    }

    var mhMeta = document.getElementById("db-mh-meta");
    var mhMetaText = document.getElementById("db-mh-meta-text");
    var mhDot = document.getElementById("db-mh-dot");
    if (mhMeta && mhMetaText) {
      mhMeta.style.display = s.mhMeta ? "flex" : "none";
      if (mhMetaText.textContent !== s.mhMeta) mhMetaText.textContent = s.mhMeta;
      if (mhDot) {
        if (s.mhPlaying) mhDot.classList.add("is-live");
        else mhDot.classList.remove("is-live");
      }
    }

    var mhBtn = document.getElementById("db-mh-play");
    if (mhBtn) {
      var mhKey = (s.mhPlaying ? "P" : (s.mhBuffering ? "B" : "I")) + (s.dockActive ? "D" : "N");
      if (mhKey !== lastMhIconKey) {
        lastMhIconKey = mhKey;
        var cls = "masthead-play-btn";
        if (s.mhPlaying && s.dockActive) cls += " is-playing is-compact-pill";
        else if (s.mhPlaying) cls += " is-playing";
        else if (s.mhBuffering) cls += " is-buffering";
        else if (s.dockActive) cls += " is-dock-active";
        mhBtn.className = cls;
        var svg = s.mhPlaying ? PAUSE_SVG : (s.mhBuffering ? BUF_SVG : PLAY_SVG);
        mhBtn.innerHTML = (s.mhPlaying && s.dockActive) ? (svg + "<span>播报中</span>") : svg;
        mhBtn.setAttribute("aria-label", s.mhPlaying ? "暂停本期播客" : (s.mhBuffering ? "取消加载" : "播放本期播客"));
      }
    }

    var dockEl = document.getElementById("db-floating-dock");
    if (dockEl) {
      dockEl.style.display = s.dockActive ? "flex" : "none";
    }
    if (!s.dockActive) return;

    if (typeof s.dockDurMs === "number") totalDurMs = s.dockDurMs;

    var dTitle = document.getElementById("db-dock-title");
    if (dTitle && dTitle.textContent !== s.dockTitle) dTitle.textContent = s.dockTitle;

    var dSwitch = document.getElementById("db-dock-switch");
    if (dSwitch) dSwitch.style.display = s.dockSwitch ? "inline-flex" : "none";

    var dErr = document.getElementById("db-dock-error");
    var dProg = document.getElementById("db-dock-progress-row");
    if (dErr && dProg) {
      if (s.dockError) {
        dErr.style.display = "block";
        dErr.textContent = s.dockError;
        dProg.style.display = "none";
      } else {
        dErr.style.display = "none";
        dProg.style.display = "flex";
      }
    }

    var dDur = document.getElementById("db-dock-dur");
    if (dDur && dDur.textContent !== s.dockDur) dDur.textContent = s.dockDur;

    if (!isScrubbing && Date.now() >= scrubLockUntil) {
      var dFill = document.getElementById("db-dock-fill");
      var dThumb = document.getElementById("db-dock-thumb");
      if (dFill) dFill.style.width = s.dockPct + "%";
      if (dThumb) dThumb.style.left = s.dockPct + "%";
      var dTime = document.getElementById("db-dock-time");
      if (dTime && dTime.textContent !== s.dockTime) dTime.textContent = s.dockTime;
    }

    var dPlay = document.getElementById("db-dock-play");
    if (dPlay) {
      var dkKey = s.dockBuffering ? "B" : (s.dockPlaying ? "P" : "I");
      if (dkKey !== lastDockIconKey) {
        lastDockIconKey = dkKey;
        dPlay.innerHTML = s.dockBuffering ? BUF_SVG : (s.dockPlaying ? PAUSE_SVG : PLAY_SVG);
        dPlay.setAttribute("aria-label", s.dockPlaying ? "暂停" : "播放");
      }
    }
  };
})();
</script>
""".trimIndent()
}

private fun buildChromeSyncJson(
    navPillText: String,
    isRefreshing: Boolean,
    statusTopDp: Int,
    navBottomDp: Int,
    bannerExtraTopDp: Int,
    audioHeader: EmbeddedAudioHeaderState,
    dock: WebDockPlayerState,
): String {
    val pctStr = "%.2f".format(Locale.US, dock.progressPct.coerceIn(0f, 1f) * 100f)
    return buildString {
        append('{')
        append("\"navPillText\":").append(jsonString(navPillText)).append(',')
        append("\"isRefreshing\":").append(isRefreshing).append(',')
        append("\"statusTop\":").append(statusTopDp).append(',')
        append("\"navBottom\":").append(navBottomDp).append(',')
        append("\"bannerTop\":").append(bannerExtraTopDp).append(',')
        append("\"mhPlaying\":").append(audioHeader.isPlaying).append(',')
        append("\"mhBuffering\":").append(audioHeader.isBuffering).append(',')
        append("\"mhMeta\":").append(jsonString(audioHeader.metaLabel)).append(',')
        append("\"dockActive\":").append(dock.hasActive).append(',')
        append("\"dockTitle\":").append(jsonString(dock.title)).append(',')
        append("\"dockTime\":").append(jsonString(dock.timeText)).append(',')
        append("\"dockDur\":").append(jsonString(dock.durationText)).append(',')
        append("\"dockDurMs\":").append(dock.durationMs).append(',')
        append("\"dockPct\":").append(pctStr).append(',')
        append("\"dockPlaying\":").append(dock.isPlaying).append(',')
        append("\"dockBuffering\":").append(dock.isBuffering).append(',')
        append("\"dockSwitch\":").append(dock.showSwitchBtn).append(',')
        append("\"dockError\":").append(jsonString(dock.errorText.orEmpty()))
        append('}')
    }
}

private fun jsonString(raw: String): String {
    val sb = StringBuilder(raw.length + 2)
    sb.append('"')
    for (ch in raw) {
        when (ch) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            '<' -> sb.append("\\u003C")
            '>' -> sb.append("\\u003E")
            else -> sb.append(ch)
        }
    }
    sb.append('"')
    return sb.toString()
}

private fun buildIos27EditorialCss(
    darkTheme: Boolean,
    statusTopDp: Int,
    navBottomDp: Int,
    bannerExtraTopDp: Int,
    dockActive: Boolean,
): String {
    val canvas = if (darkTheme) "#000000" else "#F2F2F5"
    val surface = if (darkTheme) "#151517" else "#FFFFFF"
    val subSurface = if (darkTheme) "rgba(255,255,255,0.06)" else "#F5F5F7"
    val inkPrimary = if (darkTheme) "#F5F5F7" else "#1D1D1F"
    val inkSecondary = if (darkTheme) "#D1D1D6" else "#3A3A3C"
    val inkMuted = if (darkTheme) "#98989D" else "#6E6E73"
    val inkSubtle = if (darkTheme) "#6E6E73" else "#86868B"
    val border = if (darkTheme) "rgba(255,255,255,0.09)" else "rgba(0,0,0,0.06)"
    val accentBg = if (darkTheme) "#F5F5F7" else "#1D1D1F"
    val accentFg = if (darkTheme) "#0A0A0C" else "#FFFFFF"
    val accentSoft = if (darkTheme) "rgba(255,255,255,0.12)" else "rgba(0,0,0,0.065)"
    val glassBtnBg = if (darkTheme) "rgba(255,255,255,0.12)" else "rgba(255,255,255,0.78)"
    val glassBtnBorder = if (darkTheme) "rgba(255,255,255,0.22)" else "rgba(0,0,0,0.10)"
    val glassBtnShadow = if (darkTheme) "0 6px 18px rgba(0,0,0,0.42), inset 0 1px 0.5px rgba(255,255,255,0.32)" else "0 6px 18px rgba(0,0,0,0.08), inset 0 1px 0.5px rgba(255,255,255,0.95)"
    val barTrack = if (darkTheme) "rgba(255,255,255,0.14)" else "rgba(0,0,0,0.08)"
    val barFill = if (darkTheme) "#F5F5F7" else "#1D1D1F"
    val colorScheme = if (darkTheme) "dark" else "light"
    val negative = if (darkTheme) "#FF453A" else "#D70015"
    val initialBotPad = if (dockActive) navBottomDp + 108 else navBottomDp + 28

    // Exact 0% Ultra-Clear Crystal iOS 27 Liquid Glass tokens from the approved prototype
    val glassFill = if (darkTheme) {
        "linear-gradient(180deg, rgba(255,255,255,0.18) 0%, rgba(28,28,32,0.32) 42%, rgba(18,18,22,0.28) 74%, rgba(255,255,255,0.15) 100%)"
    } else {
        "linear-gradient(180deg, rgba(255,255,255,0.38) 0%, rgba(255,255,255,0.16) 40%, rgba(255,255,255,0.10) 72%, rgba(255,255,255,0.32) 100%)"
    }
    val glassBackdrop = if (darkTheme) {
        "blur(8px) saturate(170%) contrast(1.06) brightness(1.08)"
    } else {
        "blur(7.5px) saturate(172%) contrast(1.06) brightness(1.04)"
    }
    val glassShadow = if (darkTheme) {
        "0 16px 38px rgba(0,0,0,0.56), 0 3px 10px rgba(0,0,0,0.34), 0 0 0 0.65px rgba(0,0,0,0.72), inset 0 1.8px 1px rgba(255,255,255,0.48), inset 0 -1.5px 1.5px rgba(255,255,255,0.24), inset 0 10px 18px rgba(255,255,255,0.06)"
    } else {
        "0 12px 32px rgba(0,0,0,0.11), 0 2px 7px rgba(0,0,0,0.06), 0 0 0 0.65px rgba(0,0,0,0.12), inset 0 2px 1px rgba(255,255,255,0.98), inset 0 -2px 2.5px rgba(255,255,255,0.88), inset 0 0 0 0.75px rgba(255,255,255,0.55), inset 0 10px 16px rgba(255,255,255,0.18), inset 0 -8px 12px rgba(0,0,0,0.04)"
    }
    val glassBevel = if (darkTheme) {
        "linear-gradient(162deg, rgba(255,255,255,0.68) 0%, rgba(255,255,255,0.14) 32%, rgba(255,255,255,0.04) 55%, rgba(255,255,255,0.12) 78%, rgba(255,255,255,0.52) 100%)"
    } else {
        "linear-gradient(162deg, rgba(255,255,255,1) 0%, rgba(255,255,255,0.36) 28%, rgba(0,0,0,0.05) 52%, rgba(255,255,255,0.26) 76%, rgba(255,255,255,0.96) 100%)"
    }
    val glassLip = if (darkTheme) {
        "linear-gradient(180deg, rgba(255,255,255,0.22) 0%, rgba(255,255,255,0.0) 100%)"
    } else {
        "linear-gradient(180deg, rgba(255,255,255,0.62) 0%, rgba(255,255,255,0.0) 100%)"
    }
    val featherTopBg = if (darkTheme) {
        "linear-gradient(180deg, rgba(0,0,0,0.86) 0%, rgba(0,0,0,0.36) 58%, rgba(0,0,0,0) 100%)"
    } else {
        "linear-gradient(180deg, rgba(242,242,245,0.86) 0%, rgba(242,242,245,0.34) 58%, rgba(242,242,245,0) 100%)"
    }
    val featherBotBg = if (darkTheme) {
        "linear-gradient(0deg, rgba(0,0,0,0.72) 0%, rgba(0,0,0,0.24) 55%, rgba(0,0,0,0) 100%)"
    } else {
        "linear-gradient(0deg, rgba(242,242,245,0.72) 0%, rgba(242,242,245,0.24) 55%, rgba(242,242,245,0) 100%)"
    }
    val navSepColor = if (darkTheme) "rgba(255,255,255,0.16)" else "rgba(0,0,0,0.10)"
    val emblemBg = if (darkTheme) "rgba(255,255,255,0.14)" else "#1D1D1F"
    val emblemFg = if (darkTheme) "#F5F5F7" else "#FFFFFF"

    return """
<style id="db-ios27-editorial-css">
  :root {
    color-scheme: $colorScheme;
    --db-status-top: ${statusTopDp}px;
    --db-nav-bot: ${navBottomDp}px;
    --db-banner-top: ${bannerExtraTopDp}px;
    --db-bot-pad: ${initialBotPad}px;
  }
  html {
    background: $canvas !important;
  }
  body {
    background: $canvas !important;
    color: $inkSecondary !important;
    font-size: 15px !important;
    line-height: 1.64 !important;
    padding-top: calc(var(--db-status-top) + 58px + var(--db-banner-top)) !important;
    padding-bottom: var(--db-bot-pad) !important;
  }
  .page-wrap {
    max-width: 720px;
    margin: 0 auto;
    padding-top: 0 !important;
    padding-bottom: 0 !important;
    background: transparent !important;
  }

  /* =====================================================================
     TRUE 0% ULTRA-CLEAR iOS 27 LIQUID GLASS (120fps Hardware Chromium)
     ===================================================================== */
  .db-glass {
    position: relative;
    isolation: isolate;
    background: $glassFill;
    backdrop-filter: $glassBackdrop;
    -webkit-backdrop-filter: $glassBackdrop;
    box-shadow: $glassShadow;
    color: $inkPrimary;
    transition: transform 0.14s cubic-bezier(0.22, 1, 0.36, 1);
    -webkit-tap-highlight-color: transparent;
    user-select: none;
    -webkit-user-select: none;
  }
  .db-glass::before {
    content: "";
    position: absolute;
    inset: 0;
    border-radius: inherit;
    padding: 1.45px;
    background: $glassBevel;
    -webkit-mask: linear-gradient(#fff 0 0) content-box, linear-gradient(#fff 0 0);
    -webkit-mask-composite: xor;
    mask-composite: exclude;
    pointer-events: none;
    z-index: 2;
  }
  .db-glass::after {
    content: "";
    position: absolute;
    left: 8%;
    right: 8%;
    top: 1.5px;
    height: 28%;
    border-radius: inherit;
    background: $glassLip;
    pointer-events: none;
    z-index: 1;
  }
  .db-glass > * { position: relative; z-index: 3; }

  .db-feather-top {
    position: fixed;
    top: 0; left: 0; right: 0;
    height: calc(var(--db-status-top) + 16px);
    background: $featherTopBg;
    pointer-events: none;
    z-index: 9980;
  }
  .db-feather-bot {
    position: fixed;
    bottom: 0; left: 0; right: 0;
    height: calc(var(--db-nav-bot) + 34px);
    background: $featherBotBg;
    pointer-events: none;
    z-index: 9980;
  }

  /* Top Floating Liquid Glass Navigation Bar */
  .db-floating-nav {
    position: fixed;
    top: calc(var(--db-status-top) + 8px);
    left: 0;
    right: 0;
    padding: 0 16px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    pointer-events: none;
    z-index: 9990;
  }
  .db-nav-pill {
    pointer-events: auto;
    height: 40px;
    padding: 0 14px;
    border-radius: 999px;
    display: inline-flex;
    align-items: center;
    gap: 8px;
    min-width: 0;
    max-width: calc(100% - 134px);
    text-decoration: none;
  }
  .db-nav-pill:active { transform: scale(0.97); }
  .db-nav-dot {
    width: 7px;
    height: 7px;
    border-radius: 999px;
    background: $inkPrimary;
    flex-shrink: 0;
  }
  .db-nav-pill-text {
    font-size: 13px;
    font-weight: 600;
    letter-spacing: -0.01em;
    color: $inkPrimary;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .db-nav-actions {
    pointer-events: auto;
    height: 40px;
    padding: 0 4px;
    border-radius: 999px;
    display: inline-flex;
    align-items: center;
    flex-shrink: 0;
  }
  .db-nav-btn {
    width: 34px;
    height: 34px;
    border-radius: 999px;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    color: $inkPrimary;
    text-decoration: none;
    -webkit-tap-highlight-color: transparent;
  }
  .db-nav-btn:active { transform: scale(0.90); }
  .db-nav-btn svg { width: 17.5px; height: 17.5px; display: block; }
  .db-nav-btn.is-refreshing { opacity: 0.55; pointer-events: none; }
  .db-nav-btn.is-refreshing svg { animation: db-spin 0.9s linear infinite; }
  .db-nav-sep {
    width: 0.75px;
    height: 15px;
    background: $navSepColor;
    flex-shrink: 0;
  }

  /* Bottom Dual-Piece Floating Liquid Glass Podcast Dock (Plan A: Title + 15s Skips + Scrubbable Progress) */
  .db-floating-dock {
    position: fixed;
    bottom: calc(var(--db-nav-bot) + 12px);
    left: 0;
    right: 0;
    padding: 0 14px;
    display: flex;
    align-items: center;
    gap: 10px;
    pointer-events: none;
    z-index: 9990;
  }
  .db-dock-pill {
    pointer-events: auto;
    flex: 1;
    min-width: 0;
    height: 74px;
    border-radius: 28px;
    padding: 7px 13px 6px 14px;
    display: flex;
    flex-direction: column;
    justify-content: center;
    gap: 4px;
  }
  .db-dock-top {
    display: flex;
    align-items: center;
    gap: 6px;
    min-width: 0;
  }
  .db-dock-title-tap {
    flex: 1;
    min-width: 0;
    display: flex;
    align-items: center;
    gap: 6px;
    cursor: pointer;
    padding: 2px 0;
  }
  .db-dock-wave {
    flex: 0 0 16px;
    width: 16px;
    height: 16px;
    color: $inkPrimary;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    opacity: 0.82;
  }
  .db-dock-wave svg { width: 15px; height: 15px; display: block; }
  .db-dock-title {
    font-size: 12.5px;
    font-weight: 700;
    line-height: 1.25;
    color: $inkPrimary;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    flex: 1;
    min-width: 0;
  }
  .db-dock-switch {
    flex-shrink: 0;
    padding: 2px 7px;
    border-radius: 999px;
    background: $accentBg;
    color: $accentFg;
    font-size: 10px;
    font-weight: 700;
    line-height: 1.3;
    text-decoration: none;
    align-items: center;
  }
  .db-dock-skips {
    flex-shrink: 0;
    display: inline-flex;
    align-items: center;
    gap: 2px;
  }
  .db-dock-skip-btn {
    width: 31px;
    height: 31px;
    border-radius: 999px;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    color: $inkPrimary;
    text-decoration: none;
    -webkit-tap-highlight-color: transparent;
    transition: transform 0.12s ease, background-color 0.12s ease;
  }
  .db-dock-skip-btn:active {
    transform: scale(0.88);
    background: $accentSoft;
  }
  .db-dock-skip-btn svg { width: 20px; height: 20px; display: block; }
  .db-dock-error {
    font-size: 11px;
    color: $negative;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .db-dock-progress-row {
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .db-dock-scrubber {
    flex: 1;
    min-width: 0;
    padding: 10px 0;
    margin: -8px 0;
    cursor: pointer;
    touch-action: none;
    -webkit-tap-highlight-color: transparent;
  }
  .db-dock-track {
    position: relative;
    width: 100%;
    height: 4px;
    border-radius: 999px;
    background: $barTrack;
  }
  .db-dock-fill {
    height: 100%;
    border-radius: 999px;
    background: $barFill;
    transition: width 0.18s linear;
  }
  .db-dock-thumb {
    position: absolute;
    top: 50%;
    width: 11px;
    height: 11px;
    border-radius: 999px;
    background: $barFill;
    box-shadow: 0 1px 4px rgba(0, 0, 0, 0.28);
    transform: translate(-50%, -50%);
    transition: left 0.18s linear, transform 0.12s ease;
    pointer-events: none;
  }
  .db-dock-scrubber.is-scrubbing .db-dock-fill {
    transition: none;
  }
  .db-dock-scrubber.is-scrubbing .db-dock-thumb {
    transition: transform 0.1s ease;
    transform: translate(-50%, -50%) scale(1.42);
  }
  .db-dock-time {
    font-size: 10.5px;
    font-weight: 600;
    color: $inkSecondary;
    font-variant-numeric: tabular-nums;
    white-space: nowrap;
    flex-shrink: 0;
  }
  .db-dock-dur {
    color: $inkMuted;
  }
  .db-dock-orb {
    pointer-events: auto;
    flex: 0 0 62px;
    width: 62px;
    height: 62px;
    border-radius: 999px;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    color: $inkPrimary;
    text-decoration: none;
  }
  .db-dock-orb:active { transform: scale(0.92); }
  .db-dock-orb svg { width: 23px; height: 23px; fill: currentColor; display: block; }

  .db-spin-icon { animation: db-spin 0.85s linear infinite; }
  @keyframes db-spin {
    from { transform: rotate(0deg); }
    to { transform: rotate(360deg); }
  }

  /* =====================================================================
     MONOCHROME APPLE NEWS EDITORIAL TYPOGRAPHY
     ===================================================================== */
  .masthead {
    background: transparent !important;
    border-bottom: none !important;
    padding: 4px 18px 10px 18px !important;
  }
  .masthead-top {
    margin-bottom: 6px !important;
  }
  .edition-pill {
    background: $subSurface !important;
    color: $inkMuted !important;
    border: 0.5px solid $border !important;
    font-size: 11px !important;
    font-weight: 600 !important;
    letter-spacing: 0.04em !important;
    padding: 3px 10px !important;
  }
  .issue-date {
    color: $inkSubtle !important;
    font-size: 11.5px !important;
    font-weight: 500 !important;
  }
  .masthead-title {
    color: $inkPrimary !important;
    font-size: 26px !important;
    line-height: 1.2 !important;
    font-weight: 800 !important;
    letter-spacing: -0.025em !important;
  }
  .masthead-main { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
  .masthead-title-col { flex: 1; min-width: 0; }
  .masthead-audio-meta {
    margin-top: 6px; font-size: 12px; color: $inkMuted;
    display: flex; align-items: center; gap: 6px;
    font-variant-numeric: tabular-nums;
  }
  .masthead-audio-dot { display: inline-block; width: 6.5px; height: 6.5px; border-radius: 999px; background: $inkSubtle; flex-shrink: 0; }
  .masthead-audio-dot.is-live { background: $inkPrimary; }
  .masthead-play-btn {
    flex: 0 0 44px; width: 44px; height: 44px; border-radius: 999px;
    display: inline-flex; align-items: center; justify-content: center; gap: 5px;
    text-decoration: none; -webkit-tap-highlight-color: transparent;
    background: $glassBtnBg; color: $inkPrimary;
    border: 0.75px solid $glassBtnBorder;
    box-shadow: $glassBtnShadow;
  }
  .masthead-play-btn.is-playing,
  .masthead-play-btn.is-buffering {
    background: $accentBg; color: $accentFg; border-color: transparent;
  }
  .masthead-play-btn.is-compact-pill {
    flex: 0 0 auto; width: auto; height: 32px; padding: 0 11px;
    font-size: 11.5px; font-weight: 600;
    background: $subSurface; color: $inkPrimary;
    border: 0.6px solid $border; box-shadow: none;
  }
  .masthead-play-btn svg { width: 18px; height: 18px; fill: currentColor; display: block; }
  .masthead-play-btn.is-compact-pill svg { width: 13px; height: 13px; }

  .section { padding: 10px 16px !important; }
  .section-head {
    color: $inkPrimary !important;
    font-size: 16.5px !important;
    font-weight: 700 !important;
    letter-spacing: -0.015em !important;
    margin: 4px 2px 10px 2px !important;
  }

  /* 3-Column KPI Strip (single-line lock) */
  .kpi-table { border-spacing: 8px 0 !important; margin: 0 -8px 12px -8px !important; width: calc(100% + 16px) !important; border-collapse: separate !important; table-layout: fixed !important; }
  .kpi-cell {
    background: $surface !important;
    border: 0.75px solid $border !important;
    border-radius: 18px !important;
    padding: 12px 10px !important;
    box-shadow: none !important;
    vertical-align: top !important;
  }
  .kpi-label { color: $inkMuted !important; font-size: 11px !important; font-weight: 600 !important; white-space: nowrap !important; overflow: hidden !important; text-overflow: ellipsis !important; }
  .kpi-value { color: $inkPrimary !important; font-size: 15.5px !important; font-weight: 800 !important; letter-spacing: -0.02em !important; margin-top: 4px !important; white-space: nowrap !important; overflow: hidden !important; text-overflow: ellipsis !important; }
  .kpi-sub { color: $inkSubtle !important; font-size: 10.5px !important; margin-top: 3px !important; white-space: nowrap !important; overflow: hidden !important; text-overflow: ellipsis !important; }

  /* Inset Grouped Highlights Card */
  .hl-card {
    background: $surface !important;
    border: 0.75px solid $border !important;
    border-radius: 20px !important;
    padding: 4px 16px !important;
    box-shadow: none !important;
  }
  .hl-item {
    border-top: 0.6px solid $border !important;
    padding: 13px 0 !important;
  }
  .hl-item:first-child { border-top: none !important; }
  .hl-num {
    background: $subSurface !important;
    color: $inkMuted !important;
    font-size: 11.5px !important;
    font-weight: 700 !important;
  }
  .hl-text { color: $inkPrimary !important; font-size: 14.5px !important; line-height: 1.58 !important; }

  /* Editorial News Cards */
  .card, .headline-card, .insight-card, .bar-card {
    background: $surface !important;
    border: 0.75px solid $border !important;
    border-radius: 20px !important;
    padding: 16px !important;
    margin-bottom: 12px !important;
    box-shadow: none !important;
  }
  .headline-card {
    border-left: none !important;
  }
  .headline-kicker {
    color: $inkMuted !important;
    font-size: 11px !important;
    font-weight: 700 !important;
    letter-spacing: 0.06em !important;
    text-transform: uppercase !important;
    margin-bottom: 6px !important;
  }
  .item-title {
    color: $inkPrimary !important;
    font-size: 16px !important;
    line-height: 1.38 !important;
    font-weight: 700 !important;
    letter-spacing: -0.015em !important;
  }
  .metric-pill {
    background: $subSurface !important;
    color: $inkMuted !important;
    border: 0.5px solid $border !important;
    border-radius: 999px !important;
    font-size: 11.5px !important;
    font-weight: 600 !important;
    padding: 3px 10px !important;
  }
  .fact-p { color: $inkSecondary !important; font-size: 14px !important; line-height: 1.65 !important; }
  .fact-label { color: $inkPrimary !important; font-weight: 700 !important; }

  .lens-box {
    background: $subSurface !important;
    border: none !important;
    border-radius: 14px !important;
    padding: 10px 12px !important;
    margin-top: 10px !important;
  }
  .lens-pill {
    background: $accentBg !important;
    color: $accentFg !important;
    border-radius: 6px !important;
    font-size: 11px !important;
    font-weight: 600 !important;
    padding: 2px 7px !important;
  }
  .lens-text { color: $inkSecondary !important; font-size: 13px !important; line-height: 1.56 !important; }

  .src-row {
    margin-top: 12px !important;
    padding-top: 10px !important;
    border-top: 0.5px solid $border !important;
    display: flex !important;
    align-items: center !important;
    flex-wrap: wrap !important;
    gap: 8px !important;
  }
  .src-link {
    color: $inkPrimary !important;
    background: transparent !important;
    border: none !important;
    font-size: 12.5px !important;
    font-weight: 600 !important;
    padding: 2px 0 !important;
    text-decoration: none !important;
  }
  .share-link {
    margin-left: auto !important;
    background: $subSurface !important;
    color: $inkMuted !important;
    border: 0.5px solid $border !important;
    border-radius: 999px !important;
    padding: 4px 12px !important;
    font-size: 11.5px !important;
    font-weight: 600 !important;
    text-decoration: none !important;
  }

  /* Insight & Bar Cards */
  .insight-title, .bar-title, .bar-name, .bar-val-col { color: $inkPrimary !important; }
  .insight-body, .bar-sub, .bar-source { color: $inkSecondary !important; }
  .insight-tag {
    background: $subSurface !important;
    color: $inkPrimary !important;
    border: 0.5px solid $border !important;
    border-radius: 6px !important;
  }
  .insight-tag.tag-reuse {
    background: $accentBg !important;
    color: $accentFg !important;
  }
  .bar-table td { border-top-color: $border !important; }
  .bar-track { background: $barTrack !important; height: 6px !important; }
  .bar-fill { background: $barFill !important; }

  .footer {
    background: transparent !important;
    border-top: 0.5px solid $border !important;
    color: $inkSubtle !important;
    font-size: 11.5px !important;
    padding: 18px 16px !important;
  }
</style>
""".trimIndent()
}

private fun escapeHtml(raw: String): String {
    return raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}

private fun openExternally(context: Context, uri: Uri) {
    val openedWithCustomTabs = runCatching {
        val customTabsIntent = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
        customTabsIntent.launchUrl(context, uri)
    }.isSuccess

    if (!openedWithCustomTabs) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}

private fun shareNewsItem(context: Context, title: String, text: String, url: String) {
    val body = buildString {
        if (title.isNotBlank()) {
            append("【")
            append(title.trim())
            append("】")
        }
        if (text.isNotBlank()) {
            if (isNotEmpty()) append("\n")
            append(text.trim())
        }
        if (url.isNotBlank()) {
            if (isNotEmpty()) append("\n")
            append(url.trim())
        }
        if (isNotEmpty()) {
            append("\n\n—— 来自 每日科技与影视早晚报")
        }
    }
    if (body.isBlank()) return
    runCatching {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title.ifBlank { "每日科技与影视早晚报" })
            putExtra(Intent.EXTRA_TEXT, body)
        }
        val chooser = Intent.createChooser(sendIntent, "分享这条资讯").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
