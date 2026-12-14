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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

data class EmbeddedAudioHeaderState(
    val hasAudio: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val metaLabel: String = "",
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
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val baseUri = remember(baseUrl) { Uri.parse(baseUrl) }
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    val currentOnPlay by rememberUpdatedState(onPlayCurrentIssue)
    val lastContentKey = remember { arrayOf("") }
    val lastRenderKey = remember { arrayOf("") }
    val pendingScrollY = remember { intArrayOf(-1) }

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
                setBackgroundColor(Color.parseColor("#F8FAFC"))
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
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
                            // Open all external reference links in Chrome Custom Tabs / system browser.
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
                setColorSchemeColors(Color.parseColor("#2563EB"))
                setProgressBackgroundColorSchemeColor(Color.WHITE)
                setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }
                setOnRefreshListener { currentOnRefresh() }
                addView(webView)
                tag = webView
            }
        },
        update = { swipeLayout ->
            if (swipeLayout.isRefreshing != isRefreshing) {
                swipeLayout.isRefreshing = isRefreshing
            }
            val webView = swipeLayout.tag as? WebView ?: return@AndroidView
            if (htmlContent.isBlank()) {
                lastContentKey[0] = ""
                lastRenderKey[0] = ""
                pendingScrollY[0] = -1
                return@AndroidView
            }
            val contentKey = "$renderVersion:${htmlContent.hashCode()}"
            val audioKey = "${audioHeaderState.hasAudio}:${audioHeaderState.isPlaying}:${audioHeaderState.isBuffering}:${audioHeaderState.metaLabel}"
            val fullRenderKey = "$contentKey|$audioKey"
            if (lastRenderKey[0] != fullRenderKey) {
                val isSameDocument = lastContentKey[0] == contentKey
                pendingScrollY[0] = if (isSameDocument) webView.scrollY else 0
                lastContentKey[0] = contentKey
                lastRenderKey[0] = fullRenderKey

                val decoratedHtml = injectEmbeddedAudioHeader(htmlContent, audioHeaderState)
                webView.loadDataWithBaseURL(
                    baseUrl,
                    decoratedHtml,
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        },
    )
}

internal fun injectEmbeddedAudioHeader(
    rawHtml: String,
    state: EmbeddedAudioHeaderState,
): String {
    if (!state.hasAudio || rawHtml.isBlank()) return rawHtml
    val titleRegex = Regex("""(<h1\s+class="masthead-title">.*?</h1>)""", setOf(RegexOption.DOT_MATCHES_ALL))
    if (!titleRegex.containsMatchIn(rawHtml)) return rawHtml

    val btnClass = when {
        state.isPlaying -> "masthead-play-btn is-playing"
        state.isBuffering -> "masthead-play-btn is-buffering"
        else -> "masthead-play-btn"
    }
    val btnAria = when {
        state.isPlaying -> "暂停本期播客"
        state.isBuffering -> "取消加载"
        else -> "播放本期播客"
    }
    val iconSvg = when {
        state.isPlaying ->
            """<svg viewBox="0 0 24 24"><path d="M7 5h3.5v14H7V5zm6.5 0H17v14h-3.5V5z"/></svg>"""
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

    val injectedCss = """
<style id="db-embedded-audio-css">
  .masthead-main { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
  .masthead-title-col { flex: 1; min-width: 0; }
  .masthead-audio-meta { margin-top: 6px; font-size: 12px; color: #64748B; display: flex; align-items: center; gap: 6px; font-variant-numeric: tabular-nums; }
  .masthead-audio-dot { display: inline-block; width: 7px; height: 7px; border-radius: 999px; background: #94A3B8; flex-shrink: 0; }
  .masthead-audio-dot.is-live { background: #2563EB; }
  .masthead-play-btn {
    flex: 0 0 44px; width: 44px; height: 44px; border-radius: 999px;
    display: flex; align-items: center; justify-content: center;
    text-decoration: none; -webkit-tap-highlight-color: transparent;
    background: #EFF6FF; color: #2563EB;
    box-shadow: 0 1px 3px rgba(37, 99, 235, 0.14);
  }
  .masthead-play-btn.is-playing { background: #2563EB; color: #FFFFFF; box-shadow: 0 2px 8px rgba(37, 99, 235, 0.30); }
  .masthead-play-btn.is-buffering { background: #0F172A; color: #FFFFFF; }
  .masthead-play-btn svg { width: 22px; height: 22px; fill: currentColor; display: block; }
</style>
""".trimIndent()

    var out = if (rawHtml.contains("</head>", ignoreCase = true)) {
        rawHtml.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), "$injectedCss\n</head>")
    } else {
        "$injectedCss\n$rawHtml"
    }

    val match = titleRegex.find(out) ?: return rawHtml
    val originalH1 = match.groupValues[1]
    val replacement =
        """<div class="masthead-main"><div class="masthead-title-col">$originalH1$metaHtml</div><a class="$btnClass" href="dailybriefing://play-current" aria-label="$btnAria">$iconSvg</a></div>"""
    return out.replaceRange(match.range, replacement)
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
