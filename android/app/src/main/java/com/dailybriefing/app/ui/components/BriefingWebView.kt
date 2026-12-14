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

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BriefingWebView(
    htmlContent: String,
    baseUrl: String,
    renderVersion: Int,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val baseUri = remember(baseUrl) { Uri.parse(baseUrl) }
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    val lastRenderedKey = remember { arrayOf("") }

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
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val targetUri = request?.url ?: return false
                        val scheme = targetUri.scheme?.lowercase() ?: return false
                        if (scheme == "dailybriefing" && targetUri.host.equals("share", ignoreCase = true)) {
                            val title = targetUri.getQueryParameter("title").orEmpty()
                            val text = targetUri.getQueryParameter("text").orEmpty()
                            val url = targetUri.getQueryParameter("url").orEmpty()
                            shareNewsItem(context, title, text, url)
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
                lastRenderedKey[0] = ""
                return@AndroidView
            }
            val key = "$renderVersion:${htmlContent.hashCode()}"
            if (lastRenderedKey[0] != key) {
                lastRenderedKey[0] = key
                webView.loadDataWithBaseURL(
                    baseUrl,
                    htmlContent,
                    "text/html",
                    "UTF-8",
                    null,
                )
                webView.scrollTo(0, 0)
            }
        },
    )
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
