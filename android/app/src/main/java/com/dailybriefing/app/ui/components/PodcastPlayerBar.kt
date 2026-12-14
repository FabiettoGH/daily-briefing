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

@Composable
fun PodcastPlayerBar(
    issueTitle: String,
    issueId: String?,
    issueAudioUrl: String?,
    issueDurationSec: Int?,
    playback: PodcastPlaybackState,
    onPlayCurrentIssue: () -> Unit,
    onToggleActiveOrPlayCurrent: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipBy: (Long) -> Unit,
    onCycleSpeed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCurrentActive = issueId != null && playback.currentEpisodeId == issueId
    val showExpanded = playback.hasActiveEpisode
    if (!showExpanded && issueAudioUrl.isNullOrBlank()) {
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

            if (!showExpanded) {
                // Compact prompt bar when current issue has podcast audio ready
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPlayCurrentIssue() }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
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
                                .background(Color(0xFFEFF6FF)),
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
                                text = "收听本期 AI 精讲播客",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = formatAudioSubtitle(issueTitle, issueDurationSec),
                                fontSize = 12.sp,
                                color = Color(0xFF64748B),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF2563EB))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = "播放",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "播放",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            } else {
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
                                    Text(
                                        text = "播本期",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF2563EB),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color(0xFFEFF6FF))
                                            .clickable { onPlayCurrentIssue() }
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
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
                }
            }
        }
    }
}

private fun formatAudioSubtitle(title: String, durationSec: Int?): String {
    val dur = if (durationSec != null && durationSec > 0) formatTimeMs(durationSec * 1000L) else ""
    return if (dur.isNotBlank()) "时长 $dur · 支持锁屏与后台连播" else "$title · 支持锁屏与后台连播"
}

fun formatDurationBadge(durationSec: Int?): String? {
    if (durationSec == null || durationSec <= 0) return null
    return formatTimeMs(durationSec * 1000L)
}

private fun formatTimeMs(ms: Long): String {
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
