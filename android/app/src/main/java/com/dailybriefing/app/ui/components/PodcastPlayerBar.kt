package com.dailybriefing.app.ui.components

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dailybriefing.app.audio.PodcastPlaybackState
import com.dailybriefing.app.data.model.AudioChapter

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
    val isCurrentActive = issueId != null && playback.currentEpisodeId == issueId
    if (!playback.hasActiveEpisode) {
        return
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.White,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(color = Color(0xFFE2E8F0))

            // Active player bar (persists across issue switching / background / screen off)
            val effectiveDurationMs = playback.durationMs.coerceAtLeast(
                if (isCurrentActive) (issueDurationSec ?: 0) * 1000L else 0L
            )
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

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = playback.currentTitle.ifBlank { issueTitle },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (!isCurrentActive && !issueAudioUrl.isNullOrBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0xFFDBEAFE))
                                        .clickable { onPlayCurrentIssue() }
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayArrow,
                                        contentDescription = "切播本期",
                                        tint = Color(0xFF1D4ED8),
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        text = "切播本期",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF1D4ED8),
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (!playback.errorMessage.isNullOrBlank()) {
                                playback.errorMessage
                            } else {
                                "${formatTimeMs(displayPosMs)} / ${formatTimeMs(effectiveDurationMs)}"
                            },
                            fontSize = 11.sp,
                            color = if (!playback.errorMessage.isNullOrBlank()) Color(0xFFDC2626) else Color(0xFF64748B),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFFF1F5F9))
                                    .clickable { onCycleSpeed() }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = formatSpeed(playback.playbackSpeed),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF1E293B),
                                )
                            }

                            IconButton(
                                onClick = { onSkipBy(-15_000L) },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Replay10,
                                    contentDescription = "快退 15 秒",
                                    tint = Color(0xFF334155),
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF2563EB))
                                    .clickable { onToggleActiveOrPlayCurrent() },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (playback.isBuffering) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (playback.isPlaying) {
                                            Icons.Outlined.Pause
                                        } else {
                                            Icons.Outlined.PlayArrow
                                        },
                                        contentDescription = if (playback.isPlaying) "暂停" else "播放",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            IconButton(
                                onClick = { onSkipBy(15_000L) },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Forward10,
                                    contentDescription = "快进 15 秒",
                                    tint = Color(0xFF334155),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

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
                                onSeekTo(target)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(22.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF2563EB),
                                activeTrackColor = Color(0xFF2563EB),
                                inactiveTrackColor = Color(0xFFE2E8F0),
                            ),
                        )
                    }

                    if (activeChapters.isNotEmpty()) {
                        val currentSec = (displayPosMs / 1000L).toInt()
                        val currentChapterIdx = activeChapters.indexOfLast { currentSec >= it.startSec }
                            .coerceAtLeast(0)
                        Spacer(modifier = Modifier.height(4.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            itemsIndexed(activeChapters) { idx, chapter ->
                                val isActiveChapter = idx == currentChapterIdx
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (isActiveChapter) Color(0xFF2563EB) else Color(0xFFF1F5F9))
                                        .clickable { onSeekTo(chapter.startSec * 1000L) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = chapter.title,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isActiveChapter) Color.White else Color(0xFF334155),
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = formatTimeMs(chapter.startSec * 1000L),
                                        fontSize = 10.sp,
                                        color = if (isActiveChapter) Color(0xFFDBEAFE) else Color(0xFF64748B),
                                        maxLines = 1,
                                    )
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

private fun formatSpeed(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100f) / 100f
    return when {
        kotlin.math.abs(rounded - 1.0f) < 0.05f -> "1.0x"
        kotlin.math.abs(rounded - 1.25f) < 0.05f -> "1.25x"
        kotlin.math.abs(rounded - 1.5f) < 0.05f -> "1.5x"
        kotlin.math.abs(rounded - 2.0f) < 0.05f -> "2.0x"
        else -> "${rounded}x"
    }
}
