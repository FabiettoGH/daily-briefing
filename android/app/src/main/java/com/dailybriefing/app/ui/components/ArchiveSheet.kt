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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.dailybriefing.app.data.model.ArchiveIndexItem
import com.dailybriefing.app.data.model.EpisodeProgress

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveSheet(
    items: List<ArchiveIndexItem>,
    selectedIssueId: String?,
    activeAudioEpisodeId: String? = null,
    isAudioPlaying: Boolean = false,
    progressMap: Map<String, EpisodeProgress> = emptyMap(),
    onSelect: (ArchiveIndexItem) -> Unit,
    onPlayAudio: (ArchiveIndexItem) -> Unit = {},
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var editionFilter by remember { mutableStateOf("all") } // "all" | "morning" | "evening"

    val filteredItems = remember(items, searchQuery, editionFilter) {
        val q = searchQuery.trim().lowercase()
        items.filter { item ->
            val matchEdition = editionFilter == "all" || item.editionKey == editionFilter
            val matchQuery = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.lead.lowercase().contains(q) ||
                item.date.lowercase().contains(q) ||
                item.edition.lowercase().contains(q)
            matchEdition && matchQuery
        }
    }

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
                text = "历史归档（共 ${items.size} 期）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF0F172A),
            )
            Spacer(modifier = Modifier.height(10.dp))

            if (items.isNotEmpty()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索标题、摘要或日期...", fontSize = 13.sp, color = Color(0xFF94A3B8)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "搜索",
                            tint = Color(0xFF64748B),
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "清空搜索",
                                    tint = Color(0xFF64748B),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF2563EB),
                        unfocusedBorderColor = Color(0xFFE2E8F0),
                        focusedContainerColor = Color(0xFFF8FAFC),
                        unfocusedContainerColor = Color(0xFFF8FAFC),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val filters = listOf(
                        "all" to "全部",
                        "morning" to "🌅 早报",
                        "evening" to "🌆 晚报",
                    )
                    filters.forEach { (key, label) ->
                        val active = editionFilter == key
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) Color.White else Color(0xFF475569),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) Color(0xFF2563EB) else Color(0xFFF1F5F9))
                                .clickable { editionFilter = key }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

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
            } else if (filteredItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "没有找到匹配的往期简报",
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
                    items(filteredItems, key = { it.id }) { item ->
                        val isSelected = item.id == selectedIssueId
                        val isMorning = item.editionKey == "morning"
                        val pillBg = if (isMorning) Color(0xFFDBEAFE) else Color(0xFFEDE9FE)
                        val pillFg = if (isMorning) Color(0xFF1D4ED8) else Color(0xFF6D28D9)
                        val hasAudio = !item.audioUrl.isNullOrBlank()
                        val isPlayingThis = hasAudio && item.id == activeAudioEpisodeId && isAudioPlaying
                        val durBadge = formatDurationBadge(item.audioDurationSec)
                        val progress = progressMap[item.id]
                        val progressLabel = formatListeningBadge(progress, item.audioDurationSec)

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
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (progressLabel != null) {
                                        val isDone = progress?.completed == true
                                        Text(
                                            text = progressLabel,
                                            color = if (isDone) Color(0xFF166534) else Color(0xFF92400E),
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (isDone) Color(0xFFDCFCE7) else Color(0xFFFEF3C7))
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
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

private fun formatListeningBadge(progress: EpisodeProgress?, expectedDurationSec: Int?): String? {
    if (progress == null) return null
    if (progress.completed) return "已听完"
    if (progress.positionMs < 3_000L) return null
    val totalMs = progress.durationMs.takeIf { it > 0L } ?: ((expectedDurationSec ?: 0) * 1000L)
    if (totalMs > progress.positionMs) {
        val remainMin = (((totalMs - progress.positionMs) + 59_999L) / 60_000L).coerceAtLeast(1L)
        return "剩 ${remainMin} 分"
    }
    return "听到 ${formatTimeMs(progress.positionMs)}"
}
