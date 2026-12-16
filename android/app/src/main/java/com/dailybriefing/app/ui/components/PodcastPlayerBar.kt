package com.dailybriefing.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.view.HapticFeedbackConstants
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dailybriefing.app.R
import com.dailybriefing.app.audio.PodcastPlaybackState
import com.dailybriefing.app.data.model.AudioChapter
import com.dailybriefing.app.ui.theme.BriefingTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastPlayerBar(
    issueTitle: String,
    issueId: String?,
    issueAudioUrl: String?,
    issueDurationSec: Int?,
    activeChapters: List<AudioChapter> = emptyList(),
    playback: PodcastPlaybackState,
    onPlayCurrentIssue: () -> Unit,
    onToggleActiveOrPlayCurrent: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipBy: (Long) -> Unit,
    onCycleSpeed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!playback.hasActiveEpisode) {
        return
    }

    val p = BriefingTheme.palette
    val isCurrentActive = issueId != null && playback.currentEpisodeId == issueId
    val effectiveDurationMs = playback.durationMs.coerceAtLeast(
        if (isCurrentActive) (issueDurationSec ?: 0) * 1000L else 0L
    )
    val liveFraction = if (effectiveDurationMs > 0L) {
        (playback.positionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val currentChapter = remember(activeChapters, playback.positionMs) {
        if (activeChapters.isEmpty()) null
        else {
            val sec = (playback.positionMs / 1000L).toInt()
            activeChapters.lastOrNull { sec >= it.startSec } ?: activeChapters.first()
        }
    }

    var showExpandedSheet by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxWidth()) {
        ScrollEdgeFeather(
            top = false,
            height = 58.dp,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // Dual-Piece iOS 27 Floating Liquid Glass Bottom Dock
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Piece 1: Main Floating Crystal Mini-Player Pill
            LiquidGlassContainer(
                modifier = Modifier
                    .weight(1f)
                    .height(58.dp),
                shape = CircleShape,
                onClick = { showExpandedSheet = true },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 9.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(if (p.isDark) p.accentSoft else p.accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.GraphicEq,
                            contentDescription = null,
                            tint = if (p.isDark) p.inkPrimary else p.accentOn,
                            modifier = Modifier.size(19.dp),
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val titleLine = if (currentChapter != null) {
                                "${currentChapter.title} · ${playback.currentTitle.ifBlank { issueTitle }}"
                            } else {
                                playback.currentTitle.ifBlank { issueTitle }
                            }
                            Text(
                                text = titleLine,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = p.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (!isCurrentActive && !issueAudioUrl.isNullOrBlank()) {
                                Surface(
                                    onClick = onPlayCurrentIssue,
                                    shape = CircleShape,
                                    color = p.accent,
                                ) {
                                    Text(
                                        text = "切播本期",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = p.accentOn,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        if (!playback.errorMessage.isNullOrBlank()) {
                            Text(
                                text = playback.errorMessage,
                                fontSize = 11.sp,
                                color = p.negative,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(3.dp)
                                        .clip(CircleShape)
                                        .background(p.hairline),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(liveFraction.coerceIn(0f, 1f))
                                            .height(3.dp)
                                            .clip(CircleShape)
                                            .background(p.inkPrimary),
                                    )
                                }
                                Text(
                                    text = formatTimeMs(playback.positionMs),
                                    style = TextStyle(
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                        color = p.inkSecondary,
                                    ),
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(p.accentSoft)
                            .clickable { onCycleSpeed() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = formatSpeed(playback.playbackSpeed),
                            style = TextStyle(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum",
                                color = p.inkPrimary,
                            ),
                        )
                    }
                }
            }

            // Piece 2: Detached Circular Liquid Glass Play/Pause Orb
            LiquidGlassContainer(
                modifier = Modifier.size(58.dp),
                shape = CircleShape,
                onClick = onToggleActiveOrPlayCurrent,
            ) {
                if (playback.isBuffering) {
                    CircularProgressIndicator(
                        color = p.inkPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (playback.isPlaying) {
                            Icons.Outlined.Pause
                        } else {
                            Icons.Outlined.PlayArrow
                        },
                        contentDescription = if (playback.isPlaying) "暂停" else "播放",
                        tint = p.inkPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }

    if (showExpandedSheet) {
        ExpandedPodcastPlayerSheet(
            issueTitle = issueTitle,
            isCurrentActive = isCurrentActive,
            hasCurrentIssueAudio = !issueAudioUrl.isNullOrBlank(),
            effectiveDurationMs = effectiveDurationMs,
            activeChapters = activeChapters,
            playback = playback,
            onPlayCurrentIssue = onPlayCurrentIssue,
            onTogglePlay = onToggleActiveOrPlayCurrent,
            onSeekTo = onSeekTo,
            onSkipBy = onSkipBy,
            onCycleSpeed = onCycleSpeed,
            onDismiss = { showExpandedSheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpandedPodcastPlayerSheet(
    issueTitle: String,
    isCurrentActive: Boolean,
    hasCurrentIssueAudio: Boolean,
    effectiveDurationMs: Long,
    activeChapters: List<AudioChapter>,
    playback: PodcastPlaybackState,
    onPlayCurrentIssue: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipBy: (Long) -> Unit,
    onCycleSpeed: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = BriefingTheme.palette
    val view = LocalView.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val liveFraction = if (effectiveDurationMs > 0L) {
        (playback.positionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val sliderValue = if (isDragging) dragFraction else liveFraction
    val displayPosMs = if (isDragging && effectiveDurationMs > 0L) {
        (dragFraction * effectiveDurationMs).toLong()
    } else {
        playback.positionMs
    }
    val currentSec = (displayPosMs / 1000L).toInt()
    val currentChapterIdx = if (activeChapters.isNotEmpty()) {
        activeChapters.indexOfLast { currentSec >= it.startSec }.coerceAtLeast(0)
    } else {
        -1
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = LiquidSheetShape,
        containerColor = p.surfaceElevated,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(38.dp)
                    .height(4.5.dp)
                    .clip(CircleShape)
                    .background(p.inkSubtle.copy(alpha = 0.4f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "NOW PLAYING · AI 精讲",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                    color = p.inkMuted,
                )
                LiquidGlassContainer(
                    modifier = Modifier.size(34.dp),
                    shape = CircleShape,
                    elevation = 4.dp,
                    onClick = onDismiss,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "关闭播放器",
                        tint = p.inkPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (p.isDark) p.surfaceMuted else p.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GraphicEq,
                        contentDescription = null,
                        tint = if (p.isDark) p.inkPrimary else p.accentOn,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playback.currentTitle.ifBlank { issueTitle },
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = p.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val subtitle = when {
                        currentChapterIdx >= 0 ->
                            "第 ${currentChapterIdx + 1} 节 · ${activeChapters[currentChapterIdx].title}"
                        !playback.errorMessage.isNullOrBlank() -> playback.errorMessage
                        else -> "AI 精讲播客"
                    }
                    Text(
                        text = subtitle,
                        fontSize = 13.sp,
                        color = if (!playback.errorMessage.isNullOrBlank()) p.negative else p.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!isCurrentActive && hasCurrentIssueAudio) {
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    onClick = onPlayCurrentIssue,
                    shape = CircleShape,
                    color = p.surfaceMuted,
                    border = BorderStroke(0.75.dp, p.hairline),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = p.inkPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "切换播放当前阅读期",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.inkPrimary,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            if (effectiveDurationMs > 0L) {
                Slider(
                    value = sliderValue,
                    onValueChange = {
                        isDragging = true
                        dragFraction = it
                    },
                    onValueChangeFinished = {
                        val target = (dragFraction * effectiveDurationMs).toLong()
                        isDragging = false
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSeekTo(target)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(
                        thumbColor = p.inkPrimary,
                        activeTrackColor = p.inkPrimary,
                        inactiveTrackColor = p.hairline,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatTimeMs(displayPosMs),
                        style = TextStyle(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                            color = p.inkMuted,
                        ),
                    )
                    Text(
                        text = formatTimeMs(effectiveDurationMs),
                        style = TextStyle(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                            color = p.inkMuted,
                        ),
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onCycleSpeed()
                    },
                    shape = CircleShape,
                    color = p.surfaceMuted,
                    border = BorderStroke(0.6.dp, p.hairline),
                ) {
                    Text(
                        text = formatSpeed(playback.playbackSpeed),
                        style = TextStyle(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                            color = p.inkPrimary,
                        ),
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                    )
                }

                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSkipBy(-15_000L)
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_replay_15),
                        contentDescription = "快退 15 秒",
                        tint = p.inkPrimary,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Surface(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        onTogglePlay()
                    },
                    shape = CircleShape,
                    color = p.accent,
                    shadowElevation = 4.dp,
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (playback.isBuffering) {
                            CircularProgressIndicator(
                                color = p.accentOn,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(24.dp),
                            )
                        } else {
                            Icon(
                                imageVector = if (playback.isPlaying) {
                                    Icons.Outlined.Pause
                                } else {
                                    Icons.Outlined.PlayArrow
                                },
                                contentDescription = if (playback.isPlaying) "暂停" else "播放",
                                tint = p.accentOn,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                }

                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSkipBy(15_000L)
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_forward_15),
                        contentDescription = "快进 15 秒",
                        tint = p.inkPrimary,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Spacer(modifier = Modifier.width(44.dp))
            }

            if (activeChapters.isNotEmpty()) {
                Spacer(modifier = Modifier.height(24.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "章节导航",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.inkMuted,
                    )
                    Text(
                        text = "${activeChapters.size} 节 · ${formatTimeMs(effectiveDurationMs)}",
                        style = TextStyle(
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum",
                            color = p.inkSubtle,
                        ),
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = p.surface,
                    border = BorderStroke(0.75.dp, p.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        activeChapters.forEachIndexed { idx, chapter ->
                            val isActive = idx == currentChapterIdx
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (isActive) p.accentSoft else p.surface)
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        onSeekTo(chapter.startSec * 1000L)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 13.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = "%02d".format(idx + 1),
                                        style = TextStyle(
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                            color = if (isActive) p.inkPrimary else p.inkSubtle,
                                        ),
                                    )
                                    Text(
                                        text = chapter.title,
                                        fontSize = 14.sp,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                        color = p.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = formatTimeMs(chapter.startSec * 1000L),
                                    style = TextStyle(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        fontFeatureSettings = "tnum",
                                        color = p.inkMuted,
                                    ),
                                )
                            }
                            if (idx < activeChapters.lastIndex) {
                                HorizontalDivider(color = p.hairlineSubtle)
                            }
                        }
                    }
                }
            }
        }
    }
}

fun formatDurationBadge(durationSec: Int?): String? {
    if (durationSec == null || durationSec <= 0) return null
    return formatTimeMs(durationSec * 1000L)
}

fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%02d:%02d".format(mins, secs)
}

fun formatSpeed(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100f) / 100f
    return when {
        kotlin.math.abs(rounded - 1.0f) < 0.05f -> "1.0x"
        kotlin.math.abs(rounded - 1.25f) < 0.05f -> "1.25x"
        kotlin.math.abs(rounded - 1.5f) < 0.05f -> "1.5x"
        kotlin.math.abs(rounded - 2.0f) < 0.05f -> "2.0x"
        else -> "${rounded}x"
    }
}
