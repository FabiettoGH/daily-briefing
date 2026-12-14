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
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dailybriefing.app.audio.PodcastPlaybackState
import com.dailybriefing.app.notification.BriefingNotifier
import com.dailybriefing.app.ui.components.ArchiveSheet
import com.dailybriefing.app.ui.components.BriefingWebView
import com.dailybriefing.app.ui.components.PodcastPlayerBar
import com.dailybriefing.app.ui.components.formatDurationBadge
import com.dailybriefing.app.ui.components.formatTimeMs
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
        containerColor = Color(0xFFF8FAFC),
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.White,
                        titleContentColor = Color(0xFF0F172A),
                        actionIconContentColor = Color(0xFF1E293B),
                    ),
                    title = {
                        Column {
                            Text(
                                text = state.headerTitle,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.headerSubtitle.isNotBlank()) {
                                Text(
                                    text = state.headerSubtitle,
                                    fontSize = 12.sp,
                                    color = Color(0xFF64748B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    actions = {
                        TextButton(onClick = { showArchiveSheet = true }) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = "历史归档",
                                tint = Color(0xFF2563EB),
                            )
                            Spacer(modifier = Modifier.padding(horizontal = 2.dp))
                            Text(
                                text = "历史归档",
                                color = Color(0xFF2563EB),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        IconButton(
                            onClick = { vm.refreshCurrent(initial = false) },
                            enabled = !state.isRefreshing,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "刷新",
                            )
                        }
                    },
                )
                HorizontalDivider(color = Color(0xFFE2E8F0))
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
                .background(Color(0xFFF8FAFC)),
        ) {
            when {
                state.isLoading && state.htmlContent.isBlank() -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(color = Color(0xFF2563EB))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "正在加载 ${state.headerTitle}...",
                            color = Color(0xFF64748B),
                            fontSize = 14.sp,
                        )
                    }
                }

                state.htmlContent.isBlank() && state.errorMessage != null -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = state.errorMessage ?: "加载失败",
                            color = Color(0xFF334155),
                            fontSize = 14.sp,
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Button(onClick = { vm.refreshCurrent(initial = true) }) {
                            Text("重试")
                        }
                    }
                }

                else -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        val bannerError = state.errorMessage
                        if (!bannerError.isNullOrBlank()) {
                            Surface(
                                color = Color(0xFFFEF3C7),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = bannerError,
                                        color = Color(0xFF92400E),
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { vm.refreshCurrent(initial = false) }) {
                                        Text(
                                            text = "重试",
                                            color = Color(0xFFB45309),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    IconButton(onClick = { vm.dismissError() }) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "关闭提示",
                                            tint = Color(0xFF92400E),
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = Color(0xFFFDE68A))
                        }

                        if (!state.currentAudioUrl.isNullOrBlank()) {
                            val savedProgress = state.selectedIssueId?.let { state.episodeProgressMap[it] }
                            BriefingIssueAudioBar(
                                issueId = state.selectedIssueId,
                                headerTitle = state.headerTitle,
                                headerSubtitle = state.headerSubtitle,
                                issueDurationSec = state.currentAudioDurationSec,
                                savedProgress = savedProgress,
                                playback = playback,
                                onPlayOrToggle = { vm.playCurrentIssueAudio() },
                            )
                        }

                        BriefingWebView(
                            htmlContent = state.htmlContent,
                            baseUrl = state.baseUrl,
                            renderVersion = state.renderVersion,
                            isRefreshing = state.isRefreshing,
                            onRefresh = { vm.refreshCurrent(initial = false) },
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

@Composable
private fun BriefingIssueAudioBar(
    issueId: String?,
    headerTitle: String,
    headerSubtitle: String,
    issueDurationSec: Int?,
    savedProgress: com.dailybriefing.app.data.model.EpisodeProgress?,
    playback: PodcastPlaybackState,
    onPlayOrToggle: () -> Unit,
) {
    val isThisIssueActive = issueId != null && playback.currentEpisodeId == issueId
    val isPlayingThis = isThisIssueActive && playback.isPlaying
    val isBufferingThis = isThisIssueActive && playback.isBuffering
    val durationBadge = formatDurationBadge(issueDurationSec)
    val effectiveDurMs = if (isThisIssueActive && playback.durationMs > 0L) {
        playback.durationMs
    } else {
        (issueDurationSec ?: 0) * 1000L
    }
    val cleanDate = headerSubtitle.substringBefore(" ·").trim()

    val hasResumePoint = !isThisIssueActive &&
        savedProgress != null &&
        !savedProgress.completed &&
        savedProgress.positionMs >= 3_000L
    val isCompletedBefore = !isThisIssueActive && savedProgress?.completed == true

    val statusSubtitle = when {
        isThisIssueActive && !playback.errorMessage.isNullOrBlank() -> playback.errorMessage
        isThisIssueActive && effectiveDurMs > 0L ->
            "${formatTimeMs(playback.positionMs)} / ${formatTimeMs(effectiveDurMs)}"
        isThisIssueActive -> "AI 精讲播客"
        hasResumePoint -> "上次听到 ${formatTimeMs(savedProgress!!.positionMs)}" +
            (durationBadge?.let { " / $it" } ?: "")
        isCompletedBefore -> listOfNotNull(
            "已听完",
            durationBadge?.let { "时长 $it" },
        ).joinToString(" · ")
        else -> listOfNotNull(
            headerTitle.takeIf { it.isNotBlank() },
            cleanDate.takeIf { it.isNotBlank() },
            durationBadge?.let { "时长 $it" },
        ).joinToString(" · ")
    }

    val headline = when {
        isPlayingThis -> "正在播放本期播客"
        isBufferingThis -> "正在加载本期音频..."
        isThisIssueActive -> "本期播客已暂停"
        hasResumePoint -> "继续收听本期播客"
        else -> "收听本期 AI 精讲播客"
    }

    val buttonBg = if (isPlayingThis || isBufferingThis) Color(0xFF0F172A) else Color(0xFF2563EB)
    val hasError = isThisIssueActive && !playback.errorMessage.isNullOrBlank()

    Surface(
        color = Color.White,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Surface(
                color = Color(0xFFEFF6FF),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color(0xFFDBEAFE)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clickable { onPlayOrToggle() },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.GraphicEq,
                                contentDescription = null,
                                tint = Color(0xFF2563EB),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = headline,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!statusSubtitle.isNullOrBlank()) {
                                Text(
                                    text = statusSubtitle,
                                    fontSize = 11.5.sp,
                                    color = if (hasError) Color(0xFFDC2626) else Color(0xFF475569),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(buttonBg)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isBufferingThis) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = if (isPlayingThis) {
                                        Icons.Outlined.Pause
                                    } else {
                                        Icons.Outlined.PlayArrow
                                    },
                                    contentDescription = if (isPlayingThis) "暂停" else "播放本期",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = when {
                                    isBufferingThis -> "取消"
                                    isPlayingThis -> "暂停"
                                    else -> "播放本期"
                                },
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = Color(0xFFE2E8F0))
        }
    }
}
