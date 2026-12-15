package com.dailybriefing.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.dailybriefing.app.ui.components.PodcastPlayerBar
import com.dailybriefing.app.ui.components.formatDurationBadge
import com.dailybriefing.app.ui.components.formatTimeMs
import com.dailybriefing.app.ui.theme.BriefingColors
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
            DailyBriefingTheme {
                BriefingScreen(vm = vm)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BriefingScreen(
    vm: BriefingViewModel = viewModel(),
) {
    val context = LocalContext.current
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

    Scaffold(
        containerColor = BriefingColors.Canvas,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = BriefingColors.Surface,
                        titleContentColor = BriefingColors.InkPrimary,
                        actionIconContentColor = BriefingColors.InkSecondary,
                    ),
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.5.dp)
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(BriefingColors.Accent),
                            )
                            Column {
                                Text(
                                    text = state.headerTitle,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.2).sp,
                                    color = BriefingColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (state.headerSubtitle.isNotBlank()) {
                                    Text(
                                        text = state.headerSubtitle,
                                        fontSize = 11.5.sp,
                                        color = BriefingColors.InkMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        Surface(
                            onClick = { showArchiveSheet = true },
                            shape = RoundedCornerShape(999.dp),
                            color = BriefingColors.AccentTint,
                            border = BorderStroke(1.dp, BriefingColors.AccentSoft),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.History,
                                    contentDescription = "历史归档",
                                    tint = BriefingColors.AccentDark,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "归档",
                                    color = BriefingColors.AccentDark,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = { vm.refreshCurrent(initial = false) },
                            enabled = !state.isRefreshing,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "刷新",
                                tint = if (state.isRefreshing) BriefingColors.InkSubtle else BriefingColors.InkSecondary,
                            )
                        }
                    },
                )
                if (state.isRefreshing) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = BriefingColors.Accent,
                        trackColor = BriefingColors.AccentSoft,
                    )
                } else {
                    HorizontalDivider(color = BriefingColors.Hairline)
                }
            }
        },
        bottomBar = {
            val activeChapters = remember(playback.currentEpisodeId, state.archiveItems, state.currentAudioChapters) {
                vm.chaptersForEpisode(playback.currentEpisodeId)
            }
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
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(BriefingColors.Canvas),
        ) {
            when {
                state.isLoading && state.htmlContent.isBlank() -> {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 32.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = BriefingColors.Surface,
                        border = BorderStroke(1.dp, BriefingColors.Hairline),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator(
                                color = BriefingColors.Accent,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(32.dp),
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "正在加载 ${state.headerTitle}",
                                color = BriefingColors.InkPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "正在获取最新早晚报与播客内容...",
                                color = BriefingColors.InkMuted,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }

                state.htmlContent.isBlank() && state.errorMessage != null -> {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 28.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = BriefingColors.Surface,
                        border = BorderStroke(1.dp, BriefingColors.Hairline),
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
                                    .background(BriefingColors.WarningBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = BriefingColors.WarningFg,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = state.errorMessage ?: "加载失败",
                                color = BriefingColors.InkSecondary,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(
                                onClick = { vm.refreshCurrent(initial = true) },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = BriefingColors.Accent),
                            ) {
                                Text("重新加载", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                else -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        val bannerError = state.errorMessage
                        if (!bannerError.isNullOrBlank()) {
                            Surface(
                                color = BriefingColors.WarningBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.WarningAmber,
                                        contentDescription = null,
                                        tint = BriefingColors.WarningFg,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = bannerError,
                                        color = BriefingColors.WarningFg,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { vm.refreshCurrent(initial = false) }) {
                                        Text(
                                            text = "重试",
                                            color = BriefingColors.WarningAction,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    IconButton(
                                        onClick = { vm.dismissError() },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "关闭提示",
                                            tint = BriefingColors.WarningFg,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = BriefingColors.WarningBorder)
                        }

                        val embeddedAudioState = remember(
                            state.selectedIssueId,
                            state.currentAudioUrl,
                            state.currentAudioDurationSec,
                            state.episodeProgressMap,
                            playback.currentEpisodeId,
                            playback.isPlaying,
                            playback.isBuffering,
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
                                isBufferingThis -> "正在加载本期音频..."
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
                            )
                        }

                        BriefingWebView(
                            htmlContent = state.htmlContent,
                            baseUrl = state.baseUrl,
                            renderVersion = state.renderVersion,
                            isRefreshing = state.isRefreshing,
                            onRefresh = { vm.refreshCurrent(initial = false) },
                            audioHeaderState = embeddedAudioState,
                            onPlayCurrentIssue = { vm.playCurrentIssueAudio() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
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
}
