package com.dailybriefing.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dailybriefing.app.notification.BriefingNotifier
import com.dailybriefing.app.ui.components.ArchiveSheet
import com.dailybriefing.app.ui.components.BriefingWebView
import com.dailybriefing.app.ui.components.EmbeddedAudioHeaderState
import com.dailybriefing.app.ui.components.ExpandedPodcastPlayerSheet
import com.dailybriefing.app.ui.components.LiquidCardShape
import com.dailybriefing.app.ui.components.LiquidGlassContainer
import com.dailybriefing.app.ui.components.PodcastPlayerBar
import com.dailybriefing.app.ui.components.ScrollEdgeFeather
import com.dailybriefing.app.ui.components.WebDockPlayerState
import com.dailybriefing.app.ui.components.formatDurationBadge
import com.dailybriefing.app.ui.components.formatSpeed
import com.dailybriefing.app.ui.components.formatTimeMs
import com.dailybriefing.app.ui.theme.BriefingTheme
import com.dailybriefing.app.ui.theme.DailyBriefingTheme

class MainActivity : ComponentActivity() {
    private val vm: BriefingViewModel by lazy {
        ViewModelProvider(this)[BriefingViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        BriefingNotifier.ensureChannel(this)
        handleNotificationIntent(intent, isNewIntent = false)
        setContent {
            val systemDark = isSystemInDarkTheme()
            var darkOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
            val isDark = darkOverride ?: systemDark

            SideEffect {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }

            DailyBriefingTheme(darkTheme = isDark) {
                BriefingScreen(
                    vm = vm,
                    isDark = isDark,
                    onToggleTheme = { darkOverride = !isDark },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent, isNewIntent = true)
    }

    private fun handleNotificationIntent(intent: Intent?, isNewIntent: Boolean) {
        val autoPlay = intent?.getBooleanExtra(BriefingNotifier.EXTRA_AUTO_PLAY, false) == true
        val fromNotification = intent?.hasExtra(BriefingNotifier.EXTRA_ISSUE_ID) == true
        if (fromNotification) {
            vm.openLatestFromNotification(autoPlay = autoPlay, isNewIntent = isNewIntent)
        }
    }
}

@Composable
private fun BriefingScreen(
    vm: BriefingViewModel = viewModel(),
    isDark: Boolean = false,
    onToggleTheme: () -> Unit = {},
) {
    val context = LocalContext.current
    val p = BriefingTheme.palette
    val statusTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val state by vm.uiState.collectAsStateWithLifecycle()
    val playback by vm.playbackState.collectAsStateWithLifecycle()
    var showArchiveSheet by remember { mutableStateOf(false) }
    var showExpandedPlayer by remember { mutableStateOf(false) }
    var pendingSeekMs by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(playback.hasActiveEpisode, playback.isPlaying, playback.isBuffering, pendingSeekMs) {
        val target = pendingSeekMs ?: return@LaunchedEffect
        if (playback.hasActiveEpisode && !playback.isBuffering && playback.isPlaying) {
            pendingSeekMs = null
            vm.seekAudioTo(target)
        }
    }

    val hasCurrentAudio = !state.currentAudioUrl.isNullOrBlank()
    val showDock = playback.hasActiveEpisode || hasCurrentAudio

    val activeChapters = remember(
        playback.hasActiveEpisode,
        playback.currentEpisodeId,
        state.archiveItems,
        state.currentAudioChapters,
    ) {
        if (playback.hasActiveEpisode) {
            vm.chaptersForEpisode(playback.currentEpisodeId)
        } else {
            state.currentAudioChapters
        }
    }

    val isCurrentActive = state.selectedIssueId != null && playback.currentEpisodeId == state.selectedIssueId
    val savedCurrentProgress = state.selectedIssueId?.let { state.episodeProgressMap[it] }
    val effectiveDurationMs = if (playback.hasActiveEpisode) {
        playback.durationMs.coerceAtLeast(
            if (isCurrentActive) (state.currentAudioDurationSec ?: 0) * 1000L else 0L
        )
    } else {
        (state.currentAudioDurationSec ?: 0) * 1000L
    }
    val displayPositionMs = if (playback.hasActiveEpisode) {
        playback.positionMs
    } else {
        (savedCurrentProgress?.positionMs ?: 0L).coerceIn(0L, effectiveDurationMs.coerceAtLeast(0L))
    }
    val currentChapter = remember(activeChapters, displayPositionMs) {
        if (activeChapters.isEmpty()) null
        else {
            val sec = (displayPositionMs / 1000L).toInt()
            activeChapters.lastOrNull { sec >= it.startSec } ?: activeChapters.first()
        }
    }

    val shortSub = state.headerSubtitle
        .substringBefore("·")
        .trim()
        .removePrefix("2026-")
        .removePrefix("2025-")
    val pillText = if (shortSub.isNotBlank() && shortSub.length <= 10) {
        "${state.headerTitle} · $shortSub"
    } else {
        state.headerTitle
    }

    val hasWebContent = state.htmlContent.isNotBlank()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas),
    ) {
        when {
            state.isLoading && !hasWebContent -> {
                Surface(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp),
                    shape = LiquidCardShape,
                    color = p.surface,
                    border = BorderStroke(0.75.dp, p.hairline),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(
                            color = p.inkPrimary,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(30.dp),
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "正在加载 ${state.headerTitle}",
                            color = p.inkPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "正在获取最新早晚报与播客内容…",
                            color = p.inkMuted,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            !hasWebContent && state.errorMessage != null -> {
                Surface(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp),
                    shape = LiquidCardShape,
                    color = p.surface,
                    border = BorderStroke(0.75.dp, p.hairline),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(p.warningBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = p.warningFg,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = state.errorMessage ?: "加载失败",
                            color = p.inkSecondary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { vm.refreshCurrent(initial = true) },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = p.accent,
                                contentColor = p.accentOn,
                            ),
                        ) {
                            Text("重新加载", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            else -> {
                val embeddedAudioState = remember(
                    state.selectedIssueId,
                    state.currentAudioUrl,
                    state.currentAudioDurationSec,
                    state.episodeProgressMap,
                    playback.currentEpisodeId,
                    playback.isPlaying,
                    playback.isBuffering,
                    playback.hasActiveEpisode,
                ) {
                    val hasAudio = !state.currentAudioUrl.isNullOrBlank()
                    val isThisActive = state.selectedIssueId != null &&
                        playback.currentEpisodeId == state.selectedIssueId
                    val isPlayingThis = isThisActive && playback.isPlaying
                    val isBufferingThis = isThisActive && playback.isBuffering
                    val durBadge = formatDurationBadge(state.currentAudioDurationSec)
                    val saved = state.selectedIssueId?.let { state.episodeProgressMap[it] }
                    val metaLabel = when {
                        !hasAudio -> ""
                        isBufferingThis -> "正在加载本期音频…"
                        isPlayingThis -> listOfNotNull("正在播放本期播客", durBadge).joinToString(" · ")
                        saved?.completed == true -> listOfNotNull("已听完", durBadge?.let { "时长 $it" }).joinToString(" · ")
                        saved != null && saved.positionMs >= 3_000L ->
                            "上次听到 ${formatTimeMs(saved.positionMs)}" + (durBadge?.let { " / $it" } ?: "")
                        durBadge != null -> "精讲播客 · 时长 $durBadge"
                        else -> "收听本期 AI 精讲播客"
                    }
                    EmbeddedAudioHeaderState(
                        hasAudio = hasAudio,
                        isPlaying = isPlayingThis,
                        isBuffering = isBufferingThis,
                        metaLabel = metaLabel,
                        dockActive = showDock,
                    )
                }

                val dockProgress = if (effectiveDurationMs > 0L) {
                    (displayPositionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val dockTitle = if (playback.hasActiveEpisode) {
                    if (currentChapter != null) {
                        "${currentChapter.title} · ${playback.currentTitle.ifBlank { state.currentIssueFullTitle }}"
                    } else {
                        playback.currentTitle.ifBlank { state.currentIssueFullTitle }
                    }
                } else if (displayPositionMs >= 3_000L) {
                    "继续收听 · ${state.headerTitle}"
                } else {
                    "AI 精讲 · ${state.headerTitle}"
                }
                val dockDurationText = if (effectiveDurationMs > 0L) {
                    formatTimeMs(effectiveDurationMs)
                } else {
                    formatDurationBadge(state.currentAudioDurationSec) ?: "00:00"
                }
                val dockState = WebDockPlayerState(
                    hasActive = showDock,
                    title = dockTitle,
                    timeText = formatTimeMs(displayPositionMs),
                    durationText = dockDurationText,
                    durationMs = effectiveDurationMs,
                    progressPct = dockProgress,
                    speedText = formatSpeed(playback.playbackSpeed),
                    isPlaying = playback.isPlaying,
                    isBuffering = playback.isBuffering,
                    showSwitchBtn = playback.hasActiveEpisode && !isCurrentActive && hasCurrentAudio,
                    errorText = playback.errorMessage,
                )

                val bannerExtraTopDp = if (!state.errorMessage.isNullOrBlank()) 56 else 0

                // Full-bleed WebView with native 120fps Chromium backdrop-filter Liquid Glass chrome
                BriefingWebView(
                    htmlContent = state.htmlContent,
                    baseUrl = state.baseUrl,
                    renderVersion = state.renderVersion,
                    isRefreshing = state.isRefreshing,
                    onRefresh = { vm.refreshCurrent(initial = false) },
                    audioHeaderState = embeddedAudioState,
                    onPlayCurrentIssue = { vm.playCurrentIssueAudio() },
                    darkTheme = isDark,
                    navPillText = pillText,
                    statusTopDp = statusTopDp.value.toInt(),
                    navBottomDp = navBottomDp.value.toInt(),
                    bannerExtraTopDp = bannerExtraTopDp,
                    dockState = dockState,
                    onToggleTheme = onToggleTheme,
                    onOpenArchive = { showArchiveSheet = true },
                    onExpandPlayer = { showExpandedPlayer = true },
                    onTogglePlay = { vm.toggleActiveOrPlayCurrentAudio() },
                    onCycleSpeed = { vm.cycleAudioSpeed() },
                    onSeekTo = { target ->
                        if (playback.hasActiveEpisode) {
                            vm.seekAudioTo(target)
                        } else {
                            pendingSeekMs = target
                            vm.playCurrentIssueAudio()
                        }
                    },
                    onSkipBy = { delta ->
                        if (playback.hasActiveEpisode) {
                            vm.skipAudioBy(delta)
                        } else {
                            val target = (displayPositionMs + delta).coerceIn(0L, effectiveDurationMs.coerceAtLeast(0L))
                            pendingSeekMs = target
                            vm.playCurrentIssueAudio()
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Native Compose fallback floating top bar ONLY when WebView has no HTML loaded yet
        if (!hasWebContent) {
            ScrollEdgeFeather(
                top = true,
                height = (statusTopDp + 18.dp).coerceAtLeast(48.dp),
                modifier = Modifier.align(Alignment.TopCenter),
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidGlassContainer(
                    modifier = Modifier.height(40.dp),
                    shape = CircleShape,
                    onClick = { showArchiveSheet = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(p.inkPrimary),
                        )
                        Text(
                            text = pillText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                LiquidGlassContainer(
                    modifier = Modifier.height(40.dp),
                    shape = CircleShape,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable { onToggleTheme() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isDark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                                contentDescription = if (isDark) "切换浅色模式" else "切换深色模式",
                                tint = p.inkPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(0.75.dp)
                                .height(16.dp)
                                .background(p.hairline),
                        )
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable { showArchiveSheet = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = "历史归档",
                                tint = p.inkPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(0.75.dp)
                                .height(16.dp)
                                .background(p.hairline),
                        )
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !state.isRefreshing) {
                                    vm.refreshCurrent(initial = false)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "刷新",
                                tint = if (state.isRefreshing) p.inkSubtle else p.inkPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (playback.hasActiveEpisode) {
                PodcastPlayerBar(
                    issueTitle = state.currentIssueFullTitle,
                    issueId = state.selectedIssueId,
                    issueAudioUrl = state.currentAudioUrl,
                    issueDurationSec = state.currentAudioDurationSec,
                    activeChapters = activeChapters,
                    playback = playback,
                    onPlayCurrentIssue = { vm.playCurrentIssueAudio() },
                    onToggleActiveOrPlayCurrent = { vm.toggleActiveOrPlayCurrentAudio() },
                    onSeekTo = { vm.seekAudioTo(it) },
                    onSkipBy = { vm.skipAudioBy(it) },
                    onCycleSpeed = { vm.cycleAudioSpeed() },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        // Thin refresh progress bar & floating offline warning banner below floating top capsules
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 52.dp),
        ) {
            if (state.isRefreshing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .height(2.dp)
                        .clip(CircleShape),
                    color = p.inkPrimary,
                    trackColor = p.hairline,
                )
            }

            val bannerError = state.errorMessage
            if (!bannerError.isNullOrBlank() && hasWebContent) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.warningBg,
                    border = BorderStroke(0.75.dp, p.warningBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = p.warningFg,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = bannerError,
                            color = p.warningFg,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { vm.refreshCurrent(initial = false) }) {
                            Text(
                                text = "重试",
                                color = p.warningAction,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        IconButton(
                            onClick = { vm.dismissError() },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "关闭提示",
                                tint = p.warningFg,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showArchiveSheet) {
        ArchiveSheet(
            items = state.archiveItems,
            selectedIssueId = state.selectedIssueId,
            activeAudioEpisodeId = playback.currentEpisodeId,
            isAudioPlaying = playback.isPlaying,
            progressMap = state.episodeProgressMap,
            onSelect = { item ->
                showArchiveSheet = false
                vm.selectArchiveItem(item)
            },
            onPlayAudio = { item ->
                vm.playArchiveAudio(item)
            },
            onDismiss = { showArchiveSheet = false },
        )
    }

    if (showExpandedPlayer && showDock) {
        ExpandedPodcastPlayerSheet(
            issueTitle = state.currentIssueFullTitle,
            isCurrentActive = isCurrentActive || !playback.hasActiveEpisode,
            hasCurrentIssueAudio = hasCurrentAudio,
            effectiveDurationMs = effectiveDurationMs,
            activeChapters = activeChapters,
            playback = playback,
            onPlayCurrentIssue = { vm.playCurrentIssueAudio() },
            onTogglePlay = { vm.toggleActiveOrPlayCurrentAudio() },
            onSeekTo = { target ->
                if (playback.hasActiveEpisode) {
                    vm.seekAudioTo(target)
                } else {
                    pendingSeekMs = target
                    vm.playCurrentIssueAudio()
                }
            },
            onSkipBy = { delta ->
                if (playback.hasActiveEpisode) {
                    vm.skipAudioBy(delta)
                } else {
                    val target = (displayPositionMs + delta).coerceIn(0L, effectiveDurationMs.coerceAtLeast(0L))
                    pendingSeekMs = target
                    vm.playCurrentIssueAudio()
                }
            },
            onCycleSpeed = { vm.cycleAudioSpeed() },
            onDismiss = { showExpandedPlayer = false },
        )
    }
}
