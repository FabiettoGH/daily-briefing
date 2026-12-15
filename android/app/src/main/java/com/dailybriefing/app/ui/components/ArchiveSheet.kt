package com.dailybriefing.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import com.dailybriefing.app.ui.theme.BriefingColors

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
        containerColor = BriefingColors.Canvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "历史归档",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = BriefingColors.InkPrimary,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = BriefingColors.SurfaceMuted,
                    border = BorderStroke(1.dp, BriefingColors.Hairline),
                ) {
                    Text(
                        text = "共 ${items.size} 期",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BriefingColors.InkMuted,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (items.isNotEmpty()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = "搜索标题、摘要或日期...",
                            fontSize = 13.sp,
                            color = BriefingColors.InkSubtle,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "搜索",
                            tint = BriefingColors.InkMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "清空搜索",
                                    tint = BriefingColors.InkMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BriefingColors.Accent,
                        unfocusedBorderColor = BriefingColors.Hairline,
                        focusedContainerColor = BriefingColors.Surface,
                        unfocusedContainerColor = BriefingColors.Surface,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(10.dp))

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
                        Surface(
                            onClick = { editionFilter = key },
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) BriefingColors.Accent else BriefingColors.Surface,
                            border = if (active) null else BorderStroke(1.dp, BriefingColors.Hairline),
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) Color.White else BriefingColors.InkSecondary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            if (items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂无归档记录，请下拉或点击右上角刷新",
                        color = BriefingColors.InkMuted,
                        fontSize = 14.sp,
                    )
                }
            } else if (filteredItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "没有找到匹配的往期简报",
                        color = BriefingColors.InkMuted,
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 28.dp),
                ) {
                    items(filteredItems, key = { it.id }) { item ->
                        val isSelected = item.id == selectedIssueId
                        val isMorning = item.editionKey == "morning"
                        val pillBg = if (isMorning) BriefingColors.MorningBg else BriefingColors.EveningBg
                        val pillFg = if (isMorning) BriefingColors.MorningFg else BriefingColors.EveningFg
                        val hasAudio = !item.audioUrl.isNullOrBlank()
                        val isPlayingThis = hasAudio && item.id == activeAudioEpisodeId && isAudioPlaying
                        val durBadge = formatDurationBadge(item.audioDurationSec)
                        val progress = progressMap[item.id]
                        val progressLabel = formatListeningBadge(progress, item.audioDurationSec)

                        Surface(
                            onClick = { onSelect(item) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) BriefingColors.SurfaceSelected else BriefingColors.Surface,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) BriefingColors.Accent else BriefingColors.Hairline,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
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
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(pillBg)
                                                .padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                        Text(
                                            text = item.date,
                                            color = BriefingColors.InkPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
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
                                                color = if (isDone) BriefingColors.SuccessFg else BriefingColors.WarningFg,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(if (isDone) BriefingColors.SuccessBg else BriefingColors.WarningBg)
                                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                        if (hasAudio) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(if (isPlayingThis) BriefingColors.Accent else BriefingColors.AccentTint)
                                                    .clickable { onPlayAudio(item) }
                                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                            ) {
                                                Icon(
                                                    imageVector = if (isPlayingThis) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                                    contentDescription = if (isPlayingThis) "暂停播客" else "播放播客",
                                                    tint = if (isPlayingThis) Color.White else BriefingColors.Accent,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Text(
                                                    text = durBadge ?: "播客",
                                                    color = if (isPlayingThis) Color.White else BriefingColors.Accent,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (item.lead.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(7.dp))
                                    Text(
                                        text = item.lead,
                                        color = BriefingColors.InkSecondary,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isSelected) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "当前正在阅读",
                                        color = BriefingColors.Accent,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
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
