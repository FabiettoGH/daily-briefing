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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dailybriefing.app.data.model.ArchiveIndexItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveSheet(
    items: List<ArchiveIndexItem>,
    selectedIssueId: String?,
    activeAudioEpisodeId: String? = null,
    isAudioPlaying: Boolean = false,
    onSelect: (ArchiveIndexItem) -> Unit,
    onPlayAudio: (ArchiveIndexItem) -> Unit = {},
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Text(
                text = "历史归档（最近 ${items.size.coerceAtMost(14)} 期）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF0F172A),
            )
            Spacer(modifier = Modifier.height(10.dp))

            if (items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂无归档记录，请下拉或点击右上角刷新",
                        color = Color(0xFF64748B),
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp),
                ) {
                    items(items.take(14), key = { it.id }) { item ->
                        val isSelected = item.id == selectedIssueId
                        val isMorning = item.editionKey == "morning"
                        val pillBg = if (isMorning) Color(0xFFDBEAFE) else Color(0xFFEDE9FE)
                        val pillFg = if (isMorning) Color(0xFF1D4ED8) else Color(0xFF6D28D9)
                        val hasAudio = !item.audioUrl.isNullOrBlank()
                        val isPlayingThis = hasAudio && item.id == activeAudioEpisodeId && isAudioPlaying
                        val durBadge = formatDurationBadge(item.audioDurationSec)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) Color(0xFFF1F5F9) else Color.Transparent)
                                .clickable { onSelect(item) }
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (isMorning) "🌅 早报" else "🌆 晚报",
                                        color = pillFg,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(pillBg)
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                    Text(
                                        text = item.date,
                                        color = Color(0xFF0F172A),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (hasAudio) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (isPlayingThis) Color(0xFF2563EB) else Color(0xFFEFF6FF))
                                                .clickable { onPlayAudio(item) }
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (isPlayingThis) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                                contentDescription = if (isPlayingThis) "暂停播客" else "播放播客",
                                                tint = if (isPlayingThis) Color.White else Color(0xFF2563EB),
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = durBadge ?: "播客",
                                                color = if (isPlayingThis) Color.White else Color(0xFF2563EB),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                    if (isSelected) {
                                        Text(
                                            text = "当前阅读",
                                            color = Color(0xFF2563EB),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                            if (item.lead.isNotBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = item.lead,
                                    color = Color(0xFF475569),
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HorizontalDivider(color = Color(0xFFF1F5F9))
                    }
                }
            }
        }
    }
}
