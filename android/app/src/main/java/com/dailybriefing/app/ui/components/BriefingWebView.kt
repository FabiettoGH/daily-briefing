package com.dailybriefing.app.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.ViewGroup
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
    topInsetDp: Int = 104,
    bottomInsetDp: Int = 36,
    backdropSource: LiquidGlassBackdropSource? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val refreshOffsetStartPx = remember(density, topInsetDp) {
        with(density) { (topInsetDp - 12).coerceAtLeast(48).dp.roundToPx() }
    }
    val refreshOffsetEndPx = remember(density, refreshOffsetStartPx) {
        refreshOffsetStartPx + with(density) { 56.dp.roundToPx() }
    }
    val baseUri = remember(baseUrl) { Uri.parse(baseUrl) }
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    val currentOnPlay by rememberUpdatedState(onPlayCurrentIssue)
    val lastContentKey = remember { arrayOf("") }
    val lastRenderKey = remember { arrayOf("") }
    val pendingScrollY = remember { intArrayOf(-1) }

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
                    javaScriptEnabled = false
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
                        val targetY = pendingScrollY[0]
                        if (targetY >= 0 && view != null) {
                            pendingScrollY[0] = -1
                            view.post {
                                view.scrollTo(0, targetY)
                                backdropSource?.let { it.contentVersion++ }
                            }
                        } else {
                            backdropSource?.let { it.contentVersion++ }
                        }
                        view?.postDelayed({
                            backdropSource?.let { it.contentVersion++ }
                        }, 140L)
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val targetUri = request?.url ?: return false
                        val scheme = targetUri.scheme?.lowercase() ?: return false
                        if (scheme == "dailybriefing") {
                            when (targetUri.host?.lowercase()) {
                                "play-current" -> {
                                    currentOnPlay()
                                    return true
                                }
                                "share" -> {
                                    val title = targetUri.getQueryParameter("title").orEmpty()
                                    val text = targetUri.getQueryParameter("text").orEmpty()
                                    val url = targetUri.getQueryParameter("url").orEmpty()
                                    shareNewsItem(context, title, text, url)
                                    return true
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
                backdropSource?.contentView = this
                backdropSource?.scrollProvider = { webView.scrollY }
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
            backdropSource?.contentView = swipeLayout
            backdropSource?.scrollProvider = { webView.scrollY }
            webView.setBackgroundColor(canvasColorInt)
            if (htmlContent.isBlank()) {
                lastContentKey[0] = ""
                lastRenderKey[0] = ""
                pendingScrollY[0] = -1
                return@AndroidView
            }
            val contentKey = "$renderVersion:${htmlContent.hashCode()}"
            val audioKey = "${audioHeaderState.hasAudio}:${audioHeaderState.isPlaying}:${audioHeaderState.isBuffering}:${audioHeaderState.metaLabel}:${audioHeaderState.dockActive}:$darkTheme:$topInsetDp:$bottomInsetDp"
            val fullRenderKey = "$contentKey|$audioKey"
            if (lastRenderKey[0] != fullRenderKey) {
                val isSameDocument = lastContentKey[0] == contentKey
                pendingScrollY[0] = if (isSameDocument) webView.scrollY else 0
                lastContentKey[0] = contentKey
                lastRenderKey[0] = fullRenderKey

                val decoratedHtml = injectEmbeddedAudioHeader(
                    rawHtml = htmlContent,
                    state = audioHeaderState,
                    darkTheme = darkTheme,
                    topInsetDp = topInsetDp,
                    bottomInsetDp = bottomInsetDp,
                )
                webView.loadDataWithBaseURL(
                    baseUrl,
                    decoratedHtml,
                    "text/html",
                    "UTF-8",
                    null,
                )
                backdropSource?.let { it.contentVersion++ }
            }
        },
    )
}

internal fun injectEmbeddedAudioHeader(
    rawHtml: String,
    state: EmbeddedAudioHeaderState,
    darkTheme: Boolean = false,
    topInsetDp: Int = 104,
    bottomInsetDp: Int = 36,
): String {
    if (rawHtml.isBlank()) return rawHtml

    val editorialCss = buildIos27EditorialCss(
        darkTheme = darkTheme,
        topInsetDp = topInsetDp,
        bottomInsetDp = bottomInsetDp,
    )

    var out = if (rawHtml.contains("</head>", ignoreCase = true)) {
        rawHtml.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), "$editorialCss\n</head>")
    } else {
        "$editorialCss\n$rawHtml"
    }

    if (!state.hasAudio) return out
    val titleRegex = Regex("""(<h1\s+class="masthead-title">.*?</h1>)""", setOf(RegexOption.DOT_MATCHES_ALL))
    val match = titleRegex.find(out) ?: return out

    val btnClass = when {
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
        state.isPlaying ->
            """<svg viewBox="0 0 24 24"><rect x="6.5" y="4.5" width="3.8" height="15" rx="1.4"/><rect x="13.7" y="4.5" width="3.8" height="15" rx="1.4"/></svg>"""
        state.isBuffering ->
            """<svg viewBox="0 0 24 24"><circle cx="6.5" cy="12" r="2"/><circle cx="12" cy="12" r="2"/><circle cx="17.5" cy="12" r="2"/></svg>"""
        else ->
            """<svg viewBox="0 0 24 24"><path d="M8.5 5.4v13.2c0 .76.83 1.23 1.48.83l10.24-6.6a.96.96 0 0 0 0-1.66L9.98 4.57a.96.96 0 0 0-1.48.83z"/></svg>"""
    }
    val metaHtml = if (state.metaLabel.isNotBlank()) {
        val dotClass = if (state.isPlaying) "masthead-audio-dot is-live" else "masthead-audio-dot"
        """<div class="masthead-audio-meta"><span class="$dotClass"></span><span>${escapeHtml(state.metaLabel)}</span></div>"""
    } else {
        ""
    }

    val originalH1 = match.groupValues[1]
    val actionHtml = if (state.dockActive && state.isPlaying) {
        """<a class="$btnClass is-compact-pill" href="dailybriefing://play-current" aria-label="$btnAria">$iconSvg<span>播报中</span></a>"""
    } else {
        """<a class="$btnClass" href="dailybriefing://play-current" aria-label="$btnAria">$iconSvg</a>"""
    }
    val replacement =
        """<div class="masthead-main"><div class="masthead-title-col">$originalH1$metaHtml</div>$actionHtml</div>"""
    return out.replaceRange(match.range, replacement)
}

private fun buildIos27EditorialCss(
    darkTheme: Boolean,
    topInsetDp: Int,
    bottomInsetDp: Int,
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
    val glassBtnBg = if (darkTheme) "rgba(255,255,255,0.12)" else "rgba(255,255,255,0.78)"
    val glassBtnBorder = if (darkTheme) "rgba(255,255,255,0.22)" else "rgba(0,0,0,0.10)"
    val glassBtnShadow = if (darkTheme) "0 6px 18px rgba(0,0,0,0.42), inset 0 1px 0.5px rgba(255,255,255,0.32)" else "0 6px 18px rgba(0,0,0,0.08), inset 0 1px 0.5px rgba(255,255,255,0.95)"
    val barTrack = if (darkTheme) "rgba(255,255,255,0.14)" else "rgba(0,0,0,0.08)"
    val barFill = if (darkTheme) "#F5F5F7" else "#1D1D1F"
    val colorScheme = if (darkTheme) "dark" else "light"

    return """
<style id="db-ios27-editorial-css">
  :root { color-scheme: $colorScheme; }
  html, body {
    background: $canvas !important;
    color: $inkSecondary !important;
    font-size: 15px !important;
    line-height: 1.64 !important;
  }
  .page-wrap {
    max-width: 720px;
    margin: 0 auto;
    padding-top: ${topInsetDp}px !important;
    padding-bottom: ${bottomInsetDp}px !important;
    background: transparent !important;
  }
  .masthead {
    background: transparent !important;
    border-bottom: none !important;
    padding: 6px 18px 10px 18px !important;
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

  /* 3-Column KPI Strip */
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
